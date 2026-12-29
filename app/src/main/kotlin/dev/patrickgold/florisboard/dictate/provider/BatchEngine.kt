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

/**
 * How many threads a one-shot model in sherpa-onnx gets: one for every fast core.
 *
 * Upstream gives it two. On a Snapdragon 8 Elite Gen 5, where all eight cores are fast, 8 s of Czech in Fluid Speech
 * Pro take 0.8 s with two threads and 0.47 s with eight (2026-12-29). Slow cores are left out, because the fast
 * ones would wait for them.
 */
internal object BatchThreads {
    val count: Int by lazy {
        countFast(
            List(Runtime.getRuntime().availableProcessors()) { cpu ->
                runCatching {
                    File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
                }.getOrNull()
            },
        )
    }

    /** [maxFrequencies] holds one entry per core, null where the system does not tell. */
    fun countFast(maxFrequencies: List<Long?>): Int {
        val fastest = maxFrequencies.maxOfOrNull { it ?: 0L } ?: 0L
        return maxFrequencies.count { it != null && it >= fastest * 0.7 }.coerceIn(2, 8)
    }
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

    /** The words that [leanTo] was built of. */
    private var own: List<String> = emptyList()
    private var leaning: OwnWords? = null

    /** The names and terms of the user, which are likely to be said. */
    @Synchronized
    fun leanTo(words: List<String>) {
        if (words == own) return
        own = words
        leaning = if (words.isEmpty()) null else OwnWords(words, vocabulary.tokens)
    }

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
        val words = leaning
        val ids = if (words == null) GigaamNative.transcribe(handle, samples) else search(samples, words)
        return vocabulary.textOf(ids).also { warm = true }
    }

    private fun search(samples: FloatArray, words: OwnWords): IntArray {
        val heard = GigaamNative.encode(handle, samples)
        try {
            val odds = FloatArray(vocabulary.tokens.size)
            return NameSearch.search(
                object : Transducer<FloatArray> {
                    override val frames = GigaamNative.frames(heard)
                    override val blank = odds.size - 1
                    override fun predict(state: FloatArray?, token: Int) =
                        (state?.copyOf() ?: FloatArray(STATE)).also { GigaamNative.predict(handle, token, it) }
                    override fun odds(frame: Int, state: FloatArray) =
                        odds.also { GigaamNative.odds(handle, heard, frame, state, it) }
                },
                words,
                MAX_TOKENS,
            )
        } finally {
            GigaamNative.forget(heard)
        }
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

        /** Tokens in one frame of 40 ms, and the size of the decoder's state: both are the model's. */
        const val MAX_TOKENS = 10
        const val STATE = 3 * 320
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

    /** The phrase taken apart into frames, for [NameSearch]; to be given back with [forget]. */
    external fun encode(handle: Long, samples: FloatArray): Long

    external fun frames(heard: Long): Int

    external fun forget(heard: Long)

    external fun predict(handle: Long, token: Int, state: FloatArray)

    external fun odds(handle: Long, heard: Long, frame: Int, state: FloatArray, out: FloatArray)

    external fun close(handle: Long)
}
