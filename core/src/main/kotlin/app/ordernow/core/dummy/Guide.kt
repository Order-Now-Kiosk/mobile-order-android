package app.ordernow.core.dummy

import app.ordernow.core.net.HttpTransport
import app.ordernow.core.net.Transport
import app.ordernow.core.net.await
import app.ordernow.core.net.json
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request

/* 이 폴더에는 더미 서버에만 필요한 것을 모아 두었다. 실제 서버에는 안내 파일이 없으므로 모두 쉰다.
   규약은 dummy-api 저장소의 docs/DUMMY.md 에 있다 */

/** 더미 서버가 스스로를 알리는 안내 파일 ordernow.json */
@Serializable
data class Guide(
    val dummy: Boolean = false,
    val transport: String = "http",
    val bridge: String = "bridge.html",
    val crossDevice: Boolean = true,
    val demo: Demo = Demo(),
)

@Serializable
data class Demo(val smsCode: String? = null)

/** 안내 파일을 읽는다. 없거나 JSON 이 아니면 실제 서버이므로 null. 못 읽은 것은 ‘없다’가 아니므로 IOException */
suspend fun readGuide(base: String, client: OkHttpClient): Guide? = withContext(Dispatchers.IO) {
    client.newCall(Request.Builder().url("$base/ordernow.json").build()).await().use {
        if (it.code >= 500) throw IOException("안내 파일을 못 읽었다 (${it.code})")
        if (!it.isSuccessful) return@use null
        try {
            json.decodeFromString<Guide>(it.body.string())
        } catch (e: SerializationException) {
            null
        }
    }
}

/** 주소 하나로 어떻게 붙을지 스스로 알아낸다. 한 번 알아낸 뒤에는 그 길을 계속 쓴다 */
class Connector(
    private val base: String,
    private val client: OkHttpClient,
    private val bridge: (url: String) -> BridgeTransport,
) {
    private val mutex = Mutex()
    private var transport: Transport? = null

    /** 더미 서버에 붙었을 때만 있다 */
    var dummy: DummyServer? = null
        private set

    /** 키오스크가 어디까지 했는지 이 서버가 아는지. 서로 다른 더미면 시간으로 흉내 낼 뿐이다 */
    val hearsKiosk get() = dummy?.separate != true

    suspend fun connect(): Transport = transport ?: mutex.withLock {
        transport ?: run {
            val guide = readGuide(base, client)
            val made = if (guide?.transport == "browser") bridge("$base/${guide.bridge}") else HttpTransport(base, client)
            if (guide?.dummy == true) dummy = DummyServer(made, guide)
            made.also { transport = it }
        }
    }
}
