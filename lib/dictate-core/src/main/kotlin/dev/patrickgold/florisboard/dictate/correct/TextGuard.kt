package dev.patrickgold.florisboard.dictate.correct

import kotlin.math.abs
import kotlin.math.max

/**
 * Takes from the answer of the correction model only what is safe to take, word by word.
 *
 * The model writes the whole phrase anew and now and then drops a word, swaps a rare one for a common one or
 * runs in circles. Measured on 200 real dictations, without this it did more harm than good. What is taken:
 * - punctuation, capitals, ё for е;
 * - a spelling or an ending, two changes at most behind the same first letter, and only in a word that is not
 *   in the dictionary: a known word was heard right more often than the model guesses its form;
 * - a name in Latin letters for the same name in Cyrillic ones (гитхаб, GitHub);
 * - a word less only where it stood twice in a row.
 * Never taken: a new word, quotation marks nobody dictated, another end of the phrase except a question mark.
 *
 * The rules are those of `text_guard.rs` in LLM-dict (MIT, the same author); keep the two in step.
 */
object TextGuard {
    private const val QUOTES = "\"«»“”„"
    private const val MARKS = ".,?!;:…"
    private const val ENDS = ".?!…"
    private val SPACE = Regex("\\s+")

    /** [known] says whether a word, in lower case and with е for ё, is in the dictionary. */
    fun merge(raw: String, out: String, known: (String) -> Boolean = { false }): String {
        if (raw.isBlank()) return raw
        if (out.isBlank() || out.length > 1.3f * raw.length + 10 || (hasLoop(out) && !hasLoop(raw))) return raw
        val a = raw.trim().split(SPACE)
        val b = out.trim().split(SPACE)
        val ca = a.map(::core)
        val cb = b.map(::core)

        val words = ArrayList<String>(a.size)
        // After something was undone the next word takes its first letter from the original: the model may have
        // raised or lowered it because of a word that is not there in the end.
        var reverted = false
        fun take(word: String, original: String?) {
            words += if (original != null && reverted) withCaseOf(original, word) else word
            reverted = false
        }
        for ((a1, a2, b1, b2) in changes(ca, cb)) {
            val n = a2 - a1
            val m = b2 - b1
            when {
                n == m && (0 until n).all { ca[a1 + it] == cb[b1 + it] } ->
                    for (i in 0 until n) take(withQuotesOf(a[a1 + i], b[b1 + i]), a[a1 + i])

                n in 1..4 && m in 1..4 && isTransliteration(ca.subList(a1, a2), cb.subList(b1, b2)) -> {
                    val first = words.size
                    for (i in b1 until b2) take(b[i].filterNot { it in QUOTES }, null)
                    words[first] = openingQuotes(a[a1]) + words[first]
                    words[words.lastIndex] = withClosingQuote(a[a2 - 1], words.last())
                }

                n == m -> for (i in 0 until n) {
                    val word = a[a1 + i]
                    if (isSameWord(ca[a1 + i], cb[b1 + i], known)) {
                        take(withQuotesOf(word, b[b1 + i]), word)
                    } else {
                        words += word
                        reverted = true
                    }
                }

                m == 0 -> for (i in a1 until a2) {
                    val stutter = ca[i].isNotEmpty() && (ca.getOrNull(i - 1) == ca[i] || ca.getOrNull(i + 1) == ca[i])
                    if (!stutter) {
                        words += a[i]
                        reverted = true
                    }
                }

                n == 0 -> for (i in b1 until b2) if (b[i] == "—" || b[i] == "–") words += b[i] else reverted = true

                else -> {
                    words += a.subList(a1, a2)
                    reverted = true
                }
            }
        }

        var text = words.joinToString(" ")
        val rawEnd = raw.trimEnd().takeLastWhile { it in ENDS }
        val end = text.takeLastWhile { it in ENDS }
        // The model may write the mark as a word of its own ("на ."): the space goes with it.
        val body = text.dropLast(end.length).trimEnd()
        if (rawEnd.isNotEmpty()) text = body + rawEnd else if (end.isNotEmpty() && '?' !in end) text = body
        for (quote in "«»\"") if (quote !in raw) text = text.replace(quote.toString(), "")
        return text
    }

    /** What two spellings of a word have in common: its letters and digits in lower case. */
    fun core(word: String): String = word.filter { it.isLetterOrDigit() || it == '_' }.lowercase()

    private fun plain(core: String) = core.replace('ё', 'е')

    private fun isSameWord(a: String, b: String, known: (String) -> Boolean): Boolean {
        if (plain(a) == plain(b)) return true
        return a.length >= 4 && b.length >= 4 && a[0] == b[0] && abs(a.length - b.length) <= 2 &&
            distance(a, b) <= 2 && !known(plain(a))
    }

    internal fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val current = IntArray(b.length + 1)
            current[0] = i + 1
            for (j in b.indices) {
                current[j + 1] = minOf(previous[j + 1] + 1, current[j] + 1, previous[j] + if (a[i] == b[j]) 0 else 1)
            }
            previous = current
        }
        return previous[b.length]
    }

    /** Two to twelve characters that stand four times in a row or more. */
    private fun hasLoop(text: String): Boolean {
        for (period in 2..12) {
            var same = 0
            for (i in period until text.length) {
                same = if (text[i] == text[i - period]) same + 1 else 0
                if (same >= 3 * period) return true
            }
        }
        return false
    }

    private data class Change(val a1: Int, val a2: Int, val b1: Int, val b2: Int)

    /** Both word lists cut into stretches that are equal and stretches that are not. */
    private fun changes(a: List<String>, b: List<String>): List<Change> {
        val common = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            common[i][j] = if (a[i] == b[j]) common[i + 1][j + 1] + 1 else max(common[i + 1][j], common[i][j + 1])
        }
        val out = ArrayList<Change>()
        var i = 0
        var j = 0
        var a1 = 0
        var b1 = 0
        while (i < a.size && j < b.size) {
            if (a[i] == b[j]) {
                if (i > a1 || j > b1) out += Change(a1, i, b1, j)
                out += Change(i, ++i, j, ++j)
                a1 = i
                b1 = j
            } else if (common[i + 1][j] >= common[i][j + 1]) i++ else j++
        }
        if (a1 < a.size || b1 < b.size) out += Change(a1, a.size, b1, b.size)
        return out
    }

    private fun openingQuotes(word: String) = word.takeWhile { it in QUOTES }

    /** The model's word with the quotation marks of the original: they are not its to add or to take away. */
    private fun withQuotesOf(original: String, word: String) =
        openingQuotes(original) + withClosingQuote(original, word.filterNot { it in QUOTES })

    private fun withClosingQuote(original: String, word: String): String {
        val stem = original.trimEnd { it in QUOTES || it in MARKS }
        val tail = original.substring(stem.length)
        val quote = tail.filter { it in QUOTES }
        // A word of nothing but quotation marks was given back by openingQuotes already.
        if (quote.isEmpty() || stem.isEmpty()) return word
        if (tail[0] !in QUOTES) return word + quote
        val body = word.trimEnd { it in MARKS }
        return body + quote + word.substring(body.length)
    }

    private fun withCaseOf(original: String, word: String): String {
        val upper = original.firstOrNull { it.isLetter() }?.isUpperCase() ?: return word
        val at = word.indexOfFirst { it.isLetter() }
        if (at < 0) return word
        val letter = if (upper) word[at].uppercaseChar() else word[at].lowercaseChar()
        return word.substring(0, at) + letter + word.substring(at + 1)
    }

    private val LATIN = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "zh", 'з' to "z",
        'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r",
        'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh",
        'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
    )
    private val SOUNDS = listOf(
        "ee" to "i", "ea" to "i", "oo" to "u", "ph" to "f", "x" to "ks", "c" to "k", "q" to "k", "w" to "v",
        "y" to "i", "j" to "dzh",
    )
    private val NUMBERS = setOf(
        "ноль", "один", "одна", "два", "две", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять", "десять",
        "точка",
    )

    private fun sound(latin: String) = SOUNDS.fold(latin) { text, (from, to) -> text.replace(from, to) }

    /** Whether a name spelt in Cyrillic letters was replaced by the same name in Latin ones. */
    private fun isTransliteration(raw: List<String>, out: List<String>): Boolean {
        if (raw.any { word -> word.isEmpty() || word.any { it !in '0'..'9' && it !in LATIN } }) return false
        if (out.any { word -> word.isEmpty() || word.any { it !in '0'..'9' && it !in 'a'..'z' } }) return false
        val said = raw.filter { it !in NUMBERS }.joinToString("")
        val written = sound(out.joinToString("").filter { it !in '0'..'9' })
        if (said.isEmpty() || written.isEmpty()) return false
        val heard = sound(said.map { LATIN[it].orEmpty() }.joinToString(""))
        return distance(heard, written) <= max(2, (written.length + 1) / 2)
    }
}
