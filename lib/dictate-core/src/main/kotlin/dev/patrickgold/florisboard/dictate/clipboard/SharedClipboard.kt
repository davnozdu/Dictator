package dev.patrickgold.florisboard.dictate.clipboard

import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** One copied text on its way between the devices. [at] is when it was copied, by the clock of that device. */
@Serializable
data class SharedClip(val id: String, val device: String, val at: Long, val text: String)

/**
 * The keyboard's end of the shared clipboard. It is connected only while the keyboard is on the screen or there
 * is something left to send, so it costs nothing the rest of the time; the relay keeps what came in between.
 */
class SharedClipboard(
    val link: ClipboardLink,
    http: OkHttpClient,
    private val device: String,
    /** The number of the last entry that was read, which has to outlive the app. */
    private val lastRead: Cursor,
    /** Entries of the other devices, oldest first. On a thread of this class. */
    private val received: (List<SharedClip>) -> Unit,
    private val stateChanged: (State) -> Unit = {},
    private val address: String = "https://${link.host}/",
) {
    interface Cursor {
        var number: Long
    }

    enum class State {
        /** Nothing to do right now. */
        IDLE,
        CONNECTING,
        CONNECTED,

        /** No network, most likely. It is tried again. */
        UNREACHABLE,

        /** The relay does not know this link any more. */
        REFUSED,
    }

    // A ping finds a connection that died without a word. The relay sleeps through it.
    private val http = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "shared-clipboard").apply { isDaemon = true } }

    // Everything below belongs to the worker.
    private var socket: WebSocket? = null
    private var open = false
    private var visible = false
    private var stopped = false
    private var failures = 0
    private var retry: ScheduledFuture<*>? = null
    private var farewell: ScheduledFuture<*>? = null
    private var delivery: ScheduledFuture<*>? = null
    private val outgoing = LinkedHashMap<String, ByteString>()
    private val incoming = ArrayList<SharedClip>()
    private val seen = LinkedHashSet<String>()

    fun setVisible(now: Boolean) = post {
        visible = now
        // Whoever opens the keyboard wants to see what is there, not wait for the next attempt.
        if (now) failures = 0
        update()
    }

    fun send(text: String, at: Long) = post {
        val clip = SharedClip(UUID.randomUUID().toString(), device, at, text)
        val sealed = link.seal(json.encodeToString(SharedClip.serializer(), clip).toByteArray())
        if (sealed.size > MAX_BYTES) return@post
        while (outgoing.size >= MAX_OUTGOING) outgoing.remove(outgoing.keys.first())
        outgoing[clip.id] = sealed.toByteString()
        if (open) socket?.send(outgoing.getValue(clip.id))
        update()
    }

    fun stop() = post {
        stopped = true
        retry?.cancel(false)
        socket?.close(1000, null)
        socket = null
        worker.shutdownNow()
    }

    private fun post(task: () -> Unit) {
        runCatching { worker.execute { if (!stopped) task() } }
    }

    private fun update() {
        farewell?.cancel(false)
        if (visible || outgoing.isNotEmpty()) {
            if (socket == null) connect()
        } else if (socket != null) {
            // The keyboard often comes back at once, in the next field.
            farewell = worker.schedule(::leave, LINGER_MS, TimeUnit.MILLISECONDS)
        } else {
            retry?.cancel(false)
        }
    }

    private fun leave() {
        socket?.close(1000, null)
        socket = null
        open = false
        stateChanged(State.IDLE)
    }

    private fun connect() {
        retry?.cancel(false)
        stateChanged(State.CONNECTING)
        val request = Request.Builder().url("$address?since=${lastRead.number}")
            .header("Authorization", "Bearer ${link.token}").build()
        socket = http.newWebSocket(request, Listener())
    }

    private fun lost(refused: Boolean) {
        socket = null
        open = false
        stateChanged(if (refused) State.REFUSED else State.UNREACHABLE)
        if (!visible && outgoing.isEmpty()) return
        val wait = if (refused) RETRY_SECONDS.last() else RETRY_SECONDS[minOf(failures, RETRY_SECONDS.lastIndex)]
        failures++
        retry = worker.schedule({ if (socket == null) connect() }, wait, TimeUnit.SECONDS)
    }

    private fun read(frame: ByteString) {
        if (frame.size <= HEADER) return
        val buffer = frame.asByteBuffer()
        val number = buffer.getLong()
        if (number <= lastRead.number) return
        lastRead.number = number
        val clip = link.open(frame.substring(HEADER).toByteArray())?.let(::clipOf) ?: return
        if (outgoing.remove(clip.id) != null || clip.device == device) return update()
        // Sent twice when the connection broke before the sender heard that it had arrived.
        if (!seen.add(clip.id)) return
        if (seen.size > MAX_OUTGOING * 2) seen.remove(seen.first())
        incoming += clip
        // What was missed comes in one go and is handed over in one go.
        delivery?.cancel(false)
        delivery = worker.schedule({
            val clips = incoming.toList()
            incoming.clear()
            if (clips.isNotEmpty()) received(clips)
        }, DELIVERY_MS, TimeUnit.MILLISECONDS)
    }

    private fun clipOf(plain: ByteArray): SharedClip? = try {
        json.decodeFromString(SharedClip.serializer(), plain.decodeToString())
    } catch (_: SerializationException) {
        null
    }

    private inner class Listener : WebSocketListener() {
        /** News of a connection that has been given up already is no news. */
        private fun ifCurrent(webSocket: WebSocket, task: () -> Unit) = post { if (webSocket === socket) task() }

        override fun onOpen(webSocket: WebSocket, response: Response) = ifCurrent(webSocket) {
            open = true
            failures = 0
            stateChanged(State.CONNECTED)
            outgoing.values.forEach(webSocket::send)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = ifCurrent(webSocket) { read(bytes) }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            ifCurrent(webSocket) { lost(refused = false) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val refused = response?.code == 403
            ifCurrent(webSocket) { lost(refused) }
        }
    }

    private companion object {
        const val HEADER = 16
        const val MAX_BYTES = 128 * 1024
        const val MAX_OUTGOING = 20
        const val LINGER_MS = 5_000L
        const val DELIVERY_MS = 60L
        val RETRY_SECONDS = listOf(1L, 3L, 10L, 30L, 60L)
        val json = Json { ignoreUnknownKeys = true }
    }
}
