package app.ordernow.mobile.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

private const val ROUND_MS = 2_400

/** 한 번 도는 동안 휴대폰이 닿고, 떨어지고, 돌아온 때 */
private const val TOUCHED = 0.32f
private const val LEFT = 0.76f
private const val BACK = 0.96f

/** 키오스크에서 켜지는 불빛. 시안의 기기와 같은 색이다 */
private val Lit = Color(0xFF1FB566)
private val LitInk = Color(0xFF0A6B3C)
private val LitSoft = Color(0xFFE4F8EC)
private val Metal = Color(0xFFE6E9ED)

/** 그림의 크기와 휴대폰 대는 곳의 가운데 */
private const val W = 212f
private const val H = 264f
private val SPOT = Offset(105f, 204f)
private val PHONE = Size(50f, 92f)
private val FAR = Offset(30f, 212f)
private val NEAR = Offset(105f, 216f)

/** 휴대폰을 키오스크의 불 켜진 곳에 댔다 떼는 그림. 휴대폰에서 움직임을 꺼 두었으면 댄 채로 멈춰 있다 */
@Composable
fun TouchShow() {
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    if (moving) {
        val at by rememberInfiniteTransition().animateFloat(0f, 1f, InfiniteRepeatableSpec(tween(ROUND_MS, easing = LinearEasing)))
        TouchPicture { at }
    } else TouchPicture { (TOUCHED + LEFT) / 2 }
}

/** [at] 은 한 번 도는 동안의 어디쯤인지(0..1) */
@Composable
fun TouchPicture(at: () -> Float) {
    val act = Act
    val soft = Soft
    Canvas(Modifier.width(W.dp).aspectRatio(W / H)) {
        scale(size.width / W, Offset.Zero) {
            val now = at()
            val near = when {
                now < TOUCHED -> FastOutSlowInEasing.transform(now / TOUCHED)
                now < LEFT -> 1f
                now < BACK -> 1f - FastOutSlowInEasing.transform((now - LEFT) / (BACK - LEFT))
                else -> 0f
            }
            kiosk(act, soft)
            if (now in TOUCHED..LEFT) ripples((now - TOUCHED) / (LEFT - TOUCHED))
            phone(lerp(FAR, NEAR, near), act, touched = near == 1f)
        }
    }
}

/** 세로로 선 키오스크. 화면 아래 왼쪽에 휴대폰 대는 곳, 가운데에 카드 넣는 곳, 오른쪽에 번호표 나오는 곳이 있다 */
private fun DrawScope.kiosk(act: Color, soft: Color) {
    drawRoundRect(Metal, Offset(74f, 4f), Size(132f, 244f), CornerRadius(14f))
    drawRoundRect(Ink, Offset(81f, 11f), Size(118f, 152f), CornerRadius(9f))
    drawRoundRect(Color.White, Offset(85f, 15f), Size(110f, 144f), CornerRadius(5f))
    drawRoundRect(act, Offset(85f, 15f), Size(110f, 16f), CornerRadius(5f))
    drawRect(act, Offset(85f, 23f), Size(110f, 8f))
    for (row in 0..2) for (col in 0..1) drawRoundRect(soft, Offset(91f + col * 52f, 38f + row * 32f), Size(46f, 26f), CornerRadius(4f))
    drawRoundRect(Edge, Offset(91f, 142f), Size(42f, 6f), CornerRadius(3f))
    drawRoundRect(act, Offset(154f, 137f), Size(35f, 15f), CornerRadius(4f))

    val box = Size(44f, 34f)
    val corner = Offset(SPOT.x - box.width / 2, SPOT.y - box.height / 2)
    drawRoundRect(Lit.copy(alpha = 0.28f), corner - Offset(6f, 6f), Size(box.width + 12f, box.height + 12f), CornerRadius(14f))
    drawRoundRect(Color.White, corner, box, CornerRadius(8f))
    drawRoundRect(Lit, corner, box, CornerRadius(8f), Stroke(3.5f))
    translate(SPOT.x - 10f, SPOT.y - 10f) { drawPath(Waves, LitInk, style = Stroke(2.6f, cap = StrokeCap.Round)) }

    drawRoundRect(Ink, Offset(137f, 195f), Size(32f, 18f), CornerRadius(5f))
    drawLine(StrongEdge, Offset(142f, 204f), Offset(164f, 204f), 2.5f, StrokeCap.Round)
    drawLine(Ink, Offset(179f, 204f), Offset(195f, 204f), 4.5f, StrokeCap.Round)
}

private val Waves = Path().apply {
    moveTo(3f, 7f)
    relativeQuadraticTo(2f, 3f, 0f, 6f)
    moveTo(8f, 4f)
    relativeQuadraticTo(4f, 6f, 0f, 12f)
    moveTo(13f, 1f)
    relativeQuadraticTo(6f, 9f, 0f, 18f)
}

/** 닿은 곳에서 퍼지는 물결 둘 */
private fun DrawScope.ripples(time: Float) {
    for (late in listOf(0f, 0.3f)) {
        val t = (time - late) / 0.7f
        if (t in 0f..1f) drawCircle(Lit.copy(alpha = 0.75f * (1f - t)), 26f + 40f * t, SPOT, style = Stroke(5f))
    }
}

private fun DrawScope.phone(center: Offset, act: Color, touched: Boolean) {
    val corner = Offset(center.x - PHONE.width / 2, center.y - PHONE.height / 2)
    drawRoundRect(Ink, corner, PHONE, CornerRadius(9f))
    drawRoundRect(if (touched) LitSoft else Color.White, corner + Offset(4f, 4f), Size(PHONE.width - 8f, PHONE.height - 8f), CornerRadius(6f))
    for (i in 0..2) drawRoundRect(Hairline, corner + Offset(11f, 18f + i * 13f), Size(if (i == 2) 18f else 28f, 6f), CornerRadius(3f))
    drawRoundRect(act, corner + Offset(11f, 68f), Size(28f, 12f), CornerRadius(4f))
}
