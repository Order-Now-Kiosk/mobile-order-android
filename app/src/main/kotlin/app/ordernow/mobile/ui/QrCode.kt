package app.ordernow.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

private const val QUIET = 4

/** 45 mm 쯤 되는 QR코드. 둘레 네 칸을 비우고, 어두운 화면에서도 흰 바탕에 검은색이다 */
@Composable
fun QrCode(text: String) {
    val code = remember(text) { Encoder.encode(text, ErrorCorrectionLevel.M).matrix }
    Canvas(Modifier.width(259.dp).aspectRatio(1f).says("메뉴를 넘기는 QR코드")) {
        // 칸의 폭을 화소에 맞춰야 읽는 쪽에서 흐려지지 않는다
        val cell = (size.width / (code.width + QUIET * 2)).toInt().toFloat()
        val start = ((size.width - cell * code.width) / 2).toInt().toFloat()
        drawRect(Color.White)
        for (y in 0 until code.height) for (x in 0 until code.width) {
            if (code.get(x, y).toInt() == 1) drawRect(Color.Black, Offset(start + x * cell, start + y * cell), Size(cell, cell))
        }
    }
}
