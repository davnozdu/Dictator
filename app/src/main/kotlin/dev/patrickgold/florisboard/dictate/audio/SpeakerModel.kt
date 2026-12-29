package dev.patrickgold.florisboard.dictate.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import dev.patrickgold.florisboard.dictate.voice.VoiceFeatures
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer

/** WeSpeaker's ResNet34-LM: turns speech into 256 numbers that are close to each other for one and the same voice. */
internal class SpeakerModel(file: File, threads: Int) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(threads)
        options.setInterOpNumThreads(1)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        environment.createSession(file.absolutePath, options)
    }

    /** The voice print of a [part] of [audio], 16 kHz mono. */
    fun print(audio: FloatArray, part: IntRange): FloatArray {
        val features = VoiceFeatures.of(audio, part.first, part.last + 1)
        val shape = longArrayOf(1, (features.size / VoiceFeatures.BANDS).toLong(), VoiceFeatures.BANDS.toLong())
        require(shape[1] >= 10) { "too short a piece to tell a voice by" }
        return OnnxTensor.createTensor(environment, FloatBuffer.wrap(features), shape).use { input ->
            session.run(mapOf("input_features" to input)).use { result ->
                val print = (result.get(0) as OnnxTensor).floatBuffer
                FloatArray(print.remaining()).also(print::get)
            }
        }
    }

    override fun close() = session.close()
}
