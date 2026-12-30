package dev.patrickgold.florisboard.dictate.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.system.Os
import android.util.Log
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicReference

/**
 * A microphone that hears already when it is needed. To open one takes the phone a good part of a second, and what is
 * said meanwhile is lost: a short order loses its first word. So it is opened together with the keyboard, or at the
 * latest when the finger lands, on a thread of its own, and [RecordingController] goes on with the very same one.
 *
 * Until then only the last second is kept, in memory, and overwritten all the time: nothing of it is written, sent
 * or recognised unless a dictation begins, and that takes no more than [BEFORE_MS] from before the finger.
 */
internal class MicStandby private constructor(private val source: Int, val rec: AudioRecord) {
    private val ring = SoundRing(BYTES_PER_MS * KEPT_MS)
    private var taker: ((ByteArray) -> Unit)? = null
    private var since = 0L
    private var over = false
    private var heard = false

    /** Reads until it is let go; after [hand] it is the thread of the recording. */
    val thread = Thread({ listen() }, "microphone")

    /** From now on [capture] reads from [rec], on [thread]; it gets the sound since [since] first. False: too late, it is closed. */
    fun hand(since: Long, capture: (ByteArray) -> Unit): Boolean {
        synchronized(this) {
            if (over) return false
            this.since = since
            taker = capture
            return true
        }
    }

    /** Lets go of the microphone, unless a recording has it. */
    fun end() {
        synchronized(this) { if (taker == null) over = true }
    }

    private fun listen() {
        val asked = SystemClock.elapsedRealtime()
        val open = runCatching { rec.startRecording(); rec.recordingState == AudioRecord.RECORDSTATE_RECORDING }.getOrDefault(false)
        val buffer = ByteArray(BYTES_PER_MS * FRAME_MS)
        var first = true
        while (true) {
            val n = if (open) runCatching { rec.read(buffer, 0, buffer.size) }.getOrDefault(-1) else -1
            if (first) Log.i("DictateLatency", "phase=micOpen hears=${n > 0} ms=${SystemClock.elapsedRealtime() - asked}")
            first = false
            val next = synchronized(this) {
                if (n > 0) { ring.add(buffer, n); heard = heard || (0 until n).any { buffer[it] != 0.toByte() } }
                if (taker == null && n <= 0) over = true
                taker
            }
            if (next != null) {
                next(ring.last((SystemClock.elapsedRealtime() - since).coerceIn(0L, KEPT_MS.toLong()).toInt() * BYTES_PER_MS))
                return
            }
            if (synchronized(this) { over }) break
        }
        // Android is asked, for zeros alone say nothing: a noise suppression makes them of every quiet room.
        val silenced = open && !heard && SystemClock.elapsedRealtime() - asked > DEAF_MS &&
            runCatching { rec.activeRecordingConfiguration?.isClientSilenced }.getOrNull() == true
        runCatching { rec.stop() }
        runCatching { rec.release() }
        waiting.compareAndSet(this, null)
        if (silenced) deaf = true
    }

    companion object {
        /** What is said as the finger comes down belongs to the dictation. */
        const val BEFORE_MS = 200L
        private const val KEPT_MS = 1_000
        /** The noise suppression of the phone (NoiseAnd) works by 40 ms: smaller pieces would have to wait for each other. */
        const val FRAME_MS = 40
        private const val RATE = 16_000
        const val BYTES_PER_MS = RATE * 2 / 1000
        /**
         * Who dictates does it soon after the keyboard has come, and who has dictated goes on after the answer to it.
         * Longer would only cost the battery: with NoiseAnd in between, an open microphone takes a fifth of one core.
         */
        const val OPEN_MS = 30_000L
        const val AGAIN_MS = 120_000L
        private const val DEAF_MS = 1_000L

        private val waiting = AtomicReference<MicStandby?>()

        /** The microphone is switched off for all apps: Android would ask about it with every keyboard. Until somebody dictates again. */
        @Volatile private var deaf = false

        /** Opens it for the next [ms], or until it is taken, or until another app wants to listen. */
        suspend fun wait(context: Context, source: Int, ms: Long) {
            val audio = context.getSystemService(AudioManager::class.java)
            // Whoever listens already, or talks on the phone, would be disturbed: Android gives the sound to the one who came last.
            if (deaf || audio.mode != AudioManager.MODE_NORMAL) return
            // Our own dictation of a moment ago is still in the list for an instant.
            repeat(3) { if (audio.activeRecordingConfigurations.isNotEmpty()) delay(150) }
            if (audio.activeRecordingConfigurations.isNotEmpty()) return
            tellVoicesApart(false)
            val mic = open(source) ?: run { tellVoicesApart(true); return }
            val own = mic.rec.audioSessionId
            val others = object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                    if (configs.any { it.clientAudioSessionId != own }) mic.end()
                }
            }
            try {
                audio.registerAudioRecordingCallback(others, Handler(Looper.getMainLooper()))
                delay(ms)
            } finally {
                audio.unregisterAudioRecordingCallback(others)
                waiting.compareAndSet(mic, null)
                mic.end()
            }
        }

        /**
         * The noise suppression of the owner's phone (NoiseAnd) turns down whoever is not the owner, once it has compared
         * 0.8 s of a voice; elsewhere this does nothing. While nobody dictates it must not compare: with a television in the
         * room it had made up its mind before the finger came, and turned down the beginning of the order as well. Told to
         * begin with the finger, it lets the first words through. Both words are equally long, so that the one is written
         * over the other and whoever reads meanwhile finds one of the two.
         */
        private fun tellVoicesApart(yes: Boolean) {
            runCatching { Os.setenv("NOISEAND_GATE", if (yes) "mild" else "open", true) }
        }

        /** The finger is on the mic: it opens now, whatever else a recording has to wait for. */
        fun touch(source: Int) {
            tellVoicesApart(true)
            deaf = false
            if (waiting.get() == null) open(source)
        }

        @SuppressLint("MissingPermission") // whoever dictates has granted it; without it nothing is initialized
        private fun open(source: Int): MicStandby? {
            val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (least <= 0) return null
            val rec = runCatching {
                AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least * 2, BYTES_PER_MS * 500))
            }.getOrNull() ?: return null
            val mic = MicStandby(source, rec)
            if (rec.state != AudioRecord.STATE_INITIALIZED || !waiting.compareAndSet(null, mic)) {
                rec.release()
                return null
            }
            mic.thread.start()
            return mic
        }

        /** The open microphone, if it is of this [source]; from now on it is the caller's. */
        fun claim(source: Int): MicStandby? {
            tellVoicesApart(true)
            val mic = waiting.getAndSet(null) ?: return null
            if (mic.source == source) return mic
            mic.end()
            return null
        }

        /** Nobody has come for it. */
        fun drop() { waiting.getAndSet(null)?.end() }
    }
}

/** The last [capacity] bytes of a sound that goes on. */
internal class SoundRing(private val capacity: Int) {
    private val data = ByteArray(capacity)
    private var end = 0
    private var size = 0

    fun add(pcm: ByteArray, n: Int) {
        val from = maxOf(0, n - capacity)
        for (i in from until n) {
            data[end] = pcm[i]
            end = (end + 1) % capacity
        }
        size = minOf(capacity, size + n - from)
    }

    /** The newest [wanted] bytes, oldest first, or as many as there are; never half a sample. */
    fun last(wanted: Int): ByteArray {
        val n = minOf(wanted, size).let { it - it % 2 }
        return ByteArray(n) { data[(end - n + it + capacity) % capacity] }
    }
}
