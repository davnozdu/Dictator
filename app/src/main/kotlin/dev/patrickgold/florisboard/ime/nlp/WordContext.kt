package dev.patrickgold.florisboard.ime.nlp

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * How well a word goes after the words before it: "со всякой" is followed by "ерундой", not by "ерунда". A very small
 * network, made by `tools/word-context`; the README there says what it is worth. It helps to read swipes, to put typing
 * slips right, to complete the word being typed and to offer the next one.
 *
 * It knows words by their pieces, the endings above all, so it needs no list of them and has something to say about
 * names and words of the user's own as well.
 */
class WordContext private constructor(
    private val width: Int,
    private val buckets: Int,
    private val hidden: Int,
    /** What the pieces say as words before, and as the word itself; row 0 is silence. */
    private val before: ByteArray,
    private val word: ByteArray,
    private val common: ByteArray,
    private val beforeScale: Float,
    private val wordScale: Float,
    private val commonScale: Float,
    private val first: FloatArray,
    private val firstBias: FloatArray,
    private val second: FloatArray,
    private val secondBias: FloatArray,
) {
    /** What is to be expected after [words], oldest first, as [wordsBefore] finds them; null when that says nothing. */
    fun after(words: List<String>): Expected? {
        if (words.isEmpty()) return null
        val input = FloatArray(WORDS * width)
        val pieces = IntArray(PIECES)
        for (i in 0 until minOf(WORDS, words.size)) {
            val at = (WORDS - 1 - i) * width
            val n = pieces(words[words.size - 1 - i], pieces)
            for (p in 0 until n) for (d in 0 until width) input[at + d] += before[pieces[p] * width + d] * beforeScale
        }
        val middle = FloatArray(hidden) { h ->
            var sum = firstBias[h]
            for (i in input.indices) sum += first[h * input.size + i] * input[i]
            maxOf(0f, sum)
        }
        return Expected(FloatArray(width) { d ->
            var sum = secondBias[d]
            for (h in 0 until hidden) sum += second[d * hidden + h] * middle[h]
            sum
        })
    }

    /** [words] worked out in advance, for asking about thousands of them at once ([Expected.score]). */
    inner class Vocabulary internal constructor(val words: List<String>) {
        internal val numbers = FloatArray(words.size * (width + 1)).also { into ->
            val pieces = IntArray(PIECES)
            words.forEachIndexed { i, text ->
                val at = i * (width + 1)
                for (p in 0 until pieces(text, pieces)) {
                    val row = pieces[p]
                    for (d in 0 until width) into[at + d] += word[row * width + d] * wordScale
                    into[at + width] += common[row] * commonScale
                }
            }
        }
    }

    fun vocabulary(words: List<String>) = Vocabulary(words)

    inner class Expected internal constructor(private val wanted: FloatArray) {
        private val pieces = IntArray(PIECES)

        /** [score] of the word at [index] of [vocabulary]. */
        fun score(vocabulary: Vocabulary, index: Int): Float {
            val at = index * (width + 1)
            var sum = vocabulary.numbers[at + width]
            for (d in 0 until width) sum += vocabulary.numbers[at + d] * wanted[d]
            return sum
        }

        /** How much likelier [word] is here than it is anywhere, as a logarithm and up to a constant. */
        fun score(word: String): Float {
            var sum = 0f
            for (p in 0 until pieces(word, pieces)) {
                val row = pieces[p]
                for (d in 0 until width) sum += this@WordContext.word[row * width + d] * wordScale * wanted[d]
                sum += common[row] * commonScale
            }
            return sum
        }
    }

    /** The rows of the pieces of [text]: the whole word, its last one to four letters, and its beginnings. */
    private fun pieces(text: String, into: IntArray): Int {
        if (text == START) {
            into[0] = row("^")
            return 1
        }
        val w = text.lowercase().replace('ё', 'е').replace('’', '\'')
        var n = 0
        into[n++] = row("=$w")
        for (k in 1..4) if (w.length >= k) into[n++] = row(">" + w.takeLast(k))
        if (w.length > 3) into[n++] = row("<" + w.take(3))
        if (w.length > 5) into[n++] = row("<" + w.take(4))
        if (w.length > 6) into[n++] = row("<" + w.dropLast(2))
        return n
    }

    /** FNV-1a, as in `train.py`. */
    private fun row(piece: String): Int {
        var x = 2166136261u
        for (b in piece.toByteArray(Charsets.UTF_8)) x = (x xor (b.toUInt() and 0xffu)) * 16777619u
        return 1 + ((x xor (x shr 15)) % buckets.toUInt()).toInt()
    }

    companion object {
        /** The beginning of a sentence, which says something about the next word too. */
        const val START = "^"
        private const val WORDS = 4
        private const val PIECES = 8

        private val loaded = HashMap<String, WordContext?>()

        /** The network of [language], the same one for everybody who asks, or null when there is none. */
        @Synchronized
        fun of(context: Context, language: String): WordContext? {
            if (language !in loaded) {
                loaded[language] = runCatching {
                    load(context.assets.open("ime/next/$language.next").use { it.readBytes() })
                }.getOrNull()
            }
            return loaded[language]
        }

        fun load(bytes: ByteArray): WordContext {
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val width = data.int
            val buckets = data.int
            val hidden = data.int
            val scales = FloatArray(3) { data.float }
            fun table(size: Int) = ByteArray(size).also { data.get(it) }
            fun floats(size: Int) = FloatArray(size) { data.float }
            val rows = buckets + 1
            val context = WordContext(
                width, buckets, hidden, table(rows * width), table(rows * width), table(rows), scales[0], scales[1], scales[2],
                floats(hidden * WORDS * width), floats(hidden), floats(width * hidden), floats(width),
            )
            require(!data.hasRemaining()) { "a damaged context network" }
            return context
        }

        /**
         * The last words of [text], oldest first, that the next word belongs with, [START] before the first of a
         * sentence. Commas, dashes and quotes are read over; a number, a smiley or a word in another [script]
         * hides what stood before it.
         */
        fun wordsBefore(text: CharSequence, script: Character.UnicodeScript): List<String> {
            val found = ArrayDeque<String>()
            fun isLetter(c: Char) = c.isLetter() && Character.UnicodeScript.of(c.code) == script
            fun joins(c: Char) = c == '-' || script == Character.UnicodeScript.LATIN && (c == '\'' || c == '’')
            var end = text.length
            while (found.size < WORDS) {
                if (end == 0) {
                    found.addFirst(START)
                    break
                }
                val c = text[end - 1]
                if (isLetter(c)) {
                    var from = end - 1
                    while (from > 0 && (isLetter(text[from - 1]) || joins(text[from - 1]) && from > 1 && isLetter(text[from - 2]))) from--
                    found.addFirst(text.substring(from, end))
                    end = from
                } else if (c in ".!?\n") {
                    found.addFirst(START)
                    break
                } else if (c.isWhitespace() || c in ",-–—«»„“”…\"") {
                    end--
                } else {
                    break
                }
            }
            return found
        }
    }
}
