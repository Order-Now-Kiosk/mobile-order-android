package app.ordernow.core.menu

import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Item
import app.ordernow.core.model.OptionGroup
import app.ordernow.core.model.Options

/** 하나만 고르는 묶음. 다른 것을 누르면 바뀐다 */
val OptionGroup.single get() = max == 1

fun soldKey(groupId: String, optionId: String) = "option:$groupId:$optionId"

/** 아직 골라야 하는 묶음. 고른 것이 그 사이에 다 팔렸어도 다시 골라야 한다 */
fun Catalog.left(item: Item, options: Options, sold: Set<String>): List<OptionGroup> = visibleGroups(item, options).filter { g ->
    val picked = options[g.groupId].orEmpty()
    picked.size < g.min || picked.any { soldKey(g.groupId, it) in sold }
}

/** 선택지를 하나 누른 뒤. 그래서 이제 안 보이게 된 선택은 함께 지운다 */
fun Catalog.choose(item: Item, options: Options, group: OptionGroup, optionId: String): Options {
    val picked = options[group.groupId].orEmpty()
    val next = when {
        group.single -> listOf(optionId)
        optionId in picked -> picked - optionId
        picked.size < group.max -> picked + optionId
        else -> picked
    }
    var now = options + (group.groupId to next)
    while (true) {
        val shown = visibleGroups(item, now).associate { g -> g.groupId to now[g.groupId].orEmpty().filter { id -> g.options.any { it.optionId == id } } }
            .filterValues { it.isNotEmpty() }
        if (shown == now.filterValues { it.isNotEmpty() }) return shown
        now = shown
    }
}

/** 지금까지 고른 것으로 한 개 값. 덜 골랐어도 값을 보일 수 있다 */
fun Catalog.unitWon(item: Item, options: Options): Int = item.priceWon + visibleGroups(item, options).sumOf { g ->
    g.options.filter { it.optionId in options[g.groupId].orEmpty() }.sumOf { it.priceDeltaWon }
}
