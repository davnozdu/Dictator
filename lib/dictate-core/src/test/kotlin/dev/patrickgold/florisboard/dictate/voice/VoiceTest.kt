package dev.patrickgold.florisboard.dictate.voice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceTest {
    /** "Speech" of some loudness and pauses, lengths in tenths of a second. */
    private fun clip(vararg parts: Pair<Float, Int>) = parts.flatMap { (level, tenths) ->
        List(tenths * 1600) { if (it % 2 == 0) level else -level }
    }.toFloatArray()

    /** In place of the model: the user is the one who speaks up. */
    private fun FloatArray.cut(): FloatArray =
        VoiceFilter.without(this, VoiceFilter.foreign(this) { part -> if (part.maxOf { abs(this[it]) } > 0.15f) 0.8f else 0.1f })

    @Test
    fun `a dictation of the user is left as it is`() {
        val audio = clip(0f to 5, 0.2f to 20, 0f to 8, 0.2f to 25, 0f to 5)
        assertContentEquals(audio, audio.cut())
    }

    @Test
    fun `a phrase of somebody else goes whole and the user's stay whole`() {
        val audio = clip(0.2f to 20, 0f to 10, 0.1f to 20, 0f to 10, 0.2f to 20)
        val left = audio.cut()
        assertEquals(audio.count { abs(it) > 0.15f }, left.count { abs(it) > 0.15f })
        assertEquals(0, left.count { abs(it) in 0.05f..0.15f })
    }

    @Test
    fun `short phrases are not judged`() {
        val audio = clip(0.1f to 5, 0f to 10, 0.2f to 20, 0f to 10, 0.2f to 20)
        assertContentEquals(audio, audio.cut())
    }

    @Test
    fun `nothing is cut when no phrase is the user's`() {
        val audio = clip(0.1f to 30, 0f to 10, 0.1f to 30)
        assertContentEquals(audio, audio.cut())
    }

    @Test
    fun `silence and nothing at all are no speech`() {
        assertEquals(0, VoiceFilter.speech(FloatArray(16_000)).size)
        assertEquals(0, VoiceFilter.speech(FloatArray(0)).size)
        assertEquals(0, FloatArray(0).cut().size)
    }

    private fun voice(vararg numbers: Float) = floatArrayOf(*numbers)

    @Test
    fun `the voice is known after three dictations by the same person, whoever spoke in between`() {
        var profile = VoiceProfile()
        assertEquals(3, profile.missing)
        profile = profile.heard(voice(1f, 0.1f, 0f)).heard(voice(0f, 0f, 5f)).heard(voice(3f, 0f, 0.2f))
        assertNull(profile.voice)
        assertEquals(1, profile.missing)
        profile = VoiceProfile.read(profile.write()).heard(voice(1f, 0f, 0f))
        assertEquals(0, profile.missing)
        assertTrue(VoiceProfile.likeness(assertNotNull(profile.voice), voice(1f, 0f, 0f)) > 0.99f)
    }

    @Test
    fun `a known voice is not changed by another one`() {
        var profile = VoiceProfile()
        repeat(3) { profile = profile.heard(voice(1f, 0f)) }
        val before = assertNotNull(profile.voice)
        assertContentEquals(before, assertNotNull(profile.heard(voice(0f, 1f)).voice))
        assertContentEquals(before, assertNotNull(VoiceProfile.read(profile.write()).voice))
    }

    @Test
    fun `a file that cannot be read is an unknown voice`() {
        for (text in listOf("", "1", "2 5\n1 2 3", "1 4\nabc")) assertEquals(3, VoiceProfile.read(text).missing)
    }

    @Test
    fun `a tone is loudest in its own band`() {
        val features = VoiceFeatures.of(FloatArray(16_000) { (0.3 * sin(2 * PI * 1000 * it / 16_000)).toFloat() } + FloatArray(16_000))
        assertEquals(198, features.size / VoiceFeatures.BANDS)
        // Less the average of the band, the tone stands out where it is: 1000 Hz is band 27 of the mel scale.
        val frame = features.copyOfRange(10 * VoiceFeatures.BANDS, 11 * VoiceFeatures.BANDS)
        assertEquals(27, frame.indices.maxByOrNull { frame[it] })
    }
}
