package dev.patrickgold.florisboard.dictate.audio

/**
 * For GigaAM AUTO, find a short quiet gap even when the user never pauses for a full
 * second. Track 128 ms of energy at a time, using the same 32 ms windows as Silero.
 * Only suggest a cut well below the mean speech energy. If there is no safe gap,
 * leave the recording intact for normal segmentation on stop.
 */
internal class ContinuousSpeechCut {
    private val energies = DoubleArray(4)
    private var windows = 0L
    private var nextCheck = 375L
    private var total = 0.0
    private var best = Double.POSITIVE_INFINITY
    private var position = 0L

    fun reset() {
        windows = 0
        nextCheck = 375L
        total = 0.0
        best = Double.POSITIVE_INFINITY
        energies.fill(0.0)
    }

    /** [end] is the absolute sample count after [window]. Start at the first detected speech. */
    fun accept(window: FloatArray, end: Long): Long? {
        var energy = 0.0
        for (sample in window) energy += sample * sample
        energies[(windows % energies.size).toInt()] = energy
        total += energy
        windows++
        if (windows < 250) return null // 8 seconds
        val recent = energies.sum() / energies.size
        if (recent <= best) {
            best = recent
            position = end - 2L * window.size
        }
        if (windows < nextCheck) return null // 12 seconds
        if (best < total / windows * 0.05) return position
        // Reconsider every second without carrying an increasingly old candidate.
        best = Double.POSITIVE_INFINITY
        nextCheck += 31
        return null
    }
}

/** Capture-thread tap for ordinary local dictation. No per-frame allocation or extra VAD session. */
internal class BatchSpeechTap(private val onGap: (Long) -> Unit) {
    private val cut = ContinuousSpeechCut()
    private val window = FloatArray(512)
    private var used = 0
    private var samples = 0L
    private var heard = false

    fun feed(bytes: ByteArray, length: Int) {
        var i = 0
        while (i + 1 < length) {
            val value = (bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)
            i += 2
            samples++
            if (value > 160 || value < -160) heard = true
            window[used++] = value / 32768f
            if (used == window.size) {
                used = 0
                if (!heard) continue
                val at = cut.accept(window, samples) ?: continue
                cut.reset()
                heard = false
                onGap(at)
            }
        }
    }
}
