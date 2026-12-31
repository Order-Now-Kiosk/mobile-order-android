package app.ordernow.mobile.pay

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/** 결제사의 카드 등록 화면을 여는 자리. 카드번호는 이 앱도 우리 서버도 보지 않는다 */
fun interface CardDesk {
    fun open(context: Context, registrationUrl: String)
}

/** 결제사가 준 주소를 브라우저로 연다. 마치면 https://{앱 도메인}/cards/… 로 앱에 돌아온다 */
val BrowserDesk = CardDesk { context, url -> context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
