package dev.patrickgold.florisboard.dictate.correct

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream

/** The tokenizer of the GPT-2 family, read from the `tokenizer.json` of Hugging Face's library. */
class ByteBpe private constructor(private val ids: Map<String, Int>, merges: List<List<String>>, private val special: Set<Int>) {
    private val tokens = arrayOfNulls<String>((ids.values.maxOrNull() ?: -1) + 1).also { all -> ids.forEach { (token, id) -> all[id] = token } }

    /** Two tokens that become one, both in one number, to the rank of the merge and the token it gives. */
    private val merges = HashMap<Long, Long>(merges.size * 2).also { map ->
        merges.forEachIndexed { rank, (left, right) ->
            val joined = ids[left + right] ?: return@forEachIndexed
            map[pair(ids[left] ?: return@forEachIndexed, ids[right] ?: return@forEachIndexed)] = pair(rank, joined)
        }
    }
    private val letters = IntArray(256) { ids[BYTES[it].toString()] ?: 0 }

    /** The words and marks of [text], which are cut into tokens each on its own; a space goes with what follows. */
    fun pieces(text: String): List<String> = PIECES.findAll(text).map { it.value }.toList()

    fun encode(text: String): IntArray = pieces(text).flatMap { encode(it.toByteArray()).asIterable() }.toIntArray()

    /** How many bytes of text a token stands for. */
    fun length(token: Int): Int = tokens.getOrNull(token)?.length ?: 0

    fun decode(tokens: Iterable<Int>): String {
        val out = ByteArrayOutputStream()
        for (id in tokens) if (id !in special) this.tokens.getOrNull(id)?.forEach { out.write(BYTE_OF[it] ?: 0) }
        return out.toString("UTF-8")
    }

    /** Whether a token is punctuation and nothing else. */
    fun isMark(token: Int): Boolean = marks.getOrElse(token) { false }

    private val marks = BooleanArray(tokens.size) { id ->
        id !in special && decode(listOf(id)).let { text -> text.isNotBlank() && text.none { it.isLetterOrDigit() || it == '\uFFFD' } }
    }

    /** The tokens of one piece of text, or of its end. */
    fun encode(piece: ByteArray): IntArray {
        val all = piece.map { letters[it.toInt() and 0xff] }.toMutableList()
        while (all.size > 1) {
            var best = Long.MAX_VALUE
            var at = -1
            for (i in 0 until all.size - 1) {
                val merge = merges[pair(all[i], all[i + 1])] ?: continue
                if (merge < best) {
                    best = merge
                    at = i
                }
            }
            if (at < 0) break
            all[at] = best.toInt()
            all.removeAt(at + 1)
        }
        return all.toIntArray()
    }

    @Serializable
    private class File(val model: Model, val added_tokens: List<Added> = emptyList())

    @Serializable
    private class Model(val vocab: Map<String, Int>, val merges: List<List<String>>)

    @Serializable
    private class Added(val id: Int, val special: Boolean = false)

    companion object {
        private val PIECES = Regex("'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+")

        /** Every byte as a letter that can be seen: those that are one already stand for themselves. */
        private val BYTES = CharArray(256).also { all ->
            var next = 256
            for (byte in 0..255) {
                all[byte] = if (byte in 33..126 || byte in 161..172 || byte in 174..255) byte.toChar() else (next++).toChar()
            }
        }
        private val BYTE_OF = BYTES.withIndex().associate { (byte, char) -> char to byte }

        /** The letter that stands for [byte] in the file. */
        internal fun letter(byte: Int): Char = BYTES[byte]

        private fun pair(high: Int, low: Int) = high.toLong() shl 32 or low.toLong()

        private val json = Json { ignoreUnknownKeys = true }

        @OptIn(ExperimentalSerializationApi::class)
        fun load(file: InputStream): ByteBpe {
            val read = json.decodeFromStream<File>(file)
            return ByteBpe(read.model.vocab, read.model.merges, read.added_tokens.filter { it.special }.map { it.id }.toSet())
        }
    }
}
