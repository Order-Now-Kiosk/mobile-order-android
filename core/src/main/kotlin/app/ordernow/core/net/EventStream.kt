package app.ordernow.core.net

import java.io.IOException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface Live {
    /** 붙었다. 놓친 것은 조회로 맞춘다 */
    data object Connected : Live
    data object Lost : Live

    @Serializable
    data class Event(val type: String, val entityId: String, val revision: Int? = null, val data: JsonObject) : Live
}

private val BACKOFF_MS = listOf(1_000L, 2_000L, 5_000L)
private const val PING_MS = 25_000L

/** 서버가 토큰을 안 받았다. 앞은 붙어 있다가, 뒤는 붙기도 전에 */
private val REFUSED = setOf(4401, 401)

/** 내 주문과 인계의 실시간 이벤트. 끊기면 1·2·5·10초 뒤, 이후 10초마다 다시 붙는다 */
class EventStream(private val api: ApiClient) {
    private sealed interface Heard {
        data object Opened : Heard
        data class Text(val text: String) : Heard
        data class Closed(val code: Int?) : Heard
    }

    fun watch(storeId: String): Flow<Live> = channelFlow {
        var failures = 0
        while (true) {
            if (listen(storeId)) failures = 0
            delay(BACKOFF_MS.getOrElse(failures++) { 10_000L })
        }
    }

    /** 한 번 붙어서 끊길 때까지 듣는다. 붙은 적이 있으면 true */
    private suspend fun ProducerScope<Live>.listen(storeId: String): Boolean {
        val inbox = Channel<Heard>(Channel.UNLIMITED)
        val logins = api.tokens.logins.value
        var sent: String
        val socket = try {
            sent = api.tokens.access()
            api.transport().open("/v1/me/events?storeId=$storeId", listOf("ordernow.v1", "bearer.$sent"), object : SocketListener {
                override fun opened() {
                    inbox.trySend(Heard.Opened)
                }
                override fun message(text: String) {
                    inbox.trySend(Heard.Text(text))
                }
                override fun closed(code: Int?) {
                    inbox.trySend(Heard.Closed(code))
                }
            })
        } catch (e: IOException) {
            return false
        } catch (e: ApiException) {
            return false
        }
        val login = launch {
            api.tokens.logins.first { it != logins }
            inbox.send(Heard.Closed(null))
        }
        var opened = false
        var waitingPong = false
        try {
            while (true) {
                when (val heard = withTimeoutOrNull(PING_MS) { inbox.receive() }) {
                    Heard.Opened -> {
                        opened = true
                        send(Live.Connected)
                    }
                    is Heard.Text -> {
                        waitingPong = false
                        parse(heard.text)?.let { send(it) }
                    }
                    is Heard.Closed -> {
                        // 같은 토큰으로 다시 붙으면 또 거절된다
                        if (heard.code in REFUSED) api.tokens.access(rejected = sent)
                        return opened
                    }
                    null -> {
                        if (waitingPong || !opened) return opened
                        waitingPong = true
                        socket.send("ping")
                        // 토큰이 끝나기 전에 새것을 보내 끊기지 않고 이어 간다
                        val token = api.tokens.access()
                        if (token != sent) {
                            sent = token
                            socket.send(buildJsonObject {
                                put("type", "auth")
                                put("accessToken", token)
                            }.toString())
                        }
                    }
                }
            }
        } catch (e: ApiException) {
            return opened
        } finally {
            login.cancel()
            socket.close()
            if (opened) trySend(Live.Lost)
        }
    }

    private fun parse(text: String): Live.Event? = try {
        json.decodeFromString<Live.Event>(text)
    } catch (e: SerializationException) {
        null // "pong"
    }
}
