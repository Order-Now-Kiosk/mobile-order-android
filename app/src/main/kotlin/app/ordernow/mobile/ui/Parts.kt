package app.ordernow.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.ordernow.core.model.Photo
import coil3.compose.AsyncImage

/** 누름을 받을지 정하는 것. 화면마다 하나를 함께 쓴다 */
val LocalTapGuard = compositionLocalOf { TapGuard(System::currentTimeMillis) }

/** 누르는 곳. [key] 가 같으면 같은 단추로 본다 */
fun Modifier.press(key: Any, enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit) = composed {
    val guard = LocalTapGuard.current
    val large = LocalTextScale.current > 1f
    clickable(enabled = enabled, role = role) { if (guard.allows(key, large)) onClick() }
}

/** 화면을 읽어 주는 기능이 그림이나 부호 대신 읽을 말 */
fun Modifier.says(text: String) = clearAndSetSemantics { contentDescription = text }

/* ── 화면 틀 ── */

private val GUTTER = 20.dp

/** 한 화면. [dock] 은 내용이 길어도 늘 아래에 있다. [message] 가 바뀌면 보이게 맨 위로 간다 */
@Composable
fun Page(message: String? = null, dock: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(message) { if (message != null) scroll.animateScrollTo(0) }
    Column(Modifier.fillMaxSize().background(Color.White).windowInsetsPadding(WindowInsets.safeDrawing)) {
        BoxWithConstraints(Modifier.weight(1f)) {
            Stack(content, Modifier.verticalScroll(scroll).heightIn(min = maxHeight).padding(start = GUTTER, top = 14.dp, end = GUTTER, bottom = GUTTER))
        }
        if (dock != null) {
            Column(
                Modifier.fillMaxWidth().drawBehind { drawLine(Hairline, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                    .padding(start = GUTTER, top = 15.dp, end = GUTTER, bottom = 14.dp),
                Arrangement.spacedBy(10.dp),
                content = dock,
            )
        }
    }
}

/** 화면 제목. 위의 작은 글과 아래의 설명은 없어도 된다 */
@Composable
fun Heading(title: String, above: String? = null, below: String? = null, old: String = "", align: TextAlign = TextAlign.Start) =
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        above?.let { Words(it, Small, color = SubInk) }
        Words(title, Title, Modifier.fillMaxWidth().semantics { heading() }, align = align)
        if (old.isNotEmpty()) Words(old, OldName, Modifier.padding(top = 4.dp), SubInk)
        below?.let { Words(it, Body.copy(line = 1.4f), color = SubInk) }
    }

private val OldName = Type(16f, 600, 1.4f)

/** 손님에게 하는 말. 화면을 읽어 주는 기능도 바로 읽는다 */
@Composable
fun Say(text: String) = Words(
    text, Type(18f, 700, 1.35f),
    Modifier.fillMaxWidth().background(Amber, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
)

private const val REST = "rest"

/** 위에서 아래로 고르게 놓는다. 화면이 남으면 [Middle] 이나 [Rest] 가 남는 자리를 차지하고, 모자라면 아무것도 줄이지 않고 아래로 넘친다 */
@Composable
private fun Stack(content: @Composable () -> Unit, modifier: Modifier) = Layout(content, modifier) { children, limits ->
    val gap = GUTTER.roundToPx()
    val placed = children.map { it.measure(Constraints(maxWidth = limits.maxWidth)) }
    val total = placed.sumOf { it.height } + gap * (placed.size - 1)
    val rest = (limits.minHeight - total).coerceAtLeast(0)
    layout(limits.maxWidth, total + rest) {
        var y = 0
        placed.forEachIndexed { i, child ->
            val extra = if (children[i].layoutId == REST) rest else 0
            child.place(0, y + extra / 2)
            y += child.height + extra + gap
        }
    }
}

/** 화면 가운데에 두는 말. 뒤의 단추는 화면 아래에 놓인다 */
@Composable
fun Middle(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.layoutId(REST).fillMaxWidth(), Arrangement.spacedBy(24.dp), Alignment.CenterHorizontally, content)

/** 남는 자리. 뒤에 오는 것을 화면 아래로 보낸다 */
@Composable
fun Rest() = Spacer(Modifier.layoutId(REST))

/* ── 단추 ── */

enum class Look { MAIN, PLAIN, NEEDED }

/** 큰 단추. [end] 가 있으면 글과 금액을 양 끝에 놓는다 */
@Composable
fun Big(text: String, look: Look = Look.MAIN, end: String? = null, height: Int = 60, type: Type = Button, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val color = when (look) {
        Look.MAIN -> Color.White
        Look.PLAIN -> Ink
        Look.NEEDED -> Act
    }
    Box(
        Modifier.fillMaxWidth().clip(shape).background(if (look == Look.MAIN) Act else Color.White)
            .then(
                when (look) {
                    Look.MAIN -> Modifier
                    Look.PLAIN -> Modifier.border(2.dp, StrongEdge, shape)
                    Look.NEEDED -> Modifier.border(3.dp, Act, shape)
                },
            )
            .press("big:$text", onClick = onClick).heightIn(min = (height * LocalTextScale.current).dp)
            .padding(horizontal = if (end == null) 14.dp else 22.dp, vertical = if (end == null) 16.dp else 14.dp),
        Alignment.Center,
    ) {
        if (end == null) Words(text, type, color = color, align = TextAlign.Center)
        else Ends({ Words(text, type, color = color) }, { Words(end, type, color = color) }, Modifier.fillMaxWidth(), 10.dp)
    }
}

/** 시안에서 위아래 간격을 조금 당긴 곳. 목록이 비면 높이가 0 이다 */
fun Modifier.pull(top: Dp, bottom: Dp = 0.dp) = layout { box, limits ->
    val placed = box.measure(limits)
    layout(placed.width, (placed.height - (top + bottom).roundToPx()).coerceAtLeast(0)) { placed.place(0, -top.roundToPx()) }
}

/** 맨 위의 ‘이전’. 내용이 길어도 내려가지 않고 돌아간다 */
@Composable
fun Back(onClick: () -> Unit) = Box(
    Modifier.pull(6.dp, 4.dp).clip(RoundedCornerShape(14.dp)).background(Card).press("back", onClick = onClick).heightIn(min = 52.dp)
        .padding(start = 14.dp, top = 8.dp, end = 20.dp, bottom = 8.dp),
    Alignment.Center,
) { Words("‹ 이전", Type(17f, 700, 1.2f)) }

/** 회색 작은 단추 */
@Composable
fun Mini(text: String, of: String, modifier: Modifier = Modifier, strong: Boolean = false, key: Any = text, onClick: () -> Unit) = Box(
    modifier.clip(RoundedCornerShape(14.dp)).background(if (strong) Act else Card).press(key, onClick = onClick).heightIn(min = 52.dp).padding(8.dp).says("$of $text"),
    Alignment.Center,
) { Words(text, Type(17f, 700, 1.2f), color = if (strong) Color.White else Ink, align = TextAlign.Center) }

/** 밑줄 친 글 단추 */
@Composable
fun LinkWords(text: String) = Words(text, Type(18f, 700, 1.3f), color = Act, decoration = TextDecoration.Underline)

/** 눌러서 여는 한 줄 */
@Composable
fun Opener(key: Any, onClick: () -> Unit, modifier: Modifier = Modifier, background: Color = Soft, ink: Color = Act, content: @Composable () -> Unit) = Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(background).press(key, onClick = onClick).heightIn(min = 64.dp)
        .padding(horizontal = 18.dp, vertical = 16.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    Box(Modifier.weight(1f)) { content() }
    Arrow(ink)
}

@Composable
fun Arrow(color: Color = Act) = Words("›", Type(30f, 700, 1f), Modifier.clearAndSetSemantics {}, color, scale = fixed())

/** 시안에서 크기를 고정한 글자. 앱과 휴대폰의 글자 크기를 따라가지 않는다 */
@Composable
fun fixed() = 1f / LocalDensity.current.fontScale

/** 하나 빼기, 개수, 하나 더. 여러 메뉴가 함께 있으면 어느 메뉴인지([of]) 붙여 읽는다 */
@Composable
fun Stepper(key: Any, quantity: Int, max: Int, of: String = "", onChange: (Int) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().border(2.dp, Edge, shape).clip(shape).padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
        StepButton("−", "$of 하나 빼기".trim(), "$key-", quantity > 1) { onChange(-1) }
        Words("$quantity", Type(21f, 700, 1f), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, align = TextAlign.Center)
        StepButton("+", "$of 하나 더".trim(), "$key+", quantity < max) { onChange(1) }
    }
}

@Composable
private fun StepButton(sign: String, says: String, key: Any, enabled: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(60.dp, 56.dp).press(key, enabled, onClick = onClick).alpha(if (enabled) 1f else 0.28f).says(says),
    Alignment.Center,
) { Words(sign, Type(32f, 700, 1f), scale = fixed()) }

/* ── 사진 ── */

private val GRAY = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** 음식 사진. 세트는 감자튀김, 음료, 버거를 겹쳐 놓는다 */
@Composable
fun Food(photos: List<Photo>, modifier: Modifier = Modifier, big: Boolean = false, gray: Boolean = false) = Box(modifier, Alignment.Center) {
    val filter = if (gray) GRAY else null
    if (photos.size < 2) {
        photos.forEach { AsyncImage(it.url400, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, colorFilter = filter) }
    } else {
        Box(Modifier.fillMaxHeight().aspectRatio(1.15f, matchHeightConstraintsFirst = true)) {
            photos.zip(if (big) BIG_SET else SET).forEach { (photo, place) -> Layer(photo, place, filter) }
        }
    }
}

/** 겹친 사진 하나의 자리. 모두 틀에 대한 비율이다 */
private class Spot(val height: Float, val left: Float? = null, val right: Float? = null, val top: Float? = null)

private val SET = listOf(Spot(0.58f, left = 0.04f, top = 0.12f), Spot(0.66f, right = 0.10f, top = 0.04f), Spot(0.52f, left = 0.21f))
private val BIG_SET = listOf(Spot(0.70f, left = 0f, top = 0.04f), Spot(0.80f, right = 0.04f, top = 0f), Spot(0.52f, left = 0.21f))

@Composable
private fun BoxScope.Layer(photo: Photo, spot: Spot, filter: ColorFilter?) = BoxWithConstraints(Modifier.matchParentSize()) {
    AsyncImage(
        photo.url400, null,
        Modifier.align(if (spot.right != null) Alignment.TopEnd else if (spot.top != null) Alignment.TopStart else Alignment.BottomStart)
            .offset(maxWidth * (spot.left ?: -(spot.right ?: 0f)), maxHeight * (spot.top ?: 0f)).fillMaxHeight(spot.height),
        contentScale = ContentScale.FillHeight, colorFilter = filter,
    )
}

/* ── 목록 ── */

/** 사진, 이름, 설명, 화살표가 있는 한 줄. 이름 말고는 위에서 아래로 늘어놓는다 */
@Composable
fun ListRow(key: Any, photos: List<Photo>, name: String, old: String = "", notes: List<String> = emptyList(), sold: Boolean = false, last: Boolean = false, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().then(if (last) Modifier else Modifier.underline()).press(key, enabled = !sold, onClick = onClick)
        .alpha(if (sold) 0.55f else 1f).heightIn(min = 88.dp).padding(vertical = 14.dp),
    Arrangement.spacedBy(18.dp),
    Alignment.CenterVertically,
) {
    PhotoAndWords(photos, DpSize(72.dp, 60.dp), sold, Modifier.weight(1f)) {
        Words(name, Name)
        if (old.isNotEmpty()) Words(old, OldName, Modifier.padding(top = 2.dp), SubInk)
        notes.forEach { Words(it, if (sold) Body.copy(weight = 800) else Body, Modifier.padding(top = 4.dp), if (sold) SoldRed else SubInk) }
    }
    Box(Modifier.width(20.dp), Alignment.CenterEnd) { Arrow() }
}

fun Modifier.underline() = drawBehind { (size.height - 0.5.dp.toPx()).let { drawLine(Hairline, Offset(0f, it), Offset(size.width, it), 1.dp.toPx()) } }

/** 회색 카드 */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(22.dp), gap: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().background(Card, RoundedCornerShape(22.dp)).padding(padding), Arrangement.spacedBy(gap), Alignment.CenterHorizontally, content,
)

/** 고른 표시 */
@Composable
fun Check(on: Boolean) = Box(
    Modifier.size(32.dp).background(if (on) Act else Color.Transparent, CircleShape).border(2.dp, if (on) Act else StrongEdge, CircleShape),
    Alignment.Center,
) { if (on) Words("✓", Type(19f, 800, 1f), color = Color.White, scale = fixed()) }

/* ── 좁아도 안 잘리게 ── */

/** 음식 사진과 그 옆의 글. 글자가 커서 낱말이 갈라질 만큼 좁으면 사진을 글 위에 놓는다 */
@Composable
fun PhotoAndWords(photos: List<Photo>, size: DpSize, gray: Boolean, modifier: Modifier = Modifier, words: @Composable ColumnScope.() -> Unit) = Layout(
    { Column(content = words); if (photos.isNotEmpty()) Food(photos, Modifier.size(size), gray = gray) }, modifier,
) { children, limits ->
    val photo = children.getOrNull(1)?.measure(Constraints())
    val side = if (photo == null) 0 else photo.width + 18.dp.roundToPx()
    val beside = children[0].minIntrinsicWidth(Constraints.Infinity) <= limits.maxWidth - side
    val text = children[0].measure(Constraints(maxWidth = limits.maxWidth - if (beside) side else 0))
    val above = if (beside) 0 else (photo?.height ?: 0) + 10.dp.roundToPx()
    val tall = if (beside) maxOf(photo?.height ?: 0, text.height) else above + text.height
    layout(limits.maxWidth, tall) {
        photo?.place(0, if (beside) (tall - photo.height) / 2 else 0)
        text.place(if (beside) side else 0, if (beside) (tall - text.height) / 2 else above)
    }
}

/** 한 줄에 들어가면 양 끝에([together] 면 나란히), 안 들어가면 위아래로 놓는다 */
@Composable
fun Ends(start: @Composable () -> Unit, end: @Composable () -> Unit, modifier: Modifier = Modifier, gap: Dp = 12.dp, together: Boolean = false) = Layout(
    { Box { start() }; Box { end() } }, modifier,
) { (a, b), limits ->
    val height = limits.maxHeight
    val wide = a.maxIntrinsicWidth(height) + gap.roundToPx() + b.maxIntrinsicWidth(height) <= limits.maxWidth
    val first = a.measure(Constraints(maxWidth = limits.maxWidth))
    val second = b.measure(Constraints(maxWidth = limits.maxWidth))
    if (wide) {
        val tall = maxOf(first.height, second.height)
        val width = if (limits.hasFixedWidth) limits.maxWidth else first.width + gap.roundToPx() + second.width
        layout(width, tall) {
            first.place(0, (tall - first.height) / 2)
            second.place(if (together) first.width + gap.roundToPx() else width - second.width, (tall - second.height) / 2)
        }
    } else {
        layout(limits.maxWidth, first.height + 2.dp.roundToPx() + second.height) {
            first.place(0, 0)
            second.place(if (together) 0 else limits.maxWidth - second.width, first.height + 2.dp.roundToPx())
        }
    }
}

/** 단추 둘을 나란히. 낱말이 갈라질 만큼 좁으면 위아래로 놓는다 */
@Composable
fun Halves(gap: Dp = 10.dp, content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxWidth()) { buttons, limits ->
    val space = gap.roundToPx()
    val half = (limits.maxWidth - space * (buttons.size - 1)) / buttons.size
    if (buttons.all { it.minIntrinsicWidth(Constraints.Infinity) <= half }) {
        val tall = buttons.maxOf { it.minIntrinsicHeight(half) }
        val placed = buttons.map { it.measure(Constraints(half, half, tall, tall)) }
        layout(limits.maxWidth, tall) { placed.forEachIndexed { i, p -> p.place(i * (half + space), 0) } }
    } else {
        val placed = buttons.map { it.measure(Constraints(limits.maxWidth, limits.maxWidth)) }
        layout(limits.maxWidth, placed.sumOf { it.height } + space * (placed.size - 1)) {
            var y = 0
            placed.forEach {
                it.place(0, y)
                y += it.height + space
            }
        }
    }
}
