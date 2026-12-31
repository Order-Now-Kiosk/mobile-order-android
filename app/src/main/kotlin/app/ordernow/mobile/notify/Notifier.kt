package app.ordernow.mobile.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.ordernow.core.R as CoreR
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.order.Notice
import app.ordernow.core.order.Saved
import app.ordernow.core.text.toward
import app.ordernow.mobile.MainActivity
import app.ordernow.mobile.R

private const val READY = "order_ready"
private const val WAITING = "order_waiting"
private const val READY_ID = 1
private val BUZZ = longArrayOf(0, 300, 150, 300)

/** 휴대폰 알림. 채널 이름과 진동은 계약 events.json 과 같다 */
class Notifier(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    init {
        manager.createNotificationChannel(
            NotificationChannel(READY, "주문이 나왔을 때", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = BUZZ
            },
        )
        manager.createNotificationChannel(NotificationChannel(WAITING, "주문을 기다리는 동안", NotificationManager.IMPORTANCE_LOW))
    }

    /** 손님이 나왔다는 알림을 받을 수 있는지 */
    val allowed get() = manager.areNotificationsEnabled() && manager.getNotificationChannel(READY)?.importance != NotificationManager.IMPORTANCE_NONE

    /** 같은 주문의 앞 알림을 덮고 다시 울린다 */
    @SuppressLint("MissingPermission")
    fun show(notice: Notice) {
        if (!allowed) return
        manager.notify(
            notice.orderId, READY_ID,
            base(READY, notice.title, notice.body, notice.orderId).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS).setVibrate(BUZZ).build(),
        )
    }

    /** 받아 간 주문의 알림을 내린다 */
    fun clear(orderId: String) = manager.cancel(orderId, READY_ID)

    /** 기다리는 동안 알림줄에 조용히 있는 것 */
    fun waiting(saved: Saved): Notification {
        val order = saved.making.find { it.status != OrderStatus.READY } ?: saved.making.firstOrNull()
        val number = order?.ticket?.number
        return when {
            order?.status == OrderStatus.READY -> base(WAITING, "${number}번 나왔어요", "${toward(order.counter)} 오세요.", order.orderId)
            number != null -> base(WAITING, "주문이 들어갔어요", "번호는 ${number}번이에요.", order.orderId)
            order != null -> base(WAITING, "결제는 됐어요", "번호를 기다리고 있어요.", order.orderId)
            saved.liveHandoff != null -> base(WAITING, "메뉴를 넘겼어요", "키오스크에서 결제해 주세요.", null)
            else -> base(WAITING, "결제하고 있어요", "다시 결제하지 마세요.", null)
        }.setOngoing(true).setSilent(true).build()
    }

    private fun base(channel: String, title: String, body: String, orderId: String?) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notice).setColor(context.getColor(CoreR.color.action))
        .setContentTitle(title).setContentText(body)
        .setContentIntent(
            PendingIntent.getActivity(context, orderId.hashCode(), MainActivity.ticket(context, orderId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
}
