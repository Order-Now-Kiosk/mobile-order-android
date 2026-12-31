package app.ordernow.core.order

import app.ordernow.core.model.HandoffCode
import app.ordernow.core.net.ApiException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CodesTest {
    private var fetched = 0
    private var slow = 0L
    private var problem: ApiException? = null
    private val seen = mutableListOf<Pair<Long, String?>>()

    private fun TestScope.watch() = backgroundScope.launch {
        freshCodes({ currentTime }) {
            delay(slow)
            problem?.let { throw it }
            HandoffCode("c${++fetched}", "ON1/coffee/c$fetched", "")
        }.collect { seen += currentTime to it?.qrText?.substringAfterLast('/') }
    }

    @Test
    fun `50초마다 소리 없이 바뀐다`() = runTest {
        watch()
        advanceTimeBy(100_001)
        assertEquals(listOf(0L to "c1", 50_000L to "c2", 100_000L to "c3"), seen)
    }

    @Test
    fun `새로 못 받으면 60초에 지우고 이어지면 다시 보인다`() = runTest {
        watch()
        runCurrent()
        problem = ApiException.offline()
        advanceTimeBy(65_000)
        assertEquals(listOf(0L to "c1", 60_000L to null), seen)
        problem = null
        advanceTimeBy(2_001)
        assertEquals("c2", seen.last().second)
    }

    @Test
    fun `답이 늦게 온 QR코드는 물은 때부터 60초까지만 보인다`() = runTest {
        slow = 12_000
        watch()
        advanceTimeBy(62_001)
        assertEquals(listOf(12_000L to "c1", 60_000L to null, 62_000L to "c2"), seen)
    }

    @Test
    fun `처음부터 끊겨 있으면 바로 알린다`() = runTest {
        problem = ApiException.offline()
        watch()
        runCurrent()
        assertEquals(listOf(0L to null), seen)
    }

    @Test
    fun `서버가 거절하면 까닭을 알리고 끝난다`() = runTest {
        problem = ApiException("SOLD_OUT")
        var code = ""
        launch {
            try {
                freshCodes({ currentTime }) { throw problem!! }.collect()
            } catch (e: ApiException) {
                code = e.code
            }
        }
        runCurrent()
        assertEquals("SOLD_OUT", code)
        assertTrue(seen.isEmpty())
    }
}
