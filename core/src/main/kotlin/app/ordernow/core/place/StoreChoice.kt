package app.ordernow.core.place

import app.ordernow.core.model.StoreSummary

/** 지금 있는 곳. 매장을 찾는 데만 쓰고 어디에도 저장하지 않는다 */
data class Place(val lat: Double, val lng: Double, val accuracyM: Float)

private const val MAX_ACCURACY_M = 100f
private const val TOO_CLOSE_M = 50
private const val AT_STORE_M = 150
private const val WALK_M_PER_MIN = 67

/** 자동으로 정해도 되는 매장. 정확도가 100 m 보다 나쁘거나 50 m 안에 둘 이상이면 손님이 고른다 */
fun nearestStore(stores: List<StoreSummary>, accuracyM: Float): StoreSummary? {
    if (accuracyM > MAX_ACCURACY_M) return null
    val near = stores.filter { it.distanceM != null }.sortedBy { it.distanceM }
    return near.firstOrNull()?.takeIf { near.count { s -> s.distanceM!! <= TOO_CLOSE_M } < 2 }
}

/** 매장 안에 있다고 볼지. 위치를 모르면 ‘네, 여기서 할게요’라고 한 말을 믿는다 */
val StoreSummary.atStore get() = distanceM == null || distanceM <= AT_STORE_M

fun walk(distanceM: Int) = "걸어서 ${maxOf(1, (distanceM + WALK_M_PER_MIN - 1) / WALK_M_PER_MIN)}분"
