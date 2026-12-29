package dev.patrickgold.florisboard.ime.clipboard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The history keeps days: in Int milliseconds anything over 24 of them would overflow and wipe the lot. */
class ClipExpiryTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    @Test
    fun `a clip lives for the days that were set`() {
        assertEquals(now - 7 * day, clipExpiryTime(now, 7))
    }

    @Test
    fun `the longest setting still lies in the past`() {
        assertEquals(now - 60 * day, clipExpiryTime(now, 60))
        assertTrue(clipExpiryTime(now, 60) < now)
    }
}
