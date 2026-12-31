package app.ordernow.core.text

import app.ordernow.core.net.json
import app.ordernow.core.resource
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TidyTest {
    @Serializable
    private data class Case(val text: String, val sentences: List<List<String>>)

    /** 한글은 두 칸, 나머지는 한 칸으로 친다 */
    private val measure = { s: String -> s.sumOf { c -> if (c in '가'..'힣') 2L else 1L }.toFloat() }

    private fun lines(text: String, width: Int) = tidy(text, width.toFloat(), measure).split('\n')

    @Test
    fun `문장과 붙여 읽는 말을 시안과 똑같이 나눈다`() =
        json.decodeFromString<List<Case>>(resource("tidy-cases.json")).forEach { assertEquals(it.text, it.sentences, sentences(it.text)) }

    @Test
    fun `한 줄에 들어가면 그대로 둔다`() = assertEquals(listOf("아직 결제 전이에요."), lines("아직 결제 전이에요.", 40))

    @Test
    fun `안 들어가면 다음 문장을 통째로 내린다`() {
        assertEquals(listOf("키오스크에 카드가 꽂혀 있어요.", "카드를 빼 주세요."), lines("키오스크에 카드가 꽂혀 있어요. 카드를 빼 주세요.", 32))
    }

    @Test
    fun `빼 와 주세요 가 갈라지지 않는다`() {
        for (width in 14..60) for (line in lines("키오스크에 카드가 꽂혀 있어요. 카드를 빼 주세요.", width)) {
            assertTrue("$width: $line", !line.endsWith(" 빼") && !line.startsWith("주세요") && !line.startsWith("있어요"))
        }
    }

    @Test
    fun `나열한 것은 덩어리째 넘긴다`() =
        assertEquals(listOf("아메리카노 한 잔,", "우유 커피 두 잔"), lines("아메리카노 한 잔, 우유 커피 두 잔", 20))

    @Test
    fun `두 줄이면 길이를 비슷하게 한다`() =
        assertEquals(listOf("다른 걸 드시려면", "아래에서 고르세요"), lines("다른 걸 드시려면 아래에서 고르세요", 30))

    @Test
    fun `폭을 넘기는 줄이 없고 낱말을 잃지 않는다`() {
        val texts = json.decodeFromString<List<Case>>(resource("tidy-cases.json")).map { it.text }
        for (text in texts) for (width in 20..80 step 3) {
            val out = lines(text, width)
            assertTrue("$width: $out", out.all { measure(it) <= width })
            assertEquals(text, out.joinToString(" "))
        }
    }

    @Test
    fun `정해 둔 줄바꿈은 지킨다`() = assertEquals(listOf("키오스크에", "휴대폰을 대세요"), lines("키오스크에\n휴대폰을 대세요", 60))

    @Test
    fun `조사와 금액`() {
        assertEquals("온도를", josa("온도", "을", "를"))
        assertEquals("맵기를", josa("맵기", "을", "를"))
        assertEquals("우유가", josa("우유", "이", "가"))
        assertEquals("큰 컵이", josa("큰 컵", "이", "가"))
        assertEquals("2번 창구로", toward("2번 창구"))
        assertEquals("3번 키오스크 옆으로", toward("3번 키오스크 옆"))
        assertEquals("4,000원", won(4000))
    }
}
