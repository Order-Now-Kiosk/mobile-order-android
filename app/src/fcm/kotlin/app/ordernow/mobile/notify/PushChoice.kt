package app.ordernow.mobile.notify

import app.ordernow.mobile.graph
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Firebase 는 토큰 대신 설치 번호를 쓰라고 하지만, 계약의 pushToken 은 이 토큰이다 */
@Suppress("DEPRECATION")
fun pushSource(): PushSource? = object : PushSource {
    override suspend fun token(): String? = suspendCancellableCoroutine { cont ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { cont.resume(if (it.isSuccessful) it.result else null) }
    }
}

class PushService : FirebaseMessagingService() {
    @Deprecated("Deprecated in Java")
    override fun onNewToken(token: String) = graph.registerPush()

    /** 알림의 내용은 서버에서 다시 읽는다. 같은 소식을 앱이 먼저 들었으면 두 번 울리지 않는다 */
    override fun onMessageReceived(message: RemoteMessage) {
        message.data["orderId"]?.let(graph::heardPush)
    }
}
