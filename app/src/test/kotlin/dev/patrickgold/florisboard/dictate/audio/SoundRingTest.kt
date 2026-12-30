package dev.patrickgold.florisboard.dictate.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** What was said while the microphone waited: the newest of it, in its order, however often the ring has gone round. */
class SoundRingTest {
    private fun bytes(range: IntRange) = ByteArray(range.count()) { (range.first + it).toByte() }

    @Test
    fun theNewestIsKeptInItsOrder() {
        val ring = SoundRing(8)
        for (at in 0 until 20 step 4) ring.add(bytes(at until at + 4), 4)
        assertContentEquals(bytes(12..19), ring.last(8))
        assertContentEquals(bytes(16..19), ring.last(4))
    }

    @Test
    fun aPieceThatIsLongerThanTheRingLeavesItsEnd() {
        val ring = SoundRing(8)
        ring.add(bytes(0..2), 2)
        ring.add(bytes(10..29), 20)
        assertContentEquals(bytes(22..29), ring.last(100))
    }

    @Test
    fun onlyWhatWasHeardIsGivenAndNeverHalfASample() {
        val ring = SoundRing(8)
        assertEquals(0, ring.last(4).size)
        ring.add(bytes(1..6), 6)
        assertContentEquals(bytes(1..6), ring.last(8))
        assertContentEquals(bytes(5..6), ring.last(3))
        assertEquals(0, ring.last(1).size)
    }
}
