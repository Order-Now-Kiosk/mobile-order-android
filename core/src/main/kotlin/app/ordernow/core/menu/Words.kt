package app.ordernow.core.menu

import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Item
import app.ordernow.core.model.Option
import app.ordernow.core.model.OptionGroup
import app.ordernow.core.model.Options

/* 메뉴와 고른 것을 손님이 읽기 좋은 말로 바꾼다. 시안의 catalog.js 와 같은 말이 나온다 */

private const val PACK = "pack"

/** ‘그란데’라고 적어 온 손님이 찾을 수 있게 컵 이름을 남긴다 */
private fun Option.cupName(): String {
    val first = name.substringBefore(' ')
    return if (first != easyName && note.orEmpty().contains("mL")) first else ""
}

private fun Option.word() = if (note.orEmpty().contains("mL")) {
    easyName + (cupName().ifEmpty { null }?.let { "($it)" } ?: "") + " " + note
} else {
    summaryName ?: easyName
}

/** 선택지 아래에 적는 설명 */
fun Option.noteLine() = listOf(cupName(), note.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")

/** 안 고른 것과 같은 선택은 적지 않는다 */
private fun OptionGroup.says(o: Option) = !(min == 0 && o.optionId == defaultOptionId) && o.name != "추가 안 함"

/** 메뉴 이름. 세트는 이름 뒤에 붙인다: 불고기버거 세트 */
fun Catalog.title(item: Item, options: Options): String {
    val pack = visibleGroups(item, options).find { it.groupId == PACK } ?: return item.easyName
    val picked = pack.options.find { it.optionId in options[PACK].orEmpty() && it.optionId != pack.defaultOptionId }
    return if (picked == null) item.easyName else "${item.easyName} ${picked.easyName}"
}

/**
 * 고른 것을 빠짐없이 적은 한 줄. ‘차갑게 · 큰 컵(그란데) 470 mL’
 * 세트는 [title] 이 이름에 붙이므로 [pack] 일 때만 적는다. 고른 것이 없으면 [serving] 일 때 ‘1인분’ 같은 양을 적는다
 */
fun Catalog.describe(item: Item, options: Options, pack: Boolean = false, serving: Boolean = true): String {
    val bowl = if (item.facts.rice == "BOWL_INCLUDED") listOf("공깃밥 포함") else emptyList()
    val picked = visibleGroups(item, options).flatMap { g ->
        g.options.filter { it.optionId in options[g.groupId].orEmpty() && g.says(it) }.map { g to it }
    }
    if (picked.isEmpty()) return if (serving) item.serving.orEmpty() else bowl.joinToString()
    val words = picked.filter { (g, o) -> pack || g.groupId != PACK || o.optionId == g.defaultOptionId }.map { it.second.word() }
    return (words + bowl).joinToString(" · ")
}

/** 메뉴판 이름. 쉬운 이름과 같으면 비운다 */
val Item.oldName: String
    get() {
        fun key(t: String) = t.replace(Regex("[\\s·]|와|과"), "")
        val a = key(name)
        val b = key(easyName)
        return if (b in a || a in b) "" else name
    }

val Item.heat: String get() = when (facts.hot) { 1 -> "조금 매워요"; 2 -> "매워요"; else -> "" }

/** 사진과 다른 온도도 있는지 */
val Item.otherTemperature: String
    get() = when {
        "temp" !in groupIds -> ""
        defaultOptions["temp"] == listOf("hot") -> "차가운 것도 있어요"
        else -> "따뜻한 것도 있어요"
    }

/** 고르는 것에 따라 값이 올라가면 ‘부터’를 붙인다 */
fun Catalog.pricedFrom(item: Item, options: Options = emptyMap()) =
    visibleGroups(item, options).any { g -> g.min > 0 && options[g.groupId].isNullOrEmpty() && g.options.any { it.priceDeltaWon > 0 } }

/** 담은 한 줄의 이름과 고른 것. 메뉴판이 아직 없으면 서버가 적어 준 말을 쓴다 */
fun Catalog?.words(itemId: String, options: Options, easyName: String, labels: List<String>, serving: Boolean): Pair<String, String> {
    val item = this?.item(itemId) ?: return easyName to labels.joinToString(" · ")
    return title(item, options) to describe(item, options, serving = serving)
}
