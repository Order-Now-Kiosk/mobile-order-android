package app.ordernow.core.text

import java.util.Locale

fun won(amount: Int) = String.format(Locale.KOREA, "%,d원", amount)

private fun lastSound(word: String) = (word.last() - '가').takeIf { it in 0..11171 }?.rem(28) ?: 0

/** 받침이 있으면 앞의 조사, 없으면 뒤의 조사를 붙인다 */
fun josa(word: String, withFinal: String, without: String) = word + if (lastSound(word) > 0) withFinal else without

/** ‘2번 창구로’, ‘키오스크 옆으로’. ㄹ 받침은 ‘로’다 */
fun toward(place: String) = place + if (lastSound(place).let { it > 0 && it != 8 }) "으로" else "로"
