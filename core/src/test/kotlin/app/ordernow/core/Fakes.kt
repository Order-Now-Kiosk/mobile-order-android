package app.ordernow.core

import app.ordernow.core.model.Cart
import app.ordernow.core.model.CartLine
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.Handoff
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderLine
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.Payment
import app.ordernow.core.model.PaymentStatus
import app.ordernow.core.model.StoreSummary
import app.ordernow.core.model.Ticket
import app.ordernow.core.model.Tokens
import app.ordernow.core.net.Request
import app.ordernow.core.net.Response
import app.ordernow.core.net.Socket
import app.ordernow.core.net.SocketListener
import app.ordernow.core.net.TokenVault
import app.ordernow.core.net.Transport
import app.ordernow.core.net.json
import app.ordernow.core.order.CatalogBox
import app.ordernow.core.order.Saved
import app.ordernow.core.order.SavedBox

class MemoryVault(var tokens: Tokens? = null) : TokenVault {
    override fun load() = tokens
    override fun save(tokens: Tokens?) {
        this.tokens = tokens
    }
}

class MemoryBox(var saved: Saved? = null) : SavedBox {
    var full = false
    override fun load() = saved
    override fun save(saved: Saved): Boolean {
        if (!full) this.saved = saved
        return !full
    }
}

class MemoryShelf : CatalogBox {
    private val kept = mutableMapOf<Pair<String, Int>, Catalog>()
    override fun load(storeId: String, version: Int) = kept[storeId to version]
    override fun save(catalog: Catalog) {
        kept[catalog.storeId to catalog.catalogVersion] = catalog
    }
}

/** 부른 것을 적어 두고 [answer] 가 답한다 */
class FakeTransport(private val answer: suspend (Request) -> Response) : Transport {
    val requests = mutableListOf<Request>()
    val sockets = mutableListOf<FakeSocket>()

    override suspend fun send(request: Request): Response {
        requests += request
        return answer(request)
    }

    override fun open(path: String, protocols: List<String>, listener: SocketListener) = FakeSocket(path, protocols, listener).also { sockets += it }
}

class FakeSocket(val path: String, val protocols: List<String>, val listener: SocketListener) : Socket {
    val sent = mutableListOf<String>()
    var closed = false
    override fun send(text: String) {
        sent += text
    }
    override fun close() {
        closed = true
    }
}

fun ok(body: String, status: Int = 200) = Response(status, json.parseToJsonElement(body))
fun error(status: Int, code: String, more: String = "") = ok("""{"code":"$code","message":"$code 문구"$more}""", status)

fun store(id: String = "coffee", distanceM: Int? = null) = StoreSummary(id, if (id == "coffee") "모은커피" else id, "시청점", distanceM)

fun order(
    id: String = "ord_1",
    status: OrderStatus = OrderStatus.ACCEPTED,
    number: Int? = 128,
    revision: Int = 1,
    recallCount: Int = 0,
    storeId: String = "coffee",
    counter: String? = null,
    payment: PaymentStatus = PaymentStatus.SUCCEEDED,
    readyAt: String? = null,
) = Order(
    orderId = id, storeId = storeId, storeLabel = "모은커피 시청점", fulfillment = Fulfillment.DINE_IN, status = status, revision = revision,
    lines = listOf(OrderLine("ame", "아메리카노", mapOf("temp" to listOf("ice"), "size" to listOf("l")), listOf("차갑게", "큰 컵"), 1, 4000)),
    totalWon = 4000, payment = Payment("att_1", id, "APP_CARD", payment), ticket = number?.let { Ticket(it, counter) }, recallCount = recallCount,
    paidAt = if (payment == PaymentStatus.SUCCEEDED) "2026-12-31T03:00:00Z" else null, readyAt = readyAt,
)

fun cart(revision: Int = 3, fulfillment: Fulfillment? = Fulfillment.TAKEOUT, storeId: String = "coffee") = Cart(
    "crt_1", storeId, revision, fulfillment,
    listOf(CartLine("lin_1", "ame", "아메리카노", "아메리카노", mapOf("temp" to listOf("ice"), "size" to listOf("l")), listOf("차갑게", "큰 컵"), 1, 4000)), 1, 4000,
)

fun handoff(status: HandoffStatus, orderId: String? = null, cart: Cart = cart(7), id: String = "hnd_1") = Handoff(id, status, cart.storeId, "3번 키오스크", cart, orderId)
