package app.ordernow.core.order

import app.ordernow.core.menu.Price
import app.ordernow.core.menu.price
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Order
import app.ordernow.core.model.Selection
import app.ordernow.core.model.Usual

/** 첫 화면에서 한 번에 담는 것. [beforeWon] 은 지난번 값이고, 지금 값과 다를 때만 있다 */
data class Pick(val lines: List<Selection>, val totalWon: Int, val beforeWon: Int? = null)

/**
 * “지난번처럼 드실까요?”에 보일 것. 두 번 이상 받아 간 조합을 많이 시킨 순서로 3개까지, 없으면 마지막 주문 하나.
 * 품절이거나 이제 팔지 않는 것이 들어 있으면 뺀다
 */
fun pastPicks(usuals: List<Usual>, lastOrder: Order?, catalog: Catalog, soldOut: Set<String>): List<Pick> {
    fun pick(lines: List<Selection>, beforeWon: Int): Pick? {
        val now = lines.map { (catalog.price(it, soldOut) as? Price.Ok ?: return null).lineWon }.sum()
        return Pick(lines, now, beforeWon.takeIf { it != now })
    }
    val often = usuals.filter { it.count >= 2 }.take(3)
    if (often.isNotEmpty()) return often.mapNotNull { pick(listOf(it.selection), it.lastWon) }
    val last = lastOrder?.let { o -> pick(o.lines.map { Selection(it.itemId, it.options, it.quantity) }, o.totalWon) }
        ?: usuals.firstOrNull()?.takeIf { lastOrder == null }?.let { pick(listOf(it.selection), it.lastWon) }
    return listOfNotNull(last)
}

/** 서버의 lastPriceWon 은 한 개 값이다 */
private val Usual.lastWon get() = lastPriceWon * selection.quantity

/** 다른 종류에 있는 메뉴를 모아 둔 첫 묶음(추천) */
private fun Catalog.collection() = categories.firstOrNull()?.takeIf { first ->
    first.itemIds.all { id -> categories.drop(1).any { id in it.itemIds } }
}

/** 음식 종류. 모아 둔 묶음은 ‘많이 찾는 메뉴’로 따로 보인다 */
val Catalog.kinds get() = if (collection() == null) categories else categories.drop(1)

/** 많이 찾는 메뉴 하나. 꼭 골라야 하는 것은 묶음의 기본값으로 채우고, 채운 것은 카드에 모두 적는다 */
fun Catalog.popular(soldOut: Set<String>): Pick? = collection()?.itemIds.orEmpty().firstNotNullOfOrNull { id ->
    val item = item(id) ?: return@firstNotNullOfOrNull null
    val options = item.groupIds.mapNotNull { g -> groups.find { it.groupId == g } }.filter { it.min > 0 }
        .associate { it.groupId to (item.defaultOptions[it.groupId] ?: listOf(it.defaultOptionId ?: it.options.first().optionId)) }
    (price(Selection(id, options), soldOut) as? Price.Ok)?.let { Pick(listOf(Selection(id, it.options)), it.lineWon) }
}
