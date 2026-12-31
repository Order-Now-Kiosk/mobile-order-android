package app.ordernow.core.menu

import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Item
import app.ordernow.core.model.OptionGroup
import app.ordernow.core.model.Options
import app.ordernow.core.model.Selection
import app.ordernow.core.model.When

/* 계약의 price.mjs 를 그대로 옮긴 것이다. 서버·키오스크와 같은 값이 나와야 한다 */

/** 보이는 조건은 모두 맞아야 한다. 이 상품에 없는 묶음을 가리키는 조건은 보지 않는다 */
internal fun met(conditions: List<When>?, options: Options, item: Item) = conditions.orEmpty().all { w ->
    w.groupId !in item.groupIds || options[w.groupId].orEmpty().any { it in w.optionIds }
}

/** 지금 보여 줄 선택 묶음. 조건이 맞지 않는 묶음과 선택지는 빠진다 */
fun Catalog.visibleGroups(item: Item, options: Options): List<OptionGroup> = item.groupIds
    .mapNotNull { id -> groups.find { it.groupId == id } }
    .filter { met(it.visibleWhen, options, item) }
    .map { g -> g.copy(options = g.options.filter { met(it.visibleWhen, options, item) }) }

data class PriceProblem(val field: String, val code: String)

sealed interface Price {
    data class Ok(val unitWon: Int, val lineWon: Int, val options: Options) : Price
    data class Bad(val problems: List<PriceProblem>) : Price
}

/** 담을 수 있는 선택인지 확인하고 금액을 돌려준다 */
fun Catalog.price(selection: Selection, sold: Set<String> = emptySet()): Price {
    val item = item(selection.itemId) ?: return Price.Bad(listOf(PriceProblem("itemId", "ITEM_NOT_FOUND")))
    val problems = mutableListOf<PriceProblem>()
    val kept = mutableMapOf<String, List<String>>()
    var unit = item.priceWon
    if ("item:${item.itemId}" in sold) problems += PriceProblem("itemId", "SOLD_OUT")
    for (g in visibleGroups(item, selection.options)) {
        val picked = selection.options[g.groupId].orEmpty()
        val field = "options.${g.groupId}"
        if (picked.toSet().size < picked.size) problems += PriceProblem(field, "INVALID_REQUEST")
        if (picked.size < g.min) problems += PriceProblem(field, "OPTION_REQUIRED")
        if (picked.size > g.max) problems += PriceProblem(field, "OPTION_LIMIT")
        for (id in picked) {
            val option = g.options.find { it.optionId == id }
            if (option == null) {
                problems += PriceProblem(field, "OPTION_NOT_FOUND")
                continue
            }
            if ("option:${g.groupId}:$id" in sold) problems += PriceProblem(field, "SOLD_OUT")
            unit += option.priceDeltaWon
        }
        // 안 골라도 되는 묶음의 기본값은 적지 않는다. 그래야 같은 메뉴가 한 줄로 합쳐진다
        val onlyDefault = g.min == 0 && picked == listOf(g.defaultOptionId)
        if (picked.isNotEmpty() && !onlyDefault) kept[g.groupId] = picked.distinct().sorted()
    }
    if (selection.quantity < 1) problems += PriceProblem("quantity", "QUANTITY_LIMIT")
    if (selection.quantity > item.maxQuantity) problems += PriceProblem("quantity", "QUANTITY_LIMIT")
    return if (problems.isNotEmpty()) Price.Bad(problems) else Price.Ok(unit, unit * selection.quantity, kept)
}

/** 같은 줄인지 비교하는 값 */
fun optionsKey(options: Options) = options.keys.sorted().joinToString("&") { "$it=${options.getValue(it).sorted().joinToString("+")}" }
