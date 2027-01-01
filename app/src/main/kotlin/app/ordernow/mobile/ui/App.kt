package app.ordernow.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** 앱 전체. 지금 화면 하나만 그린다 */
@Composable
fun App(m: AppModel) {
    val saved by m.orders.saved.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalTextScale provides TEXT_SCALES[saved.textSize], LocalTapGuard provides m.guard) {
        if (m.permits.isNotEmpty()) return@CompositionLocalProvider PermitScreen(m.permits, m::permitsAnswered)
        BackHandler(m.canGoBack) { m.back() }
        // 화면마다 맨 위에서 시작한다
        key(m.screen) {
            when (m.screen) {
                Screen.SHOP -> ShopScreen(m)
                Screen.HOME -> HomeScreen(m, saved)
                Screen.LIST -> ListScreen(m, saved)
                Screen.ITEM -> ItemScreen(m)
                Screen.CART -> CartScreen(m, saved)
                Screen.WHERE -> WhereScreen(m)
                Screen.PAY -> PayScreen(m, saved)
                Screen.CARD -> CardScreen(m)
                Screen.SURE -> SureScreen(m, saved)
                Screen.HANDOFF -> HandoffScreen(m)
                Screen.SENT -> SentScreen(m, saved)
                Screen.TICKET -> TicketScreen(m, saved)
            }
        }
    }
}

/** 이 화면에서 손님에게 할 말이 있으면 보인다 */
@Composable
fun Tell(m: AppModel) {
    m.message?.let { Say(it) }
}
