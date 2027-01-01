package dev.patrickgold.florisboard.ime.text.gestures

import java.io.File
import java.text.Normalizer
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * The swipe network with the words and weights that ship, on swipes drawn here: straight lines from key to
 * key, slower around the corners. How it does on what real fingers draw is measured in `tools/glide-net/`.
 */
class NeuralGlideTest {
    private companion object {
        val CYRILLIC = listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")
        val QWERTZ = listOf("qwertzuiop", "asdfghjkl", "yxcvbnm")
    }

    /** A checkout without the trained files skips the tests that read with them. */
    private fun asset(name: String): ByteArray {
        var dir = File(".").absoluteFile
        while (!File(dir, "app/src/main/assets").exists()) dir = dir.parentFile
        val file = File(dir, "app/src/main/assets/ime/glide/$name")
        assumeTrue(file.exists(), "no $name")
        return file.readBytes()
    }


    private inner class Board(rows: List<String>, words: GlideWords, net: String) {
        private val net = GlideNet.load(asset(net))
        private val letters = rows.joinToString("")
        private val columns = rows.maxOf { it.length }
        private val keys = GlideKeys(
            x = rows.flatMap { row -> row.indices.map { it + 0.5f + (columns - row.length) / 2f } }.toFloatArray(),
            y = rows.flatMapIndexed { r, row -> row.map { r + GlideKeys.FIRST_ROW } }.toFloatArray(),
            widthInKeys = columns.toFloat(),
        )
        private val tree = GlideTree(words) { char -> if (char.isLetter()) intArrayOf(key(char)) else null }

        private fun key(char: Char): Int {
            val lower = char.lowercaseChar()
            val at = letters.indexOf(lower)
            if (at >= 0) return at
            return letters.indexOf(if (lower == 'ъ') 'ь' else Normalizer.normalize("$lower", Normalizer.Form.NFD)[0])
        }

        fun trace(word: String): GlideTrace {
            val stops = word.filter { it.isLetter() }.map(::key).let { all -> all.filterIndexed { i, k -> i == 0 || all[i - 1] != k } }
            val x = ArrayList<Float>()
            val y = ArrayList<Float>()
            val time = ArrayList<Float>()
            var now = 0f
            for ((from, to) in stops.zipWithNext()) {
                val dx = keys.x[to] - keys.x[from]
                val dy = keys.y[to] - keys.y[from]
                val points = max(3, (hypot(dx, dy) * 6).toInt())
                for (i in (if (x.isEmpty()) 0 else 1)..points) {
                    x += keys.x[from] + dx * i / points
                    y += keys.y[from] + dy * i / points
                    time += now
                    now += if (min(i, points - i) <= 1) 22f else 9f
                }
            }
            return GlideTrace.of(x.toFloatArray(), y.toFloatArray(), time.toFloatArray(), x.size)!!
        }

        fun read(word: String) = tree.decode(net.run(trace(word), keys), 8).map { it.first }
    }

    private fun Board.assertReads(words: String, otherwise: Int) {
        val missed = words.split(' ').associateWith { read(it) }.filter { (word, found) -> word != found.firstOrNull() }
        assertTrue(missed.size <= otherwise, "read otherwise: $missed")
        assertTrue(missed.all { (word, found) -> word in found }, "not even offered: $missed")
    }

    @Test
    fun `Russian words are read`() = Board(CYRILLIC, GlideWords.load(asset("ru.words")), "cyrillic.bin").assertReads(
        "привет спасибо хорошо сегодня здравствуйте завтра человек работаю правильно Москва что-то пожалуйста клавиатура",
        otherwise = 1,
    )

    /**
     * The network has never seen a Czech swipe, and the accents have no keys of their own on it. "práci" is on the
     * same line as "pracuji".
     */
    @Test
    fun `Czech words are read without Czech swipes to train on`() =
        Board(QWERTZ, GlideWords.load(asset("cs.words")), "latin.bin").assertReads(
            "děkuji prosím dobrý zítra pracuji protože člověk počkej telefon opravdu nashledanou",
            otherwise = 2,
        )

    @Test
    fun `a word the user added can be swiped`() {
        val words = GlideWords.load(asset("ru.words"))
        val board = Board(CYRILLIC, words.plus(listOf("Давноздукин"), -6f), "cyrillic.bin")
        assertEquals("Давноздукин", board.read("давноздукин").first())
    }

    @Test
    fun `a letter two keys offer is reached through both`() {
        val words = GlideWords.of(listOf("ab" to 0f, "cb" to -1f, "xb" to -2f))
        // x sits on neither key and is offered by both a and c.
        val tree = GlideTree(words) { char ->
            when (char) {
                'a' -> intArrayOf(0)
                'b' -> intArrayOf(1)
                'c' -> intArrayOf(2)
                else -> intArrayOf(0, 2)
            }
        }
        fun press(vararg keys: Int) = Array(keys.size) { t -> FloatArray(4) { if (it == keys[t] + 1) 0f else -20f } }
        assertEquals(listOf("ab", "xb"), tree.decode(press(0, 1), 8).map { it.first })
        assertEquals(listOf("cb", "xb"), tree.decode(press(2, 1), 8).map { it.first })
    }

    @Test
    fun `a long word left before its end is offered from five keys on`() {
        val letters = "abcdefghxy"
        val words = GlideWords.of(listOf("abcdefgh" to 0f, "abcdefxy" to -1f, "abcx" to -0.5f))
        val tree = GlideTree(words) { char -> intArrayOf(letters.indexOf(char)) }
        fun press(word: String) = Array(word.length) { t -> FloatArray(letters.length + 1) { if (it == letters.indexOf(word[t]) + 1) 0f else -20f } }
        assertEquals(listOf("abcdefgh", "abcdefxy"), tree.decode(press("abcde"), 8).map { it.first })
        assertEquals(emptyList<String>(), tree.decode(press("abcd"), 8).map { it.first })
        // A word that ends where the finger stopped comes before the ways to go on.
        val ends = GlideTree(GlideWords.of(listOf("abcdefgh" to 0f, "abcde" to -3f))) { char -> intArrayOf(letters.indexOf(char)) }
        assertEquals(listOf("abcde", "abcdefgh"), ends.decode(press("abcde"), 8).map { it.first })
    }

    @Test
    fun `a Russian word swiped part of the way is finished`() {
        val board = Board(CYRILLIC, GlideWords.load(asset("ru.words")), "cyrillic.bin")
        assertTrue(board.read("называ").take(3).any { it.startsWith("называ") && it.length > 6 }, "${board.read("называ")}")
        assertTrue(board.read("разговарива").first().startsWith("разговарива"), "${board.read("разговарива")}")
        assertEquals("сегодня", board.read("сегодня").first())
    }

    @Test
    fun `a finger that hardly moved is no swipe`() {
        assertNull(GlideTrace.of(floatArrayOf(1f, 1.1f), floatArrayOf(1f, 1f), floatArrayOf(0f, 50f), 2))
    }

    @Test
    fun `however long a swipe is it fits and ends where the finger was lifted`() {
        val n = 4000
        val trace = GlideTrace.of(FloatArray(n) { (it % 200) / 20f }, FloatArray(n) { 1f }, FloatArray(n) { it.toFloat() }, n)!!
        assertEquals(GlideTrace.MAX_STEPS, trace.size)
        assertEquals((n - 1) % 200 / 20f, trace.x.last(), 0.01f)
    }

    @Test
    fun `every word of a list comes back as it went in`() {
        val words = GlideWords.of(listOf("ёж" to 0f, "Praha" to -3f, "что-то" to -99f))
        assertEquals(listOf("ёж", "Praha", "что-то"), (0 until words.size).map(words::word))
        assertEquals(-3f, words.score(1), 0.07f)
        assertTrue(words.score(2) < -15f)
    }
}
