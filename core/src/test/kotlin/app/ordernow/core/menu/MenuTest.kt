package app.ordernow.core.menu

import app.ordernow.core.model.Options
import app.ordernow.core.model.Selection
import app.ordernow.core.net.json
import app.ordernow.core.resource
import app.ordernow.core.seed
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 계약의 price.mjs · photo.mjs, 시안의 catalog.js 가 낸 답과 견준다. 사례는 tools/make-cases.mjs 가 만든다 */
class MenuTest {
    @Serializable
    private data class Case(
        val store: String,
        val itemId: String,
        val options: Options,
        val unit: Int? = null,
        val line: Int? = null,
        val key: String? = null,
        val text: String? = null,
        val errors: List<String>? = null,
        val photos: List<String>,
    )

    private val cases = json.decodeFromString<List<Case>>(resource("menu-cases.json"))
    private val catalogs = listOf("coffee", "burger", "korean").associateWith(::seed)

    @Test
    fun `값과 고른 것이 계약과 같다`() {
        assertTrue(cases.size > 500)
        for (c in cases) {
            when (val price = catalogs.getValue(c.store).price(Selection(c.itemId, c.options, 2))) {
                is Price.Ok -> {
                    assertEquals("$c", c.unit, price.unitWon)
                    assertEquals("$c", c.line, price.lineWon)
                    assertEquals("$c", c.key, optionsKey(price.options))
                }
                is Price.Bad -> assertEquals("$c", c.errors, price.problems.map { "${it.field}:${it.code}" })
            }
        }
    }

    @Test
    fun `사진이 계약과 같다`() = cases.forEach { c ->
        val catalog = catalogs.getValue(c.store)
        assertEquals("$c", c.photos, catalog.photoLayers(catalog.item(c.itemId)!!, c.options).map { it.photoId })
    }

    @Test
    fun `고른 것을 적은 말이 시안과 같다`() = cases.filter { it.text != null }.forEach { c ->
        val catalog = catalogs.getValue(c.store)
        assertEquals("$c", c.text, catalog.describe(catalog.item(c.itemId)!!, c.options, pack = true))
    }

    @Test
    fun `세트는 이름에 붙고 아래 줄에서는 빠진다`() {
        val burger = catalogs.getValue("burger")
        val item = burger.item("bul")!!
        val set = mapOf("pack" to listOf("set"), "drink" to listOf("cola"), "minus" to listOf("pi"))
        assertEquals("불고기버거 세트", burger.title(item, set))
        assertEquals("콜라 · 피클 빼기", burger.describe(item, set))
        assertEquals("불고기버거", burger.title(item, mapOf("pack" to listOf("one"))))
    }

    @Test
    fun `품절과 수량을 막는다`() {
        val coffee = catalogs.getValue("coffee")
        val options = mapOf("temp" to listOf("ice"), "size" to listOf("l"))
        fun codes(price: Price) = (price as Price.Bad).problems.map { it.field to it.code }
        assertEquals(listOf("options.size" to "SOLD_OUT"), codes(coffee.price(Selection("ame", options), setOf("option:size:l"))))
        assertEquals(listOf("itemId" to "SOLD_OUT"), codes(coffee.price(Selection("ame", options), setOf("item:ame"))))
        assertEquals(listOf("quantity" to "QUANTITY_LIMIT"), codes(coffee.price(Selection("ame", options, 21))))
        assertEquals(listOf("options.extra" to "INVALID_REQUEST"), codes(coffee.price(Selection("ame", options + ("extra" to listOf("shot", "shot"))))))
    }

    @Test
    fun `메뉴판에 적는 사실`() {
        val coffee = catalogs.getValue("coffee")
        assertEquals("콜드브루", coffee.item("cold")!!.oldName)
        assertEquals("", coffee.item("ame")!!.oldName)
        assertEquals("따뜻한 것도 있어요", coffee.item("ame")!!.otherTemperature)
        assertEquals("차가운 것도 있어요", coffee.item("citron")!!.otherTemperature)
        assertEquals("조금 매워요", catalogs.getValue("korean").item("kimchi")!!.heat)
        assertTrue(coffee.pricedFrom(coffee.item("ame")!!))
        assertEquals(false, coffee.pricedFrom(coffee.item("ame")!!, mapOf("size" to listOf("m"))))
    }
}
