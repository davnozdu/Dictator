package dev.patrickgold.florisboard.dictate.voice

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Cuts out of a recording what somebody else said: the television, a person near by.
 *
 * It judges whole phrases between pauses, never a piece within one, and only phrases long enough to tell a voice
 * by. Where none of them is the user's own, nothing is cut: then the voice print is wrong more likely than the
 * recording, and words that were said must not get lost. Measured in LLM-dict on speakers that were not in the
 * print: none of the own phrases was cut, 3 to 5 % of the others were let through.
 */
object VoiceFilter {
    /** Below this likeness (cosine of the two voice prints) a phrase is somebody else's. */
    const val THRESHOLD = 0.30f

    /** What is needed for a voice print worth keeping: three seconds of speech. */
    const val ENOUGH = 48_000

    /** A second and a half; shorter phrases are not judged. */
    private const val JUDGED = 24_000

    /** Two and a half seconds of a phrase are enough to tell the voice by, and listening to more takes longer. */
    private const val LISTENED = 40_000
    private const val STEP = 320
    private const val PAUSE_STEPS = 20

    /** A tenth of a second around a phrase, where words begin and end too quietly to be noticed. */
    private const val MARGIN = 1_600

    /** What to leave out of [audio], empty if nothing. [likeness] compares a stretch of it with the voice print. */
    fun foreign(audio: FloatArray, threshold: Float = THRESHOLD, likeness: (IntRange) -> Float): List<IntRange> {
        val judged = phrases(audio).filter { it.count() >= JUDGED }
        // One phrase is either the user's own or all there is.
        if (judged.size < 2) return emptyList()
        val foreign = judged.filter { phrase ->
            val spare = max(0, phrase.count() - LISTENED) / 2
            likeness(phrase.first + spare..phrase.last - spare) < threshold
        }
        return if (foreign.size == judged.size) emptyList() else foreign
    }

    fun without(audio: FloatArray, parts: List<IntRange>): FloatArray {
        val out = FloatArray(audio.size - parts.sumOf { it.count() })
        var from = 0
        var to = 0
        for (part in parts + listOf(audio.size until audio.size)) {
            audio.copyInto(out, to, from, part.first)
            to += part.first - from
            from = part.last + 1
        }
        return out
    }

    /** The speech of [audio] without its pauses. */
    fun speech(audio: FloatArray): FloatArray {
        val phrases = phrases(audio)
        val out = FloatArray(phrases.sumOf { it.count() })
        var to = 0
        for (phrase in phrases) {
            audio.copyInto(out, to, phrase.first, phrase.last + 1)
            to += phrase.count()
        }
        return out
    }

    /** Phrases between pauses. How loud speech is, is told by the recording itself: microphones differ. */
    fun phrases(audio: FloatArray): List<IntRange> {
        val loudness = FloatArray((audio.size + STEP - 1) / STEP) { step ->
            val from = step * STEP
            val to = min(from + STEP, audio.size)
            var sum = 0f
            for (i in from until to) sum += audio[i] * audio[i]
            sqrt(sum / (to - from))
        }
        if (loudness.isEmpty()) return emptyList()
        val quiet = max(0.08f * loudness.sortedArray()[(loudness.size - 1) * 95 / 100], 0.002f)
        val out = ArrayList<IntRange>()
        for (step in loudness.indices) {
            if (loudness[step] <= quiet) continue
            val last = out.lastOrNull()
            if (last != null && step - last.last - 1 < PAUSE_STEPS) out[out.lastIndex] = last.first..step else out += step..step
        }
        return out.map { max(0, it.first * STEP - MARGIN)..min(audio.size, (it.last + 1) * STEP + MARGIN) - 1 }
    }
}
