package app.ordernow.core.order

import app.ordernow.core.cart
import app.ordernow.core.handoff
import app.ordernow.core.model.Capabilities
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.PaymentStatus
import app.ordernow.core.model.Refund
import app.ordernow.core.model.RefundStatus
import app.ordernow.core.model.Ticket
import app.ordernow.core.model.Selection
import app.ordernow.core.model.Session
import app.ordernow.core.model.Usual
import app.ordernow.core.order
import app.ordernow.core.seed
import app.ordernow.core.store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val AME = mapOf("temp" to listOf("ice"), "size" to listOf("l"))

class PastTest {
    private val coffee = seed("coffee")
    private fun usual(count: Int, itemId: String = "ame", wonThen: Int = 4000) = Usual(Selection(itemId, AME), "아메리카노", emptyList(), count, wonThen, 4000, "OK")

    @Test
    fun `두 번 이상 받아 간 것이 먼저다`() {
        val picks = pastPicks(listOf(usual(5), usual(2, "latte"), usual(1, "cold")), order(), coffee, emptySet())
        assertEquals(listOf("ame", "latte"), picks.map { it.lines.single().itemId })
        assertEquals(4000, picks[0].totalWon)
        assertNull(picks[0].beforeWon)
    }

    @Test
    fun `없으면 마지막 주문 하나`() {
        assertEquals(listOf("ame"), pastPicks(listOf(usual(1, "cold")), order(), coffee, emptySet()).map { it.lines.single().itemId })
        assertEquals(emptyList<Pick>(), pastPicks(emptyList(), null, coffee, emptySet()))
    }

    @Test
    fun `품절이 들어 있거나 이제 팔지 않으면 뺀다`() {
        assertEquals(emptyList<Pick>(), pastPicks(listOf(usual(5)), null, coffee, setOf("item:ame")))
        assertEquals(emptyList<Pick>(), pastPicks(listOf(usual(5)), null, coffee, setOf("option:size:l")))
        assertEquals(emptyList<Pick>(), pastPicks(listOf(usual(5, "gone")), null, coffee, emptySet()))
    }

    @Test
    fun `값이 바뀌었으면 지난번 값도 함께 준다`() {
        val pick = pastPicks(listOf(usual(3, wonThen = 3800)), null, coffee, emptySet()).single()
        assertEquals(4000, pick.totalWon)
        assertEquals(3800, pick.beforeWon)
    }

    @Test
    fun `여러 개를 시켰어도 값이 그대로면 지난번 값을 적지 않는다`() {
        val two = usual(2).copy(selection = Selection("ame", AME, 2))
        for (picks in listOf(pastPicks(listOf(two), null, coffee, emptySet()), pastPicks(listOf(two.copy(count = 1)), null, coffee, emptySet()))) {
            assertEquals(8000, picks.single().totalWon)
            assertNull(picks.single().beforeWon)
        }
    }

    @Test
    fun `많이 찾는 메뉴는 꼭 고를 것까지 채워 담을 수 있다`() {
        for (id in listOf("coffee", "burger", "korean")) {
            val catalog = seed(id)
            val pick = catalog.popular(emptySet())!!
            assertTrue(catalog.categories.first().itemIds.contains(pick.lines.single().itemId))
            assertFalse(catalog.kinds.contains(catalog.categories.first()))
            val next = catalog.popular(setOf("item:${pick.lines.single().itemId}"))
            assertTrue(next!!.lines.single().itemId != pick.lines.single().itemId)
        }
    }
}

class NoticesTest {
    @Test
    fun `나왔을 때 한 번만 알린다`() {
        val ready = order(status = OrderStatus.READY)
        assertEquals(Notice("ord_1", "128번 나왔어요", "카운터로 오세요.", repeat = true), noticeOf(order(), ready))
        assertEquals("2번 창구로 오세요.", noticeOf(order(), order(status = OrderStatus.READY, counter = "2번 창구"))?.body)
        assertNull(noticeOf(ready, ready))
        assertNull(noticeOf(null, order()))
    }

    @Test
    fun `다시 부르면 또 알린다`() {
        val again = noticeOf(order(status = OrderStatus.READY), order(status = OrderStatus.READY, recallCount = 1))
        assertEquals("카운터에서 기다리고 있어요.", again?.body)
        assertEquals(true, again?.repeat)
    }

    @Test
    fun `AC-09i 돈을 돌려준 것이 확인됐을 때만 돌려 드렸다고 한다`() {
        fun words(status: RefundStatus?) = refundWords(order(status = OrderStatus.CANCELLED).copy(refund = status?.let { Refund("ref_1", 4000, it) }))
        assertEquals("낸 돈 4,000원은 돌려 드렸어요.", words(RefundStatus.SUCCEEDED))
        assertEquals("4,000원을 돌려 드려요.", words(RefundStatus.PENDING))
        assertEquals("4,000원을 돌려 드려요.", words(null))
        assertEquals("4,000원을 돌려 드려요. 매장 직원에게 말씀해 주세요.", words(RefundStatus.FAILED))
    }

    @Test
    fun `취소되면 돌려받을 돈을 알린다`() {
        assertEquals("4,000원을 돌려 드려요." to false, noticeOf(order(), order(status = OrderStatus.CANCELLED))?.run { body to repeat })
        assertNull(noticeOf(order(status = OrderStatus.PAYMENT_PENDING, payment = PaymentStatus.FAILED), order(status = OrderStatus.CANCELLED, payment = PaymentStatus.CANCELLED)))
    }
}

class SavedTest {
    private val session = Session("ses_1", "coffee", "crt_1", 3, 1, Capabilities(appPayment = true))
    private val shopping = Saved(store = store(), visits = mapOf("coffee" to Visit(store(), session, cart())))
    private val pending = order(status = OrderStatus.PAYMENT_PENDING, number = null, payment = PaymentStatus.PROCESSING)
    private val paying = shopping.withVisit("coffee") { it.copy(unpaid = pending, sent = Sent("key_1", "card")) }

    @Test
    fun `결제가 끝난 순간 장바구니를 비운다`() {
        val late = order(status = OrderStatus.ACCEPTANCE_PENDING, number = null, revision = 2)
        val paid = paying.withOrder(late)
        assertTrue(paid.visits.isEmpty())
        assertEquals(listOf(late), paid.making)
    }

    @Test
    fun `거절되면 담은 것이 남고 다시 낼 수 있다`() {
        val failed = paying.withOrder(pending.copy(revision = 2, payment = pending.payment!!.copy(status = PaymentStatus.FAILED)))
        val visit = failed.visits.getValue("coffee")
        assertFalse(visit.paying)
        assertEquals(1, visit.cart.lines.size)
    }

    @Test
    fun `결과를 모르면 다시 내지 않게 붙들어 둔다`() {
        val unknown = paying.withOrder(pending.copy(revision = 2, payment = pending.payment!!.copy(status = PaymentStatus.UNKNOWN)))
        assertTrue(unknown.visits.getValue("coffee").paying)
        assertEquals(setOf("coffee"), unknown.waitingStores)
    }

    @Test
    fun `옛 소식은 버린다`() {
        val ready = Saved().withOrder(order(status = OrderStatus.READY, revision = 5))
        assertEquals(ready, ready.withOrder(order(revision = 4)))
    }

    @Test
    fun `받아 간 번호는 늦게 온 소식으로 되살아나지 않는다`() {
        val ready = order(status = OrderStatus.READY, revision = 5)
        val picked = Saved().withOrder(ready).withOrder(order(status = OrderStatus.PICKED_UP, revision = 6))
        assertEquals(picked, picked.withOrder(ready))
        val seen = Saved().withOrder(order(status = OrderStatus.CANCELLED, revision = 6)).without("ord_1")
        assertTrue(seen.orders.isEmpty())
        assertEquals(seen, seen.withOrder(ready))
    }

    @Test
    fun `결제를 보내기 전에 물은 답은 결제 중을 풀지 못한다`() {
        val failed = pending.copy(payment = pending.payment!!.copy(status = PaymentStatus.FAILED))
        for (before in listOf(pending.copy(payment = null), failed)) {
            val sent = shopping.withVisit("coffee") { it.copy(unpaid = before, sent = Sent("key_1", "card")) }
            assertEquals(sent, sent.withOrder(before))
        }
    }

    @Test
    fun `끝난 환불은 늦게 온 앞의 답으로 되돌아가지 않는다`() {
        fun refund(status: RefundStatus, id: String = "ref_1") = order(status = OrderStatus.CANCELLED).copy(refund = Refund(id, 4000, status))
        val failed = Saved().withOrder(refund(RefundStatus.PENDING)).withOrder(refund(RefundStatus.FAILED))
        assertEquals(failed, failed.withOrder(refund(RefundStatus.PENDING)))
        assertEquals(RefundStatus.PENDING, failed.withOrder(refund(RefundStatus.PENDING, "ref_2")).orders.single().refund?.status)
    }

    @Test
    fun `낸 주문의 옛 답은 버린다`() {
        val now = shopping.withVisit("coffee") { it.copy(unpaid = pending.copy(revision = 3), sent = Sent("key_1", "card")) }
        assertEquals(now, now.withOrder(pending.copy(payment = null)))
    }

    @Test
    fun `받아 가면 그 번호만 빠지고 취소된 것은 남는다`() {
        val two = Saved().withOrder(order("ord_1")).withOrder(order("ord_2", number = 129))
        assertEquals(listOf("ord_2"), two.withOrder(order("ord_1", OrderStatus.PICKED_UP, revision = 9)).orders.map { it.orderId })
        val cancelled = two.withOrder(order("ord_1", OrderStatus.CANCELLED, revision = 9))
        assertEquals(2, cancelled.orders.size)
        assertEquals(listOf("ord_2"), cancelled.making.map { it.orderId })
    }

    @Test
    fun `되가져오면 키오스크에서 고친 것까지 돌아오고 매장·포장을 다시 묻지 않는다`() {
        val back = shopping.withHandoff(handoff(HandoffStatus.CLAIMED)).withHandoff(handoff(HandoffStatus.RELEASED, cart = cart(9, Fulfillment.DINE_IN)))
        val visit = back.visits.getValue("coffee")
        assertEquals(9, visit.cart.revision)
        assertTrue(visit.returned)
        assertNull(back.liveHandoff)
    }

    @Test
    fun `끝난 인계는 늦은 소식으로 되살아나지 않는다`() {
        val claimed = shopping.withHandoff(handoff(HandoffStatus.CLAIMED))
        assertEquals(claimed, claimed.withHandoff(handoff(HandoffStatus.PENDING)))
        val back = claimed.withHandoff(handoff(HandoffStatus.RELEASED))
        assertEquals(back, back.withHandoff(handoff(HandoffStatus.CLAIMED)))
        val told = back.withoutHandoff()
        assertNull(told.handoff)
        assertEquals(told, told.withHandoff(handoff(HandoffStatus.CLAIMED)))
        assertEquals("hnd_2", told.withHandoff(handoff(HandoffStatus.PENDING, id = "hnd_2")).liveHandoff?.handoffId)
    }

    @Test
    fun `장바구니는 앞의 버전으로 돌아가지 않는다`() {
        val now = shopping.withVisit("coffee") { it.copy(cart = cart(9)) }
        assertEquals(9, now.withHandoff(handoff(HandoffStatus.RELEASED, cart = cart(7))).visits.getValue("coffee").cart.revision)
    }

    @Test
    fun `넘긴 주문이 결제되면 내 주문이 된다`() {
        val sent = shopping.withHandoff(handoff(HandoffStatus.CLAIMED, "ord_1"))
        val waiting = sent.withOrder(order(status = OrderStatus.PAYMENT_PENDING, number = null, payment = PaymentStatus.AWAITING_CARD))
        assertEquals(PaymentStatus.AWAITING_CARD, waiting.handoffOrder?.payment?.status)
        assertTrue(waiting.orders.isEmpty())
        val done = waiting.withHandoff(handoff(HandoffStatus.COMPLETED, "ord_1")).withOrder(order(revision = 4))
        assertTrue(done.visits.isEmpty())
        assertEquals(128, done.making.single().ticket?.number)
    }

    @Test
    fun `글자 크기는 직접 골랐을 때만 키오스크에 알린다`() {
        assertNull(Saved().textLevel)
        assertEquals(3, Saved(textSize = 2, textSizeChosen = true).textLevel)
    }

    @Test
    fun `매장 밖이면 미리 주문을 받는 매장에서만 휴대폰으로 낸다`() {
        val visit = shopping.visits.getValue("coffee")
        assertTrue(visit.canPayByPhone)
        assertFalse(visit.copy(atStore = false).canPayByPhone)
        assertTrue(visit.copy(atStore = false, session = session.copy(capabilities = Capabilities(appPayment = true, preorder = true))).canPayByPhone)
    }
}

class WidgetFaceTest {
    private fun ready(id: String, number: Int, at: Int) = order(id, OrderStatus.READY, number, readyAt = "2026-12-31T03:0$at:00Z")

    @Test
    fun `주문이 없으면 주문하기 하나다`() {
        assertEquals(WidgetFace.Start("모은커피 시청점 근처예요"), widgetFace(Saved(store = store()), locationAllowed = true))
        assertEquals(WidgetFace.Start("매장을 골라 주세요"), widgetFace(Saved(store = store()), locationAllowed = false))
        assertEquals(WidgetFace.Start("매장을 골라 주세요"), widgetFace(Saved(), locationAllowed = true))
    }

    @Test
    fun `나온 것이 먼저고 둘까지 함께 보인다`() {
        val saved = Saved(orders = listOf(order("a", number = 127), ready("b", 131, 5), ready("c", 128, 1), ready("d", 135, 9)))
        assertEquals(
            WidgetFace.Numbers("c", "모은커피 시청점", listOf(128, 131), "나왔어요. 카운터로 오세요", ready = true, more = 2),
            widgetFace(saved, true),
        )
    }

    @Test
    fun `다른 매장의 번호는 외 몇 건으로만 적는다`() {
        val saved = Saved(orders = listOf(ready("a", 609, 1).copy(storeId = "korean", storeLabel = "모은밥상 종로점"), ready("b", 101, 2)))
        val face = widgetFace(saved, true) as WidgetFace.Numbers
        assertEquals("모은밥상 종로점", face.place)
        assertEquals(listOf(609), face.numbers)
        assertEquals(1, face.more)
    }

    @Test
    fun `받는 곳이 다르면 함께 적지 않는다`() {
        val saved = Saved(orders = listOf(ready("a", 127, 1).copy(ticket = Ticket(127, "1번 창구")), ready("b", 128, 2).copy(ticket = Ticket(128, "2번 창구"))))
        val face = widgetFace(saved, true) as WidgetFace.Numbers
        assertEquals(listOf(127), face.numbers)
        assertEquals("나왔어요. 1번 창구로 오세요", face.note)
        assertEquals(1, face.more)
    }

    @Test
    fun `결제 중이 만드는 것보다 급하다`() {
        val saved = Saved(store = store(), orders = listOf(order()), handoff = handoff(HandoffStatus.CLAIMED))
        assertEquals(WidgetFace.Waiting(null, "모은커피 시청점", "4,000원", "키오스크에서 결제 중이에요", more = 1), widgetFace(saved, true))
        assertEquals(listOf(128), (widgetFace(saved.copy(handoff = null), true) as WidgetFace.Numbers).numbers)
    }

    @Test
    fun `번호가 아직 없으면 결제됨`() {
        val saved = Saved(orders = listOf(order(status = OrderStatus.ACCEPTANCE_PENDING, number = null)))
        assertEquals("결제됨", (widgetFace(saved, true) as WidgetFace.Waiting).big)
    }
}
