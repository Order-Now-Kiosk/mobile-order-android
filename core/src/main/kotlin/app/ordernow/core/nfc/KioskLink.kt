package app.ordernow.core.nfc

import java.net.URI
import java.net.URISyntaxException

/** 키오스크를 가리키는 일회용 주소 https://{앱 도메인}/k/{deviceId}?c={22자} */
data class KioskLink(val deviceId: String, val connectRef: String) {
    companion object {
        private val PATH = Regex("^/k/(dev_[0-9A-HJKMNP-TV-Z]{26})$")
        private val QUERY = Regex("^c=([A-Za-z0-9_-]{22})$")

        /** 우리 키오스크의 주소가 아니면 null. 태그에는 아무나 무엇이든 적을 수 있다 */
        fun parse(uri: String, appDomain: String): KioskLink? {
            val u = try {
                URI(uri)
            } catch (e: URISyntaxException) {
                return null
            }
            if (u.scheme != "https" || !u.authority.equals(appDomain, ignoreCase = true)) return null
            val device = PATH.find(u.rawPath.orEmpty()) ?: return null
            val ref = QUERY.find(u.rawQuery.orEmpty()) ?: return null
            return KioskLink(device.groupValues[1], ref.groupValues[1])
        }
    }
}
