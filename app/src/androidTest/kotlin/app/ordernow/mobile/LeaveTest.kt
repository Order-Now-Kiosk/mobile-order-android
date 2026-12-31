package app.ordernow.mobile

import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.Handoff
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.HandoffWay
import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderLine
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.Ticket
import app.ordernow.core.order.popular
import app.ordernow.mobile.ui.AppModel
import app.ordernow.mobile.ui.Screen
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 카드가 하나는 있게 한다 */
fun registerCard(graph: Graph) = runBlocking {
    if (graph.api.listCards() == null) graph.api.finishPhoneLogin(graph.api.startPhoneLogin("01012345678"), graph.connector.dummy!!.smsCode!!)
    if (graph.api.listCards()!!.isEmpty()) graph.api.startCardRegistration()
    withTimeout(20_000) { while (graph.api.listCards()!!.isEmpty()) delay(200) }
}

/** 답을 기다리는 동안 손님이 다른 것을 눌렀을 때. 한 [main] 안의 일은 답이 오기 전에 모두 일어난다 */
@RunWith(AndroidJUnit4::class)
class LeaveTest {
    @get:Rule
    val allowed = allowAll()

    private val graph = ApplicationProvider.getApplicationContext<OrderNowApp>().graph
    private val owner = ViewModelStore()
    private lateinit var m: AppModel
    private val saved get() = graph.orders.saved.value
    private val coffee: Catalog get() = m.menus.getValue("coffee")
    private val pick get() = coffee.popular(emptySet())!!

    @Before
    fun openCoffee() {
        main {
            m = AppModel(graph)
            owner.put("m", m)
        }
        // 화면을 띄우지 않으므로 앱이 앞에 있는 것으로 해 소식을 듣는다
        graph.listeners.value += this
        enter("coffee")
    }

    @After
    fun close() {
        graph.listeners.value -= this
        runBlocking { saved.visits.values.forEach { v -> v.cart.lines.forEach { graph.orders.remove(v.store.storeId, it) } } }
        main { owner.clear() }
    }

    @Test
    fun 담는_동안_첫_화면으로_가면_그대로_둔다() {
        val before = saved.visits.getValue("coffee").cart.itemCount
        main {
            m.openList(coffee.categories.first().categoryId)
            m.put(pick)
            m.go(Screen.HOME)
        }
        settled()
        assertEquals(Screen.HOME, m.screen)
        assertEquals(before + 1, saved.visits.getValue("coffee").cart.itemCount)
    }

    @Test
    fun 앱_그림을_눌러도_위젯처럼_매장부터_확인하고_담은_것은_남는다() {
        main { m.put(pick) }
        settled()
        for ((icon, screen) in listOf(true to Screen.SHOP, false to Screen.HOME)) {
            main {
                m = AppModel(graph)
                owner.put("m", m)
                // 앞의 시험이 낸 주문이 있으면 번호부터 열린다
                graph.orders.update { it.copy(orders = emptyList()) }
                m.start(icon)
            }
            settled()
            assertEquals(screen, m.screen)
        }
        assertEquals(1, saved.visits.getValue("coffee").cart.itemCount)
    }

    @Test
    fun 매장을_바꾸다_돌아오면_보던_매장_그대로다() {
        val burger = store("burger")
        main {
            m.openShops()
            m.openStore(burger)
            m.back()
        }
        settled()
        assertEquals(Screen.HOME, m.screen)
        assertEquals("coffee", m.storeId)
    }

    @Test
    fun 결제를_누르면_결과를_알_때까지_그_화면이다() {
        registerCard(graph)
        fill()
        main { m.payByPhone() }
        until { m.screen == Screen.SURE && !m.working }
        main {
            m.pay(saved.visits.getValue("coffee").cart)
            m.back()
            assertEquals(Screen.SURE, m.screen)
            m.openShops()
            assertEquals(Screen.SURE, m.screen)
            m.pay(saved.visits.getValue("coffee").cart)
        }
        until { m.screen == Screen.TICKET }
        assertFalse("coffee" in saved.visits)
        assertEquals(1, saved.making.count { it.orderId == m.ticketId })
    }

    @Test
    fun 바뀐_QR코드를_읽었으면_새것을_띄운다() {
        fill()
        main { m.startTouch(HandoffWay.QR) }
        until { m.touch?.code != null }
        val old = m.touch!!.code
        runBlocking { graph.orders.add("coffee", pick.lines) }
        main { m.claimed() }
        until { !m.working && m.touch?.code != null && m.touch?.code != old }
        assertEquals(Screen.HANDOFF, m.screen)
        assertTrue(m.message, m.message!!.startsWith("시간이 지났어요."))

        main { m.claimed() }
        until { m.screen == Screen.SENT }
        // 다른 일을 하는 동안 눌러 받지 않았으면 다시 누를 수 있어야 한다
        main {
            m.openCards()
            m.takeBack()
            assertFalse(m.takingBack)
        }
        settled()
        main { m.openOrder(null) }
        assertEquals(Screen.SENT, m.screen)
        main { m.takeBack() }
        until { m.screen == Screen.CART || m.screen == Screen.PAY }
        assertNotEquals(null, saved.visits["coffee"])
    }

    @Test
    fun QR코드를_보이는_동안_키오스크가_내기까지_했으면_번호로_간다() {
        fill()
        main { m.startTouch(HandoffWay.QR) }
        until { m.touch?.code != null }
        val paid = paidOrder("coffee")
        main { graph.orders.update { it.copy(orders = it.orders + paid, visits = it.visits - "coffee") } }
        until { m.screen == Screen.TICKET }
        assertEquals(paid.orderId, m.ticketId)
        main { graph.orders.forget(paid.orderId) }
    }

    @Test
    fun AC_08b_키오스크가_받지_않으면_까닭과_함께_다시_댈_수_있다() {
        fill()
        main {
            m.go(Screen.SENT)
            graph.orders.update { it.withHandoff(handoff(HandoffStatus.DECLINED, "coffee")) }
        }
        // NFC 가 없는 휴대폰이면 결제 방법에서 다시 고른다
        val to = if (HandoffWay.NFC in m.ways) Screen.HANDOFF else Screen.PAY
        until { m.screen == to && m.message != null }
        assertEquals("키오스크에서 받지 못했어요. 고른 메뉴는 그대로 있어요.", m.message)
        assertEquals(1, saved.visits.getValue("coffee").cart.itemCount)
    }

    @Test
    fun 되돌아온_메뉴는_넘겼던_매장에서_연다() {
        fill()
        main { graph.orders.update { it.withVisit("coffee") { v -> v.copy(returned = true) } } }
        enter("burger")
        main { m.put(m.catalog!!.popular(emptySet())!!) }
        until { m.screen == Screen.CART && !m.working }
        main {
            m.go(Screen.SENT)
            graph.orders.update { it.withHandoff(handoff(HandoffStatus.RELEASED, "burger")) }
        }
        until { m.screen == Screen.CART && !m.working }
        assertEquals("burger", m.storeId)
    }

    private fun handoff(status: HandoffStatus, storeId: String) =
        Handoff("hof_${System.nanoTime()}", status, storeId, "3번 키오스크", saved.visits.getValue(storeId).cart)

    private fun paidOrder(storeId: String): Order {
        val line = OrderLine("ame", "아메리카노", quantity = 1, lineAmountWon = 4000)
        return Order(
            "ord_${System.nanoTime()}", storeId, "모은커피 시청점", Fulfillment.TAKEOUT, OrderStatus.ACCEPTED, 1, listOf(line), 4000,
            ticket = Ticket(7), paidAt = "${Instant.now()}",
        )
    }

    /** 하나를 담고 결제 방법 화면까지 간다 */
    private fun fill() {
        main { m.put(pick) }
        until { m.screen == Screen.CART && !m.working }
        main { m.eat(Fulfillment.TAKEOUT) }
        until { m.screen == Screen.PAY && !m.working }
    }

    private fun store(id: String) = runBlocking { graph.api.findStores(null, null) }.first { it.storeId == id }

    private fun enter(id: String) {
        val store = store(id)
        // 앞의 시험에서 끝난 인계가 남아 있으면 그것부터 알린다
        settled()
        main {
            m.openShops()
            m.openStore(store)
        }
        until { m.screen == Screen.HOME && m.storeId == id && !m.working }
    }

    private fun main(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    private fun settled() = until { !m.working }

    private fun until(done: () -> Boolean) = wait {
        var ok = false
        main { ok = done() }
        ok
    }

    /** 숨긴 WebView 가 화면 스레드에서 돌므로 서버에 묻는 일은 [main] 밖에서 한다 */
    private fun wait(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue("20초를 기다려도 안 됐다. 화면은 ${m.screen}, 글은 ${m.message}", System.currentTimeMillis() < end)
            Thread.sleep(50)
        }
    }
}
