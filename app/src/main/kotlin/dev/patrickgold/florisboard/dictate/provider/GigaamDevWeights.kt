/*
 * Copyright (C) 2026 davnozdu (Dictator)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.provider

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.floor

/**
 * Turns the weights of GigaAM v4 into those of GigaAM-Dev, once, when the model is installed.
 *
 * GigaAM-Dev is a fine-tune that left the encoder as it was and changed only the small decoder and joint
 * networks. So the 250 MB of v4 are downloaded in the format our engine reads, together with the two small ONNX
 * files of GigaAM-Dev, whose numbers are then written over v4's. The offsets belong to exactly these files:
 * the download has checked the sums of all three, and [apply] checks the sum of the result.
 *
 * Ported from `src/gigaam_dev.rs` of LLM-dict.
 */
internal object GigaamDevWeights {
    const val DECODER = "dev-decoder.onnx"
    const val JOINT = "dev-joint.onnx"

    private const val HEADS_START = 245_378_240L
    private const val HEADS_END = 250_668_356L
    private const val SHA256 = "769ea872386bb1365bff867caabcb98066b2f6332c7f7c683e60206188277742"

    /** One gate of the LSTM: 320 rows of 320 numbers. */
    private const val GATE = 320 * 320 * 4

    /** Where one layer of the joint network lies in its ONNX file. */
    private class Layer(val weights: Int, val bias: Int, val inputs: Int, val outputs: Int)

    private val JOINT_LAYERS = listOf(
        Layer(7_481, 2_049, 768, 320),
        Layer(990_544, 748, 320, 320),
        Layer(1_400_167, 3_358, 320, 1025),
    )

    fun apply(weights: File, decoder: File, joint: File) {
        val dec = decoder.readBytes()
        val jnt = joint.readBytes()
        RandomAccessFile(weights, "rw").use { out ->
            out.seek(HEADS_START)
            out.write(dec, 1_530, 1025 * 320 * 4)
            // PyTorch keeps the gates as IFCO, ONNX as IOFC.
            for (start in intArrayOf(1_313_565, 2_952_000)) {
                for (gate in intArrayOf(0, 3, 1, 2)) out.write(dec, start + gate * GATE, GATE)
            }
            // The biases are in ONNX's order already; the input and the recurrent one are added up.
            val from = littleEndian(dec)
            val bias = ByteBuffer.allocate(4 * 320 * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (at in 4_590_492 until 4_590_492 + bias.capacity() step 4) {
                bias.putFloat(from.getFloat(at) + from.getFloat(at + bias.capacity()))
            }
            out.write(bias.array())
            for (layer in JOINT_LAYERS) {
                out.write(quantize(jnt, layer.weights, layer.inputs, layer.outputs))
                out.seek((out.filePointer + 63) / 64 * 64)
                out.write(jnt, layer.bias, 4 * layer.outputs)
            }
            check(out.filePointer == HEADS_END) { "GigaAM-Dev: the weights end at ${out.filePointer}" }
        }
        check(sha256(weights) == SHA256) { "GigaAM-Dev: checksum mismatch after conversion" }
    }

    /**
     * An ONNX matrix `[in, out]` of floats as `[out, in]` symmetric int8, followed by the scale and the zero point
     * (always 0) of every row.
     */
    internal fun quantize(data: ByteArray, offset: Int, inputs: Int, outputs: Int): ByteArray {
        val from = littleEndian(data)
        val out = ByteBuffer.allocate((inputs + 8) * outputs).order(ByteOrder.LITTLE_ENDIAN)
        val row = FloatArray(inputs)
        for (o in 0 until outputs) {
            var peak = 0f
            for (i in 0 until inputs) {
                row[i] = from.getFloat(offset + 4 * (i * outputs + o))
                peak = maxOf(peak, abs(row[i]))
            }
            val scale = if (peak == 0f) 1f else peak / 127f
            for (value in row) out.put(roundHalfAway(value / scale))
            out.putFloat(inputs * outputs + 4 * o, scale)
        }
        return out.array()
    }

    /** Rust's `round`: a half goes away from zero, where Kotlin's own takes it up or to the even side. */
    private fun roundHalfAway(value: Float): Byte {
        val magnitude = floor(abs(value.toDouble()) + 0.5).toInt()
        return (if (value < 0) -magnitude else magnitude).toByte()
    }

    private fun littleEndian(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
