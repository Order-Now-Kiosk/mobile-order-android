package app.ordernow.mobile.ui

private const val SCREEN_MS = 500L
private const val SLOW_SCREEN_MS = 800L
private const val AGAIN_MS = 300L
private const val SLOW_AGAIN_MS = 450L

/**
 * 두 번 눌린 손가락을 막는다. 화면이 바뀐 직후에는 받지 않아 다음 화면의 단추가 저절로 눌리지 않고,
 * 같은 단추를 아주 빠르게 두 번 누른 것은 한 번으로 친다. 글자를 크게 쓰면 더 오래 기다린다
 */
class TapGuard(private val now: () -> Long) {
    private var openAt = 0L
    private var lastKey: Any? = null
    private var lastAt = 0L

    fun screenChanged(large: Boolean, careful: Boolean) {
        openAt = now() + if (large || careful) SLOW_SCREEN_MS else SCREEN_MS
    }

    fun allows(key: Any, large: Boolean): Boolean {
        val at = now()
        if (at < openAt || key == lastKey && at - lastAt < if (large) SLOW_AGAIN_MS else AGAIN_MS) return false
        lastKey = key
        lastAt = at
        return true
    }
}
