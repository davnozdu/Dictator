package dev.patrickgold.florisboard.dictate.correct

/**
 * The phrase a correction model is given, followed while the model writes its answer: at every token it says
 * how the phrase itself would go on, so that whole stretches can be guessed ahead instead of token by token.
 *
 * A place in the phrase is a number: the word in the upper half, the byte within the word in the lower one. It
 * is kept by the letters and not by the tokens, since "привет" and "Привет" are not cut into the same ones.
 * Losing the place does no harm: a guess that does not hold costs one more run of the model.
 */
class Draft(private val tokenizer: ByteBpe, text: String) {
    private val pieces = tokenizer.pieces(text)
    private val bytes = pieces.map { it.toByteArray() }
    private val tokens = HashMap<Int, IntArray>()

    /** The whole phrase in tokens. */
    val all: IntArray = pieces.indices.flatMap { tokensAt(place(it)).asIterable() }.toIntArray()

    /** How the phrase goes on at [place], or null at its end. */
    fun expected(place: Int): Int? = if (place shr 16 < pieces.size) tokensAt(place).firstOrNull() else null

    /** Where in the phrase the answer is once [token] was written at [place]. */
    fun next(place: Int, token: Int): Int {
        val piece = place shr 16
        if (piece >= pieces.size) return place
        if (token == expected(place)) return behind(place, tokenizer.length(token))
        val written = tokenizer.decode(listOf(token))
        val begins = place and 0xffff == 0
        val mark = tokenizer.isMark(token)
        // A mark put in before a word, or the rest of a word that was replaced: this word is still to come.
        if (begins && mark && !isMark(piece)) return place
        matched(place, written)?.let { return it }
        if (begins && piece > 0 && !mark && !written.startsWith(' ') && !isMark(piece)) return place
        // A word or a mark was left out.
        for (later in piece + 1..minOf(piece + 3, pieces.size - 1)) matched(place(later), written)?.let { return it }
        return place(piece + 1)
    }

    /**
     * What may come from [place] on: [choice] gives the token for a place if it can tell, and otherwise the
     * phrase goes on as it is. With each token stands its place, and one more behind the last one. Behind a mark
     * that was put in stands the same place once more, and there the phrase goes on.
     */
    fun guess(place: Int, limit: Int, choice: (Int) -> Int?): Pair<IntArray, IntArray> {
        val guessed = ArrayList<Int>()
        val places = arrayListOf(place)
        while (guessed.size < limit) {
            val expected = expected(places.last()) ?: break
            val again = places.size > 1 && places[places.size - 2] == places.last()
            val token = if (again) expected else choice(places.last()) ?: expected
            guessed += token
            places += next(places.last(), token)
        }
        return guessed.toIntArray() to places.toIntArray()
    }

    private fun place(piece: Int) = piece shl 16

    private fun isMark(piece: Int) = pieces[piece].none { it.isLetterOrDigit() }

    private fun behind(place: Int, count: Int) =
        if ((place and 0xffff) + count >= bytes[place shr 16].size) place((place shr 16) + 1) else place + count

    private fun tokensAt(place: Int): IntArray = tokens.getOrPut(place) {
        val word = bytes[place shr 16]
        tokenizer.encode(word.copyOfRange(place and 0xffff, word.size))
    }

    /** Behind [written], if that is how the word at [place] goes on but for capitals and ё. */
    private fun matched(place: Int, written: String): Int? {
        val word = bytes[place shr 16]
        val from = place and 0xffff
        val rest = String(word, from, word.size - from)
        if (written.isBlank() || !plain(rest).startsWith(plain(written))) return null
        return behind(place, rest.substring(0, written.length).toByteArray().size)
    }

    private fun plain(text: String) = text.lowercase().replace('ё', 'е')
}
