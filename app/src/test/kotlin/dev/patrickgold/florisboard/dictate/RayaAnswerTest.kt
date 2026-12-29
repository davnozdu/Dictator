package dev.patrickgold.florisboard.dictate

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RayaAnswerTest {
    private val answer = RayaAnswer("Да, в пять", from = "org.telegram.messenger", at = 1_000)

    @Test
    fun `it goes only into the app it was asked from`() {
        assertTrue(answer.fits("org.telegram.messenger", 2_000))
        assertFalse(answer.fits("com.davnozdu.openvision", 2_000))
        assertFalse(answer.fits(null, 2_000))
        assertFalse(RayaAnswer("Да", from = null, at = 1_000).fits(null, 2_000))
    }

    @Test
    fun `it does not come as a surprise much later`() {
        assertTrue(answer.fits("org.telegram.messenger", 1_000 + RayaAnswer.WAIT_MS))
        assertFalse(answer.fits("org.telegram.messenger", 1_001 + RayaAnswer.WAIT_MS))
    }

    @Test
    fun `an empty one is not written`() {
        assertFalse(RayaAnswer("", from = "a", at = 0).fits("a", 1))
    }
}
