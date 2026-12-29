package dev.patrickgold.florisboard.dictate.audio

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The pieces cut off a dictation while it is spoken have to give the very recording back. */
class AudioConcatTest {
    private val dir: File = Files.createTempDirectory("concat").toFile()

    @AfterTest
    fun clean() {
        dir.deleteRecursively()
    }

    private fun piece(name: String, sound: ByteArray) = File(dir, name).apply {
        writeBytes(AudioWav.header(16_000, 1, 16, sound.size.toLong()) + sound)
    }

    @Test
    fun `the pieces come in order and nothing between them is lost`() {
        val sound = ByteArray(9_000) { (it % 251).toByte() }
        val pieces = listOf(0..2_999, 3_000..7_199, 7_200..8_999)
            .mapIndexed { i, part -> piece("$i.wav", sound.sliceArray(part)) }
        val whole = File(dir, "whole.wav")
        assertTrue(AudioConcat.concat(pieces, whole))
        val bytes = whole.readBytes()
        assertEquals(sound.size, bytes.size - AudioWav.HEADER_SIZE)
        assertContentEquals(sound, bytes.copyOfRange(AudioWav.HEADER_SIZE, bytes.size))
    }

    @Test
    fun `an empty piece is passed over, and nothing at all is no recording`() {
        val whole = File(dir, "whole.wav")
        assertTrue(AudioConcat.concat(listOf(piece("a.wav", ByteArray(0)), piece("b.wav", ByteArray(320) { 1 })), whole))
        assertEquals(320, whole.length().toInt() - AudioWav.HEADER_SIZE)
        assertFalse(AudioConcat.concat(listOf(piece("c.wav", ByteArray(0))), File(dir, "none.wav")))
    }
}
