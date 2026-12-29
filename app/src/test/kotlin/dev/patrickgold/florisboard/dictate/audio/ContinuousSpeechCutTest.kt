package dev.patrickgold.florisboard.dictate.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ContinuousSpeechCutTest {
    private val speech = FloatArray(512) { 0.25f }
    private val gap = FloatArray(512)
    private val cut = ContinuousSpeechCut()

    @Test
    fun cutsAtMiddleOfEarlierGapUsingAbsoluteSamples() {
        val start = 124000L
        for (i in 1..375) {
            val position = cut.accept(if (i in 300..303) gap else speech, start + i * 512)
            assertEquals(if (i == 375) start + 301 * 512 else null, position)
        }
    }

    @Test
    fun doesNotSplitSteadySpeechOrSilence() {
        for (window in listOf(speech, gap)) {
            cut.reset()
            for (i in 1..1200) assertNull(cut.accept(window, i * 512L))
        }
    }

    @Test
    fun manualCutForgetsEarlierCandidatesAndSingleQuietFrameIsInsufficient() {
        for (i in 1..350) cut.accept(if (i > 300) gap else speech, i * 512L)
        cut.reset()
        for (i in 1..400) assertNull(cut.accept(if (i == 320) gap else speech, (350 + i) * 512L))
    }

    @Test
    fun retriesAfterContinuousSpeech() {
        for (i in 1..405) assertNull(cut.accept(if (i in 395..398) gap else speech, i * 512L))
        assertEquals(396 * 512L, cut.accept(speech, 406 * 512L))
    }
}

class BatchSpeechTapTest {
    @Test
    fun silenceAndConstantLevelNeverCut() {
        val tap = BatchSpeechTap { error("unexpected cut") }
        val zero = ByteArray(1024)
        val loud = ByteArray(1024) { 32 }
        repeat(700) { tap.feed(zero, zero.size) }
        repeat(700) { tap.feed(loud, loud.size) }
    }

    @Test
    fun handlesPartialWindowsAndAbsoluteOffsets() {
        val cuts = mutableListOf<Long>()
        val tap = BatchSpeechTap { cuts.add(it) }
        val gap = ByteArray(1024)
        val loud = ByteArray(1024) { 32 }
        repeat(2) {
            for (i in 1..375) {
                val frame = if (i in 300..303) gap else loud
                tap.feed(frame, 320)
                tap.feed(frame, 704)
            }
        }
        assertEquals(listOf(301L * 512, 676L * 512), cuts)
    }
}
