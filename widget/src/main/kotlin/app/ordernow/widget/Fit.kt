package app.ordernow.widget

/** 위젯의 글 한 줄. [px] 는 휴대폰 글자 크기가 보통일 때의 크기다 */
internal data class Line(val text: String, val px: Float) {
    // RemoteViews 는 글 폭을 알려 주지 않는다. 한글은 한 칸, 숫자는 0.62칸쯤이다
    val em = text.sumOf { c -> if (c in '가'..'힣') 0.95 else if (c.isDigit()) 0.62 else 0.33 }.toFloat()
}

private const val LINE_HEIGHT = 1.25f

/**
 * 위젯 칸은 글자가 커져도 늘어나지 않는다. 휴대폰에서 키운 글자를 따라가되 칸을 넘기지 않는 크기(sp)를 줄마다 돌려준다
 */
internal fun fit(lines: List<Line>, widthDp: Float, heightDp: Float, fontScale: Float): List<Float> {
    val wide = lines.map { minOf(it.px * fontScale, widthDp / it.em) }
    val tall = minOf(1f, heightDp / (wide.sum() * LINE_HEIGHT))
    return wide.map { it * tall / fontScale }
}
