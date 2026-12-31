package app.ordernow.core.nfc

import app.ordernow.core.dummy.DummyServer
import app.ordernow.core.dummy.Guide
import app.ordernow.core.FakeTransport
import app.ordernow.core.ok
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val REF = "q3Vd7mXn0aKf2TzPLr8YwA"
private const val URL = "https://ordernow.example/k/dev_01KDT4QZ8M0000000000000003?c=$REF"

/** 키오스크 태그 흉내. dummy-api 의 docs/DUMMY.md 6절 표를 따른다 */
private class KioskTag(url: String, private val maxRead: Int = 255, private val takesDummy: Boolean = false) : Transceiver {
    private val body = byteArrayOf(4) + url.removePrefix("https://").toByteArray()
    private val record = byteArrayOf(0xD1.toByte(), 1, body.size.toByte(), 'U'.code.toByte()) + body
    private val files = mapOf(
        "E103" to byteArrayOf(0, 15, 0x20, (maxRead shr 8).toByte(), maxRead.toByte(), 0, 0x36, 4, 6, 0xE1.toByte(), 4, 4, 0, 0, 0xFF.toByte()),
        "E104" to byteArrayOf(0, record.size.toByte()) + record,
    )
    private var app = ""
    private var file: ByteArray? = null
    var pushed: String? = null

    override fun transceive(command: ByteArray): ByteArray {
        val hex = command.joinToString("") { "%02X".format(it) }
        return when {
            hex == "00A4040007D276000085010100" -> status("9000") { app = "ndef" }
            hex == "00A4040007F04F524445523100" -> if (takesDummy) status("9000") { app = "dummy" } else status("6A82")
            hex.startsWith("00A4000C02") && app == "ndef" -> files[hex.substring(10)]?.let { f -> status("9000") { file = f } } ?: status("6A82")
            hex.startsWith("00B0") && file != null -> {
                val at = hex.substring(4, 8).toInt(16)
                val size = hex.substring(8, 10).toInt(16)
                if (size > maxRead) status("6700") else file!!.let { it.copyOfRange(at, minOf(at + size, it.size)) } + status("9000")
            }
            hex.startsWith("80D00000") && app == "dummy" -> status("9000") { pushed = command.decodeToString(5) }
            else -> status("6D00")
        }
    }

    private fun status(code: String, then: () -> Unit = {}): ByteArray {
        then()
        return byteArrayOf(code.take(2).toInt(16).toByte(), code.drop(2).toInt(16).toByte())
    }
}

class NfcTest {
    @Test
    fun `키오스크 태그에서 주소를 읽는다`() {
        assertEquals(URL, Type4Reader.readUri(KioskTag(URL)))
        assertEquals(URL, Type4Reader.readUri(KioskTag(URL, maxRead = 15)))
    }

    @Test
    fun `우리 태그가 아니면 null 이다`() {
        assertNull(Type4Reader.readUri { byteArrayOf(0x6A, 0x82.toByte()) })
        assertNull(Type4Reader.readUri { byteArrayOf() })
        assertNull(uriIn(byteArrayOf(0xD1.toByte(), 1, 50, 'U'.code.toByte(), 4)))
        assertNull(uriIn(byteArrayOf(0xD1.toByte(), 1, 2, 'T'.code.toByte(), 0, 65)))
    }

    @Test
    fun `앞에 다른 레코드가 있어도 찾는다`() {
        val text = byteArrayOf(0x91.toByte(), 1, 3, 'T'.code.toByte(), 1, 'k'.code.toByte(), 'o'.code.toByte())
        val uri = byteArrayOf(0x51, 1, 4, 'U'.code.toByte(), 4, 'a'.code.toByte(), '.'.code.toByte(), 'b'.code.toByte())
        assertEquals("https://a.b", uriIn(text + uri))
    }

    @Test
    fun `우리 키오스크 주소만 받는다`() {
        fun parse(uri: String) = KioskLink.parse(uri, "ordernow.example")
        assertEquals(KioskLink("dev_01KDT4QZ8M0000000000000003", REF), parse(URL))
        for (bad in listOf(
            URL.replace("https", "http"), URL.replace("ordernow.example", "ordernow.example.evil.kr"), URL.replace("ordernow.example", "a@ordernow.example"),
            URL.dropLast(1), URL + "A", "$URL&x=1", URL.replace("/k/", "/x/"), URL.replace("dev_01", "dev_0I"), "글", "",
        )) assertNull(bad, parse(bad))
    }

    @Test
    fun `더미끼리는 같은 접촉에서 글을 밀어 넣고 실제 키오스크에는 넣지 않는다`() {
        val server = DummyServer(FakeTransport { ok("{}") }, Guide(dummy = true, crossDevice = false))
        val tag = KioskTag(URL, takesDummy = true)
        assertEquals(URL, Type4Reader.readUri(tag))
        assertTrue(server.push(tag, "ON1/coffee/$REF"))
        assertEquals("ON1/coffee/$REF", tag.pushed)
        assertFalse(server.push(KioskTag(URL), "ON1/coffee/$REF"))
    }
}
