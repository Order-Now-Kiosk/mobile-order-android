package app.ordernow.mobile.notify

/** 앱이 꺼져 있어도 서버의 소식이 닿는 길. 켜져 있으면 기다리는 동안 [WaitService] 를 띄우지 않는다 */
interface PushSource {
    /** 서버가 이 휴대폰으로 보낼 때 쓰는 주소 */
    suspend fun token(): String?
}
