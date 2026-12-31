package app.ordernow.mobile.nfc

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import app.ordernow.core.nfc.Transceiver
import java.io.IOException

private const val TIMEOUT_MS = 1_000

/** 앱이 앞에 있는 동안 키오스크에 댄 것을 읽는다. 휴대폰을 태그처럼 쓰지 않고, 다른 앱도 끼어들지 않는다 */
class KioskReader(private val activity: Activity, private val onTouch: (Transceiver) -> Unit) : NfcAdapter.ReaderCallback {
    private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)

    fun start() {
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        adapter?.enableReaderMode(activity, this, flags, null)
    }

    fun stop() {
        adapter?.disableReaderMode(activity)
    }

    /** 키오스크는 NDEF Type 4 태그라 IsoDep 이 아니면 우리 것이 아니다. 그때는 답이 없는 태그로 본다 */
    override fun onTagDiscovered(tag: Tag) {
        val card = IsoDep.get(tag)
        val connected = try {
            card?.connect()
            card?.timeout = TIMEOUT_MS
            card != null
        } catch (e: IOException) {
            false
        }
        onTouch { command -> if (connected) card.transceive(command) else ByteArray(0) }
        try {
            card?.close()
        } catch (_: IOException) {
            // 벌써 뗐다
        }
    }
}
