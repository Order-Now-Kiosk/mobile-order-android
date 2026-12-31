package app.ordernow.mobile.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.ordernow.core.model.PaymentMethod
import app.ordernow.core.net.ApiException
import app.ordernow.mobile.Graph
import kotlinx.coroutines.delay

private const val ASK_MS = 2_000L
const val PHONE_LENGTH = 11
const val CODE_LENGTH = 6

/** 휴대폰으로 낼 카드를 고르거나 등록한다. 카드는 회원만 둘 수 있어서 처음에는 휴대폰 번호부터 확인한다 */
class CardFlow(
    private val graph: Graph,
    private val act: (suspend () -> Unit) -> Unit,
    /** 카드 화면을 보고 있다 */
    private val shown: () -> Boolean,
    private val failed: (String) -> Unit,
    /** 풀린 로그인을 다시 했다 */
    private val signedIn: () -> Unit,
    private val done: (paymentMethodId: String) -> Unit,
) {
    enum class Step { PICK, PHONE, CODE, REGISTER }

    /** 결제사 화면에서 등록하고 있는 카드. 그동안 앱이 닫혀도 이어서 묻는다 */
    var waiting by mutableStateOf(graph.settings.cardRegistration)
        private set
    var step by mutableStateOf(if (waiting == null) Step.PHONE else Step.REGISTER)
        private set
    var cards by mutableStateOf<List<PaymentMethod>>(emptyList())
        private set
    /** 카드가 아니라 풀린 로그인 때문에 번호를 묻는다 */
    var again by mutableStateOf(false)
        private set
    private var challengeId = ""

    /** 더미 서버는 문자를 보내지 않으므로 여섯 자리를 화면에 적는다 */
    val practiceCode get() = graph.connector.dummy?.smsCode

    fun signIn() {
        again = true
        step = Step.PHONE
    }

    suspend fun load(): List<PaymentMethod> {
        again = false
        val known = graph.api.listCards()
        cards = known.orEmpty()
        step = if (known == null) Step.PHONE else if (known.isEmpty()) Step.REGISTER else Step.PICK
        return cards
    }

    fun pick(card: PaymentMethod) = done(card.paymentMethodId)

    fun sendCode(phone: String) = act {
        if (phone.length < PHONE_LENGTH) return@act failed("휴대폰 번호를 끝까지 넣어 주세요.")
        challengeId = graph.api.startPhoneLogin(phone)
        step = Step.CODE
    }

    fun checkCode(code: String) = act {
        if (code.length < CODE_LENGTH) return@act failed("숫자 여섯 자리를 모두 넣어 주세요.")
        graph.api.finishPhoneLogin(challengeId, code)
        if (again) signedIn() else load()
    }

    fun register(context: Context) = act {
        val started = graph.api.startCardRegistration()
        // 그 사이에 돌아갔으면 결제사 화면을 갑자기 열지 않는다
        if (!shown()) return@act
        wait(started.registrationId)
        step = Step.REGISTER
        started.registrationUrl?.let { graph.cardDesk.open(context, it) }
    }

    private fun wait(registrationId: String?) {
        graph.settings.cardRegistration = registrationId
        waiting = registrationId
    }

    /** 결제사가 끝났다고 할 때까지 묻는다 */
    suspend fun follow(registrationId: String) {
        while (true) {
            val now = try {
                graph.api.getCardRegistration(registrationId)
            } catch (e: ApiException) {
                if (e.temporary) null else return fail()
            }
            when {
                now == null || now.status == "PENDING" -> delay(ASK_MS)
                now.paymentMethodId == null -> return fail()
                else -> {
                    wait(null)
                    return done(now.paymentMethodId!!)
                }
            }
        }
    }

    private fun fail() {
        wait(null)
        failed("카드를 등록하지 못했어요. 다시 해 주세요.")
    }
}
