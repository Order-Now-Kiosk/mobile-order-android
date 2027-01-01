package app.ordernow.mobile

import android.app.Application
import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.ordernow.core.dummy.BridgeTransport
import app.ordernow.core.dummy.Connector
import app.ordernow.core.dummy.WebViewPage
import app.ordernow.core.net.ApiClient
import app.ordernow.core.net.ApiException
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.net.Contract
import app.ordernow.core.net.EventStream
import app.ordernow.core.order.Notice
import app.ordernow.core.order.OrderRepository
import app.ordernow.core.order.WidgetFace
import app.ordernow.core.order.widgetFace
import app.ordernow.mobile.dummy.PracticeDesk
import app.ordernow.mobile.notify.Notifier
import app.ordernow.mobile.notify.Ringer
import app.ordernow.mobile.notify.WaitService
import app.ordernow.mobile.notify.pushSource
import app.ordernow.mobile.pay.BrowserDesk
import app.ordernow.mobile.place.Locator
import app.ordernow.mobile.store.FileBox
import app.ordernow.mobile.store.FileShelf
import app.ordernow.mobile.store.KeystoreVault
import app.ordernow.mobile.store.Settings
import app.ordernow.mobile.ui.Permit
import app.ordernow.mobile.ui.TEXT_SCALES
import app.ordernow.widget.OrderWidget
import app.ordernow.widget.WidgetHost
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

val Context.graph get() = (applicationContext as OrderNowApp).graph

class OrderNowApp : Application(), WidgetHost {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(graph)
    }

    override val faces get() = graph.orders.saved.map { widgetFace(it, graph.locator.allowed) }.distinctUntilChanged()
    override val textScale get() = TEXT_SCALES[graph.orders.saved.value.textSize]

    override fun open(face: WidgetFace): Intent = when (face) {
        is WidgetFace.Start -> MainActivity.shop(this)
        is WidgetFace.Numbers -> MainActivity.ticket(this, face.orderId)
        is WidgetFace.Waiting -> MainActivity.ticket(this, face.orderId)
    }

    override fun catchUp() = graph.catchUp()
}

/** 앱이 사는 동안 하나씩만 있는 것들 */
class Graph(private val app: Application) : DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(app)
    val locator = Locator(app)
    val ringer = Ringer(app, scope, ::calling)
    val notifier = Notifier(app, ringer)

    /** NFC 가 없는 휴대폰이면 null */
    val nfc: NfcAdapter? = NfcAdapter.getDefaultAdapter(app)
    private val push = pushSource()

    private val http = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    val connector = Connector(settings.apiBase, http) { url -> BridgeTransport { WebViewPage(app, url, it) } }

    // 서버마다 다른 손님이다. 주소를 바꿔도 앞의 것과 섞이지 않게 따로 둔다
    val server = settings.apiBase.replace(Regex("[^A-Za-z0-9.]+"), "_")
    private val folder = File(app.filesDir, server)
    private val client = ApiClient({ connector.connect() }, KeystoreVault(app, server), BuildConfig.VERSION_NAME, settings.installationId)
    val api = Contract(client)

    /** 결제사의 카드 등록 화면. 더미 서버에는 결제사가 없어 연습 화면을 연다 */
    val cardDesk get() = if (connector.dummy == null) BrowserDesk else PracticeDesk
    val orders = OrderRepository(api, EventStream(client), FileBox(File(folder, "saved.json")), FileShelf(folder), onNotice = ::tell)

    /** 소식을 들어야 하는 까닭. 앱이 앞에 있거나 [WaitService] 가 돌고 있다 */
    val listeners = MutableStateFlow(emptySet<Any>())

    init {
        scope.launch {
            listeners.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { if (it) orders.follow() }
        }
        scope.launch {
            combine(orders.saved.map { it.waitingStores.isNotEmpty() }, listeners) { waiting, who -> waiting && this@Graph in who }
                .distinctUntilChanged().collect { if (it && push == null) WaitService.start(app) }
        }
        scope.launch {
            // 취소된 주문의 알림은 그대로 둔다
            var before = emptySet<String>()
            orders.saved.map { s -> s.orders.filter { it.status == OrderStatus.READY || it.status == OrderStatus.CANCELLED }.map { it.orderId }.toSet() }.distinctUntilChanged().collect { now ->
                (before - now).forEach(notifier::clear)
                before = now
            }
        }
        scope.launch { orders.saved.map { widgetFace(it, locationAllowed = true) to it.textSize }.distinctUntilChanged().collect { OrderWidget.redraw(app) } }
        registerPush()
    }

    override fun onStart(owner: LifecycleOwner) {
        listeners.value += this
        ringer.stop()
    }

    override fun onStop(owner: LifecycleOwner) {
        listeners.value -= this
        scope.launch { OrderWidget.redraw(app) }
    }

    private fun calling(orderId: String) = orders.saved.value.orders.any { it.orderId == orderId && it.status == OrderStatus.READY }

    private fun tell(notice: Notice) {
        notifier.show(notice)
        // 푸시를 받고 잠깐만 깨어 있는 앱은 곧 멈춘다. 계속 울리게 서비스로 붙잡아 둔다
        if (push != null && ringer.on) WaitService.start(app)
    }

    fun permitsToAsk() = if (settings.permitsAsked) emptyList() else Permit.entries.filter { it.missing(app) }

    fun registerPush() {
        if (push == null) return
        quietly { push.token()?.let { api.putInstallation(settings.installationId, BuildConfig.VERSION_NAME, it, notifier.allowed) } }
    }

    fun heardPush(orderId: String) = quietly { orders.refresh(orderId) }

    fun catchUp() {
        if (orders.saved.value.waitingStores.isNotEmpty()) quietly { orders.sync() }
    }

    /** 안 되어도 다음에 앱을 열 때 맞춘다 */
    private fun quietly(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (_: ApiException) {
            }
        }
    }
}
