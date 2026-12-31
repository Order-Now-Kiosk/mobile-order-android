package app.ordernow.mobile.dummy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import app.ordernow.mobile.graph
import app.ordernow.mobile.pay.CardDesk
import app.ordernow.mobile.ui.Big
import app.ordernow.mobile.ui.Body
import app.ordernow.mobile.ui.Heading
import app.ordernow.mobile.ui.LocalTextScale
import app.ordernow.mobile.ui.Page
import app.ordernow.mobile.ui.SubInk
import app.ordernow.mobile.ui.TEXT_SCALES
import app.ordernow.mobile.ui.Words

/* 이 폴더에는 더미 서버에 붙었을 때만 보이는 화면을 모아 두었다. 실제 서버에서는 열리지 않는다 */

val PracticeDesk = CardDesk { context, _ -> context.startActivity(Intent(context, PracticeCardActivity::class.java)) }

/** 결제사 화면을 흉내 낸 것. 더미 서버는 등록을 시작하고 3초 뒤에 체험 카드를 저절로 등록한다 */
class PracticeCardActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalTextScale provides TEXT_SCALES[graph.orders.saved.value.textSize]) {
                Page(dock = { Big("체험 카드 등록하기") { finish() } }) {
                    Heading("카드 등록 연습", above = "모의 결제사", below = "실제로는 여기에 결제사 화면이 열려요. 카드번호는 적지 않아도 돼요.")
                    Words("체험 카드로는 돈이 나가지 않아요.", Body, color = SubInk)
                }
            }
        }
    }
}
