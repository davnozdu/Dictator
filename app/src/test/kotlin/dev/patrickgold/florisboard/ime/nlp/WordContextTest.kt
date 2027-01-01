package dev.patrickgold.florisboard.ime.nlp

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/** What is taken from the text before the cursor, and that the network that ships makes sense of it. */
class WordContextTest {
    private fun before(text: String) = WordContext.wordsBefore(text, Character.UnicodeScript.CYRILLIC)

    private fun network(language: String = "ru"): WordContext {
        var dir = File(".").absoluteFile
        while (!File(dir, "app/src/main/assets").exists()) dir = dir.parentFile
        val file = File(dir, "app/src/main/assets/ime/next/$language.next")
        assumeTrue(file.exists(), "no $language.next")
        return WordContext.load(file.readBytes())
    }

    @Test
    fun `the last four words are taken`() {
        assertEquals(listOf("не", "хочу", "больше", "ждать"), before("Я уже давно не хочу больше ждать "))
        assertEquals(listOf("^", "Что-то", "не", "так"), before("Что-то не так"))
    }

    @Test
    fun `a sentence begins anew`() {
        assertEquals(listOf("^"), before(""))
        assertEquals(listOf("^"), before("Привет! "))
        assertEquals(listOf("^", "Как"), before("Привет.\nКак "))
        assertEquals(listOf("^", "Думаю", "что", "это"), before("Ну да. Думаю, что «это» "))
    }

    @Test
    fun `what is not a word hides what was before it`() {
        assertEquals(emptyList(), before("буду в 15 "))
        assertEquals(listOf("крон"), before("стоит 1500 крон "))
        assertEquals(listOf("и", "пиво"), before("купи Coca-Cola и пиво "))
        assertEquals(emptyList(), before("привет 😀"))
    }

    @Test
    fun `a word keeps its apostrophe and its hyphen`() {
        assertEquals(listOf("^", "I", "don’t", "know"), WordContext.wordsBefore("I don’t know ", Character.UnicodeScript.LATIN))
        assertEquals(listOf("^", "Nevím", "je-li", "to"), WordContext.wordsBefore("Nevím, je-li to ", Character.UnicodeScript.LATIN))
        assertEquals(listOf("dobrý", "den"), WordContext.wordsBefore("Привет dobrý den ", Character.UnicodeScript.LATIN))
    }

    @Test
    fun `the Czech and the English networks know what follows`() {
        val latin = Character.UnicodeScript.LATIN
        val to = network("cs").after(WordContext.wordsBefore("To ", latin))!!
        assertTrue(to.score("je") > to.score("ji") + 3, "To je")
        val lot = network("en").after(WordContext.wordsBefore("a lot ", latin))!!
        assertTrue(lot.score("of") > lot.score("if") + 3, "a lot of")
        val know = network("en").after(WordContext.wordsBefore("I don’t know ", latin))!!
        assertTrue(know.score("if") > know.score("of") + 2, "I don't know if")
    }

    @Test
    fun `nothing before the cursor that says anything gives no expectation`() = assertNull(network().after(emptyList()))

    @Test
    fun `the ending follows from the word before`() {
        val network = network()
        for ((text, right, wrong) in listOf(
            Triple("он занимается всякой ", "ерундой", "ерунда"),
            Triple("мы живём в большом ", "городе", "город"),
            Triple("я тебя очень ", "люблю", "любит"),
            Triple("завтра они ", "приедут", "приедет"),
        )) {
            val expected = network.after(before(text))!!
            assertTrue(expected.score(right) > expected.score(wrong), "$text$right, not $wrong")
        }
    }
}
