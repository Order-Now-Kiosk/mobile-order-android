package app.ordernow.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** 받는 쪽은 모르는 칸을 무시한다. 계약에 칸이 늘어도 나간 앱이 멈추지 않는다 */
val json = Json { ignoreUnknownKeys = true }

data class Request(val method: String, val path: String, val headers: Map<String, String> = emptyMap(), val body: JsonElement? = null)

data class Response(val status: Int, val body: JsonElement?)

/** 서버와 오가는 길. 위쪽 코드는 HTTP 로 붙는지 숨긴 화면으로 붙는지 모른다. 끊기면 IOException 을 던진다 */
interface Transport {
    suspend fun send(request: Request): Response

    fun open(path: String, protocols: List<String>, listener: SocketListener): Socket
}

interface Socket {
    fun send(text: String)
    fun close()
}

/** 어느 스레드에서 불릴지 정하지 않는다 */
interface SocketListener {
    fun opened()
    fun message(text: String)
    /** [code] 는 서버가 닫은 까닭의 번호. 연결부터 거절됐으면 HTTP 상태, 그냥 끊겼으면 null */
    fun closed(code: Int?)
}
