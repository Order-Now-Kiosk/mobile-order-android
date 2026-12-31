package app.ordernow.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ordernow.core.R as CoreR
import app.ordernow.mobile.R

/* 크기와 나머지 색은 시안의 preview.css 와 같다. 누르는 색과 고른 색은 core 의 colors.xml 에서 바꾼다 */

val Ink = Color(0xFF16181D)
val SubInk = Color(0xFF4B515C)

/** 누르는 것 */
val Act @Composable @ReadOnlyComposable get() = colorResource(CoreR.color.action)

/** 고른 것의 바탕 */
val Soft @Composable @ReadOnlyComposable get() = colorResource(CoreR.color.selected)

val Card = Color(0xFFF3F4F6)
val Hairline = Color(0xFFDFE2E7)
val Edge = Color(0xFFC3C7CE)
val StrongEdge = Color(0xFF9AA1AC)
val SoldRed = Color(0xFFB3261E)
val Amber = Color(0xFFFFF3D6)
val Orange = Color(0xFFFF8A00)
val SumLine = Color(0xFFD3D6DC)

/** 앱 안의 글자 크기: 보통, 크게, 아주 크게 */
val TEXT_SCALES = listOf(1f, 1.18f, 1.42f)

/** 고른 글자 배율. 여기에 한 번만 곱하고, 휴대폰 설정의 글자 크기는 sp 가 한 번 더 곱한다 */
val LocalTextScale = staticCompositionLocalOf { TEXT_SCALES[1] }

@OptIn(ExperimentalTextApi::class)
private val Pretendard = FontFamily(
    listOf(600, 700, 800, 900).map { Font(R.font.pretendard, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)

/** [px] 는 ‘보통’일 때의 크기다. [line] 은 줄 높이, [tight] 는 글자 사이를 좁히는 정도(em) */
data class Type(val px: Float, val weight: Int = 700, val line: Float = 1.25f, val tight: Float = 0f)

val Title = Type(27f, 700, 1.25f, tight = 0.04f)
val Button = Type(20f, 800)
val Name = Type(20f)
val Body = Type(18f, 600, 1.35f)
val Small = Type(17f, 600, 1.4f)
val Strong = Type(23f, 700, 1.2f)

fun Type.style(scale: Float) = TextStyle(
    fontFamily = Pretendard,
    fontWeight = FontWeight(weight),
    fontSize = (px * scale).sp,
    lineHeight = line.em,
    letterSpacing = if (tight == 0f) (-0.19).sp else (-tight).em,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
