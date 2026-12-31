package app.ordernow.mobile.ui

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.HandoffWay
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.PaymentStatus
import app.ordernow.core.model.Receipt
import app.ordernow.core.order.Saved
import app.ordernow.core.order.refundWords
import app.ordernow.core.order.waiting
import app.ordernow.core.text.toward
import app.ordernow.core.text.won
import app.ordernow.mobile.dummy.ClaimedButton
import app.ordernow.mobile.nfc.KioskReader
import kotlinx.coroutines.delay

/* ── 휴대폰 대기 ── */

@Composable
fun HandoffScreen(m: AppModel) {
    val touch = m.touch ?: return
    val nfc = m.graph.nfc
    val context = LocalContext.current
    var nfcOn by remember { mutableStateOf(nfc?.isEnabled == true) }
    LifecycleResumeEffect(Unit) {
        nfcOn = nfc?.isEnabled == true
        m.touchSeen()
        onPauseOrDispose {}
    }
    val tapping = touch.way == HandoffWay.NFC
    Bright(full = !tapping)
    if (HandoffWay.NFC in m.ways && nfcOn && touch.reading) Reading(m)

    Page(m.message) {
        Middle {
            when {
                tapping && !nfcOn -> {
                    PhoneMark()
                    Words("휴대폰의 NFC를\n켜 주세요", Title, align = TextAlign.Center)
                    Words("켜고 돌아오면 이어서 할 수 있어요.", Small, color = SubInk, align = TextAlign.Center)
                }
                tapping -> {
                    PhoneMark()
                    Words("키오스크에\n휴대폰을 대세요", Title, align = TextAlign.Center)
                    if (m.message == null) Words("불이 켜진 곳에 대면 메뉴만 넘어가요. 아직 돈은 나가지 않아요.", Small, color = SubInk, align = TextAlign.Center) else Tell(m)
                }
                touch.codeLost -> Words("인터넷이 끊겼어요. 다시 이어지면 QR코드가 나와요", Title, align = TextAlign.Center)
                else -> {
                    if (touch.code != null) QrCode(touch.code) else Box(Modifier.width(259.dp).aspectRatio(1f))
                    Words("키오스크에\nQR코드를 대세요", Title, align = TextAlign.Center)
                    if (m.message == null) Words("불이 켜진 곳에 이 화면을 대세요. 메뉴만 넘어가고, 아직 돈은 나가지 않아요.", Small, color = SubInk, align = TextAlign.Center) else Tell(m)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tapping && !nfcOn) Big("NFC 켜기") { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
            if (tapping && nfcOn && !touch.reading) Big("다시 대기") { m.startTouch(HandoffWay.NFC) }
            m.ways.find { it != touch.way }?.let { other ->
                Big(if (other == HandoffWay.QR) "QR코드로 넘기기" else "휴대폰 대서 넘기기", Look.PLAIN) { m.startTouch(other) }
            }
            Big("이전", Look.PLAIN) { m.go(Screen.PAY) }
            if (touch.code != null && m.graph.connector.dummy?.separate == true) ClaimedButton { m.claimed() }
        }
    }
}

/** 이 화면을 보는 동안만 키오스크에 댄 것을 읽는다 */
@Composable
private fun Reading(m: AppModel) {
    val activity = LocalActivity.current ?: return
    val reader = remember(activity) { KioskReader(activity, m::touched) }
    LifecycleResumeEffect(reader) {
        reader.start()
        onPauseOrDispose { reader.stop() }
    }
}

/** 화면이 꺼지지 않게 하고, [full] 이면 가장 밝게 한다. 나가면 되돌린다 */
@Composable
private fun Bright(full: Boolean) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, full) {
        fun light(level: Float) {
            window.attributes = window.attributes.apply { screenBrightness = level }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (full) light(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL)
        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            light(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
    }
}

/** 휴대폰과 두 줄 물결. 시안의 그림과 같은 좌표다 */
@Composable
private fun PhoneMark() {
    val color = Act
    Canvas(Modifier.width(170.dp).aspectRatio(86f / 84f)) {
        val line = Stroke(5f, cap = StrokeCap.Round)
        val waves = Path().apply {
            moveTo(74f, 46f)
            relativeQuadraticTo(8f, 14f, 0f, 28f)
            moveTo(86f, 38f)
            relativeQuadraticTo(14f, 22f, 0f, 44f)
        }
        scale(size.width / 86f, Offset.Zero) {
            translate(-16f, -20f) {
                drawRoundRect(color, Offset(20f, 24f), Size(40f, 76f), CornerRadius(8f), line)
                drawPath(waves, color, style = line)
            }
        }
    }
}

/* ── 넘긴 뒤 ── */

private const val NEXT_MS = 3_000L
private const val LONG_MS = 10_000L

@Composable
fun SentScreen(m: AppModel, saved: Saved) {
    val handoff = saved.handoff ?: return
    val order = saved.handoffOrder?.takeIf { it.status != OrderStatus.CANCELLED }
    // 키오스크가 곧바로 카드 화면으로 가지 못하면 거기서 이어 고르게 한다
    var late by remember(handoff.handoffId) { mutableStateOf(false) }
    LaunchedEffect(handoff.status, order == null) {
        late = false
        if (order == null) {
            delay(NEXT_MS)
            late = handoff.status == HandoffStatus.CLAIMED && m.graph.connector.hearsKiosk
        }
    }
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(m.takingBack) {
        long = false
        if (m.takingBack) {
            delay(LONG_MS)
            long = true
        }
    }
    val paying = order != null && (order.payment.waiting || order.paid)
    val (title, note) = sentWords(handoff.status, order?.payment?.status, paying, m.takingBack, late, long)
    Page(m.message) {
        Middle {
            Words(title, Title, align = TextAlign.Center)
            if (note.isNotEmpty()) Words(note, Small, color = SubInk, align = TextAlign.Center)
            Tell(m)
        }
        if (!paying && !m.takingBack) Big("휴대폰에서 메뉴 고치기", Look.PLAIN) { m.takeBack() }
    }
}

/** 넘긴 뒤의 제목과 그 아래 말 */
internal fun sentWords(handoff: HandoffStatus, payment: PaymentStatus?, paying: Boolean, takingBack: Boolean, late: Boolean, long: Boolean) = when {
    paying && takingBack -> "이미 카드를 읽었어요" to "지금 결제하고 있어요."
    paying -> "결제하고 있어요\n카드를 빼지 마세요" to ""
    takingBack -> "가져오는 중이에요" to if (long) "키오스크에서 ‘이전’을 눌러 주세요." else ""
    handoff == HandoffStatus.PENDING -> "메뉴를 넘기고 있어요" to "잠깐만 기다려 주세요."
    payment == PaymentStatus.FAILED -> "결제가\n안 됐어요" to "돈은 나가지 않았어요. 고른 메뉴는 그대로 있어요. 키오스크에서 다른 카드로 다시 해 주세요."
    late -> "키오스크에서\n이어서 주문하세요" to "아직 결제 전이에요."
    else -> "메뉴를 넘겼어요\n카드를 꽂아 주세요" to "아직 결제 전이에요. 카드 넣는 곳은 키오스크 아래에 있어요."
}

/* ── 번호 ── */

@Composable
fun TicketScreen(m: AppModel, saved: Saved) {
    val order = saved.orders.find { it.orderId == m.ticketId } ?: return
    val context = LocalContext.current
    val cancelled = order.status == OrderStatus.CANCELLED
    val ready = order.status == OrderStatus.READY
    val number = order.ticket?.number
    val notices = noticesAllowed(m, ask = order.status == OrderStatus.ACCEPTED || order.status == OrderStatus.ACCEPTANCE_PENDING)
    Page(m.message) {
        Heading(
            when {
                cancelled -> "주문이 취소됐어요"
                ready -> "준비됐어요"
                number == null -> "결제는 됐어요"
                else -> "만들고 있어요"
            },
            above = order.storeLabel,
        )
        Tell(m)
        val loginLost by m.orders.loginLost.collectAsStateWithLifecycle()
        if (loginLost) {
            Say("로그인이 풀려서 새 소식을 못 받고 있어요. 번호판을 봐 주세요.")
            Big("휴대폰 번호 확인하기", Look.PLAIN) { m.signIn() }
        }
        if (m.cardOut) Say("키오스크에 꽂은 카드를 빼 주세요.")
        when {
            cancelled -> Say(refundWords(order))
            number == null -> {
                NumberCard(null, "번호를 기다리고 있어요", ready = false)
                Say("매장에 주문을 넣고 있어요. 다시 결제하지 마세요.")
            }
            else -> NumberCard(number, if (ready) "${toward(order.counter)} 오세요" else null, ready)
        }
        if (!notices && !cancelled && !ready) Say("알림이 꺼져 있어요. 번호판을 봐 주세요.")
        Summary(m.menus[order.storeId], order.fulfillment, order.lines, if (order.refunding) "낸 돈" else if (cancelled) "돌려 드린 돈" else "결제했어요", order.totalWon)
        if (order.status == OrderStatus.ACCEPTED) {
            Words(
                (if (notices) "준비되면 휴대폰이 울려요. 화면을 꺼도 괜찮아요.\n" else "") + "취소는 매장 직원에게 말씀해 주세요.",
                Small, color = SubInk,
            )
        }
        Rest()
        Halves {
            val small = Type(17f, 800)
            Big("바탕화면 보기", Look.PLAIN, type = small) { context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)) }
            Big("더 주문하기", Look.PLAIN, type = small) { m.leaveTicket() }
        }
        if (!cancelled) ReceiptPart(m)
    }
}

/** ‘나왔어요’를 알릴 수 있는지. 처음에는 번호를 받은 이 화면에서 묻는다 */
@Composable
private fun noticesAllowed(m: AppModel, ask: Boolean): Boolean {
    var allowed by remember { mutableStateOf(m.graph.notifier.allowed) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(RequestPermission()) {
        allowed = m.graph.notifier.allowed
        m.graph.registerPush()
    }
    LaunchedEffect(ask) {
        if (ask && !allowed && !asked && Build.VERSION.SDK_INT >= 33) {
            asked = true
            launcher.launch(POST_NOTIFICATIONS)
        }
    }
    LifecycleResumeEffect(Unit) {
        allowed = m.graph.notifier.allowed
        onPauseOrDispose {}
    }
    return allowed
}

@Composable
private fun NumberCard(number: Int?, below: String?, ready: Boolean) = Column(
    Modifier.fillMaxWidth().background(if (ready) Ink else Soft, RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 28.dp),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterHorizontally,
) {
    val ink = if (ready) Color.White else Ink
    if (number != null) {
        Words("주문 번호", Small, color = if (ready) Hairline else SubInk)
        Words("$number", Type(118f, 900, 0.9f, tight = 0.05f), color = ink, scale = fixed())
    }
    if (below != null) Words(below, Type(22f, 800), color = ink, align = TextAlign.Center)
}

@Composable
private fun ReceiptPart(m: AppModel) {
    val here = remember { BringIntoViewRequester() }
    val receipt = m.receipt
    LaunchedEffect(receipt) { if (receipt != null) here.bringIntoView() }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(here), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        Box(Modifier.press("receipt") { m.showReceipt() }.heightIn(min = 52.dp).padding(horizontal = 20.dp), Alignment.Center) {
            LinkWords(if (receipt == null) "영수증" else "영수증 접기")
        }
        if (receipt != null) ReceiptCard(receipt)
    }
}

@Composable
private fun ReceiptCard(receipt: Receipt) = Panel(padding = PaddingValues(horizontal = 22.dp, vertical = 20.dp), gap = 12.dp) {
    Words(receipt.storeName, Name, Modifier.fillMaxWidth())
    receipt.approvedAt?.let { ReceiptRow("결제한 때", it) }
    receipt.lines.forEach { ReceiptRow("${it.label} ${it.quantity}개", won(it.amountWon)) }
    ReceiptRow("부가세", won(receipt.vatWon))
    ReceiptRow("합계", won(receipt.totalWon), strong = true)
    receipt.cardName?.let { ReceiptRow("카드", listOfNotNull(it, receipt.maskedPan?.takeLast(4)).joinToString(" ")) }
    receipt.approvalNo?.let { ReceiptRow("승인번호", it) }
    ReceiptRow("사업자번호", receipt.businessNo)
}

@Composable
private fun ReceiptRow(label: String, value: String, strong: Boolean = false) = Ends(
    { Words(label, Body, color = SubInk) }, { Words(value, if (strong) Strong else Type(18f)) }, Modifier.fillMaxWidth(),
)
