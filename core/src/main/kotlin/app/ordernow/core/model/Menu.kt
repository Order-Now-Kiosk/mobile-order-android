package app.ordernow.core.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** 고른 것. 묶음 번호 → 선택지 번호들 */
typealias Options = Map<String, List<String>>

/** 서버로 보낼 때는 기본값인 칸도 적는다. 계약에서 셋 다 꼭 있어야 한다 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Selection(
    val itemId: String,
    @EncodeDefault val options: Options = emptyMap(),
    @EncodeDefault val quantity: Int = 1,
)

@Serializable
data class When(val groupId: String, val optionIds: List<String>)

@Serializable
data class Option(
    val optionId: String,
    val name: String,
    val easyName: String,
    val summaryName: String? = null,
    val priceDeltaWon: Int = 0,
    val note: String? = null,
    val photoId: String? = null,
    val visibleWhen: List<When>? = null,
)

@Serializable
data class OptionGroup(
    val groupId: String,
    val name: String,
    val easyName: String,
    val min: Int,
    val max: Int,
    val defaultOptionId: String? = null,
    val visibleWhen: List<When>? = null,
    val options: List<Option>,
)

@Serializable
data class PhotoLayer(val photoId: String? = null, val groupId: String? = null)

@Serializable
data class PhotoWhen(val `when`: List<When>, val layers: List<PhotoLayer>)

@Serializable
data class Facts(val hot: Int? = null, val rice: String? = null)

@Serializable
data class Item(
    val itemId: String,
    val name: String,
    val easyName: String,
    val priceWon: Int,
    val serving: String? = null,
    val hideQuantity: Boolean = false,
    val maxQuantity: Int = 20,
    val photoId: String? = null,
    val photoWhen: List<PhotoWhen> = emptyList(),
    val groupIds: List<String> = emptyList(),
    val defaultOptions: Options = emptyMap(),
    val facts: Facts = Facts(),
    val active: Boolean = true,
)

@Serializable
data class Category(val categoryId: String, val name: String, val easyName: String, val itemIds: List<String>)

@Serializable
data class Photo(val photoId: String, val url400: String, val url1200: String)

@Serializable
data class Stock(val targetKey: String, val soldOut: Boolean)

@Serializable
data class Catalog(
    val storeId: String,
    val name: String,
    val branch: String,
    val catalogVersion: Int,
    val categories: List<Category>,
    val groups: List<OptionGroup>,
    val items: List<Item>,
    val photos: List<Photo>,
    val stock: List<Stock> = emptyList(),
) {
    fun item(id: String) = items.find { it.itemId == id }

    val soldOut: Set<String> get() = stock.filter { it.soldOut }.map { it.targetKey }.toSet()
}
