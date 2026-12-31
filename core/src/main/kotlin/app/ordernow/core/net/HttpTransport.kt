package app.ordernow.core.net

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener

private val JSON_TYPE = "application/json".toMediaType()

/** 보통의 HTTP 와 WebSocket */
class HttpTransport(private val base: String, private val client: OkHttpClient) : Transport {
    override suspend fun send(request: Request): Response {
        val body = request.body?.toString()?.toRequestBody(JSON_TYPE)
            ?: if (request.method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody() else null
        val call = client.newCall(
            okhttp3.Request.Builder().url(base + request.path).method(request.method, body)
                .apply { request.headers.forEach { (name, value) -> header(name, value) } }.build(),
        )
        // 본문은 머리글보다 늦게 올 수 있다. 화면을 그리는 스레드에서 기다리지 않는다
        return withContext(Dispatchers.IO) { call.await().use { Response(it.code, parse(it.body.string())) } }
    }

    override fun open(path: String, protocols: List<String>, listener: SocketListener): Socket {
        val request = okhttp3.Request.Builder().url(base + path).header("Sec-WebSocket-Protocol", protocols.joinToString(", ")).build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) = listener.opened()
            override fun onMessage(webSocket: WebSocket, text: String) = listener.message(text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.closed(code)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) = listener.closed(response?.code)
        })
        return object : Socket {
            override fun send(text: String) {
                socket.send(text)
            }
            override fun close() {
                socket.close(1000, null)
            }
        }
    }
}

/** 중간의 다른 서버가 준 HTML 오류 쪽은 본문이 없는 것으로 본다 */
private fun parse(text: String): JsonElement? = try {
    if (text.isBlank()) null else json.parseToJsonElement(text) as? JsonObject
} catch (e: SerializationException) {
    null
}

suspend fun Call.await(): okhttp3.Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: okhttp3.Response) = cont.resume(response) { _, r, _ -> r.close() }
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
    })
}
