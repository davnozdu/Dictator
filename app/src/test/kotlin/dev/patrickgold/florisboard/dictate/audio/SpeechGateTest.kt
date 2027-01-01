/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.audio

import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rule on top of the VAD: what it reports is kept, but not everything it reports is a dictation. */
class SpeechGateTest {

    private val click = 1_000 until 1_000 + SpeechGate.MIN_SPEECH_SAMPLES - 1
    private val word = 20_000 until 20_000 + SpeechGate.MIN_SPEECH_SAMPLES

    @Test
    fun `silence and short noises are no dictation, however many`() {
        assertFalse(SpeechGate.countsAsSpeech(emptyList()))
        assertFalse(SpeechGate.countsAsSpeech(listOf(click)))
        assertFalse(SpeechGate.countsAsSpeech(listOf(click, click, click)))
    }

    @Test
    fun `a quarter of a second of speech is, wherever it stands`() {
        assertTrue(SpeechGate.countsAsSpeech(listOf(word)))
        assertTrue(SpeechGate.countsAsSpeech(listOf(click, word)))
    }

    /** A tone of [level] for [ms], which stands for somebody speaking. */
    private fun sound(ms: Int, level: Float) = FloatArray(ms * 16) { level * sin(it * 0.3f) }
    private fun silence(ms: Int) = FloatArray(ms * 16)
    private fun cut(samples: FloatArray, vararg speech: IntRange) =
        SpeechGate.keptRanges(samples, speech.toList(), maxSilence = 2_000 * 16, keepSilence = 400 * 16)

    @Test
    fun `a soft recording is brought to the level of a loud one`() {
        assertEquals(1f, SpeechGate.gainFor(sound(1_000, 0.8f)))
        assertEquals(10f, SpeechGate.gainFor(sound(1_000, 0.05f)), 0.5f)
        assertEquals(30f, SpeechGate.gainFor(silence(1_000)))
        // One knock in two seconds does not make the rest loud.
        val knocked = sound(2_000, 0.05f).also { it[9_000] = 1f }
        assertEquals(10f, SpeechGate.gainFor(knocked), 0.5f)
    }

    @Test
    fun `a long pause is cut down and nothing else`() {
        val samples = sound(1_000, 0.3f) + silence(3_000) + sound(1_000, 0.3f)
        val kept = cut(samples, 0 until 16_000, 64_000 until 80_000)
        assertEquals(listOf(0 to 19_200, 60_800 to 80_000), kept.map { it[0] to it[1] })
        val short = sound(1_000, 0.3f) + silence(1_500) + sound(1_000, 0.3f)
        assertEquals(listOf(0 to short.size), cut(short, 0 until 16_000).map { it[0] to it[1] })
    }

    /** "Купи хлеб", a pause, "Перезвони мне завтра": the first half went missing when the detector had not noticed it. */
    @Test
    fun `soft words the detector missed stay, the pause after them goes`() {
        val samples = sound(1_000, 0.02f) + silence(2_600) + sound(1_000, 0.5f)
        val kept = cut(samples, 57_600 until 73_600)
        assertEquals(listOf(0 to 19_200, 54_400 to 73_600), kept.map { it[0] to it[1] })
    }

    @Test
    fun `where the room is not quiet nothing is cut`() {
        val samples = sound(1_000, 0.3f) + sound(4_000, 0.01f) + sound(1_000, 0.3f)
        assertEquals(1, cut(samples, 0 until 16_000, 80_000 until 96_000).size)
    }
}
