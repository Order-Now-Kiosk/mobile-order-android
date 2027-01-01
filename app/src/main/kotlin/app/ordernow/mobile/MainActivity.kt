package app.ordernow.mobile

import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.ordernow.mobile.ui.App
import app.ordernow.mobile.ui.AppModel

private const val SHOP = "app.ordernow.mobile.SHOP"
private const val TICKET = "app.ordernow.mobile.TICKET"
private const val ORDER = "orderId"

class MainActivity : ComponentActivity() {
    private val model by viewModels<AppModel> { viewModelFactory { initializer { AppModel(graph) } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 화면이 다시 만들어졌거나 최근 앱 목록에서 열었으면 앞의 요청을 또 하지 않는다
        val again = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        when {
            savedInstanceState != null -> model.resume()
            again -> model.start()
            else -> open(intent)
        }
        setContent { App(model) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action != Intent.ACTION_MAIN) open(intent)
    }

    /** 앱을 보고 있을 때 나왔으면 아무 데나 만지는 것으로 진동이 멈춘다 */
    override fun onUserInteraction() {
        super.onUserInteraction()
        graph.ringer.stop()
    }

    private fun open(intent: Intent) {
        val address = intent.data
        when (intent.action) {
            SHOP -> model.openShops()
            TICKET -> model.openOrder(intent.getStringExtra(ORDER))
            NfcAdapter.ACTION_NDEF_DISCOVERED -> model.arrive(address.toString())
            Intent.ACTION_VIEW -> if (address?.path.orEmpty().startsWith("/cards/")) model.resume() else model.arrive(address.toString())
            else -> model.start(icon = true)
        }
    }

    companion object {
        /** 위젯의 ‘주문하기’ */
        fun shop(context: Context): Intent = Intent(context, MainActivity::class.java).setAction(SHOP)

        /** 위젯의 번호와 알림. [orderId] 가 없으면 키오스크로 넘긴 메뉴다 */
        fun ticket(context: Context, orderId: String?): Intent = Intent(context, MainActivity::class.java).setAction(TICKET).putExtra(ORDER, orderId)
    }
}
