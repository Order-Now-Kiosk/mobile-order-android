package app.ordernow.core.nfc

/** 태그에 명령 하나를 보내고 답을 받는다. 휴대폰에서는 IsoDep, 시험에서는 태그 흉내 */
fun interface Transceiver {
    fun transceive(command: ByteArray): ByteArray
}

/** 답의 마지막 두 바이트가 9000 이면 받아들인 것이다 */
val ByteArray.accepted get() = size >= 2 && this[size - 2] == 0x90.toByte() && this[size - 1] == 0x00.toByte()

private val SELECT_NDEF_APP = byteArrayOf(0, 0xA4.toByte(), 4, 0, 7, 0xD2.toByte(), 0x76, 0, 0, 0x85.toByte(), 1, 1, 0)
private const val CC_FILE = 0xE103
private const val CC_SIZE = 15

/** 키오스크가 흉내 내는 NDEF Type 4 태그에서 주소를 읽는다 */
object Type4Reader {
    fun readUri(tag: Transceiver): String? {
        if (!tag.transceive(SELECT_NDEF_APP).accepted) return null
        val cc = tag.select(CC_FILE)?.read(0, CC_SIZE) ?: return null
        if (cc.size < CC_SIZE) return null
        val maxRead = cc.uint16(3).coerceIn(1, 255)
        val file = tag.select(cc.uint16(9)) ?: return null
        val length = file.read(0, 2)?.takeIf { it.size == 2 }?.uint16(0) ?: return null
        var message = ByteArray(0)
        while (message.size < length) {
            val part = file.read(2 + message.size, minOf(maxRead, length - message.size))
            if (part == null || part.isEmpty()) return null
            message += part
        }
        return uriIn(message)
    }

    private fun Transceiver.select(file: Int): Transceiver? =
        takeIf { transceive(byteArrayOf(0, 0xA4.toByte(), 0, 0x0C, 2, (file shr 8).toByte(), file.toByte())).accepted }

    private fun Transceiver.read(offset: Int, size: Int): ByteArray? =
        transceive(byteArrayOf(0, 0xB0.toByte(), (offset shr 8).toByte(), offset.toByte(), size.toByte())).takeIf { it.accepted }?.let { it.copyOf(it.size - 2) }
}

private fun ByteArray.uint16(at: Int) = (this[at].toInt() and 0xFF shl 8) or (this[at + 1].toInt() and 0xFF)

private val PREFIXES = listOf("", "http://www.", "https://www.", "http://", "https://")

/** NDEF 메시지에서 첫 URI 레코드(잘 알려진 형식 ‘U’)의 주소를 꺼낸다 */
fun uriIn(message: ByteArray): String? {
    var at = 0
    while (at + 3 <= message.size) {
        val header = message[at].toInt()
        val typeSize = message[at + 1].toInt() and 0xFF
        val short = header and 0x10 != 0
        var body = at + if (short) 3 else 6
        if (body > message.size) return null
        val size = if (short) message[at + 2].toInt() and 0xFF else message.uint16(at + 4)
        val idSize = if (header and 0x08 != 0) message.getOrNull(body++)?.toInt()?.and(0xFF) ?: return null else 0
        val start = body + typeSize + idSize
        if (start + size > message.size) return null
        if (header and 0x07 == 1 && typeSize == 1 && message[body] == 'U'.code.toByte() && size > 0) {
            val prefix = PREFIXES.getOrNull(message[start].toInt()) ?: return null
            return prefix + message.decodeToString(start + 1, start + size)
        }
        at = start + size
    }
    return null
}
