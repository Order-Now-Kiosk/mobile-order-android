package app.ordernow.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitTest {
    private val lines = listOf(Line("모은커피 시청점", 17f), Line("101번", 84f), Line("2번 창구로 오세요", 19f))

    @Test
    fun `자리가 넉넉하면 정한 크기 그대로다`() {
        assertEquals(listOf(17f, 84f, 19f), fit(lines, 400f, 400f, 1f))
    }

    @Test
    fun `휴대폰 글자를 키워도 칸을 넘지 않는다`() {
        for (fontScale in listOf(1f, 1.3f, 2f)) {
            val sizes = fit(lines, 240f, 110f, fontScale)
            assertTrue(sizes.sumOf { it.toDouble() } * fontScale * 1.25 <= 110.01)
            sizes.zip(lines).forEach { (size, line) -> assertTrue(line.text, size * fontScale * line.em <= 240.01f) }
        }
    }

    @Test
    fun `좁아서 못 키우는 줄만 줄인다`() {
        val sizes = fit(lines, 120f, 1000f, 1f)
        assertEquals(17f, sizes[0])
        assertTrue(sizes[1] < 84f)
    }
}
