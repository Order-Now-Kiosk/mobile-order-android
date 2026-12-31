package app.ordernow.core.dummy

import app.ordernow.core.net.ApiException
import app.ordernow.core.net.Request
import app.ordernow.core.net.Transport
import app.ordernow.core.net.errorOf
import app.ordernow.core.nfc.Transceiver
import app.ordernow.core.nfc.accepted
import java.io.IOException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DummyServer(private val transport: Transport, private val guide: Guide) {
    /** 휴대폰과 키오스크가 서로 다른 더미를 쓴다. 갈 길이 없는 소식을 앱이 대신 전한다 */
    val separate get() = !guide.crossDevice

    /** 문자가 진짜로 가지 않으므로 화면에 적어 줄 번호 */
    val smsCode get() = guide.demo.smsCode

    /** 키오스크가 이 QR코드를 읽은 것으로 한다. 60초가 지난 것이면 HANDOFF_EXPIRED 다 */
    suspend fun claimed(code: String) {
        val response = try {
            transport.send(Request("POST", "/__dummy/handoffs/claimed", body = buildJsonObject { put("code", code) }))
        } catch (e: IOException) {
            throw ApiException.offline()
        }
        if (response.status !in 200..299) throw errorOf(response)
    }

    /** 휴대폰을 댄 김에 QR코드의 글을 키오스크에 밀어 넣는다. 키오스크가 받으면 true */
    fun push(tag: Transceiver, qrText: String): Boolean {
        val text = qrText.toByteArray()
        return tag.transceive(SELECT_DUMMY).accepted &&
            tag.transceive(byteArrayOf(0x80.toByte(), 0xD0.toByte(), 0, 0, text.size.toByte()) + text).accepted
    }

    companion object {
        val SELECT_DUMMY = byteArrayOf(0, 0xA4.toByte(), 4, 0, 7, 0xF0.toByte(), 0x4F, 0x52, 0x44, 0x45, 0x52, 0x31, 0)
    }
}
