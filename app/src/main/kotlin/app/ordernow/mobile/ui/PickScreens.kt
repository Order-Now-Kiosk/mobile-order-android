package app.ordernow.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.ordernow.core.menu.describe
import app.ordernow.core.menu.heat
import app.ordernow.core.menu.left
import app.ordernow.core.menu.noteLine
import app.ordernow.core.menu.oldName
import app.ordernow.core.menu.otherTemperature
import app.ordernow.core.menu.photoLayers
import app.ordernow.core.menu.pricedFrom
import app.ordernow.core.menu.single
import app.ordernow.core.menu.soldKey
import app.ordernow.core.menu.title
import app.ordernow.core.menu.unitWon
import app.ordernow.core.menu.visibleGroups
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Option
import app.ordernow.core.model.OptionGroup
import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.StoreSummary
import app.ordernow.core.order.Pick
import app.ordernow.core.order.Saved
import app.ordernow.core.order.kinds
import app.ordernow.core.order.popular
import app.ordernow.core.place.closedNote
import app.ordernow.core.place.walk
import app.ordernow.core.text.josa
import app.ordernow.core.text.won
import java.time.ZonedDateTime

/* ── 매장 확인 ── */

@Composable
fun ShopScreen(m: AppModel) {
    val shops = m.shops
    LaunchedEffect(shops == null, m.working) { if (shops == null && !m.working) m.findShops() }
    // 설정에서 위치를 켜고 돌아오면 다시 찾는다
    var placed by remember { mutableStateOf(m.graph.locator.allowed) }
    fun look() {
        val now = m.graph.locator.allowed
        if (now && !placed) m.openShops()
        placed = now
    }
    LifecycleResumeEffect(Unit) {
        look()
        onPauseOrDispose {}
    }
    val turnOn = rememberTurnOn(Permit.PLACE, ::look)
    Page(m.message) {
        when {
            shops == null -> Heading("가까운 매장을\n찾고 있어요")
            shops.nearest != null -> {
                Heading("여기서 주문할까요?", above = "가장 가까운 매장")
                Tell(m)
                Panel {
                    Words(shops.nearest.name, Strong.copy(line = 1.25f), align = TextAlign.Center)
                    Words(shops.nearest.where(), Body, Modifier.padding(top = 6.dp), SubInk, TextAlign.Center)
                }
                if (shops.nearest.open) Big("네, 여기서 할게요") { m.openStore(shops.nearest) }
                else Say("${shops.nearest.closedNote(ZonedDateTime.now())}. 다른 매장을 골라 주세요.")
                if (shops.others.isNotEmpty()) {
                    Heading("다른 매장")
                    Stores(m, shops.others)
                }
            }
            else -> {
                Heading("어느 매장에서\n주문할까요?")
                Tell(m)
                if (!placed) Big("내 위치로 찾기", onClick = turnOn)
                if (shops.byName) NameSearch(m, if (placed) Look.MAIN else Look.PLAIN)
                Stores(m, shops.others)
            }
        }
    }
}

private fun StoreSummary.where() = listOfNotNull(branch, distanceM?.let(::walk)).joinToString(", ")

@Composable
private fun Stores(m: AppModel, stores: List<StoreSummary>) = Rows {
    stores.forEachIndexed { i, store ->
        LaunchedEffect(store.storeId) { m.loadCover(store.storeId) }
        ListRow(
            store.storeId, m.covers[store.storeId].orEmpty(), store.name,
            notes = if (store.open) listOf(store.where()) else listOf(store.closedNote(ZonedDateTime.now())),
            sold = !store.open, last = i == stores.lastIndex,
        ) { m.openStore(store) }
    }
}

/** 위치를 모를 때 */
@Composable
private fun NameSearch(m: AppModel, look: Look) {
    val name = rememberTextFieldState()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Entry(name, "매장 이름") { m.searchShops(name.text.toString()) }
        Big("찾기", look) { m.searchShops(name.text.toString()) }
    }
}

/** 줄이 이어지는 목록 */
@Composable
private fun Rows(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.pull(8.dp), content = content)

/* ── 앱 첫 화면 ── */

@Composable
fun HomeScreen(m: AppModel, saved: Saved) {
    val menu = m.catalog ?: return
    val visit = saved.visits[menu.storeId]
    val sold by m.orders.soldOut.collectAsState()
    val count = visit?.count ?: 0
    val given = saved.liveHandoff?.takeIf { it.storeId == menu.storeId }
    val past = m.past.isNotEmpty()
    val again = past && count == 0 && given == null
    val picks = m.past.ifEmpty { listOfNotNull(menu.popular(sold[menu.storeId].orEmpty())) }

    Page(m.message, dock = if (count > 0 && given == null) ({ CartBar(m, saved, menu.storeId) }) else null) {
        Row(
            Modifier.fillMaxWidth().press("shop") { m.openShops() }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Ends({ Words("${menu.name} ${menu.branch}", Type(18f, 700, 1.3f), color = SubInk) }, { LinkWords("매장 바꾸기") }, Modifier.fillMaxWidth())
        }
        saved.orders.forEach { OrderRow(it, menu.storeId) { m.openTicket(it.orderId) } }
        if (given != null) {
            NumberRow("given", won((saved.handoffOrder?.totalWon ?: given.cart.totalWon)), "키오스크에서 결제 중") { m.go(Screen.SENT) }
        }
        TextSizes(saved.textSize, m::setTextSize)
        Tell(m)
        if (again) {
            Picks(m, menu, picks, "지난번처럼 드실까요?", "그대로 담기", Look.MAIN)
            Words("다른 걸 드시려면 아래에서 고르세요", Type(18f, 700, 1.35f), Modifier.pull(2.dp, 6.dp).fillMaxWidth(), SubInk, TextAlign.Center)
            Kinds(m, menu, "다른 메뉴")
        } else {
            Kinds(m, menu, if (count > 0) "더 고를 메뉴" else "무엇을 드실래요?")
            if (picks.isNotEmpty()) {
                Picks(m, menu, picks, if (past) "지난번처럼 드실까요?" else "많이 찾는 메뉴", if (past) "그대로 담기" else "이걸로 담기", Look.PLAIN)
            }
        }
    }
}

@Composable
private fun Kinds(m: AppModel, menu: Catalog, title: String) {
    Heading(title)
    Rows {
        menu.kinds.forEachIndexed { i, kind ->
            val photos = remember(menu, kind) { kind.itemIds.firstOrNull()?.let(menu::item)?.let { menu.photoLayers(it, it.defaultOptions) }.orEmpty() }
            ListRow(kind.categoryId, photos, kind.easyName, last = i == menu.kinds.lastIndex) { m.openList(kind.categoryId) }
        }
    }
}

/** 고른 것까지 한 번에 담는 카드. 여럿이면 첫째만 크게 보인다 */
@Composable
private fun Picks(m: AppModel, menu: Catalog, picks: List<Pick>, title: String, button: String, look: Look) {
    Heading(title)
    PickCard(menu, picks.first())
    Big(button, look) { m.put(picks.first()) }
    if (picks.size > 1) {
        Rows {
            picks.drop(1).forEachIndexed { i, pick ->
                val line = pick.lines.first()
                val item = menu.item(line.itemId) ?: return@forEachIndexed
                ListRow(
                    pick, menu.photoLayers(item, line.options), menu.title(item, line.options),
                    notes = listOf(menu.describe(item, line.options), won(pick.totalWon)).filter { it.isNotEmpty() }, last = i == picks.size - 2,
                ) { m.put(pick) }
            }
        }
    }
}

@Composable
private fun PickCard(menu: Catalog, pick: Pick) = Panel {
    val line = pick.lines.first()
    val item = menu.item(line.itemId) ?: return@Panel
    Food(menu.photoLayers(item, line.options), Modifier.padding(bottom = 18.dp).fillMaxWidth().height(150.dp), big = true)
    Words(menu.title(item, line.options) + if (line.quantity > 1) " ${line.quantity}개" else "", Type(23f), align = TextAlign.Center)
    if (item.oldName.isNotEmpty()) Words(item.oldName, Type(16f, 600, 1.4f), Modifier.padding(top = 2.dp), SubInk, TextAlign.Center)
    CardNote(menu.describe(item, line.options))
    if (pick.lines.size > 1) CardNote("외 ${pick.lines.size - 1}가지")
    Words(won(pick.totalWon), Strong, Modifier.padding(top = 8.dp), align = TextAlign.Center)
    pick.beforeWon?.let { CardNote("지난번에는 ${won(it)}이었어요") }
}

@Composable
private fun CardNote(text: String) {
    if (text.isNotEmpty()) Words(text, Body, Modifier.padding(top = 6.dp), SubInk, TextAlign.Center)
}

@Composable
private fun TextSizes(size: Int, onPick: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Words("글자 크기", Type(17f, 700, 1.2f), Modifier.weight(1f))
    listOf("보통" to 18f, "크게" to 24f, "아주 크게" to 31f).forEachIndexed { i, (name, px) ->
        val on = i == size
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Ink else Card)
                .press("size$i", role = Role.RadioButton) { onPick(i) }.says("글자 크기 $name").semantics { selected = on },
            Alignment.Center,
        ) { Words("가", Type(px, 800, 1f), color = if (on) Color.White else Ink, scale = fixed()) }
    }
}

/** 끝나지 않은 내 주문 한 줄 */
@Composable
private fun OrderRow(order: Order, here: String, onClick: () -> Unit) {
    val state = when (order.status) {
        OrderStatus.READY -> "나왔어요"
        OrderStatus.CANCELLED -> "취소됐어요"
        OrderStatus.ACCEPTANCE_PENDING -> "번호를 기다려요"
        else -> "만들고 있어요"
    }
    val number = order.ticket?.number?.let { "${it}번" } ?: "결제됨"
    NumberRow(order.orderId, number, state + if (order.storeId == here) "" else " · ${order.storeLabel}", order.status == OrderStatus.READY, onClick)
}

@Composable
private fun NumberRow(key: Any, strong: String, text: String, ready: Boolean = false, onClick: () -> Unit) {
    val ink = if (ready) Color.White else Ink
    Opener(key, onClick, background = if (ready) Ink else Soft, ink = if (ready) Color.White else Act) {
        Ends({ Words(strong, Type(23f, 700, 1.25f, tight = 0.03f), color = ink) }, { Words(text, Type(18f), color = ink) }, together = true)
    }
}

@Composable
private fun CartBar(m: AppModel, saved: Saved, storeId: String) {
    val visit = saved.visits[storeId] ?: return
    Big("담은 메뉴 ${visit.count}개", end = won(visit.cart.totalWon)) { m.go(Screen.CART) }
}

/* ── 메뉴 목록 ── */

@Composable
fun ListScreen(m: AppModel, saved: Saved) {
    val menu = m.catalog ?: return
    val kind = menu.categories.find { it.categoryId == m.categoryId } ?: return
    val soldOut by m.orders.soldOut.collectAsState()
    val sold = soldOut[menu.storeId].orEmpty()
    val visit = saved.visits[menu.storeId]
    val items = kind.itemIds.mapNotNull(menu::item).filter { it.active }
    val given = saved.liveHandoff?.storeId == menu.storeId
    Page(m.message, dock = if ((visit?.count ?: 0) > 0 && !given) ({ CartBar(m, saved, menu.storeId) }) else null) {
        Back { m.go(Screen.HOME) }
        Heading(kind.easyName, above = "${menu.name} ${menu.branch}")
        Tell(m)
        Rows {
            items.forEachIndexed { i, item ->
                val gone = "item:${item.itemId}" in sold
                val inCart = visit?.lines.orEmpty().filter { it.itemId == item.itemId }.sumOf { it.quantity }
                val facts = listOf(item.heat, item.otherTemperature, if (inCart > 0) "${inCart}개 담음" else "").filter { it.isNotEmpty() }.joinToString(" · ")
                ListRow(
                    item.itemId, remember(menu, item) { menu.photoLayers(item, item.defaultOptions) }, item.easyName, item.oldName,
                    notes = if (gone) listOf("오늘은 다 팔렸어요") else listOf(won(item.priceWon) + if (menu.pricedFrom(item)) "부터" else "", facts).filter { it.isNotEmpty() },
                    sold = gone, last = i == items.lastIndex,
                ) { m.openItem(item) }
            }
        }
        Big("이전", Look.PLAIN) { m.go(Screen.HOME) }
    }
}

/* ── 고르기 ── */

@Composable
fun ItemScreen(m: AppModel) {
    val menu = m.catalog ?: return
    val draft = m.draft ?: return
    val item = draft.item
    val soldOut by m.orders.soldOut.collectAsState()
    val sold = soldOut[menu.storeId].orEmpty()
    val left = menu.left(item, draft.options, sold)
    val price = won(menu.unitWon(item, draft.options) * draft.quantity)
    Page(
        m.message,
        dock = {
            if (left.isNotEmpty()) Big("${josa(left.first().easyName, "을", "를")} 골라 주세요", Look.NEEDED) { m.putDraft() }
            else Big(if (draft.line == null) "담기" else "이대로 바꾸기", end = price) { m.putDraft() }
        },
    ) {
        Back(m::leaveItem)
        Heading(menu.title(item, draft.options), above = "${menu.name} ${menu.branch}", old = item.oldName)
        Tell(m)
        Panel {
            Food(menu.photoLayers(item, draft.options), Modifier.padding(bottom = 18.dp).fillMaxWidth().height(150.dp), big = true)
            val what = menu.describe(item, draft.options)
            if (what.isNotEmpty()) Words(what, Body, Modifier.padding(top = 6.dp, bottom = 8.dp), SubInk, TextAlign.Center)
            Words(price + if (menu.pricedFrom(item, draft.options)) "부터" else "", Strong, align = TextAlign.Center)
        }
        menu.visibleGroups(item, draft.options).forEach { group ->
            val need = m.needed?.takeIf { it.groupId == group.groupId }
            Choices(group, draft.options[group.groupId].orEmpty(), sold, need) { m.choose(group, it) }
        }
        if (!item.hideQuantity) {
            Column(Modifier.padding(top = 6.dp), Arrangement.spacedBy(12.dp)) {
                Words("수량", Name)
                Stepper("draft", draft.quantity, item.maxQuantity) { m.changeQuantity(it) }
            }
        }
        Big("이전", Look.PLAIN, onClick = m::leaveItem)
    }
}

/** 고를 묶음 하나. [need] 가 바뀌면 이 묶음으로 옮겨 가고 테두리로 알린다 */
@Composable
private fun Choices(group: OptionGroup, picked: List<String>, sold: Set<String>, need: Need?, onPick: (String) -> Unit) {
    val here = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    // 테두리는 자리를 밀지 않게 묶음 바깥에 그리고, 옮겨 갈 때는 테두리까지 보이게 한다
    val gap = with(LocalDensity.current) { 10.dp.toPx() }
    LaunchedEffect(need) { if (need != null) here.bringIntoView(size.toSize().toRect().inflate(gap * 1.5f)) }
    val mark = if (need == null) Modifier else Modifier.drawBehind {
        drawRoundRect(Orange, Offset(-gap, -gap), Size(size.width + gap * 2, size.height + gap * 2), CornerRadius(24.dp.toPx()), Stroke(4.dp.toPx()))
    }
    Column(Modifier.bringIntoViewRequester(here).onSizeChanged { size = it }.then(mark), Arrangement.spacedBy(10.dp)) {
        Words(group.easyName, Name, Modifier.padding(top = 6.dp).semantics { heading() })
        if (!group.single) Words("여러 개 고를 수 있어요", Small, Modifier.pull(6.dp), SubInk)
        group.options.forEach { Choice(group, it, it.optionId in picked, soldKey(group.groupId, it.optionId) in sold) { onPick(it.optionId) } }
    }
}

@Composable
private fun Choice(group: OptionGroup, option: Option, on: Boolean, sold: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    // 고른 뒤에 다 팔린 추가는 눌러서 뺄 수 있게 고른 모양으로 둔다
    val drop = on && sold && !group.single
    val lit = on && !sold || drop
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (lit) Soft else Color.White).border(2.dp, if (lit) Act else Edge, shape)
            .press("${group.groupId}:${option.optionId}", !sold || drop, if (group.single) Role.RadioButton else Role.Checkbox, onClick)
            .semantics { if (group.single) selected = lit else toggleableState = ToggleableState(lit) }
            .alpha(if (sold && !drop) 0.55f else 1f).heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 16.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Ends(
            {
                Column {
                    Words(option.easyName, Type(19f))
                    val note = if (drop) "다 팔렸어요. 눌러서 빼 주세요" else if (sold) "다 팔렸어요" else option.noteLine()
                    if (note.isNotEmpty()) Words(note, if (sold) Small.copy(weight = 800) else Small, Modifier.padding(top = 3.dp), if (sold) SoldRed else SubInk)
                }
            },
            { if (option.priceDeltaWon > 0) Words("+${won(option.priceDeltaWon)}", Type(18f)) },
            Modifier.weight(1f),
        )
        Check(lit)
    }
}
