package dev.patrickgold.florisboard.ime.nlp.latin

import dev.patrickgold.florisboard.ime.nlp.WordContext
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/** That the strip follows the sentence, with the network that ships and a handful of words. */
class ContextRankingTest {
    private val frequencies = mapOf(
        "привет" to 205, "приехал" to 190, "приедут" to 170, "приедет" to 178, "приеду" to 180, "природа" to 165,
        "дома" to 215, "домой" to 218, "домом" to 180, "домов" to 170,
    )

    private fun after(text: String): WordContext.Expected {
        var dir = File(".").absoluteFile
        while (!File(dir, "app/src/main/assets").exists()) dir = dir.parentFile
        val file = File(dir, "app/src/main/assets/ime/next/ru.next")
        assumeTrue(file.exists(), "no ru.next")
        return WordContext.load(file.readBytes()).also { network = it }
            .after(WordContext.wordsBefore(text, Character.UnicodeScript.CYRILLIC))!!
    }

    private lateinit var network: WordContext

    private fun completed(text: String, typed: String) = after(text).let { expected ->
        ContextRanking.completions(
            frequencies.keys.filter { it.startsWith(typed) }, expected, 3, { it }, { frequencies.getValue(it) },
        )
    }

    @Test
    fun `a word is completed in the form the sentence asks for`() {
        assertEquals("приедут", completed("завтра они ", "прие").first())
        assertEquals("приеду", completed("завтра я ", "прие").first())
        assertEquals("домой", completed("я уже иду ", "дом").first())
        assertEquals("дома", completed("я сейчас сижу ", "дом").first())
    }

    @Test
    fun `no more than asked for are offered`() = assertEquals(3, completed("завтра они ", "п").size)

    @Test
    fun `the next words come best first and agree with the score of each`() {
        val expected = after("я уже иду ")
        val words = frequencies.keys.toList()
        val ranks = IntArray(words.size) { frequencies.getValue(words[it]) }
        val vocabulary = network.vocabulary(words)
        for (i in words.indices) assertEquals(expected.score(words[i]), expected.score(vocabulary, i), 1e-3f)
        val next = ContextRanking.nextWords(vocabulary, ranks, expected, 4)
        assertEquals("домой", next.first())
        assertEquals(ContextRanking.completions(words, expected, 4, { it }, { frequencies.getValue(it) }), next)
    }

    @Test
    fun `a slip is read as the word that fits`() {
        val score = ContextRanking.correctionScore(after("завтра они "))
        assertTrue(score("приедут") > score("приедет"))
    }
}
