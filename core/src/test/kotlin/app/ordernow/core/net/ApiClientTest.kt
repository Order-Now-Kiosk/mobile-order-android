package app.ordernow.core.net

import app.ordernow.core.FakeTransport
import app.ordernow.core.MemoryVault
import app.ordernow.core.error
import app.ordernow.core.model.Capabilities
import app.ordernow.core.model.HandoffWay
import app.ordernow.core.model.Tokens
import app.ordernow.core.ok
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private const val START = 1_800_000_000_000L

@OptIn(ExperimentalCoroutinesApi::class)
class ApiClientTest {
    private fun token(name: String, minutes: Long = 15, at: Long = START) =
        """{"accessToken":"$name","expiresAt":"${Instant.ofEpochMilli(at + minutes * 60_000)}","refreshToken":"r-$name"}"""

    private fun TestScope.client(transport: Transport, vault: TokenVault = MemoryVault()) =
        ApiClient({ transport }, vault, "1.0.0", "ins_1", now = { START + currentTime })

    private suspend fun failure(block: suspend () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            return e
        }
        throw AssertionError("거절되어야 한다")
    }

    @Test
    fun `처음 부를 때 비회원으로 시작하고 머리글을 붙인다`() = runTest {
        val vault = MemoryVault()
        val t = FakeTransport { if (it.path == "/v1/auth/guest") ok(token("a"), 201) else ok("{}") }
        val api = client(t, vault)
        api.send("GET", "/v1/stores")
        api.send("POST", "/v1/sessions", buildJsonObject {})
        assertEquals(listOf("/v1/auth/guest", "/v1/stores", "/v1/sessions"), t.requests.map { it.path })
        val (guest, get, post) = t.requests
        assertNull(guest.headers["authorization"])
        assertEquals("Bearer a", get.headers["authorization"])
        assertEquals("android/1.0.0", get.headers["x-client"])
        assertNull(get.headers["idempotency-key"])
        assertTrue(post.headers.getValue("idempotency-key").matches(Regex("key_[0-9A-HJKMNP-TV-Z]{26}")))
        assertEquals("a", vault.tokens?.accessToken)
    }

    @Test
    fun `끊기면 같은 키로 1초와 3초 뒤에 다시 보낸다`() = runTest {
        var tries = 0
        val t = FakeTransport { if (++tries < 3) throw IOException() else ok("{}") }
        val at = currentTime
        client(t, vaultWith("a")).send("POST", "/v1/orders")
        assertEquals(4_000L, currentTime - at)
        assertEquals(1, t.requests.map { it.headers["idempotency-key"] }.toSet().size)
    }

    @Test
    fun `세 번 안 되면 끊긴 것으로 알린다`() = runTest {
        val t = FakeTransport { throw IOException() }
        val e = failure { client(t, vaultWith("a")).send("GET", "/v1/stores") }
        assertTrue(e.temporary)
        assertEquals("연결이 잠깐 끊겼어요. 담은 메뉴는 그대로 있어요.", e.message)
        assertEquals(3, t.requests.size)
    }

    @Test
    fun `손님에게 보일 문구는 서버가 준 것이고 거절은 다시 보내지 않는다`() = runTest {
        val t = FakeTransport { error(409, "SOLD_OUT", ""","diffs":[{"lineId":"lin_1","itemId":"ame","reason":"SOLD_OUT"}]""") }
        val e = failure { client(t, vaultWith("a")).send("POST", "/v1/orders") }
        assertEquals("SOLD_OUT", e.code)
        assertEquals("SOLD_OUT 문구", e.message)
        assertEquals("lin_1", e.error.diffs.single().lineId)
        assertEquals(1, t.requests.size)
    }

    @Test
    fun `본문이 없는 잘못도 말로 바꾼다`() = runTest {
        assertEquals("INTERNAL", failure { client(FakeTransport { Response(502, null) }, vaultWith("a")).send("GET", "/x") }.code)
        assertEquals("다시 한 번 눌러 주세요.", failure { client(FakeTransport { Response(418, null) }, vaultWith("a")).send("GET", "/x") }.message)
        assertEquals("메뉴가 바뀌었어요. 다시 한 번 봐 주세요.", ApiException(ApiError("CART_CHANGED", "")).message)
    }

    @Test
    fun `처음 보는 5xx 코드는 서버 잘못으로 보고 다시 보낸다`() = runTest {
        val t = FakeTransport { error(503, "NEW_TROUBLE") }
        assertEquals("INTERNAL", failure { client(t, vaultWith("a")).send("GET", "/x") }.code)
        assertEquals(3, t.requests.size)
        val refused = FakeTransport { error(409, "NEW_RULE") }
        assertEquals("NEW_RULE 문구", failure { client(refused, vaultWith("a")).send("GET", "/x") }.message)
        assertEquals(1, refused.requests.size)
    }

    @Test
    fun `모양을 모르는 답도 서버 잘못으로 본다`() = runTest {
        val api = Contract(client(FakeTransport { ok("""{"orderId":"ord_1","status":"NEW_STATE"}""") }, vaultWith("a")))
        assertEquals("INTERNAL", failure { api.getOrder("ord_1") }.code)
    }

    @Test
    fun `모르는 넘기기 방법은 빼고 읽는다`() {
        assertEquals(listOf(HandoffWay.QR), json.decodeFromString<Capabilities>("""{"handoffWays":["UWB","QR"],"appPayment":true}""").handoffWays)
    }

    @Test
    fun `너무 자주 불렀으면 서버가 말한 만큼 쉬고 한 번만 다시 보낸다`() = runTest {
        val t = FakeTransport { error(429, "RATE_LIMITED", ""","retryAfterSec":7""") }
        val e = failure { client(t, vaultWith("a")).send("GET", "/x") }
        assertEquals("RATE_LIMITED", e.code)
        assertEquals(7_000L, currentTime)
        assertEquals(2, t.requests.size)
    }

    @Test
    fun `토큰이 끝났으면 한 번만 새로 받아 모두 다시 보낸다`() = runTest {
        val t = FakeTransport {
            when {
                it.path == "/v1/auth/refresh" -> ok(token("b"))
                it.headers["authorization"] == "Bearer b" -> ok("{}")
                else -> error(401, "UNAUTHENTICATED")
            }
        }
        val api = client(t, vaultWith("a"))
        List(5) { async { api.send("GET", "/v1/stores") } }.awaitAll()
        assertEquals(1, t.requests.count { it.path == "/v1/auth/refresh" })
        assertEquals(5, t.requests.count { it.headers["authorization"] == "Bearer b" })
    }

    @Test
    fun `곧 끝날 토큰은 보내기 전에 새로 받는다`() = runTest {
        val t = FakeTransport { if (it.path == "/v1/auth/refresh") ok(token("b")) else ok("{}") }
        client(t, MemoryVault(json.decodeFromString<Tokens>(token("a", minutes = 0)))).send("GET", "/x")
        assertEquals(listOf("/v1/auth/refresh", "/x"), t.requests.map { it.path })
    }

    @Test
    fun `새로 받기도 거절되면 비회원으로 다시 시작한다`() = runTest {
        val t = FakeTransport {
            when {
                it.path == "/v1/auth/guest" -> ok(token("c"), 201)
                it.headers["authorization"] == "Bearer c" -> ok("{}")
                else -> error(401, "UNAUTHENTICATED")
            }
        }
        client(t, vaultWith("a")).send("GET", "/x")
        assertEquals(listOf("/x", "/v1/auth/refresh", "/v1/auth/guest", "/x"), t.requests.map { it.path })
    }

    @Test
    fun `휴대폰 시계가 빨라도 방금 받은 토큰을 쓴다`() = runTest {
        val t = FakeTransport { if (it.path == "/v1/auth/guest") ok(token("a", at = START - 3_600_000), 201) else ok("{}") }
        val api = client(t)
        api.send("GET", "/x")
        api.send("GET", "/y")
        assertEquals(1, t.requests.count { it.path.startsWith("/v1/auth") })
    }

    @Test
    fun `끊긴 동안에는 토큰을 버리지 않는다`() = runTest {
        val vault = MemoryVault(json.decodeFromString<Tokens>(token("a", minutes = 0)))
        failure { client(FakeTransport { throw IOException() }, vault).send("GET", "/x") }
        assertEquals("r-a", vault.tokens?.refreshToken)
    }

    @Test
    fun `번호 모양이 계약과 같다`() {
        assertTrue(newId("act", START).matches(Regex("act_[0-9A-HJKMNP-TV-Z]{26}")))
        assertEquals(newId("act", START).substring(4, 14), newId("act", START).substring(4, 14))
        if (newId("act") == newId("act")) fail()
    }

    private fun vaultWith(name: String) = MemoryVault(json.decodeFromString<Tokens>(token(name)))
}
