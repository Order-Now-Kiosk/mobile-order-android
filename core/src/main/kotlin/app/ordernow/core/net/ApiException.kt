package app.ordernow.core.net

import app.ordernow.core.model.LineDiff
import kotlinx.serialization.Serializable

@Serializable
data class FieldError(val field: String, val code: String)

@Serializable
data class ApiError(
    val code: String,
    val message: String = "",
    val retryAfterSec: Int? = null,
    val diffs: List<LineDiff> = emptyList(),
    val errors: List<FieldError> = emptyList(),
)

private const val OFFLINE = "OFFLINE"
private const val CUT = "연결이 잠깐 끊겼어요. 담은 메뉴는 그대로 있어요."

/** 서버가 문구를 주지 않았을 때 쓰는 말. errors.json 의 화면 문구와 같다 */
private val MESSAGES = mapOf(
    OFFLINE to CUT,
    "INTERNAL" to CUT,
    "QUOTE_CHANGED" to "값이 바뀐 메뉴가 있어요. 확인해 주세요.",
    "CART_CHANGED" to "메뉴가 바뀌었어요. 다시 한 번 봐 주세요.",
    "PAYMENT_NOT_SENT" to "결제를 못 보냈어요. 돈은 나가지 않았어요.",
    "PAYMENT_DECLINED" to "이 카드로는 결제가 안 됐어요. 돈은 나가지 않았어요.",
)

/** 서버가 거절했거나 닿지 못했다. [message] 는 손님에게 그대로 보인다 */
class ApiException(val error: ApiError) :
    Exception(error.message.ifEmpty { MESSAGES[error.code] ?: "다시 한 번 눌러 주세요." }) {
    constructor(code: String) : this(ApiError(code))

    val code get() = error.code

    /** 손님 잘못도 앱 잘못도 아니다. 잠시 뒤에 다시 하면 된다 */
    val temporary get() = code == OFFLINE || code == "INTERNAL"

    companion object {
        fun offline() = ApiException(OFFLINE)
    }
}
