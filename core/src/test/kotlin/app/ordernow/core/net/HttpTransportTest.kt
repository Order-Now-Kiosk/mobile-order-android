package app.ordernow.core.net

import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class HttpTransportTest {
    private val server = MockWebServer()
    private val transport by lazy { HttpTransport("http://localhost:${server.port}", OkHttpClient()) }

    @Before fun up() = server.start()

    @After fun down() = server.close()

    @Test
    fun `글을 그대로 보내고 답을 읽는다`() = runBlocking {
        server.enqueue(MockResponse(code = 201, body = """{"a":1}"""))
        val body = buildJsonObject { put("storeId", "coffee") }
        val answer = transport.send(Request("POST", "/v1/sessions?x=1", mapOf("x-client" to "android/1.0.0"), body))
        assertEquals(201, answer.status)
        assertEquals("""{"a":1}""", answer.body.toString())
        val got = server.takeRequest()
        assertEquals("POST /v1/sessions?x=1", "${got.method} ${got.target}")
        assertEquals("android/1.0.0", got.headers["x-client"])
        assertEquals("""{"storeId":"coffee"}""", got.body?.utf8())
    }

    @Test
    fun `본문 없는 POST 와 JSON 이 아닌 답`() = runBlocking {
        server.enqueue(MockResponse(code = 204))
        server.enqueue(MockResponse(code = 502, body = "<html>"))
        assertNull(transport.send(Request("POST", "/a")).body)
        assertNull(transport.send(Request("GET", "/b")).body)
    }

    /** runBlocking 의 스레드가 화면 스레드를 대신한다. 막히면 옆의 일이 답이 다 온 뒤에야 돈다 */
    @Test
    fun `본문이 늦게 와도 부른 스레드를 막지 않는다`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"a":1}""").bodyDelay(600, TimeUnit.MILLISECONDS).build())
        val answer = async { transport.send(Request("GET", "/slow")) }
        repeat(10) { delay(40) }
        assertFalse(answer.isCompleted)
        assertEquals(200, answer.await().status)
    }

    @Test
    fun `닿지 못하면 IOException 이다`() {
        val gone = HttpTransport("http://localhost:1", OkHttpClient())
        assertThrows(IOException::class.java) { runBlocking { gone.send(Request("GET", "/a")) } }
    }

    @Test
    fun `웹소켓은 하위 규약에 토큰을 싣는다`() {
        val seen = LinkedBlockingQueue<String>()
        server.enqueue(
            MockResponse.Builder().addHeader("Sec-WebSocket-Protocol", "ordernow.v1").webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    webSocket.send("pong")
                    webSocket.close(1000, null)
                }
            }).build(),
        )
        val socket = transport.open("/v1/me/events?storeId=coffee", listOf("ordernow.v1", "bearer.t"), object : SocketListener {
            override fun opened() { seen.put("opened") }
            override fun message(text: String) { seen.put(text) }
            override fun closed(code: Int?) { seen.put("closed $code") }
        })
        assertEquals("opened", seen.poll(5, TimeUnit.SECONDS))
        socket.send("ping")
        assertEquals("pong", seen.poll(5, TimeUnit.SECONDS))
        assertEquals("closed 1000", seen.poll(5, TimeUnit.SECONDS))
        assertEquals("ordernow.v1, bearer.t", server.takeRequest().headers["Sec-WebSocket-Protocol"])
    }

    @Test
    fun `토큰을 안 받아 닫혔는지 그냥 끊겼는지 안다`() {
        fun closedBy(answer: MockResponse): Int? {
            val seen = LinkedBlockingQueue<List<Int?>>()
            server.enqueue(answer)
            transport.open("/v1/me/events", listOf("ordernow.v1"), object : SocketListener {
                override fun opened() = Unit
                override fun message(text: String) = Unit
                override fun closed(code: Int?) { seen.put(listOf(code)) }
            })
            return checkNotNull(seen.poll(5, TimeUnit.SECONDS)).single()
        }
        val ending = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                webSocket.close(4401, "UNAUTHENTICATED")
            }
        }
        assertEquals(4401, closedBy(MockResponse.Builder().webSocketUpgrade(ending).build()))
        assertEquals(401, closedBy(MockResponse(code = 401)))
        server.close()
        assertNull(closedBy(MockResponse()))
    }
}
