package app.ordernow.core.order

import app.ordernow.core.model.Cart
import app.ordernow.core.model.Handoff
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.PaymentStatus
import app.ordernow.core.model.Session
import app.ordernow.core.model.StoreSummary
import kotlinx.serialization.Serializable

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
    /** 앱에서 내려고 만든, 아직 돈을 내지 않은 주문 */
    val unpaid: Order? = null,
    /** 결제를 보냈고 결과를 아직 모른다. 다시 내게 하지 않는다 */
    val paying: Boolean = false,
) {
    val canPayByPhone get() = session.capabilities.appPayment && (atStore || session.capabilities.preorder)
}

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

    fun withVisit(storeId: String, change: (Visit) -> Visit): Saved {
        val visit = visits[storeId] ?: return this
        return copy(visits = visits + (storeId to change(visit)))
    }

    /** 서버에서 새로 읽은 주문을 넣는다. 가진 것보다 옛것이면 버린다 */
    fun withOrder(order: Order): Saved {
        val known = orders.find { it.orderId == order.orderId } ?: handoffOrder?.takeIf { it.orderId == order.orderId }
        if (known != null && order.revision < known.revision) return this
        val mineOnKiosk = handoff?.currentOrderId == order.orderId
        val next = if (mineOnKiosk) copy(handoffOrder = order) else this
        val visit = visits[order.storeId]
        if (!order.paid) {
            if (visit?.unpaid?.orderId != order.orderId) return next
            val waiting = order.payment?.status == PaymentStatus.PROCESSING || order.payment?.status == PaymentStatus.UNKNOWN
            return next.withVisit(order.storeId) { it.copy(unpaid = order.takeIf { o -> !o.done }, paying = waiting) }
        }
        // 돈이 나간 순간 장바구니를 비운다. 번호가 늦어도 다시 결제할 것이 남지 않는다
        val spent = mineOnKiosk || visit?.unpaid?.orderId == order.orderId
        val rest = orders.filter { it.orderId != order.orderId }
        return next.copy(
            visits = if (spent) visits - order.storeId else visits,
            orders = if (order.status == OrderStatus.PICKED_UP) rest else (rest + order).sortedBy { it.paidAt },
        )
    }

    fun withHandoff(fresh: Handoff): Saved {
        val next = copy(handoff = fresh, handoffOrder = handoffOrder?.takeIf { it.orderId == fresh.currentOrderId })
        return when (fresh.status) {
            HandoffStatus.COMPLETED -> next.copy(visits = visits - fresh.storeId)
            HandoffStatus.PENDING, HandoffStatus.CLAIMED -> next.withVisit(fresh.storeId) { it.copy(cart = fresh.cart) }
            // 키오스크에서 고친 내용까지 돌아온다
            HandoffStatus.RELEASED -> next.withVisit(fresh.storeId) { it.copy(cart = fresh.cart, returned = fresh.cart.fulfillment != null) }
            HandoffStatus.DECLINED, HandoffStatus.EXPIRED, HandoffStatus.CANCELLED -> next
        }
    }
}
