package app.ordernow.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import app.ordernow.core.text.tidy
import kotlin.math.ceil

/** 글. 문장 가운데나 떨어지면 뜻이 끊기는 말 사이에서 줄이 바뀌지 않는다 */
@Composable
fun Words(
    text: String,
    type: Type,
    modifier: Modifier = Modifier,
    color: Color = Ink,
    align: TextAlign = TextAlign.Start,
    decoration: TextDecoration? = null,
    scale: Float = LocalTextScale.current,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    val style = type.style(scale).copy(textAlign = align, textDecoration = decoration)
    val lines = remember(text, style, density, measurer) { TidyLines(text, style, measurer, type.line * with(density) { style.fontSize.toPx() }) }
    Layout(
        modifier = modifier.semantics { this.text = AnnotatedString(text.replace('\n', ' ')) }.drawBehind { lines.drawn?.let { drawText(it, color, Offset(0f, -lines.over)) } },
        measurePolicy = lines,
    )
}

private class TidyLines(
    private val source: String,
    private val style: TextStyle,
    private val measurer: TextMeasurer,
    private val lineHeight: Float,
) : MeasurePolicy {
    var drawn: TextLayoutResult? = null

    /** 줄 높이를 글자보다 좁게 잡았을 때 위로 남는 자리. 시스템이 첫 줄과 끝 줄에는 도로 붙여 주므로 뺀다 */
    var over = 0f

    private val widths = HashMap<String, Float>()

    // 한 줄로 잰 값은 올림된 정수다. 딱 맞는 줄이 다시 접히지 않는다
    private fun width(line: String) = widths.getOrPut(line) { measurer.measure(line, style, softWrap = false).size.width.toFloat() }

    private fun lay(maxWidth: Int): TextLayoutResult {
        val text = if (maxWidth == Constraints.Infinity) source else tidy(source, maxWidth.toFloat(), ::width)
        return measurer.measure(text, style, constraints = Constraints(maxWidth = maxWidth))
    }

    private fun TextLayoutResult.tall() = minOf(size.height, ceil(lineCount * lineHeight).toInt())

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints) = run {
        val result = lay(constraints.maxWidth).let { first ->
            // 폭이 정해져 있으면 그 폭 안에서 가운데로 맞춘다
            if (constraints.minWidth <= first.size.width) first
            else measurer.measure(first.layoutInput.text, style, constraints = Constraints(minWidth = constraints.minWidth, maxWidth = constraints.maxWidth))
        }
        drawn = result
        over = (result.size.height - result.tall()) / 2f
        layout(constraints.constrainWidth(result.size.width), constraints.constrainHeight(result.tall())) {}
    }

    /** 가장 넓은 낱말. 이보다 좁으면 낱말이 갈라진다 */
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        ceil(source.split(' ', '\n').maxOf(::width)).toInt()

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        ceil(source.split('\n').maxOf(::width)).toInt()

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = lay(width).tall()

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = lay(width).tall()
}
