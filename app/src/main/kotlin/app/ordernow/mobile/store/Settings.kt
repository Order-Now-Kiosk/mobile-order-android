package app.ordernow.mobile.store

import android.content.Context
import androidx.core.content.edit
import app.ordernow.core.net.newId
import app.ordernow.mobile.BuildConfig

/** 이 휴대폰에만 두는 값 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** 서버 주소. 개발 빌드에서만 바꿀 수 있다 */
    var apiBase: String
        get() = prefs.getString("apiBase", null)?.takeIf { BuildConfig.DEBUG } ?: BuildConfig.API_BASE
        // 바로 다음에 앱을 다시 켜므로 다 적을 때까지 기다린다
        set(value) = prefs.edit(commit = true) { putString("apiBase", value) }

    val installationId: String
        get() = prefs.getString("installationId", null) ?: newId("ins").also { prefs.edit { putString("installationId", it) } }

    /** 처음에 허용을 물었는지. 그 뒤로는 손님이 누를 때만 묻는다 */
    var permitsAsked: Boolean
        get() = prefs.getBoolean("permitsAsked", false)
        set(value) = prefs.edit { putBoolean("permitsAsked", value) }

    /** 등록하던 카드. 결제사 화면에 다녀오는 동안 앱이 닫혀도 이어 간다 */
    var cardRegistration: String?
        get() = prefs.getString("cardRegistration", null)
        set(value) = prefs.edit { putString("cardRegistration", value) }
}
