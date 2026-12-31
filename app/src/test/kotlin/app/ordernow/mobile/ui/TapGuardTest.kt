package app.ordernow.mobile.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapGuardTest {
    private var time = 10_000L
    private val guard = TapGuard { time }

    @Test
    fun `화면이 바뀐 직후에는 받지 않는다`() {
        guard.screenChanged(large = false, careful = false)
        time += 499
        assertFalse(guard.allows("a", large = false))
        time += 1
        assertTrue(guard.allows("a", large = false))
    }

    @Test
    fun `글자를 크게 쓰거나 돈을 내는 화면이면 더 기다린다`() {
        for ((large, careful) in listOf(true to false, false to true)) {
            guard.screenChanged(large, careful)
            time += 799
            assertFalse(guard.allows("a", large))
            time += 1
            assertTrue(guard.allows("a", large))
            time += 1_000
        }
    }

    @Test
    fun `같은 단추를 빠르게 두 번 누르면 한 번이다`() {
        assertTrue(guard.allows("a", large = false))
        time += 299
        assertFalse(guard.allows("a", large = false))
        time += 1
        assertTrue(guard.allows("a", large = false))
    }

    @Test
    fun `다른 단추는 바로 받는다`() {
        assertTrue(guard.allows("a", large = true))
        assertTrue(guard.allows("b", large = true))
    }
}
