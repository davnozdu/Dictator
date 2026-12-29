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

import com.k2fsa.sherpa.onnx.OfflineRecognizer
import dev.patrickgold.florisboard.dictate.audio.AudioDecode
import java.io.File

/** A one-shot model in memory: takes a piece of 16 kHz mono audio and gives back its text. */
internal interface BatchEngine {
    /** Makes the first [decode] as fast as the later ones. Called while the user is still speaking. */
    fun warmUp() = Unit

    fun decode(samples: FloatArray): String

    fun release()
}

/** Everything sherpa-onnx runs. */
internal class SherpaEngine(private val recognizer: OfflineRecognizer) : BatchEngine {
    override fun decode(samples: FloatArray): String {
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, AudioDecode.TARGET_SAMPLE_RATE)
            recognizer.decode(stream)
            recognizer.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    override fun release() = recognizer.release()
}

/**
 * GigaAM v4 and its fine-tunes in the C engine under `src/main/cpp/gigaam`, which comes from the LLM-dict desktop
 * dictation. The weights are mapped rather than read, so opening them takes milliseconds.
 *
 * All cores take part: the engine hands out small pieces of work, and a slow core simply takes fewer of them.
 * Unlike a sherpa-onnx recognizer it does one thing at a time, hence the locks.
 */
internal class GigaamEngine(weights: File, tokens: File) : BatchEngine {
    private val vocabulary = GigaamVocabulary(tokens.readText())
    private var handle = GigaamNative.open(
        weights.absolutePath,
        Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_THREADS),
    )
    private var warm = false

    init {
        val size = GigaamNative.vocabSize(handle)
        if (size != vocabulary.tokens.size) {
            release()
            error("GigaAM: the weights know $size tokens, the vocabulary ${vocabulary.tokens.size}")
        }
    }

    /**
     * Recognises a moment of silence, which brings the weights from storage into memory. On the phone it was
     * measured on, that takes the first 11 s recording from about 0.5 s to 0.27 s.
     */
    @Synchronized
    override fun warmUp() {
        if (!warm) decode(FloatArray(AudioDecode.TARGET_SAMPLE_RATE / 3))
    }

    @Synchronized
    override fun decode(samples: FloatArray): String {
        check(handle != 0L) { "GigaAM is closed" }
        if (samples.size < MIN_SAMPLES) return ""
        return vocabulary.textOf(GigaamNative.transcribe(handle, samples)).also { warm = true }
    }

    @Synchronized
    override fun release() {
        if (handle != 0L) GigaamNative.close(handle)
        handle = 0L
    }

    private companion object {
        const val MAX_THREADS = 8

        /** One analysis window; the engine has nothing to work with below it. */
        const val MIN_SAMPLES = 320
    }
}

/** The functions of `gigaam_jni.c`. A handle is good until [close], and for one thread at a time. */
internal object GigaamNative {
    init {
        System.loadLibrary("dictator_gigaam")
    }

    external fun open(path: String, threads: Int): Long

    external fun vocabSize(handle: Long): Int

    external fun transcribe(handle: Long, samples: FloatArray): IntArray

    external fun close(handle: Long)
}
