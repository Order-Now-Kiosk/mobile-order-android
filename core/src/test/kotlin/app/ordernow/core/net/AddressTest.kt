package app.ordernow.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressTest {
    @Test
    fun `http 는 같은 공유기 안에서만 된다`() {
        assertEquals("https://order-now-kiosk.github.io/dummy-api", serverAddress(" https://order-now-kiosk.github.io/dummy-api/ "))
        assertEquals("http://10.0.2.2:8787", serverAddress("http://10.0.2.2:8787/"))
        assertEquals("http://192.168.0.7:8787", serverAddress("http://192.168.0.7:8787"))
        for (bad in listOf("http://example.com", "http://172.32.0.1", "http://10.0.2.2.evil.kr", "ftp://10.0.2.2", "10.0.2.2", "", "https://me@example", "글 자")) assertNull(bad, serverAddress(bad))
    }
}
