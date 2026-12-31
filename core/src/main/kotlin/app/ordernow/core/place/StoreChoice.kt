package app.ordernow.core.place

import app.ordernow.core.model.StoreSummary
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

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

/** 위치를 모를 때 고를 매장. 지난번 매장 [last] 를 맨 앞에 두고, 여는지는 새로 물은 답을 쓴다 */
fun lastFirst(last: StoreSummary?, found: List<StoreSummary>) = found.distinctBy { it.storeId }.sortedByDescending { it.storeId == last?.storeId }

/** 매장 안에 있다고 볼지. 위치를 모르면 ‘네, 여기서 할게요’라고 한 말을 믿는다 */
val StoreSummary.atStore get() = distanceM == null || distanceM <= AT_STORE_M

fun walk(distanceM: Int) = "걸어서 ${maxOf(1, (distanceM + WALK_M_PER_MIN - 1) / WALK_M_PER_MIN)}분"

/** 쉬는 매장에 적는 말. 여는 때를 알면 함께 적는다 */
fun StoreSummary.closedNote(now: ZonedDateTime): String {
    val at = nextOpenAt?.let { OffsetDateTime.parse(it).atZoneSameInstant(now.zone) } ?: return "지금은 쉬고 있어요"
    val day = when (ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())) {
        0L -> ""
        1L -> "내일 "
        else -> "${at.monthValue}월 ${at.dayOfMonth}일 "
    }
    val hour = (if (at.hour < 12) "오전 " else "오후 ") + "${(at.hour + 11) % 12 + 1}시"
    return day + hour + (if (at.minute == 0) "에 열어요" else " ${at.minute}분에 열어요")
}
