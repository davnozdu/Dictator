package dev.patrickgold.florisboard.dictate.correct

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DraftTest {
    /** A tokenizer that knows every byte, and the few words and merges the tests need. */
    private val tokenizer: ByteBpe = run {
        val bytes = (0..255).map { byte -> ByteBpe.letter(byte).toString() }
        fun spelt(text: String) = text.toByteArray().map { ByteBpe.letter(it.toInt() and 0xff).toString() }
        val vocabulary = LinkedHashMap<String, Int>()
        bytes.forEach { vocabulary[it] = vocabulary.size }
        val merges = ArrayList<String>()
        for (word in listOf(" дом", "дом", " кот", "Кот", " и")) {
            spelt(word).reduce { left, right ->
                if (left + right !in vocabulary) {
                    vocabulary[left + right] = vocabulary.size
                    merges += "[\"$left\",\"$right\"]"
                }
                left + right
            }
        }
        val quoted = vocabulary.entries.joinToString(",") { (token, id) -> "\"${token.replace("\\", "\\\\").replace("\"", "\\\"")}\":$id" }
        ByteBpe.load("""{"version":"1.0","added_tokens":[],"model":{"type":"BPE","vocab":{$quoted},"merges":[${merges.joinToString(",")}]}}""".byteInputStream())
    }

    private fun token(text: String) = tokenizer.encode(text).single()

    @Test
    fun `text comes back from its tokens`() {
        for (text in listOf("дом и кот", "«Кот», 25 мышей — 😀!", "x  y")) assertEquals(text, tokenizer.decode(tokenizer.encode(text).asIterable()))
        assertEquals(3, tokenizer.encode("дом и кот").size)
        assertTrue(tokenizer.isMark(token(",")))
        assertFalse(tokenizer.isMark(token("дом")))
    }

    @Test
    fun `the phrase goes on after a mark that was put in`() {
        val draft = Draft(tokenizer, "дом и кот")
        val second = draft.next(0, token("дом"))
        assertEquals(token(" и"), draft.expected(second))
        assertEquals(second, draft.next(second, token(",")))
        // The model wants a comma before "и": it is guessed once, and then the phrase as it is.
        val (tokens, places) = draft.guess(0, 20) { place -> if (place == second) token(",") else null }
        assertContentEquals(intArrayOf(token("дом"), token(","), token(" и"), token(" кот")), tokens)
        assertEquals(tokens.size + 1, places.size)
        assertNull(draft.expected(places.last()))
    }

    @Test
    fun `the phrase goes on after a capital, a dropped word and a replaced one`() {
        val capital = Draft(tokenizer, "кот и дом")
        assertEquals(token(" и"), capital.expected(capital.next(0, token("Кот"))))
        val dropped = Draft(tokenizer, "дом дом и кот")
        val second = dropped.next(0, token("дом"))
        assertEquals(token(" кот"), dropped.expected(dropped.next(second, token(" и"))))
        val replaced = Draft(tokenizer, "дом рак и кот")
        assertEquals(token(" и"), replaced.expected(replaced.next(replaced.next(0, token("дом")), token(" дом"))))
    }

    /** "ab", "abc", "ж" as the fst crate writes them, nodes from last to first. */
    @Test
    fun `words are found in an automaton`() {
        val file = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        file.putLong(3L).putLong(0L)
        fun put(vararg bytes: Int): Int {
            bytes.forEach { file.put(it.toByte()) }
            return file.position() - 1
        }
        // A final node that goes on with c (common input 10) to the last node: pointer 0, one byte wide.
        val ab = put(0, 'c'.code, 0x10, 0x41)
        // One way on, b (common input 26), to the node before.
        val a = put(0xC0 or 26)
        // ж is D0 B6: B6 is not common and stands before the state byte.
        val zh = put(0, 0x10, 0xB6, 0x80)
        val base = file.position()
        val root = put(base - zh, base - a, 0xD0, 'a'.code, 0x10, 0x02)
        file.putLong(3L).putLong(root.toLong()).putInt(0)
        val words = WordSet(ByteBuffer.wrap(file.array().copyOf(file.position())))
        assertEquals(ab + 1, a)
        for (word in listOf("ab", "abc", "ж")) assertTrue(word in words, word)
        for (word in listOf("", "a", "b", "abcd", "ac", "д")) assertFalse(word in words, word)
    }
}
