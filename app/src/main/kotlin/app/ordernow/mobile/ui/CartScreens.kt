package app.ordernow.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.ordernow.core.menu.left
import app.ordernow.core.menu.oldName
import app.ordernow.core.menu.photoLayers
import app.ordernow.core.menu.soldKey
import app.ordernow.core.menu.words
import app.ordernow.core.model.CartLine
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.OrderLine
import app.ordernow.core.order.Saved
import app.ordernow.core.order.Visit
import app.ordernow.core.text.josa
import app.ordernow.core.text.won
import app.ordernow.mobile.ui.CardFlow.Step

private val Catalog.label get() = "$name $branch"

/* ── 담은 메뉴 ── */

@Composable
fun CartScreen(m: AppModel, saved: Saved) {
    val menu = m.catalog ?: return
    val visit = saved.visits[menu.storeId]
    if (visit == null || visit.lines.isEmpty()) {
        Page(m.message) {
            Heading("담은 메뉴", above = menu.label)
            Tell(m)
            Middle { Words("아직 담은\n메뉴가 없어요", Title, align = TextAlign.Center) }
            Big("메뉴 고르기") { m.go(Screen.HOME) }
        }
        return
    }
    val cart = visit.cart
    val soldOut by m.orders.soldOut.collectAsState()
    Page(
        m.message,
        dock = {
            if (m.arrived != null) {
                Big("네, 보낼게요") { m.sendArrived(true) }
                Big("아니요", Look.PLAIN) { m.sendArrived(false) }
            } else {
                Big("메뉴 더 고르기", Look.PLAIN) { m.go(Screen.HOME) }
                Big("${cart.itemCount}개 주문하기", end = won(cart.totalWon)) { m.order() }
            }
        },
    ) {
        if (m.arrived != null) {
            Heading("이 메뉴를 키오스크로\n보낼까요?", above = menu.label, below = "메뉴만 넘어가고, 아직 돈은 나가지 않아요.")
        } else {
            Heading("담은 메뉴", above = menu.label, below = "주문하기를 눌러도 아직 돈이 나가지 않아요.")
        }
        Tell(m)
        Column(Modifier.pull(8.dp)) { visit.lines.forEach { Line(m, menu, visit, it, soldOut[menu.storeId].orEmpty()) } }
    }
}

@Composable
private fun Line(m: AppModel, menu: Catalog, visit: Visit, line: CartLine, sold: Set<String>) = Column(
    Modifier.fillMaxWidth().underline().padding(vertical = 20.dp), Arrangement.spacedBy(16.dp),
) {
    val item = menu.item(line.itemId)?.takeIf { it.active }
    val gone = item == null || "item:${line.itemId}" in sold
    // 고른 것 가운데 다 팔린 묶음
    val again = if (gone) null else menu.left(item, line.options, sold).firstOrNull()
    val (name, detail) = menu.words(line.itemId, line.options, line.easyName, line.easyOptionLabels, serving = true)
    val what = (listOf(name) + line.easyOptionLabels).joinToString(", ")
    PhotoAndWords(item?.let { menu.photoLayers(it, line.options) }.orEmpty(), DpSize(84.dp, 84.dp), gone) {
        Words(name, Name)
        if (item != null && item.oldName.isNotEmpty()) Words(item.oldName, Type(16f, 600, 1.4f), Modifier.padding(top = 2.dp), SubInk)
        if (detail.isNotEmpty()) Words(detail, Body, Modifier.padding(top = 4.dp), SubInk)
        val problem = when {
            item == null -> "이제 팔지 않는 메뉴예요. 빼 주세요"
            gone || line.soldOut && again == null -> "방금 다 팔렸어요. 빼 주세요"
            again != null -> {
                val out = again.options.find { it.optionId in line.options[again.groupId].orEmpty() && soldKey(again.groupId, it.optionId) in sold }
                "${josa(out?.easyName ?: again.easyName, "이", "가")} 다 팔렸어요"
            }
            else -> null
        }
        if (problem == null) {
            Words(won(line.lineAmountWon), Name, Modifier.padding(top = 6.dp))
            val before = visit.diffs.find { it.lineId == line.lineId }?.beforeWon
            if (before != null) Words("값이 ${won(before)}에서 ${won(line.lineAmountWon)}으로 바뀌었어요", Body, Modifier.padding(top = 4.dp), SubInk)
        } else Words(problem, Type(18f, 800, 1.35f), Modifier.padding(top = 6.dp), SoldRed)
    }
    if (item?.hideQuantity != true && line !in visit.lost) Stepper(line.lineId, line.quantity, item?.maxQuantity ?: line.quantity, what) { m.changeQuantity(line, it) }
    Halves {
        if (item != null && !gone && item.groupIds.isNotEmpty()) {
            Mini(if (again == null) "바꾸기" else "${again.easyName} 다시 고르기", what, strong = again != null, key = "edit${line.lineId}") { m.edit(line) }
        }
        Mini("빼기", what, key = "remove${line.lineId}") { m.remove(line) }
    }
}

/* ── 어디서, 어떻게 ── */

@Composable
fun WhereScreen(m: AppModel) = Page(m.message) {
    Heading("어디서 드세요?", above = m.catalog?.label)
    Tell(m)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Big("먹고 가기", height = 96) { m.eat(Fulfillment.DINE_IN) }
        Big("포장하기", height = 96) { m.eat(Fulfillment.TAKEOUT) }
    }
    Big("이전", Look.PLAIN) { m.go(Screen.CART) }
}

@Composable
fun PayScreen(m: AppModel, saved: Saved) {
    val menu = m.catalog ?: return
    val visit = saved.visits[menu.storeId] ?: return
    val way = m.ways.firstOrNull()
    Page(
        m.message,
        dock = if (way == null && !visit.canPayByPhone) null else ({
            if (way != null) Big("매장에서 카드로 낼게요") { m.startTouch(way) }
            if (visit.canPayByPhone) {
                val look = if (way == null) Look.MAIN else Look.PLAIN
                if (m.declined) Big("다른 카드로 낼게요", look) { m.openCards() } else Big("휴대폰으로 낼게요", look) { m.payByPhone() }
            }
        }),
    ) {
        Back { m.go(Screen.WHERE) }
        Heading("어떻게 결제할까요?", above = menu.label)
        Tell(m)
        if (way == null) {
            val why = if (visit.session.capabilities.handoffWays.isEmpty()) "지금은 휴대폰에서 메뉴를 넘길 수 없어요." else "이 휴대폰으로는 메뉴를 넘길 수 없어요."
            Say("$why 매장에서 내시려면 직원에게 말씀해 주세요.")
        }
        CartSummary(menu, visit)
    }
}

/** 누르자마자 돈이 나가지 않게 한 번 더 묻는다 */
@Composable
fun SureScreen(m: AppModel, saved: Saved) {
    val menu = m.catalog
    val visit = saved.visits[m.storeId]
    // 결제가 끝나면 번호 화면으로 가기 전에 장바구니부터 비워진다
    if (visit == null || m.paying || menu == null) {
        return Page {
            Middle {
                Words("결제하고 있어요", Title, align = TextAlign.Center)
                Words(if (m.message == null) "잠깐만 기다려 주세요." else "결제를 확인하고 있어요. 다시 결제하지 마세요.", Small, color = SubInk, align = TextAlign.Center)
            }
            if (visit != null) CartSummary(menu, visit)
        }
    }
    val total = won(visit.cart.totalWon)
    Page(
        m.message,
        dock = {
            Big("네, 낼게요") { m.pay(visit.cart) }
            Big("아니요", Look.PLAIN) { m.go(Screen.PAY) }
        },
    ) {
        Heading("${josa(total, "을", "를")}\n지금 낼까요?", above = menu.label, below = "등록한 카드로 바로 결제돼요. 낸 뒤에는 메뉴를 바꿀 수 없어요.")
        Tell(m)
        CartSummary(menu, visit)
    }
}

@Composable
private fun CartSummary(menu: Catalog?, visit: Visit) {
    val cart = visit.cart
    Summary(menu, cart.fulfillment, cart.lines.map { OrderLine(it.itemId, it.easyName, it.options, it.easyOptionLabels, it.quantity, it.lineAmountWon) }, "내실 돈", cart.totalWon)
}

/** 고른 것 전부와 금액. 결제하기 전과 번호 화면에 같은 모양으로 나온다 */
@Composable
fun Summary(menu: Catalog?, where: Fulfillment?, lines: List<OrderLine>, label: String, totalWon: Int) = Panel(
    padding = PaddingValues(horizontal = 22.dp, vertical = 20.dp), gap = 14.dp,
) {
    if (where != null) Words(if (where == Fulfillment.DINE_IN) "먹고 가기" else "포장", Body, Modifier.fillMaxWidth(), SubInk)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        lines.forEach { line ->
            val (name, detail) = menu.words(line.itemId, line.options, line.easyName, line.easyOptionLabels, serving = false)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Words("$name ${line.quantity}개", Type(19f, 900, 1.3f))
                if (detail.isNotEmpty()) Words(detail, Body, color = SubInk)
            }
        }
    }
    Ends(
        { Words(label, Body, color = SubInk) }, { Words(won(totalWon), Type(23f, 900, 1.35f)) },
        Modifier.fillMaxWidth().drawBehind { drawLine(SumLine, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }.padding(top = 15.dp),
    )
}

/* ── 카드 등록 ── */

@Composable
fun CardScreen(m: AppModel) {
    val flow = m.cardFlow
    val context = LocalContext.current
    LaunchedEffect(flow.waiting) { flow.waiting?.let { flow.follow(it) } }
    Page(m.message) {
        Back { m.leaveCards() }
        when (flow.step) {
            Step.PICK -> {
                Heading("어느 카드로\n낼까요?")
                Tell(m)
                Column(Modifier.pull(8.dp)) {
                    flow.cards.forEachIndexed { i, card ->
                        ListRow(card.paymentMethodId, emptyList(), card.cardName, notes = listOf("끝 번호 ${card.last4}"), last = i == flow.cards.lastIndex) { flow.pick(card) }
                    }
                }
                Big("다른 카드 등록하기", Look.PLAIN) { flow.register(context) }
            }
            Step.PHONE -> {
                Heading("휴대폰 번호를\n알려 주세요", below = if (flow.again) "로그인이 풀렸어요. 한 번 확인하면 주문을 이어서 볼 수 있어요." else "카드를 등록하려면 한 번만 확인해요.")
                Tell(m)
                val phone = rememberTextFieldState()
                Entry(phone, "휴대폰 번호", KeyboardType.Phone, ContentType.PhoneNumberDevice, digits(PHONE_LENGTH), PhoneDashes, focus = true) { flow.sendCode(phone.text.toString()) }
                Big("문자 받기") { flow.sendCode(phone.text.toString()) }
            }
            Step.CODE -> {
                Heading("문자로 온 숫자\n여섯 자리를 넣어 주세요")
                Tell(m)
                flow.practiceCode?.let { Say("더미 서버는 문자를 보내지 않아요. ${it}을 넣어 주세요.") }
                val code = rememberTextFieldState()
                Entry(code, "숫자 여섯 자리", KeyboardType.Number, ContentType.SmsOtpCode, digits(CODE_LENGTH), focus = true) { flow.checkCode(code.text.toString()) }
                Big("확인") {
                    flow.checkCode(code.text.toString())
                    code.clearText()
                }
            }
            Step.REGISTER -> if (flow.waiting == null) {
                Heading("결제할 카드를\n등록해 주세요", below = "결제사 화면에서 등록해요. 카드번호는 이 앱에 남지 않아요.")
                Tell(m)
                Big("카드 등록하기") { flow.register(context) }
            } else {
                Middle {
                    Words("카드를 등록하고\n있어요", Title, align = TextAlign.Center)
                    Words("결제사 화면에서 등록을 마치면 이어서 할 수 있어요.", Small, color = SubInk, align = TextAlign.Center)
                }
                Big("등록 화면 다시 열기", Look.PLAIN) { flow.register(context) }
            }
        }
    }
}
