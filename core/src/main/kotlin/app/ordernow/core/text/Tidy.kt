package app.ordernow.core.text

/* 줄바꿈. 한 줄에 안 들어가면 다음 문장을 통째로 내리고, 떨어지면 뜻이 끊기는 말은 붙여 둔다.
   시안의 tidy() 를 옮긴 것이다. 웹은 inline-block 이 하는 일을 여기서는 줄마다 폭을 재서 한다 */

private val BEFORE = Regex("""^(안|못|더|덜|다|꼭|잘|곧|또|한|두|세|네|몇|첫|이|그|저|큰|외|총|다시|먼저|바로|모두|아직|담은|다른|:|\d(?:[\d,.]*\d)?)$""")
private val AFTER = Regex(
    """^(\(.*|[·+:]|(있어요|있을|있는|있게|있고|있으면|있으세요|없어요|없이|없는|없으면|주세요|주시면|주시거나|주면|줘|드려요|드릴게요|드릴까요|드렸어요|""" +
        """보세요|않아요|않았어요|않고|마세요|돼요|됐어요|할게요|할까요|수|것|거|게|건|곳|때|때는|뒤|뒤에|전|전에|전이에요|중|중이에요|동안|양|양이에요|""" +
        """개|쪽|mL|번째|되면|아래에|위에|안에|옆에|뺀|우린|부은|만든)[.?!,…”’"')]*)$""",
)
private val SENTENCE_END = Regex("""[.?!…][”’"')]?$""")
private val STARTS_WITH_DIGIT = Regex("""^\d""")
private const val MAX_JOINED = 13

/** 붙여 읽는 말끼리 묶어 문장마다 나눈다. ‘카드를 / 빼 주세요.’ */
internal fun sentences(text: String): List<List<String>> {
    val words = text.split(' ').filter { it.isNotEmpty() }
    val out = mutableListOf(mutableListOf<String>())
    words.forEachIndexed { i, word ->
        val prev = words.getOrNull(i - 1)
        val ended = prev != null && SENTENCE_END.containsMatchIn(prev) && !STARTS_WITH_DIGIT.containsMatchIn(prev)
        if (ended) out += mutableListOf<String>()
        val last = out.last().lastOrNull()
        val tied = prev != null && (BEFORE.matches(prev) || AFTER.matches(word))
        if (last != null && tied && last.length + word.length <= MAX_JOINED) {
            out.last()[out.last().lastIndex] = "$last $word"
        } else {
            out.last() += word
        }
    }
    return out.filter { it.isNotEmpty() }
}

/** 통째로 옮기는 덩어리. 한 줄에 안 들어갈 때만 안쪽을 나눈다 */
private class Block(val text: String, val parts: List<Block> = emptyList())

private fun blocks(text: String): List<Block> = sentences(text).map { chunks ->
    val clauses = mutableListOf(mutableListOf<Block>())
    for (chunk in chunks) {
        clauses.last() += Block(chunk, chunk.split(' ').takeIf { it.size > 1 }.orEmpty().map(::Block))
        if (chunk.last() in ",·") clauses += mutableListOf<Block>()
    }
    val parts = clauses.filter { it.isNotEmpty() }.map { c -> c.singleOrNull() ?: Block(c.joinToString(" ") { it.text }, c) }
    parts.singleOrNull() ?: Block(chunks.joinToString(" "), parts)
}

private class Placer(private val measure: (String) -> Float) {
    private val space = measure("가 가") - measure("가가")
    private val widths = HashMap<String, Float>()
    private fun width(text: String) = widths.getOrPut(text) { measure(text) }

    fun place(blocks: List<Block>, max: Float): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        var used = 0f
        fun flush() {
            if (line.isNotEmpty()) lines += line
            line = ""
            used = 0f
        }
        for (b in blocks) {
            val w = width(b.text)
            if (line.isNotEmpty() && used + space + w > max) flush()
            if (line.isEmpty() && w > max && b.parts.isNotEmpty()) {
                lines += balanced(b.parts, max)
                continue
            }
            used += if (line.isEmpty()) w else space + w
            line = if (line.isEmpty()) b.text else "$line ${b.text}"
        }
        flush()
        return lines
    }

    /** 줄 수를 늘리지 않는 가장 좁은 폭으로 나눈다. 마지막 줄에 한 낱말만 남지 않는다 */
    fun balanced(blocks: List<Block>, max: Float): List<String> {
        var best = place(blocks, max)
        if (best.size < 2) return best
        var low = max / 2
        var high = max
        repeat(8) {
            val mid = (low + high) / 2
            val tried = place(blocks, mid)
            if (tried.size <= best.size && tried.all { width(it) <= mid }) {
                best = tried
                high = mid
            } else {
                low = mid
            }
        }
        return best
    }
}

/** 폭에 맞춰 줄을 나눈 글을 돌려준다. [measure] 는 한 줄로 쓴 글의 폭이다 */
fun tidy(text: String, maxWidth: Float, measure: (String) -> Float): String {
    if (text.none { it == ' ' }) return text
    val placer = Placer(measure)
    return text.split('\n').joinToString("\n") { line ->
        if (measure(line) <= maxWidth) line else placer.balanced(blocks(line), maxWidth).joinToString("\n")
    }
}
