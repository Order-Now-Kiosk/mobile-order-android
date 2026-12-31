package app.ordernow.core.order

import app.ordernow.core.model.HandoffCode
import app.ordernow.core.net.ApiException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

const val CODE_RENEW_MS = 50_000L
private const val LIFE_MS = 60_000L
private const val AGAIN_MS = 2_000L

/**
 * 보는 동안 50초마다 새 QR코드로 바꾼다. 새로 받지 못하면 앞의 것을 60초까지만 두고 null 을 낸다.
 * 끊긴 것이 아니라 서버가 거절한 것이면 그 까닭을 던지고 끝난다
 */
fun freshCodes(fetch: suspend () -> HandoffCode): Flow<HandoffCode?> = channelFlow {
    var expiry: Job? = null
    while (true) {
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
        send(code)
        expiry = launch {
            delay(LIFE_MS)
            send(null)
        }
        delay(CODE_RENEW_MS)
    }
}
