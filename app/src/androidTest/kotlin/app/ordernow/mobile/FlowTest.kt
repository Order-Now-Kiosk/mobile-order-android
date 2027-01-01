package app.ordernow.mobile

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 앱이 쓰는 권한을 미리 허용한다 */
fun allowAll(): GrantPermissionRule = GrantPermissionRule.grant(
    *listOfNotNull(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 }).toTypedArray(),
)

private const val WAIT_MS = 20_000L
private const val STORE = "모은커피"

/** 진짜 앱을 손님처럼 눌러 처음부터 끝까지 간다 */
@RunWith(AndroidJUnit4::class)
class FlowTest {
    @get:Rule
    val allowed = allowAll()

    private val app = ApplicationProvider.getApplicationContext<OrderNowApp>()
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun openFromWidget() {
        app.startActivity(MainActivity.shop(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // 위치가 잡히면 가까운 매장을 묻고, 안 잡히면 매장을 고른다
        val title = device.wait(Until.findObject(By.text(Pattern.compile("여기서 주문할까요\\?|어느 매장에서 주문할까요\\?"))), 30_000)
        assertNotNull("매장을 못 찾았다", title)
        press(if (title.text.startsWith("여기서")) "네, 여기서 할게요" else STORE)
    }

    @Test
    fun 휴대폰으로_내면_번호가_나오고_준비되면_알린다() {
        pickOne()
        press("휴대폰으로 낼게요")
        val asked = device.wait(Until.findObject(By.text(Pattern.compile("문자 받기|카드 등록하기|네, 낼게요"))), WAIT_MS).text
        if (asked == "문자 받기") {
            write("01012345678")
            press("문자 받기")
            see("문자로 온 숫자 여섯 자리를 넣어 주세요")
            write("123456")
            press("확인")
        }
        if (asked != "네, 낼게요") {
            press("카드 등록하기")
            press("체험 카드 등록하기")
        }
        press("네, 낼게요")
        see("만들고 있어요")
        val number = device.findObject(By.text("주문 번호")).parent.children[1].text

        press("바탕화면 보기")
        val notices = app.getSystemService(NotificationManager::class.java)
        fun mine() = notices.activeNotifications.map { it.notification }.find { it.channelId == "order_call" && it.extras.getCharSequence("android.title").toString() == "${number}번 나왔어요" }
        val until = System.currentTimeMillis() + 90_000
        while (mine() == null) {
            assertTrue("알림이 오지 않았다", System.currentTimeMillis() < until)
            Thread.sleep(500)
        }

        // 손님이 볼 때까지 계속 울린다
        Thread.sleep(5_000)
        assertTrue("한 번 울리고 말았다", app.graph.ringer.on)
        mine()!!.contentIntent.send()
        see("준비됐어요")
        assertFalse("앱을 열어도 계속 울린다", app.graph.ringer.on)
        press("영수증")
        see("사업자번호")
        press("수령했어요")
        see("맛있게 드세요.")
    }

    @Test
    fun 매장에서_내면_메뉴가_넘어가고_다시_가져올_수_있다() {
        pickOne()
        press("매장에서 카드로 낼게요")
        see("키오스크에 QR코드를 대세요")
        claim()
        see("메뉴를 넘겼어요 카드를 꽂아 주세요")
        press("휴대폰에서 메뉴 고치기")
        see("고른 메뉴가 돌아왔어요. 돈은 나가지 않았어요.")
        see("담은 메뉴")
    }

    /** 첫 메뉴를 고르고 결제 방법까지 간다. 필수 선택은 앱이 묻는 대로 답한다 */
    private fun pickOne() {
        see("글자 크기")
        val kept = device.findObject(By.textStartsWith("담은 메뉴"))
        if (kept != null) press(kept.text) else {
            press("커피")
            press("아메리카노")
            for ((ask, answer) in listOf("온도를 골라 주세요" to "차갑게", "크기를 골라 주세요" to "중간 컵")) {
                if (shows(ask)) {
                    press(ask)
                    press(answer)
                }
            }
            press("담기")
        }
        press(device.wait(Until.findObject(By.text(Pattern.compile("[0-9]+개 주문하기"))), WAIT_MS).text)
        // 넘겼다가 가져온 메뉴면 어디서 드실지 다시 묻지 않는다
        if (shows("포장하기")) press("포장하기")
    }

    private fun shows(text: String) = device.wait(Until.hasObject(By.text(text)), 1_500) == true

    /** 키오스크가 QR코드를 읽은 것으로 친다 */
    private fun claim() {
        val dummy = requireNotNull(app.graph.connector.dummy) { "더미 서버에서만 하는 시험이다" }
        if (dummy.separate) return press("더미 서버: 키오스크가 읽었으면 눌러 주세요")
        val orders = app.graph.orders
        runBlocking { dummy.claimed(orders.handoffCode(orders.saved.value.store!!.storeId).qrText.substringAfterLast('/')) }
    }

    private fun see(text: String): UiObject2 {
        val found = device.wait(Until.findObject(By.text(text)), WAIT_MS)
        assertNotNull("‘$text’가 안 보인다", found)
        return found
    }

    /** 보일 때까지 밀어 올리고 누른다. 화면이 막 바뀐 동안에는 앱이 누름을 받지 않는다 */
    private fun press(text: String) {
        val until = System.currentTimeMillis() + WAIT_MS
        while (!shows(text)) {
            assertTrue("‘$text’가 안 보인다", System.currentTimeMillis() < until)
            device.findObject(By.scrollable(true))?.scroll(Direction.DOWN, 0.5f)
        }
        Thread.sleep(900)
        device.findObject(By.text(text)).click()
    }

    private fun write(digits: String) {
        device.wait(Until.findObject(By.focused(true).clazz("android.widget.EditText")), WAIT_MS).text = digits
    }
}
