package app.ordernow.mobile.dummy

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ordernow.mobile.ui.Small
import app.ordernow.mobile.ui.StrongEdge
import app.ordernow.mobile.ui.SubInk
import app.ordernow.mobile.ui.Words
import app.ordernow.mobile.ui.press

/** 휴대폰과 키오스크가 서로 다른 더미를 쓰면 키오스크가 읽은 것을 앱이 알 길이 없다. 손님 대신 눌러 준다 */
@Composable
fun ClaimedButton(onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).drawBehind {
        val line = 2.dp.toPx()
        drawRoundRect(StrongEdge, cornerRadius = CornerRadius(18.dp.toPx()), style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(line * 3, line * 2))))
    }.press("claimed", onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 12.dp),
    Alignment.Center,
) { Words("더미 서버: 키오스크가 읽었으면 눌러 주세요", Small, color = SubInk, align = TextAlign.Center) }
