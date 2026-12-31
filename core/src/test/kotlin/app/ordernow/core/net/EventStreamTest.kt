package app.ordernow.core.net

import app.ordernow.core.FakeTransport
import app.ordernow.core.MemoryVault
import app.ordernow.core.model.Tokens
import app.ordernow.core.ok
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventStreamTest {
    private var tokenNo = 0
    private val transport = FakeTransport { ok(token(5 * 60_000)) }
    private lateinit var api: ApiClient
    private val heard = mutableListOf<Live>()

    private fun token(lifeMs: Long) = """{"accessToken":"t${tokenNo++}","expiresAt":"${Instant.ofEpochMilli(lifeMs)}","refreshToken":"r"}"""

    private fun TestScope.start() {
        val vault = MemoryVault(json.decodeFromString<Tokens>(token(5 * 60_000)))
        api = ApiClient({ transport }, vault, "1.0.0", "ins_1", now = { currentTime })
        backgroundScope.launch { EventStream(api).watch("coffee").collect { heard += it } }
        runCurrent()
    }

    private val socket get() = transport.sockets.last()

    @Test
    fun `토큰을 하위 규약에 넣어 붙고 이벤트를 듣는다`() = runTest {
        start()
        assertEquals("/v1/me/events?storeId=coffee", socket.path)
        assertEquals(listOf("ordernow.v1", "bearer.t0"), socket.protocols)
        socket.listener.opened()
        socket.listener.message("""{"eventId":"evt_1","type":"order.ready","entityId":"ord_1","revision":5,"data":{"number":128}}""")
        socket.listener.message("pong")
        runCurrent()
        assertEquals(Live.Connected, heard[0])
        assertEquals("order.ready", (heard[1] as Live.Event).type)
        assertEquals(2, heard.size)
    }

    @Test
    fun `끊기면 1·2·5·10초 뒤에 다시 붙고 붙은 뒤에는 처음부터 센다`() = runTest {
        start()
        for (wait in listOf(1_000L, 2_000L, 5_000L, 10_000L, 10_000L)) {
            val before = transport.sockets.size
            socket.listener.closed(null)
            advanceTimeBy(wait)
            assertEquals(before, transport.sockets.size)
            runCurrent()
            assertEquals(before + 1, transport.sockets.size)
        }
        socket.listener.opened()
        socket.listener.closed(null)
        runCurrent()
        assertEquals(listOf(Live.Connected, Live.Lost), heard)
        val before = transport.sockets.size
        advanceTimeBy(1_001)
        assertEquals(before + 1, transport.sockets.size)
    }

    @Test
    fun `조용하면 25초마다 묻고 답이 없으면 끊는다`() = runTest {
        start()
        val first = socket
        first.listener.opened()
        advanceTimeBy(25_001)
        assertEquals(listOf("ping"), first.sent)
        first.listener.message("pong")
        advanceTimeBy(25_001)
        assertEquals(listOf("ping", "ping"), first.sent)
        advanceTimeBy(25_001)
        assertTrue(first.closed)
        assertEquals(Live.Lost, heard.last())
    }

    @Test
    fun `서버가 안 받은 토큰으로는 다시 붙지 않는다`() = runTest {
        start()
        for ((n, code) in listOf(4401, 401).withIndex()) {
            assertEquals("bearer.t$n", socket.protocols[1])
            socket.listener.closed(code)
            advanceTimeBy(2_001)
        }
        assertEquals("bearer.t2", socket.protocols[1])
        assertEquals(3, transport.sockets.size)
    }

    @Test
    fun `로그인하면 앞의 사람으로 듣던 것을 끊고 다시 붙는다`() = runTest {
        start()
        socket.listener.opened()
        runCurrent()
        api.tokens.replace(json.decodeFromString(token(5 * 60_000)))
        advanceTimeBy(1_001)
        assertTrue(transport.sockets.first().closed)
        assertEquals("bearer.t1", socket.protocols[1])
        assertEquals(2, transport.sockets.size)
    }

    @Test
    fun `토큰이 끝나기 전에 새것을 보내 이어 간다`() = runTest {
        start()
        socket.listener.opened()
        while (currentTime < 5 * 60_000 && socket.sent.none { "auth" in it }) {
            advanceTimeBy(25_001)
            socket.listener.message("pong")
        }
        assertEquals("""{"type":"auth","accessToken":"t1"}""", socket.sent.single { "auth" in it })
        assertEquals(1, transport.sockets.size)
    }
}
