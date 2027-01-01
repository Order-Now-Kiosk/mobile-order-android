package app.ordernow.core.order

import app.ordernow.core.menu.Price
import app.ordernow.core.menu.optionsKey
import app.ordernow.core.menu.photoLayers
import app.ordernow.core.menu.price
import app.ordernow.core.model.Cart
import app.ordernow.core.model.CartLine
import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Fulfillment
import app.ordernow.core.model.Handoff
import app.ordernow.core.model.HandoffCode
import app.ordernow.core.model.HandoffStatus
import app.ordernow.core.model.LineDiff
import app.ordernow.core.model.Order
import app.ordernow.core.model.OrderStatus
import app.ordernow.core.model.PaymentStatus
import app.ordernow.core.model.Photo
import app.ordernow.core.model.Selection
import app.ordernow.core.model.StoreSummary
import app.ordernow.core.net.ApiException
import app.ordernow.core.net.CartCommand
import app.ordernow.core.net.Contract
import app.ordernow.core.net.EventStream
import app.ordernow.core.net.Live
import app.ordernow.core.net.newId
import app.ordernow.core.nfc.KioskLink
import app.ordernow.core.place.atStore
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** [Saved] 를 넣어 두는 곳 */
interface SavedBox {
    fun load(): Saved?
    /** 못 적었으면 false */
    fun save(saved: Saved): Boolean
}

/** 메뉴판을 넣어 두는 곳. 버전이 붙은 메뉴판은 바뀌지 않는다 */
interface CatalogBox {
    fun load(storeId: String, version: Int): Catalog?
    fun save(catalog: Catalog)
}

private const val POLL_MS = 2_000L
private const val ADD_LIMIT = 10
/** 결제를 보냈을 때 이렇게 답하면 돈이 나갔을 수도 있다. 주문을 다시 읽어 안다 */
private val UNCLEAR = setOf("PROVIDER_ERROR", "PAYMENT_IN_PROGRESS", "ALREADY_PAID", "UNAUTHENTICATED", "RATE_LIMITED")
/** 이 장바구니는 이제 못 쓴다 */
private val GONE = setOf("SESSION_EXPIRED", "NOT_FOUND")
private const val SESSION_MS = 30 * 60_000L
private const val DAY_MS = 24 * 60 * 60_000L
/** 담은 메뉴를 다시 봐야 풀리는 오류 */
val CART_PROBLEMS = setOf("SOLD_OUT", "QUOTE_CHANGED", "MENU_CHANGED", "CART_CHANGED", "CART_LOCKED", "ALREADY_PAID")

/** 담기부터 받아 가기까지 앱이 기억하는 것 하나. 화면, 위젯, 알림이 모두 이것을 본다 */
class OrderRepository(
    private val api: Contract,
    private val events: EventStream,
    private val box: SavedBox,
    private val shelf: CatalogBox,
    private val now: () -> Long = System::currentTimeMillis,
    private val onNotice: (Notice) -> Unit,
) {
    private val state = MutableStateFlow(box.load() ?: Saved())
    val saved: StateFlow<Saved> = state.asStateFlow()

    private val sold = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    /** 매장마다 다 팔린 것 */
    val soldOut: StateFlow<Map<String, Set<String>>> = sold.asStateFlow()

    /** 회원 로그인이 풀렸다. 휴대폰 번호를 다시 확인해야 앞의 주문을 이어서 본다 */
    val loginLost get() = api.loginLost

    private val catalogs = ConcurrentHashMap<String, Catalog>()

    /** 장바구니를 묻고 바꾸는 일은 하나씩 한다. 그래서 답은 늘 가장 새것이다 */
    private val turn = Mutex()

    /** 버전이 없는 것은 하나씩 물어, 먼저 물은 답이 나중에 와서 덮는 일이 없게 한다 */
    private val stockTurn = Mutex()
    private val handoffTurn = Mutex()
    private val writing = Any()

    /** 못 적었으면 false. 화면은 바뀌어 있다 */
    fun update(change: (Saved) -> Saved): Boolean = synchronized(writing) {
        val next = change(state.value)
        if (next == state.value) return true
        state.value = next
        box.save(next)
    }

    /* ── 매장과 메뉴 ── */

    /** 이 매장에서 고르기 시작한다. 담아 둔 것이 있으면 이어 간다. 끊겨 있으면 앱이 기억하는 대로 보인다 */
    suspend fun enter(store: StoreSummary) {
        val here = store.copy(distanceM = null)
        try {
            turn.withLock {
                val known = state.value.visits[store.storeId]
                val atStore = if (known == null || store.distanceM != null) store.atStore else known.atStore
                try {
                    if (known == null || known.lines.isEmpty()) put(open(here, atStore)) else resume(known, atStore)
                } catch (e: ApiException) {
                    // 담아 둔 것은 벌써 냈다. 빈 장바구니로 새로 시작한다
                    if (e.code != "ALREADY_PAID") throw e
                    put(open(here, atStore))
                }
            }
            refreshStock(store.storeId)
        } catch (e: ApiException) {
            if (store.storeId !in state.value.visits || !e.temporary) throw e
        }
        update { it.copy(store = here) }
    }

    suspend fun catalog(storeId: String): Catalog = menu(storeId, visit(storeId).session.catalogVersion)

    private suspend fun menu(storeId: String, version: Int): Catalog = catalogs[storeId]?.takeIf { it.catalogVersion == version }
        ?: (shelf.load(storeId, version) ?: api.getCatalog(storeId, version).also(shelf::save)).also { catalogs[storeId] = it }

    /** 들어가 보지 않은 매장의 지금 메뉴판. 목록의 사진이나 지난 주문의 이름에 쓴다 */
    suspend fun glance(storeId: String): Catalog = catalogs[storeId] ?: api.getCatalog(storeId, version = null)

    /** 매장 목록에 보일 사진. 첫 종류의 첫 메뉴다 */
    suspend fun cover(storeId: String): List<Photo> {
        val catalog = glance(storeId)
        val item = catalog.kinds.firstOrNull()?.itemIds?.firstOrNull()?.let(catalog::item) ?: return emptyList()
        return catalog.photoLayers(item, item.defaultOptions)
    }

    suspend fun refreshStock(storeId: String) = stockTurn.withLock {
        val fresh = api.getStock(storeId)
        sold.update { it + (storeId to fresh) }
    }

    suspend fun past(storeId: String, catalog: Catalog): List<Pick> {
        val last = api.recentOrders().find { it.storeId == storeId && it.paid && it.status != OrderStatus.CANCELLED }
        return pastPicks(api.listUsuals(storeId), last, catalog, sold.value[storeId].orEmpty())
    }

    /* ── 담기 ── */

    suspend fun add(storeId: String, lines: List<Selection>) = change(storeId) { CartCommand.add(lines) }

    suspend fun setQuantity(storeId: String, line: CartLine, by: Int) =
        change(storeId) { cart -> cart.same(line).let { CartCommand.setQuantity(it, it.quantity + by) } }

    /** 두 번 눌러 벌써 빠졌으면 할 일이 없다 */
    suspend fun remove(storeId: String, line: CartLine) {
        if (isLost(storeId, line)) dropLost(storeId, line) else change(storeId) { cart -> cart.find(line)?.let(CartCommand::remove) }
    }

    suspend fun replace(storeId: String, line: CartLine, to: Selection) {
        if (isLost(storeId, line)) {
            add(storeId, listOf(to))
            dropLost(storeId, line)
        } else change(storeId) { CartCommand.change(it.same(line), to.options, to.quantity) }
    }

    private fun isLost(storeId: String, line: CartLine) = state.value.visits[storeId]?.lost.orEmpty().any { it.lineId == line.lineId }

    private fun dropLost(storeId: String, line: CartLine) = update { it.withVisit(storeId) { v -> v.copy(lost = v.lost.filter { l -> l.lineId != line.lineId }) } }

    suspend fun setFulfillment(storeId: String, value: Fulfillment) = change(storeId) { CartCommand.setFulfillment(value) }

    /** 한 번에 하나씩, 늘 가장 새로운 장바구니에 대고 한다. 빠르게 여러 번 눌러도 빠지지 않는다 */
    private suspend fun change(storeId: String, command: (Cart) -> CartCommand?) = turn.withLock {
        dropUnpaid(storeId)
        val visit = visit(storeId)
        val ask = command(visit.cart) ?: return@withLock
        val cart = try {
            api.changeCart(visit.cart, ask)
        } catch (e: ApiException) {
            when (e.code) {
                in GONE -> {
                    val fresh = reopen(visit)
                    api.changeCart(fresh.cart, command(fresh.cart) ?: return@withLock)
                }
                "CART_CHANGED", "CART_LOCKED" -> {
                    reload(storeId)
                    throw e
                }
                "SOLD_OUT" -> {
                    refreshStock(storeId)
                    throw e
                }
                else -> throw e
            }
        }
        update { it.withVisit(storeId) { v -> v.edited(cart) } }
    }

    /** 없어진 것이 아니라, 로그인이 풀려 회원의 것을 서버가 보여 주지 않는다 */
    private val ApiException.hidden get() = code == "NOT_FOUND" && loginLost.value

    private fun Cart.find(line: CartLine): CartLine? =
        lines.find { it.lineId == line.lineId } ?: lines.find { it.itemId == line.itemId && optionsKey(it.options) == optionsKey(line.options) }

    private fun Cart.same(line: CartLine): CartLine = find(line) ?: throw ApiException("CART_CHANGED")

    private suspend fun dropUnpaid(storeId: String) {
        val order = state.value.visits[storeId]?.unpaid ?: return
        try {
            api.cancelUnpaidOrder(order.orderId)
        } catch (e: ApiException) {
            when (e.code) {
                "ORDER_STATE", "NOT_FOUND" -> Unit
                "ALREADY_PAID", "PAYMENT_IN_PROGRESS" -> {
                    refresh(order.orderId)
                    throw e
                }
                else -> throw e
            }
        }
        update { it.withVisit(storeId) { v -> v.copy(unpaid = null, sent = null) } }
    }

    /** 앞의 메뉴가 그 사이에 결제됐으면 빈 장바구니로 새로 시작한다 */
    private suspend fun visit(storeId: String): Visit = state.value.visits[storeId] ?: run {
        val store = state.value.store?.takeIf { it.storeId == storeId } ?: throw ApiException("SESSION_EXPIRED")
        open(store, store.atStore).also(::put)
    }

    private fun put(visit: Visit) = update { it.copy(visits = it.visits + (visit.store.storeId to visit)) }

    private suspend fun open(store: StoreSummary, atStore: Boolean, fulfillment: Fulfillment? = null): Visit {
        val session = api.startSession(store.storeId, fulfillment, atStore)
        return Visit(store, session, api.getCart(session.cartId), atStore)
    }

    /** 담아 둔 것을 이어 간다 */
    private suspend fun resume(known: Visit, atStore: Boolean) {
        val storeId = known.store.storeId
        reload(storeId)
        val now = visit(storeId)
        if (now.atStore != atStore) {
            // 밖에서 고르기 시작해 매장에 왔다. 서버에도 매장 안이라고 새로 알린다
            dropUnpaid(storeId)
            reopen(now.copy(atStore = atStore))
        } else {
            // 세션에는 시작할 때의 매장 설정만 있다. 담은 것은 두고, 지금 되는 방법만 새로 읽는다
            val capabilities = api.startSession(storeId, null, atStore).capabilities
            update { it.withVisit(storeId) { v -> v.copy(session = v.session.copy(capabilities = capabilities)) } }
        }
    }

    /** 새 세션을 만들고 담았던 것을 다시 담는다. 이제 못 담는 줄은 [Visit.lost] 로 남긴다. 벌써 낸 것이면 ALREADY_PAID */
    private suspend fun reopen(old: Visit): Visit {
        checkNotPaid(old)
        val storeId = old.store.storeId
        val opened = open(old.store, old.atStore, old.cart.fulfillment)
        refreshStock(storeId)
        val menu = menu(storeId, opened.session.catalogVersion)
        val sold = sold.value[storeId].orEmpty()
        val (fine, lost) = (old.cart.lines + old.lost).partition { menu.sells(it, sold) }
        var cart = opened.cart
        for (some in fine.chunked(ADD_LIMIT)) {
            cart = api.changeCart(cart, CartCommand.add(some.map { Selection(it.itemId, it.options, it.quantity) }))
        }
        val diffs = fine.mapNotNull { was ->
            val now = cart.find(was)?.takeIf { it.quantity == was.quantity && it.lineAmountWon != was.lineAmountWon } ?: return@mapNotNull null
            LineDiff(now.lineId, now.itemId, "PRICE_CHANGED", was.lineAmountWon, now.lineAmountWon)
        }
        return opened.copy(cart = cart, returned = old.returned, lost = lost.map { it.copy(soldOut = true) }, diffs = diffs).also(::put)
    }

    private fun Catalog.sells(line: CartLine, sold: Set<String>) =
        item(line.itemId)?.active == true && price(Selection(line.itemId, line.options, line.quantity), sold) is Price.Ok

    /** 서버가 새 값으로 다시 매겼다. 그 값의 메뉴판도 함께 받는다 */
    private suspend fun reprice(storeId: String, diffs: List<LineDiff>) {
        reload(storeId)
        val menu = api.getCatalog(storeId, version = null).also(shelf::save)
        catalogs[storeId] = menu
        update { it.withVisit(storeId) { v -> v.copy(session = v.session.copy(catalogVersion = menu.catalogVersion), diffs = diffs) } }
    }

    /**
     * 키오스크가 QR코드를 읽고 결제까지 마쳤는데 앱이 못 들었을 수 있다. 그것을 다시 담으면 두 번 낸다.
     * 이 장바구니를 만든 뒤에 이 매장에서 낸 내 주문이 있으면 그 주문을 넣고 장바구니를 버린다
     */
    private suspend fun checkNotPaid(visit: Visit) {
        val since = Instant.parse(visit.session.expiresAt ?: return).minusMillis(SESSION_MS)
        val paid = api.recentOrders().find { o ->
            o.storeId == visit.store.storeId && (o.paid || o.payment.waiting) && o.createdAt?.let { Instant.parse(it) >= since } == true
        } ?: return
        put(paid) { it.copy(visits = it.visits - paid.storeId) }
        throw ApiException("ALREADY_PAID")
    }

    /** 서버에 있는 장바구니에 맞춘다. 앞의 것이 와도 서버가 맞다. 키오스크로 넘어갔으면 그 인계까지 읽는다 */
    private suspend fun reload(storeId: String) {
        val visit = state.value.visits[storeId] ?: return
        val cart = try {
            api.getCart(visit.cart.cartId)
        } catch (e: ApiException) {
            if (e.code !in GONE) throw e
            reopen(visit)
            return
        }
        // 돈을 내면 서버가 장바구니를 비운다
        if (cart.lines.isEmpty() && visit.cart.lines.isNotEmpty()) checkNotPaid(visit)
        update { it.withVisit(storeId) { v -> v.copy(cart = cart) } }
        cart.lockedByHandoffId?.let { id ->
            // 서버가 지금 묶여 있다고 하면 끝난 인계가 아니다
            update { it.copy(closed = it.closed - id) }
            refreshHandoff(id)
        }
    }

    /* ── 휴대폰으로 내기 ── */

    /** 손님이 보고 누른 장바구니 [seen] 을 낸다. 결과를 알 때까지 기다리고, 거절되면 PAYMENT_DECLINED 를 던진다 */
    suspend fun pay(storeId: String, paymentMethodId: String, seen: Cart): Order {
        val order = turn.withLock {
            val visit = visit(storeId)
            if (visit.paying) return@withLock checkNotNull(visit.unpaid)
            if (visit.cart.totalWon != seen.totalWon) throw ApiException("QUOTE_CHANGED")
            if (visit.cart.cartId != seen.cartId || visit.cart.revision != seen.revision) throw ApiException("CART_CHANGED")
            val order = try {
                // 같은 장바구니면 서버가 앞의 주문을 그대로 준다
                orCatchUp(storeId) { api.createOrder(it.session.sessionId, it.cart, it.cart.fulfillment ?: Fulfillment.DINE_IN) }
            } catch (e: ApiException) {
                // 못 보낸 줄 알았던 결제가 갔다
                visit.unpaid?.takeIf { e.code == "ALREADY_PAID" } ?: throw e
            }
            // 앱이 꺼져도 다시 켰을 때 두 번 내지 않게, 돈이 나갈 요청을 보내기 전에 적어 둔다
            val sent = Sent(newId("key"), paymentMethodId)
            if (!update { it.withVisit(storeId) { v -> v.copy(unpaid = order, sent = sent) } }) {
                notPaying(order.orderId)
                throw ApiException("PAYMENT_NOT_SENT")
            }
            send(order, sent)
            order
        }
        return awaitPayment(order.orderId)
    }

    /** 결제를 보낸다. 서버가 안 받겠다고 했을 때만 안 나간 것으로 하고 던진다. 답을 못 들었으면 [awaitPayment] 가 다시 확인한다 */
    private suspend fun send(order: Order, sent: Sent) {
        try {
            api.startAppPayment(order, sent.paymentMethodId, sent.key)
        } catch (e: ApiException) {
            if (e.temporary || e.code in UNCLEAR || e.hidden) return
            notPaying(order.orderId)
            throw e
        }
    }

    /** 결제 결과를 알 때까지 묻는다. 서버가 모르는 결제면 늦게 닿는 중일 수 있으므로 같은 키로 다시 보낸다 */
    suspend fun awaitPayment(orderId: String): Order {
        while (true) {
            val order = try {
                refresh(orderId)
            } catch (e: ApiException) {
                if (e.hidden) throw ApiException("UNAUTHENTICATED")
                if (e.code == "NOT_FOUND") forget(orderId)
                if (!e.temporary) throw e
                null
            }
            val sent = state.value.visits.values.find { it.unpaid?.orderId == orderId }?.sent
            when {
                order == null || order.payment.waiting -> Unit
                order.paid -> return order
                order.done && order.payment?.status != PaymentStatus.FAILED -> throw ApiException("PAYMENT_NOT_SENT")
                sent == null -> throw ApiException("PAYMENT_DECLINED")
                else -> send(order, sent)
            }
            delay(POLL_MS / 2)
        }
    }

    private fun notPaying(orderId: String) = update { s ->
        s.copy(visits = s.visits.mapValues { (_, v) -> if (v.unpaid?.orderId == orderId) v.copy(sent = null) else v })
    }

    /* ── 매장으로 넘기기 ── */

    /** QR코드에 담을 일회용 번호. 메뉴나 금액은 들어 있지 않다 */
    suspend fun handoffCode(storeId: String): HandoffCode = turn.withLock {
        dropUnpaid(storeId)
        orCatchUp(storeId) { api.createHandoffCode(it.cart, state.value.textLevel) }.also { offer(storeId) }
    }

    /** 휴대폰을 댄 키오스크로 넘긴다. 두 번 대도 인계는 하나다 */
    suspend fun handTo(storeId: String, link: KioskLink) {
        val handoff = turn.withLock {
            if (state.value.liveHandoff?.storeId == storeId) return
            dropUnpaid(storeId)
            try {
                orCatchUp(storeId) { api.createHandoff(it.cart, link, state.value.textLevel) }
            } catch (e: ApiException) {
                if (e.temporary) offer(storeId)
                throw e
            }
        }
        put(handoff)
    }

    /** 이 매장의 메뉴를 키오스크가 받을 수 있다. 못 들어도 끝날 때 한 번은 확인한다 */
    private fun offer(storeId: String) = update { it.withVisit(storeId) { v -> v.copy(offeredUntil = now() + CODE_LIFE_MS) } }

    /** ‘휴대폰에서 메뉴 고치기’. 바로 돌아오지 않으면 키오스크가 단말기를 거둘 때까지 기다린다 */
    suspend fun takeBack() {
        val handoff = state.value.liveHandoff ?: return
        val id = handoff.handoffId
        try {
            if (handoff.status == HandoffStatus.PENDING) {
                try {
                    return handoffTurn.withLock { put(api.cancelHandoff(id)) }
                } catch (e: ApiException) {
                    if (e.code != "HANDOFF_CLOSED") throw e
                    // 그 사이에 키오스크가 받았으면 돌려 달라고 한다
                    refreshHandoff(id)
                    if (state.value.liveHandoff?.status != HandoffStatus.CLAIMED) return
                }
            }
            handoffTurn.withLock { put(api.releaseHandoff(id)) }
        } catch (e: ApiException) {
            if (e.code != "HANDOFF_CLOSED" && e.code != "ALREADY_PAID") throw e
            refreshHandoff(id)
        }
    }

    /* ── 소식 ── */

    /** 끝나지 않은 주문이나 인계가 있는 동안 듣는다. 앱이 앞에 있거나 알림을 맡은 서비스가 돌 때 부른다 */
    suspend fun follow() {
        state.map { it.followedStores }.distinctUntilChanged().collectLatest { stores ->
            coroutineScope { stores.forEach { launch { listen(it) } } }
        }
    }

    /** 붙어 있지 않거나, 붙어 있어도 다시 읽지 못한 소식이 있으면 읽을 때까지 2초마다 모두 묻는다 */
    private suspend fun listen(storeId: String) {
        var connected = false
        var behind = false
        val ticks = flow {
            while (true) {
                delay(POLL_MS)
                emit(null)
            }
        }
        merge(events.watch(storeId), ticks).buffer(Channel.RENDEZVOUS).collect { live ->
            when (live) {
                is Live.Event -> if (!done { heard(storeId, live) }) behind = true
                Live.Lost -> connected = false
                Live.Connected, null -> {
                    val offered = state.value.visits[storeId]?.offeredUntil
                    val over = offered != null && now() > offered
                    if (live != null || !connected || behind || over) behind = !catchUp(storeId)
                    if (live != null) connected = true
                    // 그 사이에 새 QR코드를 보였으면 다시 그때까지 듣는다
                    if (over && !behind) update { it.withVisit(storeId) { v -> if (v.offeredUntil == offered) v.copy(offeredUntil = null) else v } }
                }
            }
        }
    }

    private suspend fun heard(storeId: String, event: Live.Event) {
        when {
            event.type.startsWith("order.") || event.type == "payment.changed" || event.type == "refund.changed" -> {
                val orderId = event.data["orderId"]?.jsonPrimitive?.contentOrNull ?: event.entityId
                val mine = state.value.orders.any { it.orderId == orderId }
                refresh(orderId)
                // 넘긴 메뉴로 키오스크가 방금 만든 주문이면 인계도 다시 읽어야 이어진다
                state.value.liveHandoff?.takeIf { !mine && it.storeId == storeId && it.currentOrderId != orderId }?.let { refreshHandoff(it.handoffId) }
            }
            event.type == "handoff.changed" -> refreshHandoff(event.entityId)
            event.type == "stock.changed" -> refreshStock(storeId)
        }
    }

    /** 놓친 것이 없게 이 매장의 끝나지 않은 일을 모두 다시 읽는다. 하나라도 못 읽었으면 false */
    private suspend fun catchUp(storeId: String): Boolean {
        val s = state.value
        val visit = s.visits[storeId]
        val here = s.orders.filter { it.storeId == storeId && (!it.done || it.refunding) } + listOfNotNull(visit?.unpaid?.takeIf { visit.paying })
        val asks = here.map { suspend { refreshOrForget(it.orderId) } } +
            listOfNotNull(s.liveHandoff?.takeIf { it.storeId == storeId }?.let { suspend { refreshHandoff(it.handoffId) } }) +
            listOfNotNull(visit?.offeredUntil?.let { suspend { turn.withLock { reload(storeId) } } })
        return asks.map { done(it) }.all { it }
    }

    /** 담은 것이 서버와 달라 거절되면 맞춘 다음에 알린다. 세션만 끝났고 담은 것이 그대로면 이어서 한다 */
    private suspend fun <T> orCatchUp(storeId: String, ask: suspend (Visit) -> T): T {
        val visit = visit(storeId)
        if (visit.lost.isNotEmpty()) throw ApiException("CART_CHANGED")
        return try {
            ask(visit)
        } catch (e: ApiException) {
            when {
                e.code in GONE -> {
                    val fresh = reopen(visit)
                    if (fresh.lost.isNotEmpty()) throw ApiException("CART_CHANGED")
                    if (fresh.diffs.isNotEmpty()) throw ApiException("QUOTE_CHANGED")
                    return ask(fresh)
                }
                // 없어진 메뉴나 선택지가 든 장바구니는 새 메뉴판의 것으로 옮겨야 나머지를 살 수 있다
                e.code == "MENU_CHANGED" || e.error.diffs.any { it.reason == "OPTION_UNAVAILABLE" && it.groupId == null } -> reopen(visit)
                e.code == "QUOTE_CHANGED" -> reprice(storeId, e.error.diffs)
                e.code in CART_PROBLEMS -> reload(storeId)
            }
            if (e.code == "SOLD_OUT") refreshStock(storeId)
            throw e
        }
    }

    /** 앱을 열 때. 다른 데서 끝난 주문을 맞춘다 */
    suspend fun sync() {
        val active = api.activeOrders()
        active.forEach { put(it) }
        val known = active.map { it.orderId }.toSet()
        state.value.followedStores.forEach { catchUp(it) }
        state.value.making.filter { it.orderId !in known }.forEach { refreshOrForget(it.orderId) }
    }

    suspend fun refresh(orderId: String): Order = api.getOrder(orderId).also { put(it) }

    /** ‘수령했어요’. 그 사이에 직원이 되돌렸거나 취소했으면 끝내지 않고 지금 주문을 읽어 보인다 */
    suspend fun pickUp(orderId: String) {
        try {
            put(api.pickUpOrder(orderId))
        } catch (e: ApiException) {
            if (e.code != "ORDER_STATE" && e.code != "NOT_FOUND") throw e
            refreshOrForget(orderId)
        }
    }

    suspend fun receipt(orderId: String) = api.getReceipt(orderId)

    private suspend fun refreshOrForget(orderId: String) {
        try {
            refresh(orderId)
        } catch (e: ApiException) {
            if (e.code != "NOT_FOUND") throw e
            // 번호를 다시 확인하지 않은 지난 주문이 언제까지나 남지는 않게 한다
            val paidAt = state.value.orders.find { it.orderId == orderId }?.paidAt
            if (!e.hidden || paidAt != null && now() - Instant.parse(paidAt).toEpochMilli() > DAY_MS) forget(orderId)
        }
    }

    /** 앱에서 지운다. 취소된 주문을 손님이 보았거나, 서버에 이제 없는 주문이다 */
    fun forget(orderId: String) {
        update { it.without(orderId) }
    }

    /** 끝난 인계를 손님에게 알렸다 */
    fun forgetHandoff() {
        update { it.withoutHandoff() }
    }

    private suspend fun refreshHandoff(handoffId: String): Unit = handoffTurn.withLock {
        val fresh = try {
            api.getHandoff(handoffId)
        } catch (e: ApiException) {
            if (e.code != "NOT_FOUND") throw e
            null
        }
        if (fresh != null) put(fresh) else forgetHandoff()
    }

    /** 인계와 그 주문을 한 번에 바꾼다. 나눠 바꾸면 ‘끝난 인계’와 ‘아직 없는 주문’ 사이에서 듣기가 멈춘다 */
    private suspend fun put(handoff: Handoff) {
        val order = handoff.currentOrderId?.let { api.getOrder(it) }
        put(order) { it.withHandoff(handoff) }
    }

    private fun put(order: Order?, first: (Saved) -> Saved = { it }) {
        var notice: Notice? = null
        update { s ->
            val next = first(s).let { if (order == null) it else it.withOrder(order) }
            // 늦게 온 앞의 소식은 넣지 않았으므로 알리지도 않는다
            notice = order?.takeIf { it in next.orders }?.let { noticeOf(s.orders.find { o -> o.orderId == it.orderId }, it) }
            next
        }
        notice?.let(onNotice)
    }

    /** 뒤에서 도는 확인은 실패해도 조용하다. 다시 물어야 하면 false. 서버가 거절한 것은 다시 물어도 같다 */
    private suspend fun done(ask: suspend () -> Unit): Boolean = try {
        ask()
        true
    } catch (e: ApiException) {
        !e.temporary && e.code != "RATE_LIMITED"
    }
}
