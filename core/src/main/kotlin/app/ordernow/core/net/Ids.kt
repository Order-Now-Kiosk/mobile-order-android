package app.ordernow.core.net

import java.security.SecureRandom

private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private val random = SecureRandom()

/** 접두어_ULID. 앞 10자는 시각, 뒤 16자는 난수 */
fun newId(prefix: String, now: Long = System.currentTimeMillis()): String = buildString {
    append(prefix).append('_')
    for (i in 9 downTo 0) append(CROCKFORD[(now shr (5 * i) and 31).toInt()])
    repeat(16) { append(CROCKFORD[random.nextInt(32)]) }
}
