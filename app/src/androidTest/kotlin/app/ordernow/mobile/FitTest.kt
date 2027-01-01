package app.ordernow.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.HandoffWay
import app.ordernow.core.model.LineDiff
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.Refund
import app.ordernow.core.model.RefundStatus
import app.ordernow.core.order.kinds
import app.ordernow.core.order.popular
import app.ordernow.mobile.ui.App
import app.ordernow.mobile.ui.AppModel
import app.ordernow.mobile.ui.CardFlow
import app.ordernow.mobile.ui.LocalTextScale
import app.ordernow.mobile.ui.Middle
import app.ordernow.mobile.ui.Page
import app.ordernow.mobile.ui.Permit
import app.ordernow.mobile.ui.PermitScreen
import app.ordernow.mobile.ui.Screen
import app.ordernow.mobile.ui.TEXT_SCALES
import app.ordernow.mobile.ui.TouchGuide
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private data class Look(val width: Int, val fontScale: Float, val textSize: Int)

private val LOOKS = listOf(320, 360, 412, 440).flatMap { w -> listOf(1f, 2f).flatMap { f -> (0..2).map { Look(w, f, it) } } }

/** 어느 폭과 글자 크기에서도 글이 화면을 넘거나, 낱말 가운데서 줄이 바뀌거나, 서로 겹치지 않는지 본다 */
@RunWith(AndroidJUnit4::class)
class FitTest {
    @get:Rule(order = 0)
    val allowed = allowAll()

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val graph = ApplicationProvider.getApplicationContext<OrderNowApp>().graph
    private val owner = ViewModelStore()
    private lateinit var m: AppModel
    private var look by mutableStateOf(LOOKS.first())
    private val problems = linkedSetOf<String>()

    /** 에뮬레이터에서 저절로 나오지 않는 화면. 있으면 앱 대신 그린다 */
    private var alone by mutableStateOf<(@Composable () -> Unit)?>(null)

    /** 남겨 두면 뒤에 하는 시험의 인계 소식을 먼저 가져간다 */
    @After
    fun close() = rule.runOnUiThread { owner.clear() }

    @Test
    fun 모든_화면의_글이_들어간다() {
        m = rule.runOnUiThread { AppModel(graph).also { owner.put("m", it) } }
        rule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(look.width.dp, 800.dp)) then DeviceConfigurationOverride.FontScale(look.fontScale)) {
                alone?.let { CompositionLocalProvider(LocalTextScale provides TEXT_SCALES[look.textSize], content = it) } ?: App(m)
            }
        }
        alone = { PermitScreen(Permit.entries) {} }
        check("처음 허용")
        alone = { PermitScreen(listOf(Permit.PLACE)) {} }
        check("위치만 허용")
        alone = { Page { Middle { TouchGuide(null) } } }
        check("휴대폰을 대세요")
        alone = null
        until { m.shops != null && !m.working }
        check("매장")
        rule.runOnUiThread { m.searchShops("없는 이름") }
        until { !m.working }
        check("못 찾은 매장")

        val stores = runBlocking { graph.api.findStores(null, null) }.filter { it.open }
        stores.forEach { store ->
            go(Screen.HOME) { m.openStore(store) }
            check("${store.name} 첫 화면")
            val menu = m.catalog!!
            menu.kinds.forEach { kind ->
                go(Screen.LIST) { m.openList(kind.categoryId) }
                check("${store.name} ${kind.easyName}")
                kind.itemIds.mapNotNull(menu::item).filter { it.active }.forEach { item ->
                    go(Screen.ITEM) { m.openItem(item) }
                    check(item.easyName, LOOKS.filter { it.width == 320 && it.textSize != 1 })
                    go(Screen.LIST) { m.leaveItem() }
                }
            }
            go(Screen.HOME) { m.back() }
            go(Screen.CART) { m.put(m.past.firstOrNull() ?: menu.popular(emptySet())!!) }
            check("${store.name} 담은 메뉴")
            lose(store.storeId, true)
            check("${store.name} 못 담은 줄")
            lose(store.storeId, false)
        }

        go(Screen.WHERE) { m.order() }
        check("먹고 가기")
        go(Screen.PAY) { m.eat(Fulfillment.TAKEOUT) }
        check("결제 방법")
        cards()
        go(Screen.HANDOFF) { m.startTouch(HandoffWay.QR) }
        until { m.touch?.code != null }
        check("QR코드")
        go(Screen.SENT) { m.claimed() }
        check("넘긴 뒤")
        // 상태가 바뀌는 순간에 재지 않게, 더 바뀌지 않을 때까지 기다린다
        until(90_000) { m.screen == Screen.TICKET && graph.orders.saved.value.orders.any { it.orderId == m.ticketId && it.status == OrderStatus.READY } }
        rule.runOnUiThread { m.showReceipt() }
        until { m.receipt != null }
        check("번호와 영수증")
        refund()
        check("돈이 안 돌아온 주문")
        go(Screen.CARD) { m.signIn() }
        check("풀린 로그인")
        assertEquals("", problems.joinToString("\n"))
    }

    /** 담은 줄의 값이 바뀌고, 같은 줄이 하나 더 있는데 이제 못 담는다 */
    private fun lose(storeId: String, on: Boolean) = rule.runOnUiThread {
        graph.orders.update { s ->
            s.withVisit(storeId) { v ->
                val line = v.cart.lines.first()
                if (!on) v.copy(lost = emptyList(), diffs = emptyList())
                else v.copy(
                    lost = listOf(line.copy(lineId = "lin_lost", itemId = "gone", soldOut = true)),
                    diffs = listOf(LineDiff(line.lineId, line.itemId, "PRICE_CHANGED", 12_000, line.lineAmountWon)),
                )
            }
        }
    }

    /** 서버에 없는 주문이라 물어보지 않게 결제한 때를 비운다 */
    private fun refund() {
        val order = graph.orders.saved.value.orders.first { it.orderId == m.ticketId }
            .copy(orderId = "ord_refund", status = OrderStatus.CANCELLED, paidAt = null, refund = Refund("ref_1", 12_000, RefundStatus.FAILED))
        rule.runOnUiThread {
            graph.orders.update { it.copy(orders = it.orders + order) }
            m.openTicket(order.orderId)
        }
    }

    /** 처음 깐 앱이면 휴대폰 번호부터, 카드가 있으면 고르는 화면부터 나온다 */
    private fun cards() {
        val flow = m.cardFlow
        go(Screen.CARD) { m.openCards() }
        if (flow.step == CardFlow.Step.PHONE) {
            check("휴대폰 번호")
            rule.runOnUiThread { flow.sendCode("01012345678") }
            until { flow.step == CardFlow.Step.CODE }
            check("문자로 온 숫자")
            rule.runOnUiThread { flow.checkCode(flow.practiceCode!!) }
            until { flow.step != CardFlow.Step.CODE && !m.working }
        }
        if (flow.step == CardFlow.Step.REGISTER) {
            check("카드 등록")
            runBlocking { graph.api.startCardRegistration() }
            until { runBlocking { graph.api.listCards()!!.isNotEmpty() } }
            go(Screen.CARD) { m.openCards() }
        }
        check("카드 고르기")
        go(Screen.SURE) { flow.pick(flow.cards.first()) }
        check("지금 낼까요")
        go(Screen.PAY) { m.back() }
    }

    private fun until(ms: Long = 20_000, done: () -> Boolean) = rule.waitUntil(ms, done)

    private fun go(to: Screen, step: () -> Unit) {
        until { !m.working }
        rule.runOnUiThread(step)
        until { m.screen == to && !m.working }
    }

    private fun check(name: String, looks: List<Look> = LOOKS) {
        looks.forEach {
            look = it
            rule.runOnUiThread { m.setTextSize(it.textSize) }
            rule.waitForIdle()
            val texts = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
            val screen = rule.onRoot().fetchSemanticsNode().size.width
            texts.filter { t -> t.config.getOrNull(SemanticsProperties.EditableText) == null }.also { shown ->
                shown.forEach { t -> t.fault(screen)?.let { fault -> problems += "$name $it: $fault" } }
                // 밀려 올라가는 내용과 늘 아래에 있는 단추는 서로 견주지 않는다
                shown.groupBy { t -> t.scrolls() }.values.forEach { together ->
                    together.forEachIndexed { i, a -> together.drop(i + 1).filter { b -> a.box().deflate(1f).overlaps(b.box().deflate(1f)) }.forEach { b -> problems += "$name $it: ‘${a.words()}’와 ‘${b.words()}’가 겹친다" } }
                }
            }
        }
    }
}

private fun SemanticsNode.words() = config[SemanticsProperties.Text].joinToString()

private fun SemanticsNode.box() = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

private fun SemanticsNode.scrolls() = generateSequence(this) { it.parent }.any { SemanticsProperties.VerticalScrollAxisRange in it.config }

private fun SemanticsNode.fault(screen: Int): String? {
    val out = mutableListOf<TextLayoutResult>()
    check(config[SemanticsActions.GetTextLayoutResult].action!!(out))
    val laid = out.single()
    val text = laid.layoutInput.text.text
    val split = (0 until laid.lineCount - 1).firstOrNull { !text[laid.getLineEnd(it) - 1].isWhitespace() }
    return when {
        box().left < 0 || box().right > screen -> "‘${words()}’가 화면을 넘는다"
        split != null -> "‘${text.substring(laid.getLineStart(split), laid.getLineEnd(split))}|’에서 낱말이 갈라진다"
        laid.didOverflowWidth -> "‘${words()}’가 칸을 넘는다"
        else -> null
    }
}
