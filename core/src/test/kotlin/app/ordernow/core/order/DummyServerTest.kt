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
import app.ordernow.core.model.Selection
import app.ordernow.core.net.ApiClient
import app.ordernow.core.net.ApiException
import app.ordernow.core.net.Contract
import app.ordernow.core.net.EventStream
import app.ordernow.core.net.Request
import app.ordernow.core.net.newId
import app.ordernow.core.nfc.KioskLink
import app.ordernow.core.place.Place
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
        val paid = orders.pay("coffee", card, visit.cart.totalWon)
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
    fun `결제 도중에 앱이 꺼져도 다시 켜면 결과를 안다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        val paying = scope.launch { orders.pay("coffee", card, visit.cart.totalWon) }
        until { it.visits["coffee"]?.paying == true }
        delay(200)
        paying.cancel()
        open()
        assertTrue(visit.paying)
        orders.awaitPayment(checkNotNull(visit.unpaid))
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
        val problem = runCatching { orders.pay("coffee", bad, visit.cart.totalWon) }.exceptionOrNull() as ApiException
        assertEquals("이 카드로는 결제가 안 됐어요. 돈은 나가지 않았어요.", problem.message)
        assertEquals(1, visit.cart.itemCount)
        assertFalse(visit.paying)
        orders.pay("coffee", good, visit.cart.totalWon)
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
        assertTrue(runCatching { orders.pay("coffee", bad, visit.cart.totalWon) }.isFailure)
        orders.setQuantity("coffee", visit.cart.lines.single(), +1)
        assertNull(visit.unpaid)
        assertEquals(8000, orders.pay("coffee", good, visit.cart.totalWon).totalWon)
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
        orders.showCode("coffee")
        val code = orders.handoffCode("coffee")
        assertTrue(code.qrText.matches(Regex("ON1/coffee/[A-Za-z0-9_-]{22}")))
        control("POST", "handoffs/claimed", buildJsonObject { put("code", code.code) })
        until { it.liveHandoff?.status == HandoffStatus.CLAIMED }
        orders.showCode(null)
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
        orders.showCode("coffee")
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
    fun `앱이 꺼진 사이에 나온 주문을 켜자마자 맞춘다`() = flow {
        val card = card()
        enter()
        orders.add("coffee", listOf(AME))
        control("PUT", "control", buildJsonObject { put("pickupMs", 60_000) })
        orders.pay("coffee", card, visit.cart.totalWon)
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
        orders.pay("coffee", card, visit.cart.totalWon)
        assertTrue(orders.saved.value.visits.isEmpty())
        assertEquals("coffee", orders.catalog("coffee").storeId)
        orders.add("coffee", listOf(AME))
        assertEquals(1, visit.cart.itemCount)
    }
}
