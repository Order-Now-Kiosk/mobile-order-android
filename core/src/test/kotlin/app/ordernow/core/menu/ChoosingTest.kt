package app.ordernow.core.menu

import app.ordernow.core.model.Options
import app.ordernow.core.seed
import org.junit.Assert.assertEquals
import org.junit.Test

class ChoosingTest {
    private val coffee = seed("coffee")
    private val ame = coffee.item("ame")!!

    private fun pick(from: Options, vararg path: Pair<String, String>) = path.fold(from) { options, (group, option) ->
        coffee.choose(ame, options, coffee.visibleGroups(ame, options).first { it.groupId == group }, option)
    }

    private fun left(options: Options, sold: Set<String> = emptySet()) = coffee.left(ame, options, sold).map { it.groupId }

    @Test
    fun `꼭 고를 것이 차례로 남는다`() {
        assertEquals(listOf("temp", "size"), left(emptyMap()))
        assertEquals(listOf("size"), left(pick(emptyMap(), "temp" to "ice")))
        assertEquals(emptyList<String>(), left(pick(emptyMap(), "temp" to "ice", "size" to "l")))
    }

    @Test
    fun `고른 것이 다 팔리면 다시 골라야 한다`() =
        assertEquals(listOf("size"), left(pick(emptyMap(), "temp" to "ice", "size" to "l"), setOf("option:size:l")))

    @Test
    fun `안 보이게 된 선택은 지운다`() {
        val iced = pick(emptyMap(), "temp" to "ice", "ice" to "x")
        assertEquals(listOf("x"), iced["ice"])
        assertEquals(mapOf("temp" to listOf("hot")), pick(iced, "temp" to "hot"))
    }

    @Test
    fun `여러 개 고르는 묶음은 켜고 끈다`() {
        val two = pick(emptyMap(), "extra" to "shot", "extra" to "van")
        assertEquals(listOf("shot", "van"), two["extra"])
        assertEquals(listOf("van"), pick(two, "extra" to "shot")["extra"])
        assertEquals(4500, coffee.unitWon(ame, two))
    }
}
