package app.ordernow.widget

/** 위젯의 글 한 줄. [size] 는 쓰고 싶은 크기(dp)다 */
internal data class Line(val text: String, val size: Float) {
    // RemoteViews 는 글 폭을 알려 주지 않는다. 한글은 한 칸, 숫자는 0.62칸쯤이다
    val em = text.sumOf { c -> if (c in '가'..'힣') 0.95 else if (c.isDigit()) 0.62 else 0.33 }.toFloat()

    // 안드로이드 기본 글꼴의 줄 높이. ‘101번’의 ‘번’은 작게 쓰므로 숫자의 높이다
    val high = if (text.endsWith("번")) 1.33f else 1.45f
}

/** 칸을 넘기지 않는 크기를 줄마다 돌려준다. 높이가 모자라면 큰 줄부터 줄어, 폭에 맞춰 벌써 줄인 줄이 더 작아지지 않는다 */
internal fun fit(lines: List<Line>, width: Float, height: Float): List<Float> {
    fun at(share: Float) = lines.map { minOf(it.size * share, width / it.em) }
    val shares = generateSequence(1f) { it - 0.01f }.takeWhile { it > 0 }
    return shares.map(::at).firstOrNull { sizes -> sizes.zip(lines) { size, line -> size * line.high }.sum() <= height } ?: at(0f)
}
