package app.ordernow.mobile.dev

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import app.ordernow.core.net.serverAddress
import app.ordernow.mobile.BuildConfig
import app.ordernow.mobile.MainActivity
import app.ordernow.mobile.graph
import app.ordernow.mobile.ui.Big
import app.ordernow.mobile.ui.Entry
import app.ordernow.mobile.ui.Heading
import app.ordernow.mobile.ui.Look
import app.ordernow.mobile.ui.Page
import app.ordernow.mobile.ui.Say
import kotlin.system.exitProcess

/** 앱 그림을 길게 눌러 여는 서버 주소 설정. 개발 빌드에만 있다 */
class ServerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val address = rememberTextFieldState(graph.settings.apiBase)
            var problem by remember { mutableStateOf<String?>(null) }
            // Android 17 부터는 같은 와이파이의 기기에 붙을 때 손님에게 묻는다
            val ask = rememberLauncherForActivityResult(RequestPermission()) { restart(address.text.toString()) }
            fun save() {
                val good = serverAddress(address.text.toString())
                when {
                    good == null -> problem = "https:// 주소나 같은 와이파이의 http:// 주소를 넣어 주세요."
                    good.startsWith("http://") && Build.VERSION.SDK_INT >= 37 -> ask.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK)
                    else -> restart(good)
                }
            }
            Page(problem) {
                Heading("서버 주소", below = "바꾸면 앱을 다시 켜요. 서버마다 다른 손님이라 담은 메뉴가 섞이지 않아요.")
                problem?.let { Say(it) }
                Entry(address, "주소", KeyboardType.Uri) { save() }
                Big("이 주소로 바꾸기") { save() }
                Big("처음 주소로", Look.PLAIN) { address.setTextAndPlaceCursorAtEnd(BuildConfig.API_BASE) }
            }
        }
    }

    private fun restart(address: String) {
        graph.settings.apiBase = address.trimEnd('/')
        startActivity(Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java)))
        exitProcess(0)
    }
}
