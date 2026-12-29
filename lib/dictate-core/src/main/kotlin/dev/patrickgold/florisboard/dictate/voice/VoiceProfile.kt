package dev.patrickgold.florisboard.dictate.voice

import kotlin.math.sqrt

/**
 * The voice of the user, learned from the dictations themselves: nobody has to record a sample.
 *
 * The first dictations are only collected. Once [ENOUGH] of them sound like the same person their average is the
 * voice print, so that a single dictation by somebody else cannot become it. From then on every dictation that
 * is surely the user's makes it a little better.
 */
class VoiceProfile private constructor(private val prints: List<FloatArray>, private val sum: FloatArray?, private val count: Int) {
    constructor() : this(emptyList(), null, 0)

    /** The voice print, or null while the voice is still being learned. */
    val voice: FloatArray? = sum?.let(::unit)

    /** How many dictations are still needed before the voice is known. */
    val missing: Int get() = if (voice != null) 0 else ENOUGH - (alike(prints)?.size ?: prints.size.coerceAtMost(1))

    /** This profile after another dictation, whose voice print is [print]. */
    fun heard(print: FloatArray): VoiceProfile {
        val unit = unit(print)
        if (sum != null) {
            if (likeness(sum, unit) < SURE) return this
            // The weight of the past is limited, so that the print follows the voice and the microphone.
            val keep = if (count < MEMORY) 1f else (MEMORY - 1f) / MEMORY
            return VoiceProfile(emptyList(), FloatArray(unit.size) { sum[it] * keep + unit[it] }, minOf(count + 1, MEMORY))
        }
        val all = (prints + listOf(unit)).takeLast(COLLECTED)
        val same = alike(all)
        if (same == null || same.size < ENOUGH) return VoiceProfile(all, null, 0)
        return VoiceProfile(emptyList(), FloatArray(unit.size) { i -> same.fold(0f) { a, b -> a + b[i] } }, same.size)
    }

    /** The largest group of prints that all sound like one of them. */
    private fun alike(all: List<FloatArray>): List<FloatArray>? =
        all.map { one -> all.filter { likeness(one, it) >= SURE } }.maxByOrNull { it.size }

    fun write(): String = buildString {
        append(VERSION).append(' ').append(count)
        for (print in sum?.let { listOf(it) } ?: prints) append('\n').append(print.joinToString(" "))
    }

    companion object {
        const val ENOUGH = 3

        /** As alike as two dictations of one person mostly are and those of two people hardly ever. */
        const val SURE = 0.6f
        private const val COLLECTED = 8
        private const val MEMORY = 50
        private const val VERSION = "1"

        fun read(text: String): VoiceProfile = runCatching {
            val lines = text.lines()
            val (version, count) = lines[0].split(' ')
            require(version == VERSION)
            val prints = lines.drop(1).map { line -> line.split(' ').map { it.toFloat() }.toFloatArray() }
            if (count.toInt() > 0) VoiceProfile(emptyList(), prints.single(), count.toInt()) else VoiceProfile(prints, null, 0)
        }.getOrDefault(VoiceProfile())

        /** The cosine between two voice prints: 1 for the same voice, about 0 for two that have nothing in common. */
        fun likeness(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return 0f
            val length = sqrt(product(a, a) * product(b, b))
            return if (length > 0f) product(a, b) / length else 0f
        }

        private fun product(a: FloatArray, b: FloatArray): Float {
            var sum = 0f
            for (i in a.indices) sum += a[i] * b[i]
            return sum
        }

        private fun unit(print: FloatArray): FloatArray {
            val length = sqrt(product(print, print))
            return if (length > 0f) FloatArray(print.size) { print[it] / length } else print
        }
    }
}
