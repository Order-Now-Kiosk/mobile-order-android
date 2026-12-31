package app.ordernow.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitTest {
    private fun lines(scale: Float) =
        listOf("모은커피 시청점" to 17f, "101번" to 84f, "나왔어요. 2번 창구로 오세요" to 19f, "외 1건" to 17f).map { (text, size) -> Line(text, size * scale) }

    @Test
    fun `자리가 넉넉하면 정한 크기 그대로다`() {
        assertEquals(listOf(17f, 84f, 19f, 17f), fit(lines(1f), 400f, 400f))
    }

    @Test
    fun `글자를 키워도 칸을 넘지 않고 번호가 가장 크다`() {
        for (scale in listOf(1f, 1.42f, 2f, 2.84f)) {
            val lines = lines(scale)
            val sizes = fit(lines, 330f, 170f)
            // 안드로이드 기본 글꼴에서 한글 한 줄은 글자 크기의 1.45배, 숫자 한 줄은 1.33배를 차지한다
            assertTrue((sizes[0] + sizes[2] + sizes[3]) * 1.45f + sizes[1] * 1.33f <= 170f)
            sizes.zip(lines).forEach { (size, line) -> assertTrue(line.text, size * line.em <= 330.01f) }
            assertTrue(sizes[1] > sizes[0] * 2)
        }
    }

    @Test
    fun `폭 때문에 줄인 줄은 높이가 조금 모자라도 더 줄이지 않는다`() {
        val sizes = fit(lines(2f), 250f, 300f)
        assertEquals(250f / lines(2f)[2].em, sizes[2], 0.01f)
    }
}
