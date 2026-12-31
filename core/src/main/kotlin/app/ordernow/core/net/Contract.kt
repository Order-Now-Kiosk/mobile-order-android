package app.ordernow.core.net

import app.ordernow.core.model.CardRegistration
import app.ordernow.core.model.Cart
import app.ordernow.core.model.CartLine
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.Handoff
import app.ordernow.core.model.HandoffCode
import app.ordernow.core.model.Options
import app.ordernow.core.model.Order
import app.ordernow.core.model.Payment
import app.ordernow.core.model.PaymentMethod
import app.ordernow.core.model.Receipt
import app.ordernow.core.model.Selection
import app.ordernow.core.model.Session
import app.ordernow.core.model.Stock
import app.ordernow.core.model.StoreSummary
import app.ordernow.core.model.Tokens
import app.ordernow.core.model.Usual
import app.ordernow.core.nfc.KioskLink
import app.ordernow.core.place.Place
import java.net.URLEncoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** 장바구니 명령 하나. 같은 [actionId] 가 다시 가도 한 번만 된다 */
class CartCommand(val op: String, val fields: JsonObjectBuilder.() -> Unit = {}) {
    val actionId = newId("act")

    companion object {
        fun add(lines: List<Selection>) = CartCommand("ADD") { put("lines", json.encodeToJsonElement(lines)) }
        fun setQuantity(line: CartLine, quantity: Int) = CartCommand("SET_QUANTITY") {
            put("lineId", line.lineId)
            put("quantity", quantity)
        }
        fun remove(line: CartLine) = CartCommand("REMOVE") { put("lineId", line.lineId) }
        fun setFulfillment(value: Fulfillment) = CartCommand("SET_FULFILLMENT") { put("fulfillment", value.name) }

        /** 고른 것과 수량을 함께 바꾼다. 하나라도 안 되면 둘 다 하지 않는다 */
        fun change(line: CartLine, options: Options, quantity: Int) = CartCommand("MANY") {
            putJsonArray("commands") {
                if (quantity != line.quantity) {
                    add(buildJsonObject {
                        put("op", "SET_QUANTITY")
                        put("lineId", line.lineId)
                        put("quantity", quantity)
                    })
                }
                add(buildJsonObject {
                    put("op", "SET_OPTIONS")
                    put("lineId", line.lineId)
                    put("options", json.encodeToJsonElement(options))
                })
            }
        }
    }
}

/** 앱이 부르는 API. 이름은 openapi.yaml 의 operationId 와 같다 */
class Contract(private val client: ApiClient) {
    val loginLost get() = client.tokens.loginLost

    private suspend inline fun <reified T> get(path: String): T = json.decodeFromJsonElement(body(client.send("GET", path)))

    private suspend inline fun <reified T> post(path: String, key: String = newId("key"), noinline fields: JsonObjectBuilder.() -> Unit): T =
        json.decodeFromJsonElement(body(client.send("POST", path, buildJsonObject(fields), key)))

    private fun body(e: JsonElement?) = e ?: throw ApiException("INTERNAL")

    @Serializable
    private data class Stores(val stores: List<StoreSummary>)

    suspend fun findStores(place: Place?, name: String?): List<StoreSummary> {
        val query = listOfNotNull(
            place?.let { "lat=${it.lat}&lng=${it.lng}" },
            name?.takeIf { it.isNotBlank() }?.let { "q=${URLEncoder.encode(it.trim(), "UTF-8")}" },
        ).joinToString("&")
        return get<Stores>("/v1/stores" + if (query.isEmpty()) "" else "?$query").stores
    }

    suspend fun startSession(storeId: String, fulfillment: Fulfillment?, atStore: Boolean): Session = post("/v1/sessions") {
        put("storeId", storeId)
        put("channel", "APP")
        fulfillment?.let { put("fulfillment", it.name) }
        put("atStore", atStore)
    }

    suspend fun getCatalog(storeId: String, version: Int?): Catalog =
        get("/v1/stores/$storeId/catalog" + if (version == null) "" else "?version=$version")

    @Serializable
    private data class StockList(val stock: List<Stock>)

    suspend fun getStock(storeId: String): Set<String> =
        get<StockList>("/v1/stores/$storeId/stock").stock.filter { it.soldOut }.map { it.targetKey }.toSet()

    suspend fun getCart(cartId: String): Cart = get("/v1/carts/$cartId")

    suspend fun changeCart(cart: Cart, command: CartCommand): Cart = json.decodeFromJsonElement(
        body(
            client.send(
                "POST",
                "/v1/carts/${cart.cartId}/commands",
                buildJsonObject {
                    put("op", command.op)
                    put("actionId", command.actionId)
                    put("expectedRevision", cart.revision)
                    put("source", "APP")
                    command.fields(this)
                },
                key = command.actionId,
            ),
        ),
    )

    suspend fun createHandoffCode(cart: Cart, textLevel: Int?): HandoffCode = post("/v1/handoff-codes") {
        put("cartId", cart.cartId)
        put("expectedRevision", cart.revision)
        textLevel?.let { put("textLevel", it) }
    }

    suspend fun createHandoff(cart: Cart, link: KioskLink, textLevel: Int?): Handoff = post("/v1/handoffs") {
        put("cartId", cart.cartId)
        put("expectedRevision", cart.revision)
        put("deviceId", link.deviceId)
        put("connectRef", link.connectRef)
        textLevel?.let { put("textLevel", it) }
    }

    suspend fun getHandoff(handoffId: String): Handoff = get("/v1/handoffs/$handoffId")

    suspend fun cancelHandoff(handoffId: String): Handoff = post("/v1/handoffs/$handoffId/cancel") {}

    suspend fun releaseHandoff(handoffId: String): Handoff = post("/v1/handoffs/$handoffId/release") { put("by", "APP") }

    suspend fun createOrder(sessionId: String, cart: Cart, fulfillment: Fulfillment): Order = post("/v1/orders") {
        put("sessionId", sessionId)
        put("cartId", cart.cartId)
        put("expectedRevision", cart.revision)
        put("expectedTotalWon", cart.totalWon)
        put("fulfillment", fulfillment.name)
    }

    suspend fun startAppPayment(order: Order, paymentMethodId: String, key: String): Payment = post("/v1/orders/${order.orderId}/payments", key) {
        put("method", "APP_CARD")
        put("expectedAmountWon", order.totalWon)
        put("paymentMethodId", paymentMethodId)
    }

    suspend fun cancelUnpaidOrder(orderId: String): Order = post("/v1/orders/$orderId/cancel") { put("reason", "CART_CHANGED") }

    suspend fun getOrder(orderId: String): Order = get("/v1/orders/$orderId")

    suspend fun getReceipt(orderId: String): Receipt = get("/v1/orders/$orderId/receipt")

    @Serializable
    private data class Orders(val orders: List<Order>)

    suspend fun activeOrders(): List<Order> = get<Orders>("/v1/me/orders?active=true&limit=50").orders

    suspend fun recentOrders(): List<Order> = get<Orders>("/v1/me/orders?limit=50").orders

    @Serializable
    private data class Usuals(val usuals: List<Usual>)

    suspend fun listUsuals(storeId: String): List<Usual> = get<Usuals>("/v1/me/stores/$storeId/usuals").usuals

    @Serializable
    private data class Challenge(val challengeId: String)

    /** 휴대폰 번호로 여섯 자리를 문자로 보낸다. 돌려받은 값은 [finishPhoneLogin] 에 쓴다 */
    suspend fun startPhoneLogin(phone: String): String = post<Challenge>("/v1/auth/phone") { put("phone", phone) }.challengeId

    @Serializable
    private data class Member(val tokens: Tokens)

    /** 회원이 된다. 비회원 때의 주문은 서버가 옮긴다 */
    suspend fun finishPhoneLogin(challengeId: String, code: String) {
        val login = post<Member>("/v1/auth/phone/verify") {
            put("challengeId", challengeId)
            put("code", code)
        }
        client.tokens.replace(login.tokens)
    }

    @Serializable
    private data class Cards(val paymentMethods: List<PaymentMethod>)

    /** 등록한 카드. 비회원은 카드를 둘 수 없으므로 null */
    suspend fun listCards(): List<PaymentMethod>? = try {
        get<Cards>("/v1/me/payment-methods").paymentMethods
    } catch (e: ApiException) {
        if (e.code == "FORBIDDEN") null else throw e
    }

    suspend fun startCardRegistration(): CardRegistration = post("/v1/me/payment-methods") {}

    suspend fun getCardRegistration(registrationId: String): CardRegistration = get("/v1/me/payment-methods/registrations/$registrationId")

    suspend fun putInstallation(installationId: String, version: String, pushToken: String, notificationsEnabled: Boolean) {
        client.send("PUT", "/v1/me/installations/$installationId", buildJsonObject {
            put("platform", "ANDROID")
            put("pushToken", pushToken)
            put("notificationsEnabled", notificationsEnabled)
            put("appVersion", version)
        })
    }
}
