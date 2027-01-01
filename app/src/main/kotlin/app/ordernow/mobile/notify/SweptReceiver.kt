package app.ordernow.mobile.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.ordernow.mobile.graph

private const val ORDER = "orderId"

/** ‘나왔어요’ 알림을 밀어서 지웠다. 보았으므로 그만 울린다 */
class SweptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(ORDER)?.let(context.graph.ringer::stop)
    }

    companion object {
        fun of(context: Context, orderId: String): Intent = Intent(context, SweptReceiver::class.java).putExtra(ORDER, orderId)
    }
}
