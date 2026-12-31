package app.ordernow.core.order

import app.ordernow.core.model.HandoffCode
import app.ordernow.core.net.ApiException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

const val CODE_RENEW_MS = 50_000L
const val CODE_LIFE_MS = 60_000L
private const val AGAIN_MS = 2_000L

/** 화면에 보일 QR코드. 서버의 60초는 늦어도 [askedAt] 에는 시작했다 */
data class ShownCode(val qrText: String, val askedAt: Long)

/**
 * 보는 동안 50초마다 새 QR코드로 바꾼다. 답이 늦게 와도 서버의 시계는 먼저 갔으므로 물은 때부터 센다. 새로 받지 못하면 앞의 것을 60초까지만 두고 null 을 낸다.
 * 끊긴 것이 아니라 서버가 거절한 것이면 그 까닭을 던지고 끝난다
 */
fun freshCodes(now: () -> Long, fetch: suspend () -> HandoffCode): Flow<ShownCode?> = channelFlow {
    var expiry: Job? = null
    while (true) {
        val asked = now()
        val code = try {
            fetch()
        } catch (e: ApiException) {
            if (!e.temporary) throw e
            null
        }
        if (code == null) {
            if (expiry == null) send(null)
            delay(AGAIN_MS)
            continue
        }
        expiry?.cancel()
        send(ShownCode(code.qrText, asked))
        expiry = launch {
            delay(asked + CODE_LIFE_MS - now())
            send(null)
        }
        delay((asked + CODE_RENEW_MS - now()).coerceAtLeast(AGAIN_MS))
    }
}
