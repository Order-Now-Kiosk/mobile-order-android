package app.ordernow.core.place

import app.ordernow.core.store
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
}
