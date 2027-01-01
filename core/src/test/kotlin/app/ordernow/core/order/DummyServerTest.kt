package app.ordernow.core.order

import app.ordernow.core.MemoryBox
import app.ordernow.core.MemoryShelf
import app.ordernow.core.MemoryVault
import app.ordernow.core.dummy.Connector
import app.ordernow.core.model.CartLine
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.PaymentStatus
import app.ordernow.core.model.RefundStatus
import app.ordernow.core.model.Selection
import app.ordernow.core.net.ApiClient
import app.ordernow.core.net.ApiException
import app.ordernow.core.net.Contract
import app.ordernow.core.net.EventStream
import app.ordernow.core.net.Request
import app.ordernow.core.net.newId
import app.ordernow.core.nfc.KioskLink
import app.ordernow.core.place.Place
import app.ordernow.core.place.closedNote
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

private val AME = Selection("ame", mapOf("temp" to listOf("ice"), "size" to listOf("l")))

/** 옆 폴더의 진짜 더미 서버(Node)와 HTTP·WebSocket 으로 처음부터 끝까지. 더미 서버가 없으면 건너뛴다 */
class DummyServerTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "tools/dummy.mjs").exists() }
    private val helpers = mutableListOf<Process>()
    private lateinit var base: String
    private val scope = CoroutineScope(Dispatchers.Default)
    private val http = OkHttpClient()
    private val vault = MemoryVault()
    private val box = MemoryBox()
    private val notices = mutableListOf<Notice>()
    private lateinit var connector: Connector
    private lateinit var api: Contract
    private lateinit var orders: OrderRepository

    @Before
    fun up() {
        assumeTrue("../dummy-api 가 없어 건너뛴다", File(root, "../dummy-api/node_modules").exists())
        val process = ProcessBuilder("node", "tools/dummy.mjs", "../dummy-api").directory(root).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        helpers += process
        base = "http://localhost:${process.inputStream.bufferedReader().readLine()}"
        connector = Connector(base, http) { error("다리는 쓰지 않는다") }
        open()
        control("PUT", "control", buildJsonObject {
            put("acceptMs", 200)
            put("readyMs", 700)
            put("pickupMs", 700)
        })
    }

    /** 앱을 새로 켠 것과 같다. 토큰과 저장한 것은 남아 있다 */
    private fun open() {
        val client = ApiClient({ connector.connect() }, vault, "1.0.0", newId("ins"))
        api = Contract(client)
        orders = OrderRepository(api, EventStream(client), box, MemoryShelf()) { notices += it }
    }

    @After
    fun down() {
        scope.cancel()
        helpers.forEach { it.destroy() }
    }

    private fun control(method: String, path: String, body: JsonElement? = null) = runBlocking {
        val answer = connector.connect().send(Request(method, "/__dummy/$path", body = body))
        assertTrue("$path ${answer.status} ${answer.body}", answer.status in 200..299)
    }

    private fun flow(block: suspend () -> Unit) = runBlocking { withTimeout(30_000) { block() } }

    private suspend fun until(check: (Saved) -> Boolean) = orders.saved.first { check(it) }

    private suspend fun enter(storeId: String = "coffee") =
        orders.enter(api.findStores(Place(37.5665, 126.978, 10f), null).first { it.storeId == storeId })

    private val visit get() = orders.saved.value.visits.getValue("coffee")

    private suspend fun card(): String {
        assertNull(api.listCards())
        api.finishPhoneLogin(api.startPhoneLogin("01000000000"), checkNotNull(connector.dummy?.smsCode))
        val started = api.startCardRegistration()
        assertNotNull(started.registrationUrl)
        while (true) {
            val now = api.getCardRegistration(started.registrationId)
            if (now.status == "SUCCEEDED") return checkNotNull(now.paymentMethodId)
            delay(300)
        }
    }

    @Test
    fun `담고 고치고 뺀다`() = flow {
        enter()
        orders.add("coffee", listOf(AME))
        orders.add("coffee", listOf(AME, Selection("latte", AME.options + ("milk" to listOf("soy")))))
        assertEquals(listOf("latte", "ame"), visit.cart.lines.map(CartLine::itemId).reversed())
        assertEquals(3, visit.cart.itemCount)
        val ame = visit.cart.lines.first { it.itemId == "ame" }
        List(3) { scope.launch { orders.setQuantity("coffee", ame, +1) } }.forEach { it.join() }
        assertEquals(5, visit.cart.lines.first { it.itemId == "ame" }.quantity)
        orders.replace("coffee", ame, AME.copy(options = mapOf("temp" to listOf("hot"), "size" to listOf("m")), quantity = 2))
        val changed = visit.cart.lines.first { it.itemId == "ame" }
        assertEquals(listOf("hot") to 2, changed.options["temp"] to changed.quantity)
        orders.remove("coffee", changed)
        assertEquals(listOf("latte"), visit.cart.lines.map { it.itemId })
    }

    @Test
    fun `휴대폰으로 내고 번호를 받고 나왔다는 알림을 받는다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        scope.launch { orders.follow() }
        val paid = orders.pay("coffee", card, visit.cart)
        assertTrue(orders.saved.value.visits.isEmpty())
        until { s -> s.making.any { it.ticket != null } }
        assertEquals(AME.options, orders.saved.value.making.single().lines.single().options)
        assertEquals(4000, orders.receipt(paid.orderId).totalWon)
        until { s -> s.making.any { it.status == OrderStatus.READY } }
        until { it.orders.isEmpty() }
        assertEquals(1, notices.count { it.title.endsWith("번 나왔어요") })
        enter()
        val again = orders.past("coffee", orders.catalog("coffee")).first()
        assertEquals("ame", again.lines.single().itemId)
    }

    @Test
    fun `AC-10g 나온 음식을 받았다고 누르면 주문이 끝난다`() = flow {
        control("PUT", "control", buildJsonObject { put("autopilot", false) })
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        val id = orders.pay("coffee", card, visit.cart).orderId
        fun at() = orders.saved.value.orders.singleOrNull()?.status
        control("POST", "orders/$id/advance")
        // 아직 만드는 중이면 끝나지 않고 지금 주문을 읽어 온다
        orders.pickUp(id)
        assertEquals(OrderStatus.ACCEPTED, at())
        control("POST", "orders/$id/advance")
        orders.refresh(id)
        assertEquals(OrderStatus.READY, at())
        orders.pickUp(id)
        assertNull(at())
        assertEquals(OrderStatus.PICKED_UP, api.getOrder(id).status)
        // 직원이 먼저 건넸다고 눌렀어도 안 된다고 하지 않는다
        orders.pickUp(id)
        assertEquals(emptyList<Notice>(), notices.filterNot { it.repeat })
    }

    @Test
    fun `결제 도중에 앱이 꺼져도 다시 켜면 결과를 안다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        val paying = scope.launch { orders.pay("coffee", card, visit.cart) }
        until { it.visits["coffee"]?.paying == true }
        delay(200)
        paying.cancel()
        open()
        assertTrue(visit.paying)
        orders.awaitPayment(checkNotNull(visit.unpaid).orderId)
        assertTrue(orders.saved.value.visits.isEmpty())
        assertEquals(1, orders.saved.value.making.size)
    }

    @Test
    fun `거절되는 카드면 담은 것이 남고 다른 카드로 낸다`() = flow {
        val good = card()
        val second = api.startCardRegistration()
        while (api.getCardRegistration(second.registrationId).status != "SUCCEEDED") delay(300)
        val bad = checkNotNull(api.listCards()).first { !it.isDefault }.paymentMethodId
        enter()
        orders.add("coffee", listOf(AME))
        val problem = runCatching { orders.pay("coffee", bad, visit.cart) }.exceptionOrNull() as ApiException
        assertEquals("이 카드로는 결제가 안 됐어요. 돈은 나가지 않았어요.", problem.message)
        assertEquals(1, visit.cart.itemCount)
        assertFalse(visit.paying)
        orders.pay("coffee", good, visit.cart)
        assertEquals(1, orders.saved.value.making.size)
    }

    @Test
    fun `거절된 뒤에 메뉴를 고쳐도 새 금액으로 낸다`() = flow {
        val good = card()
        val second = api.startCardRegistration()
        while (api.getCardRegistration(second.registrationId).status != "SUCCEEDED") delay(300)
        val bad = checkNotNull(api.listCards()).first { !it.isDefault }.paymentMethodId
        enter()
        orders.add("coffee", listOf(AME))
        assertTrue(runCatching { orders.pay("coffee", bad, visit.cart) }.isFailure)
        orders.setQuantity("coffee", visit.cart.lines.single(), +1)
        assertNull(visit.unpaid)
        assertEquals(8000, orders.pay("coffee", good, visit.cart).totalWon)
    }

    @Test
    fun `세션이 사라져도 담은 메뉴를 다시 담아 이어 간다`() = flow {
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        val line = visit.cart.lines.single()
        control("POST", "reset")
        orders.setQuantity("coffee", line, +1)
        assertEquals(2, visit.cart.lines.single().quantity)
        assertEquals(Fulfillment.TAKEOUT, visit.cart.fulfillment)
    }

    @Test
    fun `끊긴 채로 켜도 담은 메뉴가 보인다`() = flow {
        enter()
        orders.add("coffee", listOf(AME))
        val store = visit.store
        open()
        helpers.first().destroyForcibly().waitFor()
        orders.enter(store)
        assertEquals(1, visit.cart.itemCount)
    }

    @Test
    fun `담은 뒤에 품절되면 그 줄이 막히고 새로 고를 때도 막힌다`() = flow {
        enter()
        orders.add("coffee", listOf(AME))
        control("PUT", "stock/coffee/item:ame", buildJsonObject { put("soldOut", true) })
        val problem = runCatching { orders.add("coffee", listOf(AME)) }.exceptionOrNull() as ApiException
        assertEquals("SOLD_OUT", problem.code)
        assertTrue("item:ame" in orders.soldOut.value.getValue("coffee"))
        enter()
        assertTrue(visit.cart.lines.single().soldOut)
    }

    @Test
    fun `QR코드를 키오스크가 읽으면 저절로 알고 되가져온다`() = flow {
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.DINE_IN)
        scope.launch { orders.follow() }
        val code = orders.handoffCode("coffee")
        assertTrue(code.qrText.matches(Regex("ON1/coffee/[A-Za-z0-9_-]{22}")))
        control("POST", "handoffs/claimed", buildJsonObject { put("code", code.code) })
        until { it.liveHandoff?.status == HandoffStatus.CLAIMED }
        val locked = runCatching { orders.add("coffee", listOf(AME)) }.exceptionOrNull() as ApiException
        assertEquals("CART_LOCKED", locked.code)
        orders.takeBack()
        until { it.liveHandoff == null }
        assertTrue(visit.returned)
        assertEquals(1, visit.cart.itemCount)
        orders.add("coffee", listOf(AME))
        assertEquals(2, visit.cart.itemCount)
    }

    @Test
    fun `키오스크에 대면 넘어가고 두 번 대도 하나다`() = flow {
        val kiosk = Kiosk()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        scope.launch { orders.follow() }
        orders.handTo("coffee", kiosk.link)
        orders.handTo("coffee", kiosk.link)
        val handoff = checkNotNull(orders.saved.value.liveHandoff)
        assertEquals(HandoffStatus.PENDING, handoff.status)
        kiosk.say("claim ${handoff.handoffId}")
        until { it.handoffOrder?.payment?.status == PaymentStatus.AWAITING_CARD }
        kiosk.say("read")
        until { it.handoffOrder?.payment?.status == PaymentStatus.PROCESSING }
        assertEquals("PAYMENT_IN_PROGRESS", (runCatching { orders.takeBack() }.exceptionOrNull() as ApiException).code)
        kiosk.say("pay")
        until { s -> s.making.any { it.ticket != null } }
        assertTrue(orders.saved.value.visits.isEmpty())
        assertEquals(PaymentStatus.SUCCEEDED, orders.saved.value.making.single().payment?.status)
    }

    @Test
    fun `카드를 기다리는 동안 되가져오면 키오스크가 거둔 뒤에 돌아온다`() = flow {
        val kiosk = Kiosk()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        scope.launch { orders.follow() }
        kiosk.say("scan ${orders.handoffCode("coffee").qrText}")
        until { it.handoffOrder?.payment?.status == PaymentStatus.AWAITING_CARD }
        orders.takeBack()
        assertEquals(HandoffStatus.CLAIMED, orders.saved.value.liveHandoff?.status)
        kiosk.say("giveback")
        until { it.liveHandoff == null }
        assertTrue(visit.returned)
        assertEquals(1, visit.cart.itemCount)
    }

    @Test
    fun `다른 매장 기기에 대면 까닭을 말한다`() = flow {
        val kiosk = Kiosk("22222222")
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        val problem = runCatching { orders.handTo("coffee", kiosk.link) }.exceptionOrNull() as ApiException
        assertEquals("다른 매장 기기예요. 고른 메뉴는 그대로 있어요.", problem.message)
    }

    @Test
    fun `AC-08b 다른 손님이 쓰는 키오스크에 대면 까닭을 말하고 담은 것은 그대로다`() = flow {
        val kiosk = Kiosk()
        kiosk.say("pick")
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        assertEquals("DEVICE_BUSY", codeOf { orders.handTo("coffee", kiosk.link) })
        assertNull(orders.saved.value.liveHandoff)
        orders.add("coffee", listOf(AME))
        assertEquals(2, visit.cart.itemCount)
    }

    @Test
    fun `AC-08d 키오스크에서 수량을 고쳐 내면 고친 수량과 낸 금액이 온다`() = flow {
        val kiosk = Kiosk()
        enter()
        orders.add("coffee", listOf(AME, Selection("latte", AME.options + ("milk" to listOf("soy")))))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        val before = visit.cart
        scope.launch { orders.follow() }
        orders.handTo("coffee", kiosk.link)
        kiosk.say("claim ${checkNotNull(orders.saved.value.liveHandoff).handoffId} 3")
        kiosk.say("pay")
        until { s -> s.making.any { it.ticket != null } }
        val order = orders.saved.value.making.single()
        val first = before.lines.first()
        assertEquals(3, order.lines.first { it.itemId == first.itemId }.quantity)
        assertEquals(before.totalWon + 2 * first.lineAmountWon, order.totalWon)
        assertEquals(Fulfillment.TAKEOUT, order.fulfillment)
    }

    @Test
    fun `AC-09i 단말기가 환불을 거절하면 다시 돌려줄 때까지 듣는다`() = flow {
        val kiosk = Kiosk()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        control("PUT", "control", buildJsonObject { put("readyMs", 60_000) })
        scope.launch { orders.follow() }
        orders.handTo("coffee", kiosk.link)
        kiosk.say("claim ${checkNotNull(orders.saved.value.liveHandoff).handoffId}")
        kiosk.say("pay")
        until { s -> s.making.any { it.ticket != null } }
        suspend fun refund(status: RefundStatus) = until { it.orders.single().refund?.status == status }
        for (result in listOf("REJECTED" to RefundStatus.FAILED, "REFUNDED" to RefundStatus.SUCCEEDED)) {
            kiosk.say("cancel")
            refund(RefundStatus.PENDING)
            kiosk.say("refund ${result.first}")
            refund(result.second)
        }
        assertEquals(1, notices.count { it.title == "주문이 취소됐어요" })
    }

    @Test
    fun `QR코드 화면을 떠난 사이에 키오스크가 낸 장바구니는 되살리지 않는다`() = flow {
        val kiosk = Kiosk()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        kiosk.say("scan ${orders.handoffCode("coffee").qrText}")
        kiosk.say("pay")
        assertEquals("ALREADY_PAID", codeOf { orders.setFulfillment("coffee", Fulfillment.DINE_IN) })
        assertTrue(orders.saved.value.visits.isEmpty())
        assertEquals(PaymentStatus.SUCCEEDED, orders.saved.value.making.single().payment?.status)
        orders.add("coffee", listOf(AME))
        assertEquals(1, visit.cart.itemCount)
    }

    @Test
    fun `QR코드 화면을 떠난 뒤에 키오스크가 읽고 내도 번호가 저절로 온다`() = flow {
        val kiosk = Kiosk()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        val code = orders.handoffCode("coffee").qrText
        scope.launch { orders.follow() }
        kiosk.say("scan $code")
        until { it.liveHandoff?.status == HandoffStatus.CLAIMED }
        kiosk.say("pay")
        until { s -> s.making.any { it.ticket != null } }
        assertTrue(orders.saved.value.visits.isEmpty())
    }

    @Test
    fun `끊긴 사이에 키오스크가 읽고 내기까지 해도 이어지면 번호가 온다`() = flow {
        val kiosk = Kiosk()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        kiosk.say("scan ${orders.handoffCode("coffee").qrText}")
        kiosk.say("pay")
        open()
        scope.launch { orders.follow() }
        until { s -> s.making.any { it.ticket != null } }
        assertTrue(orders.saved.value.visits.isEmpty())
    }

    @Test
    fun `키오스크가 낸 뒤에 매장에 다시 들어가면 빈 장바구니이고 그 번호가 보인다`() = flow {
        val kiosk = Kiosk()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        kiosk.say("scan ${orders.handoffCode("coffee").qrText}")
        kiosk.say("pay")
        enter()
        assertTrue(visit.cart.lines.isEmpty())
        assertEquals(PaymentStatus.SUCCEEDED, orders.saved.value.making.single().payment?.status)
    }

    @Test
    fun `앱이 꺼진 사이에 나온 주문을 켜자마자 맞춘다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        control("PUT", "control", buildJsonObject { put("pickupMs", 60_000) })
        orders.pay("coffee", card, visit.cart)
        delay(1_500)
        open()
        orders.sync()
        assertEquals(OrderStatus.READY, orders.saved.value.making.single().status)
    }

    /** tools/kiosk.mjs 와 한 줄씩 주고받는다 */
    private inner class Kiosk(registration: String = "11111111") {
        private val process = ProcessBuilder("node", "tools/kiosk.mjs", base, registration).directory(root)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start().also { helpers += it }
        private val answers = process.inputStream.bufferedReader()
        val link = checkNotNull(KioskLink.parse(answers.readLine(), "ordernow.example"))

        fun say(line: String) {
            process.outputStream.apply { write("$line\n".toByteArray()) }.flush()
            assertEquals("됨", answers.readLine())
        }
    }

    @Test
    fun `넘기려다 다 팔린 것을 알면 무엇이 팔렸는지까지 받는다`() = flow {
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        control("PUT", "stock/coffee/option:size:l", buildJsonObject { put("soldOut", true) })
        val problem = runCatching { orders.handoffCode("coffee") }.exceptionOrNull() as ApiException
        assertEquals("SOLD_OUT", problem.code)
        assertTrue(visit.cart.lines.single().soldOut)
        assertEquals(setOf("option:size:l"), orders.soldOut.value["coffee"])
    }

    @Test
    fun `앞의 메뉴가 결제된 뒤에 담으면 빈 장바구니에서 새로 시작한다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        orders.pay("coffee", card, visit.cart)
        assertTrue(orders.saved.value.visits.isEmpty())
        assertEquals("coffee", orders.catalog("coffee").storeId)
        orders.add("coffee", listOf(AME))
        assertEquals(1, visit.cart.itemCount)
    }

    private suspend fun codeOf(block: suspend () -> Unit) = (runCatching { block() }.exceptionOrNull() as ApiException).code

    /** 매니저가 편집기에서 메뉴 하나를 고쳐 공개한다 */
    private suspend fun publish(itemId: String, name: String, value: JsonElement) {
        val client = ApiClient({ connector.connect() }, MemoryVault(), "1.0.0", newId("ins"))
        Contract(client).run { finishPhoneLogin(startPhoneLogin("01000000000"), checkNotNull(connector.dummy?.smsCode)) }
        val draft = checkNotNull(client.send("GET", "/v1/stores/coffee/catalog-draft")).jsonObject
        val saved = draft.getValue("items").jsonArray.map { it.jsonObject }.first { it.getValue("value").jsonObject["itemId"]?.jsonPrimitive?.content == itemId }
        val headers = mapOf(
            "authorization" to "Bearer ${client.tokens.access()}", "x-client" to "manager/1.0.0",
            "idempotency-key" to newId("key"), "if-match" to saved.getValue("revision").toString(),
        )
        val item = JsonObject(saved.getValue("value").jsonObject + (name to value))
        val answer = connector.connect().send(Request("PUT", "/v1/stores/coffee/items/$itemId", headers, item))
        assertEquals("${answer.body}", 200, answer.status)
        client.send("POST", "/v1/stores/coffee/catalog/publish", buildJsonObject { put("expectedCatalogVersion", draft.getValue("publishedVersion")) })
    }

    @Test
    fun `한 번에 하나만 파는 메뉴는 다시 담아도 하나다`() = flow {
        publish("ame", "maxQuantity", JsonPrimitive(1))
        enter()
        assertEquals(1, orders.catalog("coffee").item("ame")?.maxQuantity)
        orders.add("coffee", listOf(AME))
        assertEquals("QUANTITY_LIMIT", codeOf { orders.add("coffee", listOf(AME)) })
        assertEquals("QUANTITY_LIMIT", codeOf { orders.setQuantity("coffee", visit.cart.lines.single(), +1) })
        assertEquals("QUANTITY_LIMIT", codeOf { orders.add("coffee", listOf(AME.copy(options = AME.options + ("size" to listOf("m")), quantity = 2))) })
        assertEquals(1, visit.cart.itemCount)
        orders.enter(visit.store)
        assertEquals(1, visit.cart.itemCount)
    }

    private val latte = Selection("latte", AME.options + ("milk" to listOf("soy")))

    private fun failOnce(operationId: String, code: String) = control("POST", "fail", buildJsonObject {
        put("operationId", operationId)
        put("code", code)
    })

    @Test
    fun `세션이 끝난 사이에 하나가 다 팔렸으면 나머지는 담고 그 줄만 다시 고르게 한다`() = flow {
        enter()
        orders.add("coffee", listOf(AME, latte))
        control("PUT", "stock/coffee/item:ame", buildJsonObject { put("soldOut", true) })
        failOnce("changeCart", "SESSION_EXPIRED")
        orders.setQuantity("coffee", visit.cart.lines.first { it.itemId == "latte" }, +1)
        assertEquals(listOf("latte" to 2), visit.cart.lines.map { it.itemId to it.quantity })
        assertEquals(listOf("ame"), visit.lost.map { it.itemId })
        assertTrue(visit.lines.single { it.itemId == "ame" }.soldOut)

        orders.remove("coffee", visit.lost.single())
        assertEquals(1, visit.lines.size)
    }

    @Test
    fun `못 담은 줄을 다른 것으로 바꾸면 담기고 다시 팔면 저절로 담긴다`() = flow {
        fun soldOut(key: String, on: Boolean) = control("PUT", "stock/coffee/$key", buildJsonObject { put("soldOut", on) })
        enter()
        orders.add("coffee", listOf(AME, latte))
        soldOut("item:latte", true)
        soldOut("option:size:l", true)
        failOnce("getCart", "SESSION_EXPIRED")
        enter()
        assertEquals(setOf("ame", "latte"), visit.lost.map { it.itemId }.toSet())
        orders.replace("coffee", visit.lost.first { it.itemId == "ame" }, AME.copy(options = AME.options + ("size" to listOf("m"))))
        assertEquals(listOf("ame") to listOf("latte"), visit.cart.lines.map { it.itemId } to visit.lost.map { it.itemId })
        soldOut("item:latte", false)
        soldOut("option:size:l", false)
        failOnce("getCart", "SESSION_EXPIRED")
        enter()
        assertEquals(setOf("ame", "latte"), visit.cart.lines.map { it.itemId }.toSet())
        assertTrue(visit.lost.isEmpty())
    }

    @Test
    fun `세션이 끝난 채로 내거나 넘겨도 담은 그대로 이어 간다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        failOnce("createHandoffCode", "SESSION_EXPIRED")
        assertTrue(orders.handoffCode("coffee").qrText.startsWith("ON1/coffee/"))
        failOnce("createOrder", "SESSION_EXPIRED")
        assertEquals(PaymentStatus.SUCCEEDED, orders.pay("coffee", card, visit.cart).payment?.status)
    }

    @Test
    fun `담은 뒤에 값이 바뀌면 줄의 앞뒤 값과 새 메뉴판을 받고 새 금액으로만 낸다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME.copy(quantity = 2)))
        val before = checkNotNull(orders.catalog("coffee").item("ame")).priceWon
        publish("ame", "priceWon", JsonPrimitive(before + 500))
        val seen = visit.cart
        assertEquals("QUOTE_CHANGED", codeOf { orders.pay("coffee", card, seen) })
        val diff = visit.diffs.single()
        assertEquals(visit.cart.lines.single().lineId, diff.lineId)
        assertEquals(8000 to 9000, diff.beforeWon to diff.afterWon)
        assertEquals(before + 500, orders.catalog("coffee").item("ame")?.priceWon)
        assertEquals("QUOTE_CHANGED", codeOf { orders.pay("coffee", card, seen) })
        orders.setQuantity("coffee", visit.cart.lines.single(), -1)
        assertTrue(visit.diffs.isEmpty())
        assertEquals(4500, orders.pay("coffee", card, visit.cart).totalWon)
    }

    @Test
    fun `담은 메뉴를 이제 팔지 않으면 그 줄을 표시하고 나머지는 낼 수 있다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME, latte))
        publish("ame", "active", JsonPrimitive(false))
        assertEquals("MENU_CHANGED", codeOf { orders.pay("coffee", card, visit.cart) })
        assertEquals(listOf("ame"), visit.lost.map { it.itemId })
        assertEquals(false, orders.catalog("coffee").item("ame")?.active ?: false)
        orders.remove("coffee", visit.lost.single())
        assertEquals(listOf("latte"), orders.pay("coffee", card, visit.cart).lines.map { it.itemId })
    }

    @Test
    fun `AC-12b 담은 뒤에 다 팔렸으면 앞의 금액으로 내지 않는다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        control("PUT", "stock/coffee/item:ame", buildJsonObject { put("soldOut", true) })
        assertEquals("SOLD_OUT", codeOf { orders.pay("coffee", card, visit.cart) })
        assertTrue(visit.cart.lines.single().soldOut)
        assertFalse(visit.paying)
        assertNull(visit.unpaid)
        assertTrue(api.recentOrders().isEmpty())
    }

    @Test
    fun `PR-14 매장이 휴대폰 주문 받기를 끄면 넘기는 방법이 없다`() = flow {
        fun allow(on: Boolean) = control("PUT", "stores/coffee", buildJsonObject { put("capabilities", buildJsonObject { put("handoff", on) }) })
        val ways = { visit.session.capabilities.handoffWays }
        enter()
        assertTrue(ways().isNotEmpty())
        allow(false)
        enter()
        assertTrue(ways().isEmpty())
        // 담은 것이 있어도 매장에 다시 들어가면 지금 설정을 안다
        orders.add("coffee", listOf(AME))
        allow(true)
        enter()
        assertTrue(ways().isNotEmpty())
        assertEquals(1, visit.cart.itemCount)
    }

    @Test
    fun `AC-14e 내기 직전에 매장이 멈추면 결제를 시작하지 않는다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        control("PUT", "stores/coffee", buildJsonObject { put("open", false) })
        assertEquals("STORE_CLOSED", codeOf { orders.pay("coffee", card, visit.cart) })
        assertTrue(api.recentOrders().isEmpty())
        // 주문을 만든 바로 뒤에 멈춰도 같다
        control("PUT", "stores/coffee", buildJsonObject { put("open", true) })
        control("POST", "fail", buildJsonObject {
            put("operationId", "startPayment")
            put("code", "STORE_CLOSED")
        })
        assertEquals("STORE_CLOSED", codeOf { orders.pay("coffee", card, visit.cart) })
        assertFalse(visit.paying)
        assertNull(api.getOrder(checkNotNull(visit.unpaid).orderId).payment)
        assertEquals(1, visit.cart.itemCount)
    }

    @Test
    fun `AC-14f 한 대만 멈추면 앱 주문은 그대로 되고 모두 멈추면 넘기는 방법만 없다`() = flow {
        val card = card()
        val (first, second) = Kiosk() to Kiosk()
        fun pause(kiosk: Kiosk) = control("PUT", "devices/${kiosk.link.deviceId}", buildJsonObject { put("paused", true) })
        pause(first)
        enter()
        assertTrue(visit.session.capabilities.handoffWays.isNotEmpty())
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        scope.launch { orders.follow() }
        orders.handTo("coffee", second.link)
        second.say("claim ${checkNotNull(orders.saved.value.liveHandoff).handoffId}")
        second.say("pay")
        until { s -> s.making.any { it.ticket != null } }

        pause(second)
        enter()
        assertTrue(visit.session.capabilities.handoffWays.isEmpty())
        orders.add("coffee", listOf(AME))
        orders.setFulfillment("coffee", Fulfillment.TAKEOUT)
        val paid = orders.pay("coffee", card, visit.cart)
        assertEquals(PaymentStatus.SUCCEEDED, paid.payment?.status)
    }

    @Test
    fun `AC-15d 따로 쉬는 날에는 다음에 여는 때를 알리고 주문을 받지 않는다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        val now = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))
        val daily = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        control("PUT", "stores/coffee", buildJsonObject {
            putJsonArray("closedDates") { add("${now.toLocalDate()}") }
            putJsonObject("hours") { daily.forEach { day -> putJsonArray(day) { addJsonArray { add("08:00"); add("22:00") } } } }
        })
        val store = api.findStores(null, null).first { it.storeId == "coffee" }
        assertFalse(store.open)
        assertEquals("내일 오전 8시에 열어요", store.closedNote(now))
        assertEquals("STORE_CLOSED", codeOf { orders.enter(store) })
        assertEquals("STORE_CLOSED", codeOf { orders.pay("coffee", card, visit.cart) })
        assertTrue(api.recentOrders().isEmpty())

        // 쉬는 날이 아니면 평소대로 연다. 담아 둔 것도 그대로다
        control("PUT", "stores/coffee", buildJsonObject {
            putJsonArray("closedDates") { add("${now.toLocalDate().plusDays(1)}") }
            put("hours", JsonNull)
        })
        enter()
        assertEquals(1, visit.cart.itemCount)
        assertEquals(PaymentStatus.SUCCEEDED, orders.pay("coffee", card, visit.cart).payment?.status)
    }
}
