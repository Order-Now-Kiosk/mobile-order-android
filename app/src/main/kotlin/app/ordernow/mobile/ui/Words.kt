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
import androidx.compose.ui.semantics.getTextLayoutResult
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
import androidx.compose.ui.unit.Density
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
    val lines = remember(text, style, density, measurer) { TidyLines(text, style, density, measurer, type.line) }
    Layout(
        modifier = modifier.semantics {
            this.text = AnnotatedString(text.replace('\n', ' '))
            getTextLayoutResult { out -> lines.drawn?.let(out::add) == true }
        }.drawBehind { lines.drawn?.let { drawText(it, color, Offset(0f, -lines.over)) } },
        measurePolicy = lines,
    )
}

private class TidyLines(
    private val source: String,
    private val style: TextStyle,
    private val density: Density,
    private val measurer: TextMeasurer,
    private val line: Float,
) : MeasurePolicy {
    var drawn: TextLayoutResult? = null

    /** 줄 높이를 글자보다 좁게 잡았을 때 위로 남는 자리. 시스템이 첫 줄과 끝 줄에는 도로 붙여 주므로 뺀다 */
    var over = 0f

    private val widths = HashMap<String, Float>()

    // 한 줄로 잰 값은 올림된 정수다. 딱 맞는 줄이 다시 접히지 않는다
    private fun width(line: String) = widths.getOrPut(line) { measurer.measure(line, style, softWrap = false).size.width.toFloat() }

    private val widest by lazy { source.split(' ', '\n').maxOf(::width) }

    /** 낱말 하나가 칸보다 넓으면 갈라지지 않을 만큼만 글자를 줄인다. 폭이 정해져 있으면 그 폭 안에서 가운데로 맞춘다 */
    private fun lay(limits: Constraints): TextLayoutResult {
        if (!limits.hasBoundedWidth || limits.maxWidth == 0) return measurer.measure(source, style)
        val fit = if (widest > limits.maxWidth) limits.maxWidth / widest * 0.99f else 1f
        val text = tidy(source, limits.maxWidth / fit, ::width)
        // sp 는 큰 글자일수록 덜 커지므로 px 로 줄인다
        val shown = if (fit == 1f) style else with(density) { style.copy(fontSize = (style.fontSize.toPx() * fit).toSp()) }
        return measurer.measure(text, shown, constraints = Constraints(limits.minWidth, limits.maxWidth))
    }

    private fun TextLayoutResult.tall() = minOf(size.height, ceil(lineCount * line * with(density) { layoutInput.style.fontSize.toPx() }).toInt())

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints) = run {
        val result = lay(constraints)
        drawn = result
        over = (result.size.height - result.tall()) / 2f
        layout(constraints.constrainWidth(result.size.width), constraints.constrainHeight(result.tall())) {}
    }

    /** 가장 넓은 낱말. 이보다 좁으면 낱말이 갈라진다 */
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        ceil(widest).toInt()

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
        ceil(source.split('\n').maxOf(::width)).toInt()

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = lay(Constraints(maxWidth = width)).tall()

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = lay(Constraints(maxWidth = width)).tall()
}
