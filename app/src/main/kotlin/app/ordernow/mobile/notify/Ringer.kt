package app.ordernow.mobile.notify

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 울림, 쉼, 울림. 끝나고 0.8초 쉰 뒤 되풀이한다 */
private val ROUND = longArrayOf(0, 600, 200, 600)
private val STRENGTH = intArrayOf(0, 255, 0, 255)
private const val ROUND_MS = 2_200L
private const val LONGEST_MS = 60 * 60_000L

/**
 * 음식이 나온 것을 손님이 볼 때까지 되풀이해 진동한다. 무음이나 방해 금지여도 울리게 알람의 진동으로 낸다.
 * 화면이 꺼지거나 다른 앱이 진동을 쓰면 휴대폰이 앞의 진동을 끊으므로 한 번씩 새로 낸다.
 * [calling] 은 그 주문이 아직 손님을 부르고 있는지다
 */
class Ringer(context: Context, private val scope: CoroutineScope, private val calling: (orderId: String) -> Boolean) {
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else context.getSystemService(Vibrator::class.java)
    private val awake = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ordernow:ring")
    private val ringing = MutableStateFlow(emptySet<String>())

    /** 지금 울리고 있는지 */
    val on get() = ringing.value.isNotEmpty()

    init {
        scope.launch { ringing.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { if (it) ring() } }
    }

    fun start(orderId: String) = ringing.update { it + orderId }

    /** 그 주문의 알림을 밀어서 지웠다 */
    fun stop(orderId: String) = ringing.update { it - orderId }

    /** 손님이 앱을 보고 있다 */
    fun stop() = ringing.update { emptySet() }

    private suspend fun ring() {
        awake.acquire(LONGEST_MS)
        try {
            withTimeoutOrNull(LONGEST_MS) {
                while (ringing.updateAndGet { it.filter(calling).toSet() }.isNotEmpty()) {
                    buzz()
                    delay(ROUND_MS)
                }
            }
        } finally {
            vibrator.cancel()
            if (awake.isHeld) awake.release()
        }
        stop()
    }

    @Suppress("DEPRECATION")
    private fun buzz() {
        val round = VibrationEffect.createWaveform(ROUND, STRENGTH, -1)
        if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(round, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else vibrator.vibrate(round, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
    }
}
