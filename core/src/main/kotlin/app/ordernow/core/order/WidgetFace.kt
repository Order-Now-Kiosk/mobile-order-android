package app.ordernow.core.order

import app.ordernow.core.model.OrderStatus
import app.ordernow.core.text.toward
import app.ordernow.core.text.won

/** 위젯에 보일 것 하나. 급한 것 하나만 보이고 나머지는 ‘외 1건’으로 적는다 */
sealed interface WidgetFace {
    /** 주문이 없다. 전체가 ‘주문하기’ 하나다 */
    data class Start(val place: String) : WidgetFace
    data class Numbers(val orderId: String, val place: String, val numbers: List<Int>, val note: String, val ready: Boolean, val more: Int) : WidgetFace
    /** 번호가 아직 없다: 키오스크에서 결제 중이거나 매장이 받는 중 */
    data class Waiting(val orderId: String?, val place: String, val big: String, val note: String, val more: Int) : WidgetFace
}

/** 나옴 → 키오스크에서 결제 중 → 번호를 기다림 → 만드는 중 순서로 급하다 */
fun widgetFace(saved: Saved, locationAllowed: Boolean): WidgetFace {
    val orders = saved.making
    val ready = orders.filter { it.status == OrderStatus.READY }.sortedBy { it.readyAt }
    // 받으러 갈 곳이 한 군데로 적히므로 같은 매장의 같은 곳에서 받을 번호만 함께 보인다
    val together = ready.filter { it.storeId == ready.first().storeId && it.counter == ready.first().counter }.take(2)
    val handoff = saved.liveHandoff
    val late = orders.find { it.status == OrderStatus.ACCEPTANCE_PENDING }
    val making = orders.find { it.status == OrderStatus.ACCEPTED }
    return when {
        ready.isNotEmpty() -> WidgetFace.Numbers(
            ready.first().orderId, ready.first().storeLabel, together.mapNotNull { it.ticket?.number },
            "나왔어요. ${toward(ready.first().counter)} 오세요", ready = true, more = orders.size - together.size,
        )
        handoff != null -> WidgetFace.Waiting(
            null, saved.visits[handoff.storeId]?.store?.label ?: saved.store?.label.orEmpty(),
            won(saved.handoffOrder?.totalWon ?: handoff.cart.totalWon), "키오스크에서 결제 중이에요", more = orders.size,
        )
        late != null -> WidgetFace.Waiting(late.orderId, late.storeLabel, "결제됨", "번호를 기다리고 있어요", more = orders.size - 1)
        making != null -> WidgetFace.Numbers(
            making.orderId, making.storeLabel, listOfNotNull(making.ticket?.number), "만들고 있어요", ready = false, more = orders.size - 1,
        )
        else -> WidgetFace.Start(saved.store?.takeIf { locationAllowed }?.let { "${it.label} 근처예요" } ?: "매장을 골라 주세요")
    }
}
