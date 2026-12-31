package app.ordernow.core.net

import java.net.URI
import java.net.URISyntaxException

private val PRIVATE = Regex("""^(localhost|127\.\d+\.\d+\.\d+|10\.\d+\.\d+\.\d+|192\.168\.\d+\.\d+|172\.(1[6-9]|2\d|3[01])\.\d+\.\d+)$""")

/** 서버 주소로 쓸 수 있으면 끝의 / 를 뗀 주소, 아니면 null. http 는 같은 공유기 안의 컴퓨터만 된다 */
fun serverAddress(text: String): String? {
    val uri = try {
        URI(text.trim().trimEnd('/'))
    } catch (e: URISyntaxException) {
        return null
    }
    val host = uri.host ?: return null
    val allowed = uri.scheme == "https" || uri.scheme == "http" && PRIVATE.matches(host)
    return uri.toString().takeIf { allowed && uri.userInfo == null && uri.query == null && uri.fragment == null }
}
