package app.ordernow.core.order

import app.ordernow.core.FakeTransport
import app.ordernow.core.MemoryBox
import app.ordernow.core.MemoryShelf
import app.ordernow.core.MemoryVault
import app.ordernow.core.cart
import app.ordernow.core.dummy.Demo
import app.ordernow.core.dummy.DummyServer
import app.ordernow.core.dummy.Guide
import app.ordernow.core.error
import app.ordernow.core.handoff
import app.ordernow.core.model.Capabilities
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.Payment
import app.ordernow.core.model.PaymentStatus
import app.ordernow.core.model.Session
import app.ordernow.core.net.ApiClient
import app.ordernow.core.net.ApiException
import app.ordernow.core.net.Contract
import app.ordernow.core.net.EventStream
import app.ordernow.core.net.Request
import app.ordernow.core.net.Response
import app.ordernow.core.net.json
import app.ordernow.core.ok
import app.ordernow.core.order
import app.ordernow.core.store
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val STOCK = "GET /v1/stores/coffee/stock"
private const val CART = "GET /v1/carts/crt_1"
private const val COMMAND = "POST /v1/carts/crt_1/commands"
private const val SESSION = "POST /v1/sessions"
private const val ORDER = "POST /v1/orders"
private const val PAYMENT = "POST /v1/orders/ord_1/payments"

/** 답이 늦거나 순서가 바뀌거나 같은 일이 두 번 올 때 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrderRepositoryTest {
    private val session = Session("ses_1", "coffee", "crt_1", 3, 1, Capabilities(appPayment = true))
    private val visit = Visit(store(), session, cart())
    private val fresh = order(status = OrderStatus.PAYMENT_PENDING, number = null, payment = PaymentStatus.PROCESSING).copy(payment = null)
    private val box = MemoryBox(Saved(store = store(), visits = mapOf("coffee" to visit)))
    private val answers = mutableMapOf<String, suspend () -> Response>(
        "POST /v1/auth/guest" to { ok("""{"accessToken":"t","expiresAt":"2099-01-01T00:00:00Z","refreshToken":"r"}""") },
        STOCK to { ok("""{"stock":[]}""") },
        CART to { ok(json.encodeToString(cart())) },
        SESSION to { ok(json.encodeToString(session)) },
    )
    private val transport = FakeTransport { answers.getValue(it.name)() }
    private val client = ApiClient({ transport }, MemoryVault(), "1.0.0", "ins_1")
    private val orders by lazy { OrderRepository(Contract(client), EventStream(client), box, MemoryShelf()) {} }

    private val Request.name get() = "$method $path"
    private fun asked(name: String) = transport.requests.count { it.name == name }
    private fun attempt(id: String, status: PaymentStatus) = Payment(id, "ord_1", "APP_CARD", status)
    private fun ok(order: Order) = ok(json.encodeToString(order))
    private val now get() = orders.saved.value.visits.getValue("coffee")

    @Test
    fun `먼저 물은 품절 답이 늦게 와도 새 품절을 덮지 않는다`() = runTest {
        val slow = CompletableDeferred<Unit>()
        answers[STOCK] = {
            if (asked(STOCK) == 1) {
                slow.await()
                ok("""{"stock":[]}""")
            } else ok("""{"stock":[{"targetKey":"item:ame","soldOut":true}]}""")
        }
        val first = launch { orders.refreshStock("coffee") }
        runCurrent()
        val second = launch { orders.refreshStock("coffee") }
        runCurrent()
        slow.complete(Unit)
        first.join()
        second.join()
        assertEquals(setOf("item:ame"), orders.soldOut.value["coffee"])
    }

    @Test
    fun `빼기를 두 번 눌러도 한 번만 빠지고 조용하다`() = runTest {
        answers[COMMAND] = { ok(json.encodeToString(cart(4).copy(lines = emptyList(), itemCount = 0, totalWon = 0))) }
        val line = now.cart.lines.single()
        val twice = List(2) { async { runCatching { orders.remove("coffee", line) } } }
        assertTrue(twice.all { it.await().isSuccess })
        assertEquals(1, asked(COMMAND))
    }

    @Test
    fun `서버가 앞의 장바구니로 돌아갔으면 서버에 맞춘다`() = runTest {
        box.saved = box.saved!!.withVisit("coffee") { it.copy(cart = cart(9)) }
        answers[COMMAND] = { error(409, "CART_CHANGED") }
        assertTrue(runCatching { orders.setQuantity("coffee", now.cart.lines.single(), 1) }.isFailure)
        assertEquals(3, now.cart.revision)
        orders.update { it.withVisit("coffee") { v -> v.copy(cart = cart(9)) } }
        orders.enter(store())
        assertEquals(3, now.cart.revision)
    }

    @Test
    fun `끝난 줄 안 인계에 묶여 있다고 하면 그 인계를 다시 본다`() = runTest {
        box.saved = box.saved!!.copy(closed = listOf("hnd_1"))
        answers["POST /v1/handoff-codes"] = { error(409, "CART_LOCKED") }
        answers[CART] = { ok(json.encodeToString(cart().copy(lockedByHandoffId = "hnd_1"))) }
        answers["GET /v1/handoffs/hnd_1"] = { ok(json.encodeToString(handoff(HandoffStatus.CLAIMED))) }
        assertTrue(runCatching { orders.handoffCode("coffee") }.isFailure)
        assertEquals("hnd_1", orders.saved.value.liveHandoff?.handoffId)
    }

    @Test
    fun `매장에 다시 들어가는 사이에 시작한 결제를 잊지 않는다`() = runTest {
        val made = CompletableDeferred<Unit>()
        answers[ORDER] = {
            made.await()
            ok(fresh)
        }
        answers[PAYMENT] = { ok(json.encodeToString(attempt("att_1", PaymentStatus.PROCESSING))) }
        answers["GET /v1/orders/ord_1"] = { ok(fresh.copy(payment = attempt("att_1", PaymentStatus.PROCESSING))) }
        val paying = launch { orders.pay("coffee", "card", 4000) }
        runCurrent()
        val entering = launch { orders.enter(store()) }
        runCurrent()
        made.complete(Unit)
        entering.join()
        assertTrue(now.paying)
        assertEquals("ord_1", now.unpaid?.orderId)
        paying.cancel()
    }

    @Test
    fun `손님이 본 금액과 다르면 돈을 내지 않는다`() = runTest {
        val problem = runCatching { orders.pay("coffee", "card", 3500) }.exceptionOrNull() as ApiException
        assertEquals("QUOTE_CHANGED", problem.code)
        assertEquals(0, asked(ORDER))
    }

    @Test
    fun `안 간 줄 안 결제가 이미 됐으면 다시 내지 않고 그 번호를 본다`() = runTest {
        box.saved = box.saved!!.withVisit("coffee") { it.copy(unpaid = fresh) }
        answers[ORDER] = { error(409, "ALREADY_PAID") }
        answers[PAYMENT] = { error(409, "ALREADY_PAID") }
        answers["GET /v1/orders/ord_1"] = { ok(order()) }
        assertEquals(128, orders.pay("coffee", "card", 4000).ticket?.number)
        assertTrue(orders.saved.value.visits.isEmpty())
    }

    @Test
    fun `두 번째 카드를 보내지 못했으면 거절이 아니라 못 보냈다고 한다`() = runTest {
        val failed = fresh.copy(payment = attempt("att_1", PaymentStatus.FAILED))
        answers[ORDER] = { ok(failed) }
        answers[PAYMENT] = { throw IOException() }
        answers["GET /v1/orders/ord_1"] = { ok(failed) }
        val problem = runCatching { orders.pay("coffee", "card", 4000) }.exceptionOrNull() as ApiException
        assertEquals("PAYMENT_NOT_SENT", problem.code)
        assertFalse(now.paying)
    }

    @Test
    fun `밖에서 고르기 시작해 매장에 오면 매장 안의 주문으로 이어 간다`() = runTest {
        box.saved = box.saved!!.withVisit("coffee") { it.copy(atStore = false) }
        answers[SESSION] = { ok(json.encodeToString(session.copy(sessionId = "ses_2", cartId = "crt_2"))) }
        answers["GET /v1/carts/crt_2"] = { ok(json.encodeToString(cart().copy(cartId = "crt_2", lines = emptyList()))) }
        answers["POST /v1/carts/crt_2/commands"] = { ok(json.encodeToString(cart().copy(cartId = "crt_2"))) }
        orders.enter(store())
        assertFalse(now.atStore)
        orders.enter(store(distanceM = 8))
        assertTrue(now.atStore)
        assertEquals("crt_2", now.cart.cartId)
        assertEquals(1, now.cart.lines.size)
    }

    @Test
    fun `키오스크가 안 받은 QR코드는 끊긴 것과 다르다`() = runTest {
        val claim = "POST /__dummy/handoffs/claimed"
        val dummy = DummyServer(transport, Guide(true, "browser", "bridge.html", false, Demo("123456")))
        answers[claim] = { error(410, "HANDOFF_EXPIRED") }
        assertEquals("HANDOFF_EXPIRED", (runCatching { dummy.claimed("x") }.exceptionOrNull() as ApiException).code)
        answers[claim] = { throw IOException() }
        assertEquals("OFFLINE", (runCatching { dummy.claimed("x") }.exceptionOrNull() as ApiException).code)
        answers[claim] = { ok("{}") }
        assertNull(runCatching { dummy.claimed("x") }.exceptionOrNull())
        assertEquals(0L, currentTime)
    }
}
