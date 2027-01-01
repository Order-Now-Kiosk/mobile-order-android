package app.ordernow.mobile

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.LineDiff
import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.Selection
import app.ordernow.core.net.Request
import app.ordernow.core.net.newId
import app.ordernow.core.order.Pick
import app.ordernow.core.place.closedNote
import app.ordernow.mobile.store.KeystoreVault
import app.ordernow.mobile.ui.App
import app.ordernow.mobile.ui.AppModel
import app.ordernow.mobile.ui.CardFlow
import app.ordernow.mobile.ui.Screen
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val AME = "아메리카노, 차갑게, 큰 컵"

/** 매장이 정한 것이 바뀌었을 때 손님이 보는 화면. 더미 서버를 고쳐 가며 보고, 끝나면 되돌린다 */
@RunWith(AndroidJUnit4::class)
class RuleTest {
    @get:Rule(order = 0)
    val allowed = allowAll()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val graph = ApplicationProvider.getApplicationContext<OrderNowApp>().graph
    private val owner = ViewModelStore()
    private lateinit var m: AppModel
    private val coffee: Catalog get() = m.menus.getValue("coffee")
    private val cart get() = graph.orders.saved.value.visits.getValue("coffee").cart
    private val ame = Pick(listOf(Selection("ame", mapOf("temp" to listOf("ice"), "size" to listOf("l")))), 0)

    @Before
    fun openCoffee() {
        reset()
        rule.runOnUiThread {
            m = AppModel(graph)
            owner.put("m", m)
        }
        rule.setContent { App(m) }
        until { m.shops != null && !m.working }
        openStore()
    }

    @After
    fun reset() {
        store {
            put("open", true)
            putJsonArray("closedDates") {}
            put("hours", JsonNull)
        }
        store { putJsonObject("capabilities") { put("handoff", true) } }
        soldOut(false)
        dummy("stock/coffee/option:extra:shot") { put("soldOut", false) }
        runBlocking { graph.orders.saved.value.visits.values.forEach { v -> v.lines.forEach { graph.orders.remove(v.store.storeId, it) } } }
        if (::m.isInitialized) rule.runOnUiThread { owner.clear() }
    }

    @Test
    fun 한_번에_하나만_파는_메뉴는_하나_더를_누를_수_없다() {
        rule.runOnUiThread { m.menus["coffee"] = coffee.copy(items = coffee.items.map { if (it.itemId == "ame") it.copy(maxQuantity = 1) else it }) }
        go(Screen.ITEM) { m.openItem(coffee.item("ame")!!) }
        rule.onNodeWithContentDescription("하나 더").performScrollTo().assertIsNotEnabled()
        rule.runOnUiThread { m.changeQuantity(+1) }
        assertEquals(1, m.draft!!.quantity)
        go(Screen.CART) { m.put(ame) }
        rule.onNodeWithContentDescription("$AME 하나 더").performScrollTo().assertIsNotEnabled()
        assertEquals(1, cart.itemCount)
    }

    @Test
    fun AC_12b_담은_뒤에_다_팔리면_그_줄에_적고_주문하기를_막는다() {
        go(Screen.CART) { m.put(ame) }
        for (what in listOf("하나 더", "하나 빼기", "바꾸기", "빼기")) rule.onNodeWithContentDescription("$AME $what").assertExists()
        rule.onNodeWithContentDescription("$AME 하나 더").performScrollTo().assertIsEnabled()
        soldOut(true)
        openStore()
        go(Screen.CART) { m.go(Screen.CART) }
        rule.onNodeWithText("방금 다 팔렸어요. 빼 주세요").performScrollTo().assertIsDisplayed()
        settle()
        rule.onNodeWithText("1개 주문하기").performClick()
        rule.onNodeWithText("다 팔린 것을 먼저 바꾸거나 빼 주세요.").assertExists()
        assertEquals(Screen.CART, m.screen)
    }

    @Test
    fun AC_12b_결제를_누르기_직전에_다_팔려도_담은_메뉴로_돌아가_알린다() {
        toSure()
        soldOut(true)
        go(Screen.CART) { m.pay(cart) }
        rule.onNodeWithText("방금 다 팔렸어요. 빼 주세요").performScrollTo().assertIsDisplayed()
        assertTrue(graph.orders.saved.value.making.none { it.storeId == "coffee" && it.orderId == m.ticketId })
    }

    @Test
    fun 담은_뒤에_다_팔린_추가는_눌러서_뺄_수_있다() {
        go(Screen.CART) { m.put(Pick(listOf(Selection("ame", ame.lines.single().options + ("extra" to listOf("shot")))), 0)) }
        dummy("stock/coffee/option:extra:shot") { put("soldOut", true) }
        openStore()
        go(Screen.CART) { m.go(Screen.CART) }
        go(Screen.ITEM) { m.edit(cart.lines.single()) }
        settle()
        rule.onNodeWithText(coffee.groups.first { it.groupId == "extra" }.options.first { it.optionId == "shot" }.easyName).performScrollTo().performClick()
        assertEquals(null, m.draft!!.options["extra"])
        go(Screen.CART) { m.putDraft() }
        assertEquals(null, cart.lines.single().options["extra"])
        assertTrue(cart.lines.none { it.soldOut })
    }

    @Test
    fun 못_담은_줄은_까닭과_함께_보이고_빼기_전에는_주문하지_않는다() {
        go(Screen.CART) { m.put(ame) }
        val line = cart.lines.single()
        rule.runOnUiThread {
            m.menus["coffee"] = coffee.copy(items = coffee.items.filter { it.itemId != "latte" })
            graph.orders.update { s ->
                s.withVisit("coffee") {
                    it.copy(
                        lost = listOf(line.copy(lineId = "lin_lost", itemId = "latte", easyName = "라떼", soldOut = true)),
                        diffs = listOf(LineDiff(line.lineId, line.itemId, "PRICE_CHANGED", 3500, line.lineAmountWon)),
                    )
                }
            }
        }
        rule.onNodeWithText("이제 팔지 않는 메뉴예요. 빼 주세요").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("값이 3,500원에서 4,000원으로 바뀌었어요").performScrollTo().assertIsDisplayed()
        rule.runOnUiThread { m.order() }
        assertEquals(Screen.CART, m.screen)
        rule.runOnUiThread { m.remove(graph.orders.saved.value.visits.getValue("coffee").lost.single()) }
        go(Screen.WHERE) { m.order() }
    }

    @Test
    fun PR_14_매장이_휴대폰_주문_받기를_끄면_카드로_낼게요가_없다() {
        go(Screen.CART) { m.put(ame) }
        go(Screen.PAY) { m.eat(Fulfillment.TAKEOUT) }
        rule.onNodeWithText("매장에서 카드로 낼게요").assertExists()
        store { putJsonObject("capabilities") { put("handoff", false) } }
        openStore()
        go(Screen.PAY) { m.eat(Fulfillment.TAKEOUT) }
        assertEquals(0, rule.onAllNodesWithText("매장에서 카드로 낼게요").fetchSemanticsNodes().size)
        rule.onNodeWithText("휴대폰으로 낼게요").assertExists()
    }

    @Test
    fun AC_15d_따로_쉬는_날이면_매장_목록에_여는_때를_적고_들어가지_않는다() {
        val seoul = ZoneId.of("Asia/Seoul")
        store {
            putJsonArray("closedDates") { add("${LocalDate.now(seoul)}") }
            putJsonObject("hours") { listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun").forEach { day -> putJsonArray(day) { addJsonArray { add("08:00"); add("22:00") } } } }
        }
        val opens = runBlocking { graph.api.findStores(null, null) }.first { it.storeId == "coffee" }.closedNote(ZonedDateTime.now())
        rule.runOnUiThread { m.openShops() }
        until { m.screen == Screen.SHOP && m.shops != null && !m.working }
        assertTrue(rule.onAllNodesWithText(opens, substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, rule.onAllNodesWithText("네, 여기서 할게요").fetchSemanticsNodes().size)
        val coffee = m.shops!!.run { others + listOfNotNull(nearest) }.first { it.storeId == "coffee" }
        rule.runOnUiThread { m.openStore(coffee) }
        until { m.screen == Screen.SHOP && m.shops != null && !m.working && m.message != null }
        assertEquals("지금은 주문을 받지 않아요.", m.message)
    }

    @Test
    fun AC_14e_내기_직전에_매장이_닫히면_결제하지_않고_매장을_다시_고른다() {
        toSure()
        store { put("open", false) }
        val before = runBlocking { graph.api.recentOrders().size }
        rule.runOnUiThread { m.pay(cart) }
        until { m.screen == Screen.SHOP && m.shops != null && !m.working }
        rule.onNodeWithText("지금은 주문을 받지 않아요.").assertExists()
        assertEquals(before, runBlocking { graph.api.recentOrders().size })
        assertNull(graph.orders.saved.value.visits.getValue("coffee").unpaid)
        assertEquals(1, cart.itemCount)
    }

    @Test
    fun AC_10g_나온_뒤에만_수령했어요를_누를_수_있고_누르면_주문이_끝난다() {
        val order = pay()
        rule.onNodeWithText("만들고 있어요").assertExists()
        assertEquals(0, rule.onAllNodesWithText("수령했어요").fetchSemanticsNodes().size)
        send("POST", "/__dummy/orders/${order.orderId}/advance", null) {}
        until { rule.onAllNodesWithText("수령했어요").fetchSemanticsNodes().isNotEmpty() }
        // 알림은 앱을 보고 있어도 온다. 번호표를 만지면 멈춘다
        assertTrue(graph.ringer.on)
        Thread.sleep(900)
        rule.onNodeWithText("수령했어요").assertIsDisplayed().performClick()
        until { m.screen == Screen.HOME && !m.working }
        rule.onNodeWithText("맛있게 드세요.").assertIsDisplayed()
        assertTrue(graph.orders.saved.value.orders.none { it.orderId == order.orderId })
        assertEquals(OrderStatus.PICKED_UP, runBlocking { graph.api.getOrder(order.orderId) }.status)
        until { !graph.ringer.on }
    }

    @Test
    fun AC_09i_돈을_돌려준_뒤에만_돌려_드렸다고_적는다() {
        val order = pay()
        val manager = login("01000000000")
        send("POST", "/v1/orders/${order.orderId}/refunds", manager) {
            put("attemptId", order.payment!!.attemptId)
            put("amountWon", order.totalWon)
            put("reason", "OTHER")
            put("pin", "000000")
        }
        until { rule.onAllNodesWithText("4,000원을 돌려 드려요.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("낸 돈").assertExists()
        until { rule.onAllNodesWithText("낸 돈 4,000원은 돌려 드렸어요.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("돌려 드린 돈").assertExists()
        go(Screen.HOME) { m.leaveTicket() }
        assertTrue(graph.orders.saved.value.orders.none { it.orderId == order.orderId })
    }

    @Test
    fun 로그인이_풀리면_번호를_다시_확인하고_주문을_이어_본다() {
        val order = pay()
        // 새로 받은 토큰까지 쓴 뒤에 처음 것이 또 오면 서버가 그 로그인을 끊는다
        val vault = KeystoreVault(ApplicationProvider.getApplicationContext(), graph.server)
        val used = vault.load()!!.refreshToken
        val next = send("POST", "/v1/auth/refresh", null) { put("refreshToken", used) }.getValue("refreshToken").jsonPrimitive.content
        for (token in listOf(next, used)) runBlocking { graph.connector.connect().send(Request("POST", "/v1/auth/refresh", client, buildJsonObject { put("refreshToken", token) })) }
        runBlocking { graph.orders.sync() }
        rule.onNodeWithText("로그인이 풀려서 새 소식을 못 받고 있어요. 번호판을 봐 주세요.").assertExists()
        assertTrue(graph.orders.saved.value.making.any { it.orderId == order.orderId })
        go(Screen.CARD) { m.signIn() }
        rule.runOnUiThread { m.cardFlow.sendCode("01012345678") }
        until { m.cardFlow.step == CardFlow.Step.CODE && !m.working }
        go(Screen.TICKET) { m.cardFlow.checkCode(m.cardFlow.practiceCode!!) }
        assertEquals(0, rule.onAllNodesWithText("휴대폰 번호 확인하기").fetchSemanticsNodes().size)
        assertEquals(order.ticket, runBlocking { graph.api.getOrder(order.orderId) }.ticket)
    }

    /** 휴대폰으로 내고 번호를 받는다 */
    private fun pay(): Order {
        toSure()
        go(Screen.TICKET) { m.pay(cart) }
        until { m.order?.ticket != null }
        return m.order!!
    }

    private val AppModel.order get() = graph.orders.saved.value.orders.find { it.orderId == ticketId }

    private val client = mapOf("x-client" to "manager/1.0.0")

    private fun send(method: String, path: String, token: String?, body: JsonObjectBuilder.() -> Unit) = runBlocking {
        val headers = client + ("idempotency-key" to newId("key")) + if (token == null) emptyMap() else mapOf("authorization" to "Bearer $token")
        val answer = graph.connector.connect().send(Request(method, path, headers, buildJsonObject(body)))
        assertTrue("$path ${answer.status} ${answer.body}", answer.status in 200..299)
        answer.body!!.jsonObject
    }

    /** 점주로 들어간 토큰 */
    private fun login(phone: String): String {
        val challenge = send("POST", "/v1/auth/phone", null) { put("phone", phone) }.getValue("challengeId")
        val login = send("POST", "/v1/auth/phone/verify", null) {
            put("challengeId", challenge)
            put("code", graph.connector.dummy!!.smsCode!!)
        }
        return login.getValue("tokens").jsonObject.getValue("accessToken").jsonPrimitive.content
    }

    private fun toSure() {
        registerCard(graph)
        go(Screen.CART) { m.put(ame) }
        go(Screen.PAY) { m.eat(Fulfillment.TAKEOUT) }
        go(Screen.SURE) { m.payByPhone() }
    }

    private fun openStore() {
        val store = runBlocking { graph.api.findStores(null, null) }.first { it.storeId == "coffee" }
        go(Screen.HOME) { m.openStore(store) }
    }

    private fun store(body: JsonObjectBuilder.() -> Unit) = dummy("stores/coffee", body)

    private fun soldOut(on: Boolean) = dummy("stock/coffee/item:ame") { put("soldOut", on) }

    private fun dummy(path: String, body: JsonObjectBuilder.() -> Unit) = runBlocking {
        val answer = graph.connector.connect().send(Request("PUT", "/__dummy/$path", body = buildJsonObject(body)))
        assertTrue("$path ${answer.status} ${answer.body}", answer.status in 200..299)
    }

    /** 화면이 막 바뀐 동안에는 앱이 누름을 받지 않는다 */
    private fun settle() = Thread.sleep(900)

    private fun until(done: () -> Boolean) = rule.waitUntil(20_000, done)

    private fun go(to: Screen, step: () -> Unit) {
        until { !m.working }
        rule.runOnUiThread(step)
        until { m.screen == to && !m.working }
    }
}
