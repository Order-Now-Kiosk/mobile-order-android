package app.ordernow.core.order

import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.RefundStatus
import app.ordernow.core.text.toward
import app.ordernow.core.text.won

/** 휴대폰을 울리는 알림. 문구는 계약 events.json 의 push.messages 와 같다. [repeat] 이면 손님이 볼 때까지 되풀이해 울린다 */
data class Notice(val orderId: String, val title: String, val body: String, val repeat: Boolean = false)

/** 주문이 [before] 에서 [after] 로 바뀌었을 때 낼 알림. 같은 소식이 두 번 와도 한 번만 낸다 */
fun noticeOf(before: Order?, after: Order): Notice? = when {
    after.status == OrderStatus.READY && before?.status != OrderStatus.READY -> ready(after)
    after.status == OrderStatus.READY && after.recallCount > (before?.recallCount ?: 0) ->
        ready(after).copy(body = "${after.counter}에서 기다리고 있어요.")
    after.status == OrderStatus.CANCELLED && after.paid && before != null && before.status != OrderStatus.CANCELLED ->
        Notice(after.orderId, "주문이 취소됐어요", "${won(after.totalWon)}을 돌려 드려요.")
    else -> null
}

/** 취소된 주문의 돈이 어떻게 됐는지 */
fun refundWords(o: Order) = when (o.refund?.status) {
    RefundStatus.SUCCEEDED -> "낸 돈 ${won(o.refund.amountWon)}은 돌려 드렸어요."
    RefundStatus.FAILED -> "${won(o.refund.amountWon)}을 돌려 드려요. 매장 직원에게 말씀해 주세요."
    RefundStatus.PENDING, null -> "${won(o.totalWon)}을 돌려 드려요."
}

private fun ready(o: Order) = Notice(o.orderId, "${o.ticket?.number}번 나왔어요", "${toward(o.counter)} 오세요.", repeat = true)
