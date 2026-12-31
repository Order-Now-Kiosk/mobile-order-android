package app.ordernow.mobile.notify

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.ordernow.mobile.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val WAITING_ID = 2
private const val LONGEST_MS = 60 * 60_000L
private const val REST_MS = 5_000L

/**
 * FCM 이 없을 때, 화면을 끄거나 다른 앱을 봐도 ‘나왔어요’를 놓치지 않게 주문이 끝날 때까지 소식을 듣는다.
 * 손님이 주문한 때에 시작하고 기다릴 주문이 없으면 스스로 멈춘다
 */
class WaitService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val awake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ordernow:wait")
    }

    private var lastStart = 0

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        val orders = graph.orders
        ServiceCompat.startForeground(this, WAITING_ID, graph.notifier.waiting(orders.saved.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        awake.acquire(LONGEST_MS)
        graph.listeners.value += this
        scope.launch {
            orders.saved.collectLatest { saved ->
                if (saved.waitingStores.isEmpty()) {
                    // 결제 앞뒤로 잠깐 비는 때가 있다. 그때 멈추면 다시 시작할 까닭을 놓친다
                    delay(REST_MS)
                    stopSelf(lastStart)
                } else ServiceCompat.startForeground(this@WaitService, WAITING_ID, graph.notifier.waiting(saved), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        return START_STICKY
    }

    /** 하루에 쓸 수 있는 시간을 다 썼다. 앱을 다시 열면 이어 듣는다 */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        graph.listeners.value -= this
        if (awake.isHeld) awake.release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** 앱이 앞에 있을 때만 시작할 수 있다 */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, WaitService::class.java))
            } catch (e: IllegalStateException) {
                if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }
    }
}
