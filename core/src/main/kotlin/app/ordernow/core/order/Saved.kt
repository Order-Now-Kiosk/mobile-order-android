package app.ordernow.core.order

import app.ordernow.core.model.Cart
import app.ordernow.core.model.CartLine
import app.ordernow.core.model.Handoff
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.LineDiff
import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.Payment
import app.ordernow.core.model.PaymentStatus
import app.ordernow.core.model.Refund
import app.ordernow.core.model.RefundStatus
import app.ordernow.core.model.Session
import app.ordernow.core.model.StoreSummary
import kotlinx.serialization.Serializable

/** 앱에서 보낸 결제. 답을 못 들었으면 같은 키와 카드로 다시 보내 확인한다. 그래서 두 번 나가지 않는다 */
@Serializable
data class Sent(val key: String, val paymentMethodId: String)

/** 매장 하나에서 고르는 동안. 매장마다 따로라서 다른 매장에 갔다 와도 담은 것이 남아 있다 */
@Serializable
data class Visit(
    val store: StoreSummary,
    val session: Session,
    val cart: Cart,
    /** 매장 안에서 시작했다. 밖이면 미리 주문을 받는 매장에서만 휴대폰으로 낼 수 있다 */
    val atStore: Boolean = true,
    /** 키오스크에서 돌아온 주문. 매장·포장을 다시 묻지 않는다 */
    val returned: Boolean = false,
    /** 세션이나 메뉴판이 바뀌어 새 장바구니에 못 담은 줄. 손님이 바꾸거나 뺄 때까지 보이고, 그 전에는 주문하지 않는다 */
    val lost: List<CartLine> = emptyList(),
    /** 값이 바뀐 줄. 손님이 그 줄을 고칠 때까지 앞뒤 값을 보인다 */
    val diffs: List<LineDiff> = emptyList(),
    /** QR코드를 보였거나 대 놓고 답을 못 들었다. 이때까지는 키오스크가 받을 수 있어서 화면을 떠나도 듣는다 */
    val offeredUntil: Long? = null,
    /** 앱에서 내려고 만든, 아직 돈을 내지 않은 주문 */
    val unpaid: Order? = null,
    /** 보냈는데 결과를 아직 모르는 결제 */
    val sent: Sent? = null,
) {
    /** 결과를 알 때까지 다시 내게 하지 않는다 */
    val paying get() = sent != null || unpaid?.payment.waiting

    val canPayByPhone get() = session.capabilities.appPayment && (atStore || session.capabilities.preorder)

    val lines get() = cart.newestFirst + lost
    val count get() = lines.sumOf { it.quantity }

    /** 손님이 고친 장바구니. 고친 줄에는 값이 바뀌었다는 말을 더 하지 않는다 */
    fun edited(fresh: Cart) = copy(cart = fresh, diffs = diffs.filter { d -> d.lineId?.let { cart.line(it) == fresh.line(it) } == true })

    private fun Cart.line(id: String) = lines.find { it.lineId == id }

    /** 인계에 딸려 온 장바구니. 가진 것보다 앞의 것이면 그대로 둔다 */
    fun withCart(fresh: Cart) = if (fresh.cartId != cart.cartId || fresh.revision < cart.revision) this else copy(cart = fresh)
}

private const val CLOSED_KEPT = 20

/** 앱을 껐다 켜도 남는 것. 위치와 품절은 넣지 않는다 */
@Serializable
data class Saved(
    /** 마지막에 확인한 매장 */
    val store: StoreSummary? = null,
    val visits: Map<String, Visit> = emptyMap(),
    /** 돈을 낸 내 주문. 받아 가면 빠지고, 취소된 것은 손님이 볼 때까지 남는다 */
    val orders: List<Order> = emptyList(),
    val handoff: Handoff? = null,
    /** 넘긴 메뉴로 키오스크가 만든 주문 */
    val handoffOrder: Order? = null,
    /** 끝나서 지운 주문과 인계의 번호. 늦게 온 앞의 소식이 되살리지 못하게 한다 */
    val closed: List<String> = emptyList(),
    /** 0 보통, 1 크게, 2 아주 크게. 처음은 크게다 */
    val textSize: Int = 1,
    /** 손님이 직접 골랐을 때만 키오스크에도 크기를 넘긴다 */
    val textSizeChosen: Boolean = false,
) {
    val making get() = orders.filter { !it.done }
    val liveHandoff get() = handoff?.takeIf { it.live }

    /** 1 보통, 2 크게, 3 아주 크게 */
    val textLevel get() = if (textSizeChosen) textSize + 1 else null

    /** 끝나지 않은 주문이나 인계가 있어 소식을 들어야 하는 매장 */
    val waitingStores: Set<String>
        get() = making.map { it.storeId }.toSet() + listOfNotNull(liveHandoff?.storeId) + visits.filterValues { it.paying }.keys

    /** 앱을 보는 동안에는 돌려받을 돈과 키오스크가 받았을지 모르는 메뉴까지 듣는다. 이것 때문에 화면을 끈 뒤에도 돌지는 않는다 */
    val followedStores: Set<String>
        get() = waitingStores + orders.filter { it.refunding }.map { it.storeId } + visits.filterValues { it.offeredUntil != null }.keys

    fun withVisit(storeId: String, change: (Visit) -> Visit): Saved {
        val visit = visits[storeId] ?: return this
        return copy(visits = visits + (storeId to change(visit)))
    }

    private fun close(id: String) = copy(closed = (closed - id + id).takeLast(CLOSED_KEPT))

    /** 서버에서 새로 읽은 주문을 넣는다. 가진 것보다 옛것이면 버린다 */
    fun withOrder(order: Order): Saved {
        val visit = visits[order.storeId]
        val unpaid = visit?.unpaid?.takeIf { it.orderId == order.orderId }
        val known = orders.find { it.orderId == order.orderId } ?: handoffOrder?.takeIf { it.orderId == order.orderId } ?: unpaid
        if (order.orderId in closed || known != null && (order.revision < known.revision || order.refund.before(known.refund))) return this
        val mineOnKiosk = handoff?.currentOrderId == order.orderId
        val next = if (mineOnKiosk) copy(handoffOrder = order) else this
        if (!order.paid) {
            if (visit == null || unpaid == null) return next
            // 결제를 보내기 전의 모습 그대로면 아직 결과가 아니다
            val unanswered = !order.done && (order.payment == unpaid.payment || order.payment.waiting)
            return next.withVisit(order.storeId) { it.copy(unpaid = order.takeIf { o -> !o.done }, sent = it.sent.takeIf { unanswered }) }
        }
        // 돈이 나간 순간 장바구니를 비운다. 번호가 늦어도 다시 결제할 것이 남지 않는다
        val spent = if (mineOnKiosk || unpaid != null) next.copy(visits = visits - order.storeId) else next
        return if (order.status == OrderStatus.PICKED_UP) spent.without(order.orderId)
        else spent.copy(orders = (orders.filter { it.orderId != order.orderId } + order).sortedBy { it.paidAt })
    }

    /** 다 끝난 주문을 지운다 */
    fun without(orderId: String) = close(orderId).copy(
        orders = orders.filter { it.orderId != orderId },
        visits = visits.mapValues { (_, v) -> if (v.unpaid?.orderId == orderId) v.copy(unpaid = null, sent = null) else v },
    )

    fun withHandoff(fresh: Handoff): Saved {
        val known = handoff?.takeIf { it.handoffId == fresh.handoffId }
        if (fresh.handoffId in closed || known != null && fresh.status.step < known.status.step) return this
        val next = (if (known == null) withoutHandoff() else this)
            .copy(handoff = fresh, handoffOrder = handoffOrder?.takeIf { it.orderId == fresh.currentOrderId })
        return when (fresh.status) {
            HandoffStatus.COMPLETED -> next.copy(visits = visits - fresh.storeId)
            HandoffStatus.PENDING, HandoffStatus.CLAIMED -> next.withVisit(fresh.storeId) { it.withCart(fresh.cart).copy(offeredUntil = null) }
            // 키오스크에서 고친 내용까지 돌아온다
            HandoffStatus.RELEASED -> next.withVisit(fresh.storeId) { it.withCart(fresh.cart).copy(returned = fresh.cart.fulfillment != null) }
            HandoffStatus.DECLINED, HandoffStatus.EXPIRED, HandoffStatus.CANCELLED -> next
        }
    }

    fun withoutHandoff() = (handoff?.let { close(it.handoffId) } ?: this).copy(handoff = null, handoffOrder = null)
}

private val HandoffStatus.step get() = when (this) {
    HandoffStatus.PENDING -> 0
    HandoffStatus.CLAIMED -> 1
    else -> 2
}

/** 환불의 결과를 이미 아는데 그 앞의 답이 왔다 */
private fun Refund?.before(known: Refund?) =
    known != null && known.status != RefundStatus.PENDING && (this == null || refundId == known.refundId && status == RefundStatus.PENDING)

/** 결제를 보냈는데 아직 결과가 없다 */
val Payment?.waiting get() = this?.status == PaymentStatus.PROCESSING || this?.status == PaymentStatus.UNKNOWN
