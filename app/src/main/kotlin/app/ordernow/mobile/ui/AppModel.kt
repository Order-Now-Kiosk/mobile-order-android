package app.ordernow.mobile.ui

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ordernow.core.menu.Price
import app.ordernow.core.menu.choose
import app.ordernow.core.menu.left
import app.ordernow.core.menu.price
import app.ordernow.core.model.Cart
import app.ordernow.core.model.CartLine
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.Handoff
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.HandoffWay
import app.ordernow.core.model.Item
import app.ordernow.core.model.OptionGroup
import app.ordernow.core.model.Options
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.Photo
import app.ordernow.core.model.Receipt
import app.ordernow.core.model.RefundStatus
import app.ordernow.core.model.Selection
import app.ordernow.core.model.StoreSummary
import app.ordernow.core.net.ApiException
import app.ordernow.core.nfc.KioskLink
import app.ordernow.core.nfc.Transceiver
import app.ordernow.core.nfc.Type4Reader
import app.ordernow.core.order.CART_PROBLEMS
import app.ordernow.core.order.CODE_RENEW_MS
import app.ordernow.core.order.Pick
import app.ordernow.core.order.Visit
import app.ordernow.core.order.freshCodes
import app.ordernow.core.place.lastFirst
import app.ordernow.core.place.nearestStore
import app.ordernow.mobile.BuildConfig
import app.ordernow.mobile.Graph
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class Screen { SHOP, HOME, LIST, ITEM, CART, WHERE, PAY, CARD, SURE, HANDOFF, SENT, TICKET }

/** 매장 확인 화면에 보일 것 */
data class Shops(
    /** 하나로 정해도 되는 가장 가까운 매장. 없으면 손님이 고른다 */
    val nearest: StoreSummary? = null,
    val others: List<StoreSummary> = emptyList(),
    /** 위치를 모른다. 지난 매장과 이름으로 찾기를 보인다 */
    val byName: Boolean = false,
)

/** 고르는 중인 메뉴 하나. [line] 이 있으면 담은 것을 고치는 중이다 */
data class Draft(val item: Item, val options: Options = emptyMap(), val quantity: Int = 1, val line: CartLine? = null)

/** 휴대폰을 대거나 QR코드를 보이는 동안 */
data class Touch(
    val way: HandoffWay,
    /** 받은 QR코드의 글. 못 받았으면 null */
    val code: String? = null,
    val codeLost: Boolean = false,
    /** 서버에 달라고 한 때 */
    val codeAt: Long = 0,
    /** 휴대폰을 대면 읽는다. 60초 동안 대지 않으면 멈춘다 */
    val reading: Boolean = true,
)

/** 담기를 눌렀는데 아직 안 고른 묶음. 다시 누르면 [time] 이 늘어 한 번 더 알려 준다 */
data class Need(val groupId: String, val time: Int)

/** 고르던 장바구니가 있어야 하는 화면 */
private val WITH_CART = setOf(Screen.CART, Screen.WHERE, Screen.PAY, Screen.CARD, Screen.SURE, Screen.HANDOFF)

private const val READ_MS = 60_000L
private const val SLOW_MS = 1_000L
private const val CARD_OUT_MS = 15_000L

class AppModel(val graph: Graph) : ViewModel() {
    val orders = graph.orders
    val guard = TapGuard(SystemClock::elapsedRealtime)

    var screen by mutableStateOf(if (graph.orders.saved.value.handoff == null) Screen.SHOP else Screen.SENT)
        private set
    private var said by mutableStateOf<String?>(null)

    /** 처음 열었을 때 허용받을 것. 남아 있으면 어느 화면보다 먼저 보인다 */
    var permits by mutableStateOf(graph.permitsToAsk())
        private set

    /** 하고 있는 일의 수. 그동안 다른 단추를 받지 않는다 */
    private var jobs by mutableIntStateOf(0)
    private var slow by mutableStateOf(false)
    val working get() = jobs > 0

    /** 화면에 적을 말 */
    val message get() = said ?: if (slow) "잠깐만 기다려 주세요." else null

    /** null 이면 아직 찾는 중이다 */
    var shops by mutableStateOf<Shops?>(null)
        private set
    val covers = mutableStateMapOf<String, List<Photo>>()

    /** 본 적이 있는 매장의 메뉴판 */
    val menus = mutableStateMapOf<String, Catalog>()

    /** 지금 고르는 매장 */
    var storeId by mutableStateOf<String?>(null)
        private set
    val catalog get() = menus[storeId]
    var past by mutableStateOf<List<Pick>>(emptyList())
        private set
    var categoryId by mutableStateOf<String?>(null)
        private set
    var draft by mutableStateOf<Draft?>(null)
        private set

    var needed by mutableStateOf<Need?>(null)
        private set

    var touch by mutableStateOf<Touch?>(null)
        private set
    private var touchJob: Job? = null

    /** 되가져오는 중. 키오스크가 단말기를 거둘 때까지 걸린다 */
    var takingBack by mutableStateOf(false)
        private set

    /** 이 카드로는 안 됐다. 다른 카드를 고를 수 있게 한다 */
    var declined by mutableStateOf(false)
        private set
    /** ‘네, 낼게요’를 눌러 결과를 기다리는 중. 그동안 이 화면을 떠나지 못한다 */
    var paying by mutableStateOf(false)
        private set
    private var chosenCard: String? = null
    val cardFlow = CardFlow(graph, { block -> act { block() } }, { screen == Screen.CARD }, { said = it }, ::signedIn) {
        chosenCard = it
        go(Screen.SURE)
    }

    var ticketId by mutableStateOf<String?>(null)
        private set
    var receipt by mutableStateOf<Receipt?>(null)
        private set
    /** 손님이 ‘수령했어요’를 누른 주문 */
    private var taken: String? = null

    /** 키오스크에서 방금 결제했다. 카드를 두고 가지 않게 잠깐 알린다 */
    var cardOut by mutableStateOf(false)
        private set
    private var started = false

    private val saved get() = orders.saved.value
    private val visit: Visit? get() = storeId?.let { saved.visits[it] }
    private fun sold(id: String) = orders.soldOut.value[id].orEmpty()

    init {
        viewModelScope.launch {
            orders.saved.map { it.handoff }.distinctUntilChanged { a, b -> a?.handoffId == b?.handoffId && a?.status == b?.status }.collect(::handoffChanged)
        }
        viewModelScope.launch {
            var before = emptySet<String>()
            orders.saved.map { it.visits.keys }.distinctUntilChanged().collect { now ->
                // 고르던 것을 키오스크가 벌써 냈다
                if (storeId in before - now && !paying && screen in WITH_CART) alreadyPaid("이미 결제했어요.".takeIf { screen != Screen.HANDOFF })
                before = now
            }
        }
        viewModelScope.launch {
            // 고르는 동안 매장이 메뉴판을 바꿨으면 새것으로 보인다
            orders.saved.map { s -> s.visits.mapValues { it.value.session.catalogVersion } }.distinctUntilChanged().collect { versions ->
                for ((id, version) in versions) if (menus[id].let { it != null && it.catalogVersion != version }) quietly { menus[id] = orders.catalog(id) }
            }
        }
        viewModelScope.launch {
            var ready = emptySet<String>()
            orders.saved.map { it.orders }.distinctUntilChanged().collect { now ->
                val fresh = now.filter { it.status == OrderStatus.READY }.map { it.orderId }.toSet()
                if (screen == Screen.TICKET) {
                    // 보고 있던 주문을 받아 갔거나, 다른 주문이 먼저 나왔다
                    val called = fresh - ready
                    if (now.none { it.orderId == ticketId }) leaveTicket(if (ticketId == taken) "맛있게 드세요." else null)
                    else {
                        // ‘수령했어요’가 새로 생긴다. 다른 것을 누르려던 손가락은 받지 않는다
                        if (ticketId in called) guard.screenChanged(large = saved.textSize > 0, careful = true)
                        called.firstOrNull { it != ticketId }?.let(::openTicket)
                    }
                }
                ready = fresh
            }
        }
    }

    /** 화면을 옮길 때마다 는다 */
    private var moves = 0

    /** 서버에 묻는 일 하나. 답을 기다리는 동안 손님이 다른 화면으로 갔으면 끌고 오지 않는다 */
    private inner class Ask {
        private var from = moves
        val here get() = from == moves

        fun go(to: Screen, say: String? = null) {
            if (!here) return
            this@AppModel.go(to, say)
            from = moves
        }
    }

    fun go(to: Screen, say: String? = null) {
        moves++
        if (screen == Screen.HANDOFF && to != Screen.HANDOFF) stopTouch()
        if (to != screen) guard.screenChanged(large = saved.textSize > 0, careful = to == Screen.SURE)
        screen = to
        said = say
    }

    /** 손님이 누른 일. 앞의 일이 끝나기 전에는 받지 않는다 */
    private fun act(block: suspend Ask.() -> Unit) {
        if (!working) work(block)
    }

    /** 안 되면 까닭을 그 화면에 적는다 */
    private fun work(block: suspend Ask.() -> Unit) {
        jobs++
        val ask = Ask()
        viewModelScope.launch {
            val clock = launch {
                delay(SLOW_MS)
                slow = true
            }
            try {
                ask.block()
            } catch (e: ApiException) {
                problem(e)
            } finally {
                clock.cancel()
                slow = false
                jobs--
            }
        }
    }

    private fun problem(e: ApiException) {
        when {
            e.code == "CART_LOCKED" && saved.liveHandoff != null -> go(Screen.SENT, e.message)
            e.code == "ALREADY_PAID" -> alreadyPaid(e.message)
            e.code == "CART_LOCKED" || screen == Screen.HANDOFF && e.code in CART_PROBLEMS -> go(Screen.CART, e.message)
            e.code == "STORE_CLOSED" -> openShops(e.message)
            e.code == "PAYMENT_IN_PROGRESS" && awaitPayment() -> Unit
            // 끝난 인계의 매장을 못 열었다. 보일 것이 없는 화면에 남지 않는다
            screen == Screen.SENT && saved.handoff == null -> openShops(e.message)
            // 받아 간 주문의 번호표도 그렇다
            screen == Screen.TICKET && saved.orders.none { it.orderId == ticketId } -> openShops(e.message)
            else -> said = e.message
        }
    }

    /** 이 매장에서 고르던 것을 냈으면 그 번호를 보인다 */
    private fun alreadyPaid(say: String?) {
        val paid = saved.making.lastOrNull { it.storeId == storeId }
        if (paid != null) openTicket(paid.orderId) else if (visit == null || screen == Screen.SENT) go(if (catalog == null) Screen.SHOP else Screen.HOME)
        said = say
    }

    /* ── 시작 ── */

    /** 허용하지 않았어도 다시 묻지 않고 하려던 것을 한다 */
    fun permitsAnswered() {
        graph.settings.permitsAsked = true
        graph.registerPush()
        permits = emptyList()
    }

    /** 하던 일이 있으면 그 화면부터 연다. 앱 그림을 눌렀으면([icon]) 위젯을 누른 것과 같이 매장부터 확인한다 */
    fun start(icon: Boolean = false) {
        started = true
        // 끝난 인계의 화면을 이미 열었거나 손님이 무엇을 하고 있으면 그대로 둔다
        if (!working && (screen == Screen.SHOP || screen == Screen.SENT)) return open(icon)
        viewModelScope.launch { quietly { orders.sync() } }
    }

    private fun open(icon: Boolean = false) {
        val s = saved
        val ready = s.making.find { it.status == OrderStatus.READY }
        val registering = cardFlow.waiting != null
        val unfinished = s.visits[s.store?.storeId]?.takeIf { it.lines.isNotEmpty() && (registering || !icon) }
        when {
            s.liveHandoff != null -> go(Screen.SENT)
            awaitPayment() -> Unit
            ready != null || s.making.isNotEmpty() -> openTicket((ready ?: s.making.last()).orderId)
            unfinished != null -> work { enter(unfinished.store, if (registering) Screen.CARD else Screen.HOME) }
            else -> openShops()
        }
        viewModelScope.launch { quietly { orders.sync() } }
    }

    /** 화면이 새로 만들어졌다. 처음이면 하던 일을 찾아 연다 */
    fun resume() {
        if (!started) start()
    }

    /* ── 매장 ── */

    /** ‘주문하기’나 ‘매장 바꾸기’. 화면이 위치를 써도 되는지 묻고 [findShops] 를 부른다 */
    fun openShops(say: String? = null) {
        started = true
        if (awaitPayment()) return
        go(Screen.SHOP, say)
        shops = null
    }

    fun findShops() {
        work {
            val here = graph.locator.here()
            try {
                // 위치를 안 주면 서버가 지난 매장으로 찾는다
                val found = graph.api.findStores(here, null)
                val nearest = here?.let { nearestStore(found, it.accuracyM) }
                shops = when {
                    nearest != null -> Shops(nearest = nearest, others = found - nearest)
                    here != null && found.isNotEmpty() -> Shops(others = found)
                    else -> Shops(others = lastFirst(saved.store, found + lastStore(found)), byName = true)
                }
            } catch (e: ApiException) {
                shops = Shops(others = listOfNotNull(saved.store), byName = true)
                throw e
            }
        }
    }

    /** 지난번 매장이 목록에 없으면 이름으로 찾는다 */
    private suspend fun lastStore(found: List<StoreSummary>): List<StoreSummary> {
        val last = saved.store?.takeIf { s -> found.none { it.storeId == s.storeId } } ?: return emptyList()
        return graph.api.findStores(null, last.name).filter { it.storeId == last.storeId }
    }

    /** 매장 목록의 사진. 없어도 고를 수 있으므로 못 받으면 그냥 둔다 */
    suspend fun loadCover(id: String) {
        if (id !in covers) quietly { covers[id] = orders.cover(id) }
    }

    fun searchShops(name: String) = act {
        val found = graph.api.findStores(null, name)
        shops = Shops(others = found, byName = true)
        if (here) said = if (found.isEmpty()) "그런 이름의 매장은 없어요. 이름을 짧게 넣어 보세요." else null
    }

    fun openStore(store: StoreSummary) = act { enter(store) }

    private suspend fun Ask.enter(store: StoreSummary, then: Screen = Screen.HOME, say: String? = null) {
        // 앞에서 보낸 결제의 결과부터 안다
        val unpaid = saved.visits[store.storeId]?.takeIf { it.paying }?.unpaid
        if (unpaid != null) {
            storeId = store.storeId
            return settle { orders.awaitPayment(unpaid.orderId).orderId }
        }
        orders.enter(store)
        val menu = orders.catalog(store.storeId)
        menus[store.storeId] = menu
        // 지난 메뉴까지 받고 화면을 연다. 보고 있는 화면이 뒤늦게 밀리지 않는다
        var picks = emptyList<Pick>()
        quietly { picks = orders.past(store.storeId, menu) }
        if (!here) return
        storeId = store.storeId
        draft = null
        past = picks
        go(then, say)
    }

    /** 안 되어도 손님이 할 일을 막지 않는 것 */
    private suspend fun quietly(block: suspend () -> Unit) = try {
        block()
    } catch (e: ApiException) {
        Unit
    }

    /* ── 고르기 ── */

    fun openList(category: String) {
        categoryId = category
        go(Screen.LIST)
        refreshStock()
    }

    /** 못 받아도 담을 때 서버가 다시 확인한다 */
    private fun refreshStock() {
        val id = storeId ?: return
        viewModelScope.launch { quietly { orders.refreshStock(id) } }
    }

    fun openItem(item: Item) {
        draft = Draft(item)
        needed = null
        go(Screen.ITEM)
    }

    /** 담은 것을 고친다. 고른 것이 그 사이에 다 팔렸으면 그 묶음부터 보인다 */
    fun edit(line: CartLine) {
        val menu = catalog ?: return
        val item = menu.item(line.itemId) ?: return
        draft = Draft(item, line.options, line.quantity, line)
        go(Screen.ITEM)
        needed = menu.left(item, line.options, sold(menu.storeId)).firstOrNull()?.let { Need(it.groupId, 0) }
    }

    fun choose(group: OptionGroup, optionId: String) {
        val menu = catalog ?: return
        draft = draft?.let { it.copy(options = menu.choose(it.item, it.options, group, optionId)) }
        needed = null
    }

    fun changeQuantity(by: Int) {
        draft = draft?.let { it.copy(quantity = (it.quantity + by).coerceIn(1, it.item.maxQuantity)) }
    }

    fun leaveItem() {
        go(if (draft?.line == null) Screen.LIST else Screen.CART)
        draft = null
    }

    fun putDraft() {
        val menu = catalog ?: return
        val d = draft ?: return
        val left = menu.left(d.item, d.options, sold(menu.storeId)).firstOrNull()
        if (left != null) {
            needed = Need(left.groupId, (needed?.time ?: 0) + 1)
            return
        }
        // 안 골라도 되는 기본값은 뺀 모양으로 보낸다
        val options = (menu.price(Selection(d.item.itemId, d.options, d.quantity)) as? Price.Ok)?.options ?: d.options
        val picked = Selection(d.item.itemId, options, d.quantity)
        act {
            if (d.line == null) orders.add(menu.storeId, listOf(picked)) else orders.replace(menu.storeId, d.line, picked)
            if (here) {
                go(Screen.CART)
                draft = null
            }
        }
    }

    /** 지난번에 드신 것이나 많이 찾는 메뉴를 고른 것까지 그대로 담는다 */
    fun put(pick: Pick) {
        val id = storeId ?: return
        act {
            orders.add(id, pick.lines)
            go(Screen.CART)
        }
    }

    /* ── 담은 메뉴 ── */

    /** 빠르게 여러 번 눌러도 하나씩 차례로 한다 */
    private fun cart(block: suspend (String) -> Unit) {
        val id = storeId ?: return
        viewModelScope.launch {
            try {
                block(id)
                if (screen == Screen.CART) said = null
            } catch (e: ApiException) {
                problem(e)
            }
        }
    }

    fun changeQuantity(line: CartLine, by: Int) = cart { orders.setQuantity(it, line, by) }

    fun remove(line: CartLine) = cart { orders.remove(it, line) }

    fun order() {
        val v = visit ?: return
        when {
            v.lines.any { it.soldOut } -> {
                val sells = v.lines.all { catalog?.item(it.itemId)?.active == true }
                said = if (sells) "다 팔린 것을 먼저 바꾸거나 빼 주세요." else "이제 팔지 않는 메뉴를 먼저 빼 주세요."
            }
            v.returned && v.cart.fulfillment != null -> go(Screen.PAY)
            else -> go(Screen.WHERE)
        }
    }

    fun eat(where: Fulfillment) {
        val id = storeId ?: return
        act {
            if (visit?.cart?.fulfillment != where) orders.setFulfillment(id, where)
            go(Screen.PAY)
        }
    }

    /* ── 휴대폰으로 내기 ── */

    /** 등록한 카드가 있으면 바로 한 번 더 묻고, 없으면 카드부터 등록한다 */
    fun payByPhone() {
        if (awaitPayment()) return
        act {
            val cards = cardFlow.load()
            val card = cards.find { it.paymentMethodId == chosenCard } ?: cards.find { it.isDefault } ?: cards.firstOrNull()
            if (card == null) return@act go(Screen.CARD)
            chosenCard = card.paymentMethodId
            go(Screen.SURE)
        }
    }

    fun openCards() = act {
        cardFlow.load()
        go(Screen.CARD)
    }

    /** 화면에 보인 장바구니 [seen] 그대로일 때만 낸다 */
    fun pay(seen: Cart) {
        val id = storeId ?: return
        val card = chosenCard ?: return go(Screen.PAY)
        act { settle { orders.pay(id, card, seen).orderId } }
    }

    /** 로그인이 풀려 못 보는 주문이나 결제가 있다. 휴대폰 번호부터 다시 확인한다 */
    fun signIn() {
        cardFlow.signIn()
        go(Screen.CARD)
    }

    private fun signedIn() = open()

    fun leaveCards() = if (cardFlow.again) go(Screen.SHOP) else go(Screen.PAY)

    /** 보낸 결제의 결과를 아직 모르면 그것부터 기다린다. 그동안 새로 내면 두 번 낼 수 있다 */
    private fun awaitPayment(): Boolean {
        if (paying) {
            go(Screen.SURE)
            return true
        }
        val store = saved.visits.values.find { it.paying }?.store ?: return false
        work { enter(store) }
        return true
    }

    /** 낸 결과를 기다려 번호로 가거나, 안 됐으면 까닭과 함께 돌아간다. 돈에 관한 것이라 다른 화면을 보고 있어도 옮긴다 */
    private suspend fun settle(wait: suspend () -> String) {
        paying = true
        go(Screen.SURE)
        try {
            val orderId = wait()
            declined = false
            openTicket(orderId)
        } catch (e: ApiException) {
            declined = e.code == "PAYMENT_DECLINED"
            paying = false
            if (e.code == "STORE_CLOSED") return problem(e)
            if (orders.loginLost.value && visit?.paying == true) return signIn()
            val to = if (e.code in CART_PROBLEMS) Screen.CART else Screen.PAY
            val store = visit?.store
            // 앱을 껐다 켜서 결제만 확인했으면 메뉴판이 아직 없다
            if (catalog == null && store != null) Ask().enter(store, to, e.message) else go(to, e.message)
        } finally {
            paying = false
        }
    }

    /* ── 매장으로 넘기기 ── */

    /** 이 매장과 이 휴대폰이 함께 할 수 있는 방법. 앞의 것을 먼저 보인다 */
    val ways: List<HandoffWay>
        get() = visit?.session?.capabilities?.handoffWays.orEmpty().filter { it != HandoffWay.NFC || graph.nfc != null }

    fun startTouch(way: HandoffWay) {
        val id = storeId ?: return
        go(Screen.HANDOFF)
        stopTouch()
        touch = Touch(way)
        touchJob = viewModelScope.launch {
            // 서로 다른 더미를 쓰는 키오스크에는 QR코드의 글을 대신 넣는다
            if (way == HandoffWay.QR || graph.connector.dummy?.separate == true) {
                launch {
                    try {
                        freshCodes(SystemClock::elapsedRealtime) { orders.handoffCode(id) }.collect {
                            touch = touch?.copy(code = it?.qrText, codeLost = it == null, codeAt = it?.askedAt ?: 0)
                        }
                    } catch (e: ApiException) {
                        if (e.code == "ALREADY_PAID") problem(e) else if (e.code != "CART_LOCKED") go(Screen.CART, e.message)
                    }
                }
            }
            if (way == HandoffWay.NFC) {
                delay(READ_MS)
                touch = touch?.copy(reading = false)
            }
        }
    }

    /** 화면을 껐다 켰다. 그동안 시계가 멈춰 있었으므로 오래된 QR코드가 남아 있을 수 있다 */
    fun touchSeen() {
        val now = touch ?: return
        if (now.code != null && SystemClock.elapsedRealtime() - now.codeAt > CODE_RENEW_MS) startTouch(now.way)
    }

    private fun stopTouch() {
        touchJob?.cancel()
        touch = null
    }

    /** 휴대폰을 댄 순간. 태그에서 떨어지기 전에 할 일을 이 스레드에서 마친다 */
    fun touched(tag: Transceiver) {
        val code = touch?.code
        val dummy = graph.connector.dummy?.takeIf { it.separate }
        var pushed = false
        val link = try {
            Type4Reader.readUri(tag)?.let { KioskLink.parse(it, BuildConfig.APP_DOMAIN) }.also { pushed = it != null && code != null && dummy?.push(tag, code) == true }
        } catch (e: IOException) {
            null
        }
        viewModelScope.launch {
            val id = storeId ?: return@launch
            when {
                screen != Screen.HANDOFF -> Unit
                link == null -> said = "잘 안 읽혔어요. 키오스크의 불이 켜진 곳에 다시 대세요."
                dummy == null -> act { orders.handTo(id, link) }
                pushed -> claimed()
                else -> said = "키오스크가 지금은 받을 수 없어요. 잠시 뒤에 다시 대세요."
            }
        }
    }

    /** 더미 서버에서만: 키오스크가 QR코드를 읽었다고 알려 준다. 벌써 바뀐 QR코드면 새것을 띄운다 */
    fun claimed() {
        val now = touch ?: return
        val code = now.code ?: return
        act {
            try {
                graph.connector.dummy?.claimed(code.substringAfterLast('/'))
            } catch (e: ApiException) {
                if (e.code != "HANDOFF_EXPIRED") throw e
                if (here) {
                    startTouch(now.way)
                    said = e.message
                }
            }
        }
    }

    /** 앱을 끈 채 키오스크에 댔다. 그 매장에 담은 메뉴가 있으면 보낼지 묻는다 */
    var arrived by mutableStateOf<KioskLink?>(null)
        private set

    fun arrive(uri: String) {
        val link = KioskLink.parse(uri, BuildConfig.APP_DOMAIN) ?: return start()
        started = true
        val store = saved.store
        val ready = store != null && saved.visits[store.storeId]?.cart?.let { it.lines.isNotEmpty() && it.fulfillment != null } == true
        when {
            saved.liveHandoff != null -> go(Screen.SENT)
            store == null -> openShops()
            ready -> {
                arrived = link
                work { enter(store, Screen.CART) }
            }
            else -> work { enter(store, say = "먼저 드실 메뉴를 담아 주세요.") }
        }
    }

    fun sendArrived(yes: Boolean) {
        val link = arrived ?: return
        val id = storeId ?: return
        if (!yes) {
            arrived = null
            return
        }
        act {
            arrived = null
            orders.handTo(id, link)
        }
    }

    fun takeBack() = act {
        if (takingBack) return@act
        takingBack = true
        try {
            orders.takeBack()
        } catch (e: ApiException) {
            takingBack = false
            throw e
        }
    }

    private fun handoffChanged(handoff: Handoff?) {
        if (handoff == null) {
            // 서버에 이제 없는 인계다
            if (screen == Screen.SENT && !working) if (visit?.lines.isNullOrEmpty()) alreadyPaid(null) else go(Screen.CART)
            return
        }
        val from = handoff.storeId
        when (handoff.status) {
            // 넘긴 동안에는 고칠 수 없다. 대자마자 다른 화면으로 갔어도 알린다
            HandoffStatus.PENDING, HandoffStatus.CLAIMED ->
                if (from == storeId && screen !in setOf(Screen.SHOP, Screen.SENT, Screen.TICKET)) go(Screen.SENT)
            HandoffStatus.COMPLETED -> ended {
                cardOut = true
                viewModelScope.launch {
                    delay(CARD_OUT_MS)
                    cardOut = false
                }
                handoff.currentOrderId?.let(::openTicket) ?: openShops()
            }
            HandoffStatus.RELEASED -> ended { back(from, Screen.CART, "고른 메뉴가 돌아왔어요. 돈은 나가지 않았어요.") }
            HandoffStatus.CANCELLED -> ended { back(from, Screen.PAY, "고른 메뉴가 돌아왔어요. 돈은 나가지 않았어요.") }
            HandoffStatus.DECLINED -> ended { retouch(from, "키오스크에서 받지 못했어요. 고른 메뉴는 그대로 있어요.") }
            HandoffStatus.EXPIRED -> ended { retouch(from, "시간이 지났어요. 휴대폰을 다시 대 주세요.") }
        }
    }

    /** 끝난 인계는 한 번만 알리고 지운다. 다른 화면을 보고 있으면 방해하지 않는다 */
    private fun ended(show: () -> Unit) {
        takingBack = false
        orders.forgetHandoff()
        if (screen == Screen.SENT || screen == Screen.HANDOFF) show()
    }

    /** 넘겼던 매장 [from] 으로 돌아간다 */
    private fun back(from: String, to: Screen, say: String) {
        val store = saved.visits[from]?.store ?: return openShops(say)
        if (catalog?.storeId == from) go(to, say) else work { enter(store, to, say) }
    }

    /** 키오스크가 받지 않았다. 댄 채로 두어도 또 넘어가지 않게 ‘다시 대기’를 누를 때까지 읽지 않는다 */
    private fun retouch(from: String, say: String) {
        if (catalog?.storeId != from || HandoffWay.NFC !in ways) return back(from, Screen.PAY, say)
        stopTouch()
        go(Screen.HANDOFF, say)
        touch = Touch(HandoffWay.NFC, reading = false)
    }

    /* ── 번호 ── */

    /** 위젯이나 알림을 눌렀다. 그 사이에 받아 간 주문이면 하던 일로 간다 */
    fun openOrder(orderId: String?) {
        if (orderId != null && saved.orders.any { it.orderId == orderId }) return openTicket(orderId)
        if (saved.liveHandoff != null) go(Screen.SENT)
        start()
    }

    fun openTicket(orderId: String) {
        started = true
        ticketId = orderId
        receipt = null
        go(Screen.TICKET)
        val id = saved.orders.find { it.orderId == orderId }?.storeId ?: return
        if (id !in menus) viewModelScope.launch { quietly { menus[id] = orders.glance(id) } }
    }

    fun showReceipt() {
        val id = ticketId ?: return
        if (receipt != null) receipt = null else act {
            val found = orders.receipt(id)
            if (ticketId == id) receipt = found
        }
    }

    /** ‘수령했어요’. 끝난 주문이 지워지면 번호표를 떠난다 */
    fun pickUp() {
        val id = ticketId ?: return
        act {
            taken = id
            orders.pickUp(id)
        }
    }

    /** 취소된 주문은 한 번 본 뒤에 지운다. 돌려 드리는 중이면 결과까지 듣고 */
    fun leaveTicket(say: String? = null) {
        val order = saved.orders.find { it.orderId == ticketId }
        if (order?.status == OrderStatus.CANCELLED && order.refund?.status != RefundStatus.PENDING) orders.forget(order.orderId)
        val store = saved.store
        if (store == null) openShops(say) else work { enter(store, say = say) }
    }

    fun setTextSize(size: Int) = orders.update { it.copy(textSize = size, textSizeChosen = true) }

    /** false 면 휴대폰의 뒤로 가기가 앱을 나간다 */
    val canGoBack get() = when (screen) {
        Screen.SHOP -> catalog != null
        Screen.HOME, Screen.SENT, Screen.TICKET -> false
        else -> true
    }

    fun back() {
        when (screen) {
            Screen.SHOP -> go(Screen.HOME)
            Screen.HOME, Screen.SENT, Screen.TICKET -> Unit
            Screen.LIST, Screen.CART -> go(Screen.HOME)
            Screen.ITEM -> leaveItem()
            Screen.WHERE -> go(Screen.CART)
            Screen.PAY -> go(Screen.WHERE)
            Screen.CARD -> leaveCards()
            Screen.HANDOFF -> go(Screen.PAY)
            Screen.SURE -> if (!paying) go(Screen.PAY)
        }
    }
}
