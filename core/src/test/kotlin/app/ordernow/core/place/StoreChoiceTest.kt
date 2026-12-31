package app.ordernow.core.place

import app.ordernow.core.model.StoreSummary
import app.ordernow.core.store
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreChoiceTest {
    private val near = store("coffee", 20)
    private val far = store("burger", 90)

    @Test
    fun `정확도가 100미터 안이면 가장 가까운 매장을 고른다`() {
        assertEquals(near, nearestStore(listOf(far, near), 100f))
        assertNull(nearestStore(listOf(far, near), 100.1f))
        assertNull(nearestStore(emptyList(), 5f))
    }

    @Test
    fun `50미터 안에 둘이면 손님이 고른다`() {
        assertNull(nearestStore(listOf(near, store("korean", 50)), 5f))
        assertEquals(near, nearestStore(listOf(near, store("korean", 51)), 5f))
    }

    @Test
    fun `지난번 매장을 앞에 두되 여는지는 새로 물은 답대로 적는다`() {
        val (burger, coffee) = store("burger") to store("coffee").copy(open = false, nextOpenAt = "2027-01-02T08:00:00+09:00")
        assertEquals(listOf(coffee, burger), lastFirst(store("coffee"), listOf(burger, coffee)))
        assertEquals(listOf(burger), lastFirst(store("coffee"), listOf(burger)))
        assertEquals(listOf(burger), lastFirst(null, listOf(burger)))
    }

    @Test
    fun `매장 안인지`() {
        assertTrue(store(distanceM = 150).atStore)
        assertFalse(store(distanceM = 151).atStore)
        assertTrue(store(distanceM = null).atStore)
    }

    @Test
    fun `걸어서 몇 분`() {
        assertEquals("걸어서 1분", walk(0))
        assertEquals("걸어서 1분", walk(67))
        assertEquals("걸어서 2분", walk(68))
    }

    @Test
    fun `쉬는 매장은 언제 여는지 적는다`() {
        val now = ZonedDateTime.parse("2026-01-31T22:00:00+09:00[Asia/Seoul]")
        fun note(at: String?) = StoreSummary("coffee", "모은커피", "시청점", open = false, nextOpenAt = at).closedNote(now)
        assertEquals("지금은 쉬고 있어요", note(null))
        assertEquals("오후 11시 30분에 열어요", note("2026-01-31T14:30:00Z"))
        assertEquals("내일 오전 8시에 열어요", note("2026-02-01T08:00:00+09:00"))
        assertEquals("2월 3일 오후 12시에 열어요", note("2026-02-03T12:00:00+09:00"))
    }
}
