package dev.patrickgold.florisboard.dictate.clipboard

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ClipboardLinkTest {
    private val text = "dictator://clipboard/clip.example.workers.dev#AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    private val link = assertNotNull(ClipboardLink.parse("  $text\n"))

    /** LLM-dict has the same numbers in its tests: the two have to understand each other. */
    @Test
    fun `token and sealed entries are those of the computer`() {
        assertEquals("clip.example.workers.dev", link.host)
        assertEquals("-7OkB9TqpUZwMvf18A5S7yR52xXx-BtHsZyzvwYcQV0", link.token)
        val sealed = Base64.getUrlDecoder()
            .decode("ZGVmZ2hpamtsbW5v0EjpSdQKiJCydMPn_YTG63nN59ImuQjEhuOtWB7tUicPQ_-USOhdb1A")
        assertEquals("Привет, буфер!", link.open(sealed)?.decodeToString())
        assertEquals(text, link.toString())
    }

    @Test
    fun `an entry that was changed or sealed by somebody else does not open`() {
        val sealed = link.seal("пароль".toByteArray())
        assertContentEquals("пароль".toByteArray(), link.open(sealed))
        for (at in sealed.indices) assertNull(link.open(sealed.copyOf().also { it[at] = (it[at] + 1).toByte() }))
        assertNull(link.open(ByteArray(10)))
        val other = assertNotNull(ClipboardLink.parse(text.dropLast(1) + "0"))
        assertNull(other.open(sealed))
    }

    @Test
    fun `other links are none`() {
        for (wrong in listOf("", "https://example.com", text.dropLast(1), "$text=", text.replace("#", "/x#"), text.replace(".workers", ":80.workers")))
            assertNull(ClipboardLink.parse(wrong), wrong)
    }
}
