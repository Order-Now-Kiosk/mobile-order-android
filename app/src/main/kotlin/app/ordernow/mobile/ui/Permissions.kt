package app.ordernow.mobile.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri

/** 앱이 손님에게 허용을 받는 것. [press] 는 휴대폰이 띄우는 창에서 누를 단추의 이름이다 */
enum class Permit(val title: String, val why: String, val press: String, val names: List<String>) {
    PLACE("위치", "지금 계신 매장을 찾아 드려요.", "앱 사용 중에만 허용", listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)),
    NOTICE("알림", "음식이 나오면 휴대폰을 울려 드려요.", "허용", listOfNotNull(POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 })),
    ;

    /** 물어서 받을 것이 남았는지. 묻지 않는 휴대폰이면 false */
    fun missing(context: Context) = names.isNotEmpty() && names.none { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
}

/** 앱을 처음 열었을 때. 주문하다가 갑자기 창이 뜨지 않게 무엇을 왜 묻는지 먼저 말하고 한 번에 받는다 */
@Composable
fun PermitScreen(permits: List<Permit>, onDone: () -> Unit) {
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) { onDone() }
    Page(dock = { Big("다음") { ask.launch(permits.flatMap { it.names }.toTypedArray()) } }) {
        Heading("먼저 ${if (permits.size > 1) "두" else "한"} 가지만\n허용해 주세요")
        permits.forEachIndexed { i, permit -> PermitCard(i + 1, permit) }
        Words("‘다음’을 누르면 휴대폰이 ${if (permits.size > 1) "하나씩 " else ""}물어봐요.", Body, color = SubInk)
    }
}

@Composable
private fun PermitCard(number: Int, permit: Permit) = Row(
    Modifier.fillMaxWidth().background(Card, RoundedCornerShape(22.dp)).padding(20.dp),
    Arrangement.spacedBy(14.dp),
) {
    Box(Modifier.size(36.dp).background(Act, CircleShape), Alignment.Center) { Words("$number", Type(19f, 800, 1f), color = Color.White, scale = fixed()) }
    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
        Words(permit.title, Strong)
        Words(permit.why, Body)
        Words("‘${permit.press}’을 눌러 주세요.", Body.copy(weight = 800), color = Act)
    }
}

/** 처음에 허용하지 않은 것을 손님이 눌러서 켠다. 휴대폰이 더는 묻지 않으면 설정을 연다 */
@Composable
fun rememberTurnOn(permit: Permit, onAnswer: () -> Unit): () -> Unit {
    val activity = LocalActivity.current
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) { onAnswer() }
    return {
        if (activity != null) {
            if (permit.missing(activity) && permit.names.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }) ask.launch(permit.names.toTypedArray())
            else activity.openSettings(permit)
        }
    }
}

private fun Activity.openSettings(permit: Permit) = startActivity(
    when (permit) {
        Permit.PLACE -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
        Permit.NOTICE -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    },
)
