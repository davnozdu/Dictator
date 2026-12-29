package dev.patrickgold.florisboard.dictate.provider

import java.io.Closeable
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DictationHelpersTest {
    @Test
    fun `only Russian text from GigaAM is corrected`() {
        val gigaam = LocalModelCatalog.all.map { it.id }.filter { it.startsWith("gigaam") }
        assertTrue(gigaam.isNotEmpty(), "no GigaAM in the catalog")
        for (id in gigaam) assertTrue(DictationHelpers.correctable(id, "Открой GitHub и посмотри."), id)
        assertFalse(DictationHelpers.correctable(gigaam.first(), "Open the settings."))
        assertFalse(DictationHelpers.correctable(gigaam.first(), "25"))
        assertFalse(DictationHelpers.correctable("parakeet-tdt-0.6b-v3", "Открой настройки."))
    }

    @Test
    fun `a dictation stays as it is while the voice is unknown and the correction is off`() {
        val nothing = Files.createTempDirectory("models").toFile()
        val audio = FloatArray(16_000) { 0.1f }
        try {
            for (on in listOf(true, false)) {
                val helpers = DictationHelpers(nothing, ownVoice = on, correct = false)
                assertSame(audio, helpers.ownSpeech(audio))
                assertEquals("Привет всем.", helpers.corrected("gigaam-v3", "Привет всем."))
            }
        } finally {
            nothing.deleteRecursively()
        }
    }

    @Test
    fun `a model is loaded once and again after it was freed`() {
        var loaded = 0
        var closed = 0
        val model = HelperModel { loaded++; Closeable { closed++ } }
        repeat(3) { model.use { } }
        assertEquals(1 to 0, loaded to closed)
        model.unload()
        model.unload()
        model.use { }
        assertEquals(2 to 1, loaded to closed)
    }
}
