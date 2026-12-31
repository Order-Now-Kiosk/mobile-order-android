package app.ordernow.core.net

import app.ordernow.core.model.Login
import app.ordernow.core.model.Tokens
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 토큰을 넣어 두는 곳. 휴대폰에서는 Android Keystore 로 감싼다 */
interface TokenVault {
    fun load(): Tokens?
    fun save(tokens: Tokens?)
}

/** 비회원 토큰 하나를 돌려 쓴다. 여러 요청이 한꺼번에 와도 새로 받는 일은 한 번만 한다 */
class TokenKeeper(
    private val vault: TokenVault,
    private val now: () -> Long,
    private val startGuest: suspend () -> Tokens,
    private val refresh: suspend (refreshToken: String) -> Tokens,
) {
    private val mutex = Mutex()
    private var tokens: Tokens? = vault.load()
    private var savedAt = 0L

    /** 로그인할 때마다 는다. 앞의 사람으로 듣던 것을 끊어야 한다 */
    val logins = MutableStateFlow(0)

    private val lost = MutableStateFlow(tokens?.login == Login.LOST)
    /** 회원 로그인이 풀렸다. 번호를 다시 확인할 때까지 회원 때의 주문을 못 본다 */
    val loginLost: StateFlow<Boolean> = lost.asStateFlow()

    /** 지금 쓸 토큰. [rejected] 는 서버가 방금 안 받은 토큰이다 */
    suspend fun access(rejected: String? = null): String = mutex.withLock {
        val current = tokens
        val usable = current != null && current.accessToken != rejected && !expiring(current)
        if (usable) current.accessToken else renew(current).also(::keep).accessToken
    }

    /** 휴대폰 번호로 회원이 되었다 */
    suspend fun replace(fresh: Tokens) {
        mutex.withLock { keep(fresh.copy(login = Login.MEMBER)) }
        logins.update { it + 1 }
    }

    // 휴대폰 시계가 틀리면 방금 받은 것도 끝난 것으로 보인다. 받은 지 1분이 안 됐으면 그대로 쓴다
    private fun expiring(t: Tokens) = now() - savedAt > 60_000 && Instant.parse(t.expiresAt).toEpochMilli() - now() < 60_000

    private suspend fun renew(current: Tokens?): Tokens {
        val refreshToken = current?.refreshToken ?: return startGuest()
        return try {
            refresh(refreshToken).copy(login = current.login)
        } catch (e: ApiException) {
            if (e.code != "UNAUTHENTICATED") throw e
            // 비회원은 같은 휴대폰이면 같은 손님이지만 회원은 다른 손님이 된다
            startGuest().copy(login = if (current.login == Login.GUEST) Login.GUEST else Login.LOST)
        }
    }

    private fun keep(t: Tokens) {
        tokens = t
        savedAt = now()
        vault.save(t)
        lost.value = t.login == Login.LOST
    }
}
