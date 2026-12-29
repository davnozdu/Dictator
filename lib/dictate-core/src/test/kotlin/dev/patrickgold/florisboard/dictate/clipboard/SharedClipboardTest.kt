package dev.patrickgold.florisboard.dictate.clipboard

import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import okio.ByteString.Companion.toByteString

class SharedClipboardTest {
    private val link = assertNotNull(
        ClipboardLink.parse("dictator://clipboard/clip.example.dev#AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"),
    )
    private val server = MockWebServer()
    private val http = OkHttpClient()
    private val sockets = LinkedBlockingQueue<WebSocket>()
    private val arrived = LinkedBlockingQueue<ByteString>()
    private val received = LinkedBlockingQueue<List<SharedClip>>()
    private val states = LinkedBlockingQueue<SharedClipboard.State>()
    private val cursor = object : SharedClipboard.Cursor { @Volatile override var number = 7L }
    private val clipboard by lazy {
        SharedClipboard(link, http, "Телефон", cursor, received::add, states::add, server.url("/").toString())
    }

    private fun relay() = server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { sockets += webSocket }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { arrived += bytes }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }))

    private fun framed(number: Long, sealed: ByteArray) =
        (ByteBuffer.allocate(16).putLong(number).putLong(0).array() + sealed).toByteString()

    private fun clip(id: String, text: String, device: String = "Mac") =
        link.seal(Json.encodeToString(SharedClip.serializer(), SharedClip(id, device, 1L, text)).toByteArray())

    private fun <T> LinkedBlockingQueue<T>.next(): T = assertNotNull(poll(5, TimeUnit.SECONDS))

    @AfterTest
    fun close() {
        clipboard.stop()
        server.shutdown()
        http.dispatcher.executorService.shutdown()
    }

    @Test
    fun `what was missed arrives together and once`() {
        relay()
        clipboard.setVisible(true)
        val socket = sockets.next()
        val request = server.takeRequest()
        assertEquals("/?since=7", request.path)
        assertEquals("Bearer ${link.token}", request.getHeader("Authorization"))
        socket.send(framed(7, clip("a", "уже прочитано")))
        socket.send(framed(8, clip("b", "первая")))
        socket.send(framed(9, clip("c", "своя", device = "Телефон")))
        socket.send(framed(10, ByteArray(40)))
        socket.send(framed(11, clip("b", "первая")))
        socket.send(framed(12, clip("d", "вторая")))
        assertEquals(listOf("первая", "вторая"), received.next().map { it.text })
        assertEquals(12, cursor.number)
        assertNull(received.poll(200, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `a copy is sent without the keyboard and again until the relay has it`() {
        relay()
        relay()
        clipboard.send("скопировано", at = 5)
        val first = sockets.next()
        val sealed = arrived.next()
        val sent = Json.decodeFromString(SharedClip.serializer(), assertNotNull(link.open(sealed.toByteArray())).decodeToString())
        assertEquals("скопировано" to "Телефон", sent.text to sent.device)
        first.close(1001, null)
        val second = sockets.next()
        assertEquals(sealed, arrived.next())
        second.send(framed(8, sealed.toByteArray()))
        while (cursor.number < 8) Thread.sleep(5)
        assertNull(received.poll(200, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `a relay that refuses the link says so`() {
        server.enqueue(MockResponse().setResponseCode(403))
        clipboard.setVisible(true)
        assertEquals(SharedClipboard.State.CONNECTING, states.next())
        assertEquals(SharedClipboard.State.REFUSED, states.next())
    }
}
