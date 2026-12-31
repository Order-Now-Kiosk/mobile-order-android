package app.ordernow.core.dummy

import app.ordernow.core.net.Request
import app.ordernow.core.net.SocketListener
import app.ordernow.core.net.json
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BridgeTest {
    private val posted = mutableListOf<JsonObject>()
    private val bridge = BridgeTransport { BridgePage { posted += json.parseToJsonElement(it).jsonObject } }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
    private fun answer(id: String, name: String) = bridge.receive("""{"ordernow":1,"id":"$id","kind":"response","status":200,"headers":{},"body":{"name":"$name"}}""")

    @Test
    fun `순서가 바뀌어 온 답도 id 로 짝짓는다`() = runTest {
        val first = async { bridge.send(Request("GET", "/v1/a", mapOf("x-client" to "android/1.0.0"))) }
        val second = async { bridge.send(Request("GET", "/v1/b")) }
        runCurrent()
        val (a, b) = posted
        assertEquals("request", a.text("kind"))
        assertEquals("/v1/a", a.text("path"))
        assertEquals("android/1.0.0", a.getValue("headers").jsonObject.text("x-client"))
        assertEquals("null", a.getValue("body").toString())
        answer(b.text("id"), "b")
        answer(a.text("id"), "a")
        assertEquals("""{"name":"a"}""", first.await().body.toString())
        assertEquals("""{"name":"b"}""", second.await().body.toString())
    }

    @Test
    fun `10초 동안 답이 없으면 끊긴 것이고 늦은 답은 버린다`() = runTest {
        val result = async { runCatching { bridge.send(Request("GET", "/v1/a")) } }
        assertTrue(result.await().exceptionOrNull() is IOException)
        assertEquals(10_000L, currentTime)
        answer(posted.single().text("id"), "늦음")
    }

    @Test
    fun `다리 화면이 죽으면 기다리던 것이 모두 끊긴다`() = runTest {
        val log = mutableListOf<String>()
        bridge.open("/v1/me/events", listOf("ordernow.v1"), listener(log))
        val result = async { runCatching { bridge.send(Request("GET", "/v1/a")) } }
        runCurrent()
        bridge.lost()
        assertTrue(result.await().exceptionOrNull() is IOException)
        assertEquals(listOf("closed null"), log)
    }

    @Test
    fun `소켓도 같은 다리로 오간다`() {
        val log = mutableListOf<String>()
        val socket = bridge.open("/v1/me/events?storeId=coffee", listOf("ordernow.v1", "bearer.t"), listener(log))
        val open = posted.single()
        val id = open.text("id")
        assertEquals("""["ordernow.v1","bearer.t"]""", open.getValue("protocols").toString())
        bridge.receive("""{"ordernow":1,"id":"$id","kind":"opened","protocol":"ordernow.v1"}""")
        bridge.receive("""{"ordernow":1,"id":"$id","kind":"message","data":"{\"type\":\"order.ready\"}"}""")
        socket.send("ping")
        socket.close()
        bridge.receive("""{"ordernow":1,"id":"$id","kind":"closed","code":1000,"reason":""}""")
        assertEquals(listOf("opened", """{"type":"order.ready"}"""), log)
        assertEquals(listOf("open", "send", "close"), posted.map { it.text("kind") })
    }

    @Test
    fun `서버가 닫은 까닭의 번호를 전한다`() {
        val log = mutableListOf<String>()
        bridge.open("/v1/me/events", listOf("ordernow.v1"), listener(log))
        bridge.receive("""{"ordernow":1,"id":"${posted.single().text("id")}","kind":"closed","code":4401,"reason":"UNAUTHENTICATED"}""")
        assertEquals(listOf("closed 4401"), log)
    }

    @Test
    fun `모르는 글은 버린다`() {
        listOf("글", "[]", """{"kind":"response"}""", """{"ordernow":1,"kind":"ready","version":"1.0.0"}""").forEach(bridge::receive)
    }

    private fun listener(log: MutableList<String>) = object : SocketListener {
        override fun opened() { log += "opened" }
        override fun message(text: String) { log += text }
        override fun closed(code: Int?) { log += "closed $code" }
    }

    private fun guide(response: MockResponse): Guide? = MockWebServer().use { server ->
        server.start()
        server.enqueue(response)
        runBlocking { readGuide("http://localhost:${server.port}", OkHttpClient()) }.also {
            assertEquals("/ordernow.json", server.takeRequest().target)
        }
    }

    @Test
    fun `안내 파일로 어느 쪽인지 안다`() {
        val found = guide(MockResponse(body = """{"api":"ordernow","dummy":true,"transport":"browser","bridge":"bridge.html","crossDevice":false,"demo":{"smsCode":"123456"}}"""))
        assertEquals(Guide(true, "browser", "bridge.html", false, Demo("123456")), found)
        assertNull(guide(MockResponse(code = 404)))
        assertNull(guide(MockResponse(body = "<html>")))
        // 못 읽은 것은 ‘없다’가 아니다
        assertThrows(IOException::class.java) { guide(MockResponse(code = 503)) }
    }
}
