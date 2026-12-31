package app.ordernow.core.dummy

import app.ordernow.core.net.Request
import app.ordernow.core.net.Response
import app.ordernow.core.net.Socket
import app.ordernow.core.net.SocketListener
import app.ordernow.core.net.Transport
import app.ordernow.core.net.json
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** 다리가 되는 화면. 글을 하나 보내고, 온 글은 [BridgeTransport.receive] 로 준다 */
fun interface BridgePage {
    /** 화면이 꺼져 있으면 켜고 보낸다. 켜지는 동안 보낸 것은 화면이 준비된 뒤에 전한다 */
    fun post(message: String)
}

private const val ANSWER_MS = 10_000L

/** 메시지로 오가는 길. 답은 순서대로 오지 않을 수 있어 id 로 짝짓는다 */
class BridgeTransport(page: (BridgeTransport) -> BridgePage) : Transport {
    private val page = page(this)
    private val ids = AtomicLong()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Response>>()
    private val sockets = ConcurrentHashMap<String, SocketListener>()

    override suspend fun send(request: Request): Response {
        val id = "r${ids.incrementAndGet()}"
        val answer = CompletableDeferred<Response>()
        waiting[id] = answer
        try {
            post("request", id) {
                put("method", request.method)
                put("path", request.path)
                put("headers", JsonObject(request.headers.mapValues { JsonPrimitive(it.value) }))
                put("body", request.body ?: JsonNull)
            }
            return withTimeout(ANSWER_MS) { answer.await() }
        } catch (e: TimeoutCancellationException) {
            throw IOException("더미가 10초 동안 답하지 않았다", e)
        } finally {
            waiting -= id
        }
    }

    override fun open(path: String, protocols: List<String>, listener: SocketListener): Socket {
        val id = "s${ids.incrementAndGet()}"
        sockets[id] = listener
        post("open", id) {
            put("path", path)
            put("protocols", JsonArray(protocols.map(::JsonPrimitive)))
        }
        return object : Socket {
            override fun send(text: String) = post("send", id) { put("data", text) }
            override fun close() {
                if (sockets.remove(id) != null) post("close", id) { put("code", 1000) }
            }
        }
    }

    /** 다리에서 온 글 */
    fun receive(message: String) {
        val m = try {
            json.parseToJsonElement(message) as? JsonObject ?: return
        } catch (e: SerializationException) {
            return
        }
        if (m["ordernow"]?.jsonPrimitive?.content != "1") return
        val id = m.text("id")
        when (m.text("kind")) {
            "response" -> waiting[id]?.complete(Response(m.getValue("status").jsonPrimitive.int, m["body"].takeIf { it !is JsonNull }))
            "opened" -> sockets[id]?.opened()
            "message" -> sockets[id]?.message(m.text("data"))
            "closed", "close" -> sockets.remove(id)?.closed(m["code"]?.jsonPrimitive?.intOrNull)
        }
    }

    /** 다리 화면이 죽었다. 기다리던 것을 모두 끊긴 것으로 한다 */
    fun lost() {
        val problem = IOException("더미 화면이 닫혔다")
        waiting.values.forEach { it.completeExceptionally(problem) }
        sockets.keys.forEach { sockets.remove(it)?.closed(null) }
    }

    private fun post(kind: String, id: String, more: JsonObjectBuilder.() -> Unit) = page.post(
        buildJsonObject {
            put("ordernow", 1)
            put("id", id)
            put("kind", kind)
            more()
        }.toString(),
    )

    private fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.content.orEmpty()
}
