package app.ordernow.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

enum class Fulfillment { DINE_IN, TAKEOUT }

enum class OrderStatus { PAYMENT_PENDING, ACCEPTANCE_PENDING, ACCEPTED, READY, PICKED_UP, CANCELLED }

enum class PaymentStatus { AWAITING_CARD, AWAITING_CASH, PROCESSING, SUCCEEDED, FAILED, UNKNOWN, CANCELLED }

enum class RefundStatus { PENDING, SUCCEEDED, FAILED }

enum class HandoffStatus { PENDING, CLAIMED, COMPLETED, RELEASED, DECLINED, EXPIRED, CANCELLED }

@Serializable
enum class HandoffWay { NFC, QR }

@Serializable
data class StoreSummary(
    val storeId: String,
    val name: String,
    val branch: String,
    val distanceM: Int? = null,
    val open: Boolean = true,
    val nextOpenAt: String? = null,
) {
    val label get() = "$name $branch"
}

/** 이 앱이 모르는 방법은 없는 것으로 읽는다 */
internal object KnownWays : JsonTransformingSerializer<List<HandoffWay>>(ListSerializer(HandoffWay.serializer())) {
    override fun transformDeserialize(element: JsonElement) =
        JsonArray(element.jsonArray.filter { way -> HandoffWay.entries.any { it.name == way.jsonPrimitive.content } })
}

@Serializable
data class Capabilities(
    @Serializable(KnownWays::class) val handoffWays: List<HandoffWay> = emptyList(),
    val appPayment: Boolean = false,
    val preorder: Boolean = false,
)

@Serializable
data class Session(
    val sessionId: String,
    val storeId: String,
    val cartId: String,
    val cartRevision: Int,
    val catalogVersion: Int,
    val capabilities: Capabilities,
    val expiresAt: String? = null,
)

@Serializable
data class CartLine(
    val lineId: String,
    val itemId: String,
    val name: String,
    val easyName: String,
    val options: Options = emptyMap(),
    val easyOptionLabels: List<String> = emptyList(),
    val quantity: Int,
    val lineAmountWon: Int,
    val soldOut: Boolean = false,
)

@Serializable
data class LastChange(val lineId: String? = null, val addedQuantity: Int = 0)

@Serializable
data class Cart(
    val cartId: String,
    val storeId: String,
    val revision: Int,
    val fulfillment: Fulfillment? = null,
    val lines: List<CartLine> = emptyList(),
    val itemCount: Int = 0,
    val totalWon: Int = 0,
    val lastChange: LastChange? = null,
    val lockedByHandoffId: String? = null,
) {
    /** 방금 담은 것이 맨 위에 오게 늘어놓은 줄 */
    val newestFirst: List<CartLine>
        get() = lines.reversed().sortedByDescending { lastChange != null && lastChange.addedQuantity > 0 && it.lineId == lastChange.lineId }
}

@Serializable
data class OrderLine(
    val itemId: String,
    val easyName: String,
    val options: Options = emptyMap(),
    val easyOptionLabels: List<String> = emptyList(),
    val quantity: Int,
    val lineAmountWon: Int,
)

@Serializable
data class Payment(
    val attemptId: String,
    val orderId: String,
    val method: String,
    /** 모르는 상태도 결과를 모르는 것이다 */
    val status: PaymentStatus = PaymentStatus.UNKNOWN,
    val finishedAt: String? = null,
)

@Serializable
data class Refund(val refundId: String, val amountWon: Int, val status: RefundStatus = RefundStatus.PENDING)

@Serializable
data class Ticket(val number: Int, val counter: String? = null)

@Serializable
data class Order(
    val orderId: String,
    val storeId: String,
    val storeLabel: String,
    val fulfillment: Fulfillment,
    val status: OrderStatus,
    val revision: Int,
    val lines: List<OrderLine>,
    val totalWon: Int,
    val payment: Payment? = null,
    val refund: Refund? = null,
    val ticket: Ticket? = null,
    val recallCount: Int = 0,
    val createdAt: String? = null,
    val paidAt: String? = null,
    val readyAt: String? = null,
) {
    val paid get() = status != OrderStatus.PAYMENT_PENDING && paidAt != null
    val done get() = status == OrderStatus.PICKED_UP || status == OrderStatus.CANCELLED

    /** 취소됐는데 낸 돈이 아직 돌아오지 않았다 */
    val refunding get() = status == OrderStatus.CANCELLED && paid && refund?.status != RefundStatus.SUCCEEDED

    /** 받을 곳. 매장이 정하지 않았으면 계산대다 */
    val counter get() = ticket?.counter ?: "카운터"
}

@Serializable
data class Handoff(
    val handoffId: String,
    val status: HandoffStatus,
    val storeId: String,
    val deviceLabel: String,
    val cart: Cart,
    val currentOrderId: String? = null,
    val currentOrderStatus: OrderStatus? = null,
) {
    val live get() = status == HandoffStatus.PENDING || status == HandoffStatus.CLAIMED
}

@Serializable
data class HandoffCode(val code: String, val qrText: String, val expiresAt: String)

@Serializable
data class Usual(
    val selection: Selection,
    val easyName: String,
    val easyOptionLabels: List<String> = emptyList(),
    val count: Int,
    val lastPriceWon: Int,
    val currentPriceWon: Int? = null,
    val availability: String,
)

@Serializable
data class ReceiptLine(val label: String, val quantity: Int, val amountWon: Int)

@Serializable
data class Receipt(
    val storeName: String,
    val businessNo: String,
    val lines: List<ReceiptLine>,
    val totalWon: Int,
    val supplyWon: Int,
    val vatWon: Int,
    val cardName: String? = null,
    val maskedPan: String? = null,
    val approvalNo: String? = null,
    /** 매장 시간대로 적은 글. 2026-12-31 23:10 */
    val approvedAt: String? = null,
)

@Serializable
data class Tokens(
    val accessToken: String,
    val expiresAt: String,
    val refreshToken: String? = null,
    /** 앱이 적어 둔다 */
    val login: Login = Login.GUEST,
)

/** LOST 는 회원이었는데 로그인이 풀려 비회원으로 쓰는 중이다. 회원 때의 주문은 서버가 보여 주지 않는다 */
enum class Login { GUEST, MEMBER, LOST }

@Serializable
data class PaymentMethod(val paymentMethodId: String, val cardName: String, val last4: String, val isDefault: Boolean = false)

/** 결제사 화면에서 카드를 등록하는 중. 카드번호는 이 앱도 우리 서버도 모른다 */
@Serializable
data class CardRegistration(
    val registrationId: String,
    val registrationUrl: String? = null,
    val status: String = "PENDING",
    val paymentMethodId: String? = null,
)

@Serializable
data class LineDiff(
    val lineId: String? = null,
    val itemId: String,
    val reason: String,
    val beforeWon: Int = 0,
    val afterWon: Int? = null,
    val groupId: String? = null,
)
