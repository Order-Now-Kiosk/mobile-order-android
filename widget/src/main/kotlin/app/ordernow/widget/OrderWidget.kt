package app.ordernow.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.TypedValue
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.ordernow.core.R as CoreR
import app.ordernow.core.order.WidgetFace
import kotlinx.coroutines.flow.Flow

/** 위젯이 보일 것과 눌렀을 때 열 곳은 앱이 안다 */
interface WidgetHost {
    val faces: Flow<WidgetFace>

    /** 앱에서 고른 글자 배율 */
    val textScale: Float

    fun open(face: WidgetFace): Intent

    /** 위젯만 남아 있는 동안 멈춰 있던 주문을 맞춘다 */
    fun catchUp()
}

private val INK = Color(0xFF16181D)
private val SOFT_INK = Color(0xFF4B515C)
private val LIGHT = Color(0xFFDFE2E8)
private val GREEN = Color(0xFF7DF0AE)
private val PADDING = 16.dp
private val GAP = 12.dp

/** 4×2 한 칸. 전체가 단추 하나다 */
class OrderWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val host = context.applicationContext as WidgetHost
        provideContent {
            val face by host.faces.collectAsState(null)
            face?.let { Card(it, host.textScale, host.open(it)) }
        }
    }

    companion object {
        suspend fun redraw(context: Context) = OrderWidget().updateAll(context)
    }
}

class OrderWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = OrderWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        (context.applicationContext as WidgetHost).catchUp()
    }
}

@Composable
private fun Card(face: WidgetFace, scale: Float, open: Intent) {
    val more = { n: Int -> if (n > 0) "외 ${n}건" else null }
    val small = 17 * scale
    val status = 19 * scale
    when (face) {
        is WidgetFace.Start -> Frame(R.drawable.card, open, "주문하기. ${face.place}") { StartFace(face, scale) }
        is WidgetFace.Numbers -> {
            val two = face.numbers.size > 1
            Frame(if (face.ready) R.drawable.card_ready else R.drawable.card, open, "${face.numbers.joinToString(", ") { "${it}번" }}. ${face.note}. ${face.place}") {
                Lines(
                    listOf(Line(face.place, small), Line(face.numbers.joinToString(" · ") + "번", if (two) 56f else 84f), Line(face.note, status)) + listOfNotNull(more(face.more)?.let { Line(it, small) }),
                    big = if (face.ready) Color.White else INK, note = if (face.ready) GREEN else Color(LocalContext.current.getColor(CoreR.color.action)), small = if (face.ready) LIGHT else SOFT_INK,
                )
            }
        }
        is WidgetFace.Waiting -> Frame(R.drawable.card_waiting, open, "${face.big}. ${face.note}. ${face.place}") {
            Lines(
                listOf(Line(face.place, small), Line(face.big, 52f), Line(face.note, status)) + listOfNotNull(more(face.more)?.let { Line(it, small) }),
                big = INK, note = INK, small = SOFT_INK,
            )
        }
    }
}

@Composable
private fun Frame(@DrawableRes background: Int, open: Intent, says: String, content: @Composable () -> Unit) = Column(
    GlanceModifier.fillMaxSize().appWidgetBackground().background(ImageProvider(background)).padding(PADDING)
        .clickable(actionStartActivity(open)).semantics { contentDescription = says },
    verticalAlignment = Alignment.CenterVertically,
    horizontalAlignment = Alignment.CenterHorizontally,
) { content() }

@Composable
private fun StartFace(face: WidgetFace.Start, scale: Float) {
    val place = sizes(listOf(Line(face.place, 17 * scale)), heightShare = 0.25f).single()
    val order = sizes(listOf(Line("주문하기", 34 * scale)), heightShare = 0.5f).single()
    Words(face.place, place, FontWeight.Medium, SOFT_INK)
    Spacer(GlanceModifier.height(GAP))
    Box(GlanceModifier.fillMaxSize().background(ImageProvider(R.drawable.go)), Alignment.Center) { Words("주문하기", order, FontWeight.Bold, Color.White) }
}

/** 둘째 줄이 번호나 금액이다. 번호의 ‘번’은 작게 쓴다 */
@Composable
private fun Lines(lines: List<Line>, big: Color, note: Color, small: Color) {
    val sizes = sizes(lines)
    lines.forEachIndexed { i, line ->
        if (i == 1 && line.text.endsWith("번")) {
            Row(verticalAlignment = Alignment.Bottom) {
                Words(line.text.dropLast(1), sizes[i], FontWeight.Bold, big)
                Words("번", sizes[i] * 0.38f, FontWeight.Bold, big)
            }
        } else {
            Words(line.text, sizes[i], if (i in 1..2) FontWeight.Bold else FontWeight.Medium, listOf(small, big, note).getOrElse(i) { small })
        }
    }
}

@Composable
private fun Words(text: String, size: Float, weight: FontWeight, color: Color) =
    Text(text, maxLines = 1, style = TextStyle(ColorProvider(color), size.sp, weight, textAlign = TextAlign.Center))

/**
 * 위젯 칸은 글자가 커져도 늘어나지 않는다. 휴대폰에서 키운 글자를 따라가되 칸을 넘기지 않는 크기(sp)를 줄마다 돌려준다.
 * 안드로이드 14부터는 큰 글자를 덜 키우므로 sp 와 dp 를 나눗셈으로 바꾸지 않는다
 */
@Composable
private fun sizes(lines: List<Line>, heightShare: Float = 1f): List<Float> {
    val size = LocalSize.current
    val metrics = LocalContext.current.resources.displayMetrics
    fun dp(sp: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics) / metrics.density
    fun sp(dp: Float) = if (Build.VERSION.SDK_INT >= 34) TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, dp * metrics.density, metrics) else dp / dp(1f)
    return fit(lines.map { it.copy(size = dp(it.size)) }, (size.width - PADDING * 2).value, (size.height - PADDING * 2).value * heightShare).map(::sp)
}
