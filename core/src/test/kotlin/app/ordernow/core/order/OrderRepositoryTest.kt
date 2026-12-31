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
import app.ordernow.core.seed
import app.ordernow.core.store
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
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
        "GET /v1/stores/coffee/catalog?version=1" to { ok(json.encodeToString(seed("coffee"))) },
    )
    private val transport = FakeTransport { answers.getValue(it.name)() }
    private val client = ApiClient({ transport }, MemoryVault(), "1.0.0", "ins_1")
    private var clock = Instant.parse("2026-12-31T03:20:00Z").toEpochMilli()
    private val orders by lazy { OrderRepository(Contract(client), EventStream(client), box, MemoryShelf(), { clock }) {} }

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
        val paying = launch { orders.pay("coffee", "card", now.cart) }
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
        val problem = runCatching { orders.pay("coffee", "card", now.cart.copy(totalWon = 3500)) }.exceptionOrNull() as ApiException
        assertEquals("QUOTE_CHANGED", problem.code)
        assertEquals(0, asked(ORDER))
    }

    @Test
    fun `안 간 줄 안 결제가 이미 됐으면 다시 내지 않고 그 번호를 본다`() = runTest {
        box.saved = box.saved!!.withVisit("coffee") { it.copy(unpaid = fresh) }
        answers[ORDER] = { error(409, "ALREADY_PAID") }
        answers[PAYMENT] = { error(409, "ALREADY_PAID") }
        answers["GET /v1/orders/ord_1"] = { ok(order()) }
        assertEquals(128, orders.pay("coffee", "card", now.cart).ticket?.number)
        assertTrue(orders.saved.value.visits.isEmpty())
    }

    @Test
    fun `금액이 같아도 손님이 본 장바구니가 아니면 돈을 내지 않는다`() = runTest {
        for (seen in listOf(now.cart.copy(revision = 2), now.cart.copy(cartId = "crt_0"))) {
            assertEquals("CART_CHANGED", codeOf { orders.pay("coffee", "card", seen) })
        }
        assertEquals(0, asked(ORDER))
    }

    @Test
    fun `보낼 결제를 적어 두지 못하면 보내지 않는다`() = runTest {
        answers[ORDER] = { ok(fresh) }
        answers[PAYMENT] = { ok(json.encodeToString(attempt("att_1", PaymentStatus.PROCESSING))) }
        answers["GET /v1/orders/ord_1"] = { ok(order(revision = 2)) }
        val cart = now.cart
        box.full = true
        assertEquals("PAYMENT_NOT_SENT", codeOf { orders.pay("coffee", "card", cart) })
        assertEquals(0, asked(PAYMENT))
        assertFalse(now.paying)
    }

    /** 회원의 토큰을 새로 받는 답이 사라져, 다시 보냈더니 서버가 로그인을 끊었다 */
    private suspend fun loseLogin() {
        val refresh = "POST /v1/auth/refresh"
        fun login(token: String) = ok("""{"tokens":{"accessToken":"$token","expiresAt":"2099-01-01T00:00:00Z","refreshToken":"r-$token"}}""")
        answers["POST /v1/auth/phone/verify"] = { login(if (asked("POST /v1/auth/phone/verify") == 1) "first" else "again") }
        answers[refresh] = { if (asked(refresh) == 1) throw IOException() else error(401, "UNAUTHENTICATED") }
        Contract(client).finishPhoneLogin("chl_1", "123456")
    }

    /** 회원의 것은 회원에게만 보인다 */
    private fun mine(answer: Response): suspend () -> Response = {
        when (transport.requests.last().headers["authorization"]) {
            "Bearer again" -> answer
            "Bearer first" -> error(401, "UNAUTHENTICATED")
            else -> error(404, "NOT_FOUND")
        }
    }

    @Test
    fun `로그인이 풀려도 낸 주문을 지우지 않고 번호를 다시 확인하면 이어 간다`() = runTest {
        box.saved = Saved(orders = listOf(order()))
        loseLogin()
        answers["GET /v1/me/orders?active=true&limit=50"] = { ok("""{"orders":[]}""") }
        answers["GET /v1/orders/ord_1"] = mine(ok(order(status = OrderStatus.READY, revision = 2)))
        orders.sync()
        assertEquals(listOf(OrderStatus.ACCEPTED), orders.saved.value.making.map { it.status })
        Contract(client).finishPhoneLogin("chl_2", "123456")
        orders.sync()
        assertEquals(listOf(OrderStatus.READY), orders.saved.value.making.map { it.status })
    }

    @Test
    fun `로그인이 풀린 채로 하루가 지난 주문은 지운다`() = runTest {
        box.saved = Saved(orders = listOf(order()))
        loseLogin()
        answers["GET /v1/me/orders?active=true&limit=50"] = { ok("""{"orders":[]}""") }
        answers["GET /v1/orders/ord_1"] = mine(ok(order()))
        clock += 24 * 60 * 60_000L
        orders.sync()
        assertTrue(orders.saved.value.orders.isEmpty())
    }

    @Test
    fun `로그인이 풀려도 결과를 모르는 결제를 잊지 않는다`() = runTest {
        box.saved = box.saved!!.withVisit("coffee") { it.copy(unpaid = fresh, sent = Sent("key_1", "card")) }
        loseLogin()
        answers[PAYMENT] = mine(ok(json.encodeToString(attempt("att_1", PaymentStatus.PROCESSING))))
        answers["GET /v1/orders/ord_1"] = mine(ok(order(revision = 2)))
        assertEquals("UNAUTHENTICATED", codeOf { orders.awaitPayment("ord_1") })
        assertTrue(now.paying)
        Contract(client).finishPhoneLogin("chl_2", "123456")
        assertEquals(128, orders.awaitPayment("ord_1").ticket?.number)
    }

    private suspend fun codeOf(block: suspend () -> Unit) = (runCatching { block() }.exceptionOrNull() as? ApiException)?.code

    private val paymentKeys get() = transport.requests.filter { it.name == PAYMENT }.map { it.headers["idempotency-key"] to it.body }.toSet()

    @Test
    fun `결제가 늦게 닿을 수 있으면 안 나갔다고 하지 않고 같은 키로 다시 보내 확인한다`() = runTest {
        val failed = fresh.copy(payment = attempt("att_1", PaymentStatus.FAILED))
        var paid = failed
        answers[ORDER] = { ok(failed) }
        answers[PAYMENT] = {
            if (asked(PAYMENT) < 5) throw IOException()
            paid = order(revision = 2)
            ok(json.encodeToString(attempt("att_2", PaymentStatus.PROCESSING)))
        }
        answers["GET /v1/orders/ord_1"] = { ok(paid) }
        assertEquals(128, orders.pay("coffee", "card", now.cart).ticket?.number)
        assertEquals(1, paymentKeys.size)
    }

    @Test
    fun `처음 보는 결제 상태면 결과를 모르는 것으로 두고 다시 내게 하지 않는다`() = runTest {
        answers[ORDER] = { ok(fresh) }
        answers[PAYMENT] = { ok(json.encodeToString(attempt("att_1", PaymentStatus.PROCESSING)).replace("PROCESSING", "REVIEWING")) }
        val reviewing = json.encodeToString(fresh.copy(payment = attempt("att_1", PaymentStatus.PROCESSING))).replace("PROCESSING", "REVIEWING")
        answers["GET /v1/orders/ord_1"] = { if (currentTime < 10_000) ok(reviewing) else ok(order(revision = 2)) }
        val paying = async { orders.pay("coffee", "card", now.cart) }
        advanceTimeBy(9_000)
        assertTrue(now.paying)
        assertEquals(PaymentStatus.UNKNOWN, now.unpaid?.payment?.status)
        assertEquals(128, paying.await().ticket?.number)
        assertEquals(1, asked(PAYMENT))
    }

    @Test
    fun `결제를 보내다 앱이 꺼졌으면 다시 켜서 같은 키와 카드로 확인한다`() = runTest {
        answers[ORDER] = { ok(fresh) }
        answers[PAYMENT] = { throw IOException() }
        answers["GET /v1/orders/ord_1"] = { ok(fresh) }
        val first = launch { orders.pay("coffee", "card", now.cart) }
        advanceTimeBy(500)
        first.cancel()
        val again = OrderRepository(Contract(client), EventStream(client), box, MemoryShelf()) {}
        assertTrue(box.saved!!.visits.getValue("coffee").paying)
        answers[PAYMENT] = { ok(json.encodeToString(attempt("att_1", PaymentStatus.PROCESSING))) }
        answers["GET /v1/orders/ord_1"] = { if (asked(PAYMENT) < 2) ok(fresh) else ok(order(revision = 2)) }
        assertEquals(128, again.awaitPayment("ord_1").ticket?.number)
        assertEquals(1, paymentKeys.size)
    }

    @Test
    fun `다시 보낸 결제를 서버가 거절하면 그때 안 나갔다고 한다`() = runTest {
        answers[ORDER] = { ok(fresh) }
        answers[PAYMENT] = { if (asked(PAYMENT) < 4) throw IOException() else error(409, "STORE_CLOSED") }
        answers["GET /v1/orders/ord_1"] = { ok(fresh) }
        assertEquals("STORE_CLOSED", (runCatching { orders.pay("coffee", "card", now.cart) }.exceptionOrNull() as ApiException).code)
        assertFalse(now.paying)
    }

    @Test
    fun `세션이 끝난 장바구니를 키오스크가 벌써 냈으면 다시 담지 않는다`() = runTest {
        box.saved = box.saved!!.withVisit("coffee") { it.copy(session = session.copy(expiresAt = "2026-12-31T03:30:00Z")) }
        val paid = order(id = "ord_9").copy(createdAt = "2026-12-31T03:10:00Z")
        val before = order(id = "ord_8").copy(createdAt = "2026-12-31T02:50:00Z")
        answers[CART] = { error(410, "SESSION_EXPIRED") }
        answers["GET /v1/me/orders?limit=50"] = { ok("""{"orders":${json.encodeToString(listOf(paid, before))}}""") }
        answers[SESSION] = { ok(json.encodeToString(session.copy(sessionId = "ses_2", cartId = "crt_2"))) }
        answers["GET /v1/carts/crt_2"] = { ok(json.encodeToString(cart().copy(cartId = "crt_2", lines = emptyList()))) }
        orders.enter(store())
        assertTrue(now.cart.lines.isEmpty())
        assertEquals(listOf("ord_9"), orders.saved.value.making.map { it.orderId })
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
    fun `되가져오는 사이에 키오스크가 받았으면 받은 것을 돌려 달라고 한다`() = runTest {
        box.saved = box.saved!!.copy(handoff = handoff(HandoffStatus.PENDING))
        answers["POST /v1/handoffs/hnd_1/cancel"] = { error(409, "HANDOFF_CLOSED") }
        answers["GET /v1/handoffs/hnd_1"] = { ok(json.encodeToString(handoff(HandoffStatus.CLAIMED))) }
        answers["POST /v1/handoffs/hnd_1/release"] = { ok(json.encodeToString(handoff(HandoffStatus.RELEASED))) }
        orders.takeBack()
        assertEquals(HandoffStatus.RELEASED, orders.saved.value.handoff?.status)
        assertTrue(now.returned)
    }

    @Test
    fun `붙어 있어도 소식을 다시 읽지 못했으면 읽을 때까지 다시 묻는다`() = runTest {
        box.saved = Saved(orders = listOf(order()))
        val get = "GET /v1/orders/ord_1"
        answers[get] = { ok(order()) }
        backgroundScope.launch { orders.follow() }
        runCurrent()
        val socket = transport.sockets.single().listener
        socket.opened()
        runCurrent()
        val before = asked(get)
        answers[get] = { if (asked(get) <= before + 3) error(500, "INTERNAL") else ok(order(status = OrderStatus.READY, revision = 2)) }
        socket.message("""{"eventId":"evt_1","type":"order.ready","entityId":"ord_1","revision":2,"data":{"orderId":"ord_1"}}""")
        advanceTimeBy(20_000)
        assertEquals(OrderStatus.READY, orders.saved.value.making.single().status)
        val done = asked(get)
        advanceTimeBy(20_000)
        assertEquals(done, asked(get))
    }

    @Test
    fun `하나를 못 읽어도 나머지는 맞춘다`() = runTest {
        box.saved = Saved(orders = listOf(order("ord_1"), order("ord_2")))
        answers["GET /v1/orders/ord_1"] = { error(500, "INTERNAL") }
        answers["GET /v1/orders/ord_2"] = { ok(order("ord_2", OrderStatus.READY, revision = 2)) }
        backgroundScope.launch { orders.follow() }
        runCurrent()
        transport.sockets.single().listener.opened()
        advanceTimeBy(20_000)
        assertEquals(listOf(OrderStatus.ACCEPTED, OrderStatus.READY), orders.saved.value.making.map { it.status })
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
