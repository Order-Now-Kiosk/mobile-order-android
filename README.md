# Order Now 휴대폰 주문 앱

손님이 자기 휴대폰에서 메뉴를 고르는 안드로이드 앱입니다. 바탕화면 위젯의 ‘주문하기’에서 시작합니다. 고른 메뉴는 휴대폰을 키오스크에 대서 넘겨 카드로 내거나, 등록한 카드로 휴대폰에서 바로 냅니다. 번호가 나오면 위젯과 알림으로 알려 줍니다.

**내려받기**: [order-now-mobile.apk](https://github.com/Order-Now-Kiosk/mobile-order-android/releases/latest/download/order-now-mobile.apk) (안드로이드 10부터)

돈은 오가지 않습니다. 지금은 [더미 서버](https://github.com/Order-Now-Kiosk/dummy-api)와 모의 카드로 돌고, 매장 세 곳은 지어낸 곳입니다.

## 만들기

JDK 21과 안드로이드 SDK 37.2가 있어야 합니다. SDK 자리는 `ANDROID_HOME`이나 `local.properties`의 `sdk.dir`로 알려 줍니다.

```sh
./gradlew installDebug       # 이어 둔 휴대폰이나 에뮬레이터에 깐다
./gradlew assembleRelease    # app/build/outputs/apk/release/app-release.apk
```

배포용 키가 없으면 개발 키로 서명합니다. 자기 키로 서명하려면 저장소 맨 위에 `keystore.properties`를 두고 `storeFile`, `storePassword`, `keyAlias`, `keyPassword`를 적습니다. 이 파일과 키는 git이 무시합니다.

APK는 버전을 올렸을 때 Release에 올라갑니다. `gradle.properties`의 `appVersion`을 올려 main에 넣으면, GitHub Actions가 시험한 뒤 그 버전의 Release를 만듭니다. 버전이 그대로면 올리지 않습니다. 서명 키는 저장소 비밀값 `KEYSTORE`(PKCS12를 base64로)와 `KEYSTORE_PASSWORD`에 있고, 키 이름은 `ordernow`입니다. 키가 바뀌면 이미 깐 앱 위에 새 앱을 깔 수 없습니다.

| 폴더 | 하는 일 |
|---|---|
| `core/` | 서버와 말하기, 주문과 인계의 규칙, 가격 계산, NFC 태그 읽기, 줄바꿈. 화면이 없다 |
| `app/` | 화면(Compose), 알림, 위치, 카드 등록, 저장 |
| `widget/` | 4×2 바탕화면 위젯(Glance) |

버전은 `gradle/libs.versions.toml`에만 적습니다. WorkManager는 이 앱이 직접 쓰지 않지만 버전을 올려 두었습니다. Glance가 끌어오는 옛 버전은 줄인(R8) 배포용 앱을 켜자마자 죽게 합니다.

## 서버 주소 바꾸기

- 만들 때: `./gradlew installDebug -PapiBase=https://…`
- 개발용 앱에서: 앱 그림을 길게 누르고 ‘서버 주소’. 앱이 다시 켜집니다. 서버마다 다른 손님이라 담은 메뉴와 로그인이 섞이지 않습니다.

켜지면 `{주소}/ordernow.json`부터 읽습니다. 이 파일이 있으면 더미 서버이고, 파일에 적힌 대로 HTTP와 WebSocket으로 말하거나 숨긴 WebView를 다리로 씁니다. 없으면 실제 서버로 보고 HTTP와 WebSocket을 씁니다. 화면은 붙은 곳이 어디인지 모릅니다. 더미에만 필요한 코드는 두 `dummy` 폴더(`core`, `app`)에 있습니다.

같은 와이파이의 컴퓨터에 띄운 더미(`http://192.168.…:8787`)에는 개발용 앱만 붙습니다. 에뮬레이터에서는 `http://10.0.2.2:8787`입니다. 배포용 앱은 `https`만 씁니다. 안드로이드 17부터는 같은 와이파이의 기기에 붙을 때 권한이 있어야 합니다. ‘서버 주소’에서 ‘이 주소로 바꾸기’를 누르면 묻습니다. `-PapiBase`로 만든 앱은 묻지 않으므로 처음 한 번은 여기서 누르거나 `adb shell pm grant app.ordernow.mobile android.permission.ACCESS_LOCAL_NETWORK`로 켭니다.

키오스크의 NFC 태그에 실린 링크의 도메인은 `-PappDomain=…`으로 바꿉니다. 그 도메인에 이 앱의 `assetlinks.json`이 있어야 링크가 앱으로 바로 열립니다.

## 부품에 따라 달라지는 것

넘기는 방법은 서버가 준 `handoffWays`에서 이 휴대폰이 못 하는 것을 빼고 맨 앞의 것을 보입니다.

| 매장 | NFC가 있는 휴대폰 | NFC가 없는 휴대폰 |
|---|---|---|
| NFC만 | “키오스크에 휴대폰을 대세요” | 직원에게 말씀해 달라고 한다 |
| QR코드만 | “키오스크에 QR코드를 대세요” | 같다 |
| 둘 다 | 서버가 앞에 둔 것을 보이고, 다른 방법으로 바꾸는 단추를 둔다 | QR코드 |
| 받지 않음 | ‘매장에서 카드로 낼게요’를 감춘다 | 같다 |

NFC가 꺼져 있으면 켜 달라고 하고 설정을 여는 단추를 보입니다. NFC 화면에서는 휴대폰을 키오스크의 불 켜진 곳에 대는 그림이 되풀이해 움직입니다.

## 권한

앱을 처음 열면 위치와 알림을 어디에 쓰는지 먼저 적고, ‘다음’을 누르면 휴대폰의 창이 차례로 뜹니다. 한 번만 묻습니다. 그 뒤로는 손님이 누르지 않았는데 권한 창이 뜨는 일이 없습니다.

- 위치를 허용하지 않으면 지난 매장과 이름으로 찾기를 보이고 ‘내 위치로 찾기’ 단추를 둡니다.
- 알림을 꺼 두었으면 번호 화면에 번호판을 봐 달라고 적고 ‘알림 켜기’ 단추를 둡니다.
- 휴대폰이 더는 묻지 않으면 두 단추는 설정을 엽니다.

권한이 더 필요한 기능을 넣으면 `Permit`에 더합니다.

공개 더미에서는 휴대폰과 키오스크가 상태를 나누지 않습니다. 그래서 QR코드 화면 아래에 ‘더미 서버: 키오스크가 읽었으면 눌러 주세요’ 단추가 나옵니다. Node 더미나 실제 서버에서는 나오지 않습니다.

## 음식이 나왔을 때의 진동

손님이 볼 때까지 진동을 되풀이합니다(`Ringer`). 알람의 진동으로 내므로 무음이어도 울립니다. 앱을 열거나, 알림을 쓸어 넘기거나, 주문이 끝나면 멈춥니다. 아무도 누르지 않으면 한 시간 뒤에 멈춥니다. 휴대폰 설정에서 진동을 모두 껐거나 알람까지 막는 방해 금지를 켰으면 울리지 않습니다. 알림을 꺼 둔 휴대폰도 울리지 않습니다.

## 앱이 꺼져 있을 때의 알림

그대로 만들면 앱이 스스로 듣습니다. 주문이 끝날 때까지 번호를 적은 조용한 알림을 띄워 두고, 받아 가면 멈춥니다.

FCM으로 바꾸려면 이렇게 합니다.

1. Firebase에 `app.ordernow.mobile` 앱을 만들고 `google-services.json`을 `app/`에 넣습니다. git이 무시하는 파일입니다.
2. 다시 만듭니다. 파일이 있으면 `app/src/fcm`이 들어가고, 앱이 토큰을 서버에 알립니다(`PUT /v1/me/installations/{installationId}`).
3. 서버는 `notification` 칸 없이 데이터 메시지에 `orderId`를 담아 보냅니다. 앱은 그 주문을 서버에서 다시 읽고 알립니다. `notification`이 있으면 앱이 뒤에 있을 때 이 코드가 돌지 않아 진동을 되풀이하지 못합니다.

다른 푸시를 쓰려면 `PushSource`를 구현하고 `pushSource()`에서 돌려줍니다.

## 카드 등록

카드번호는 결제사 화면에서만 넣습니다. 앱은 서버가 준 주소를 `CardDesk`로 열기만 합니다. 실제 서버면 브라우저로 열고, 더미 서버면 모의 화면을 엽니다. 결제사의 앱 도구를 쓰려면 `CardDesk`를 바꿉니다.

## 시험

```sh
./gradlew testDebugUnitTest                   # 규칙과 통신. 옆 폴더의 더미 서버도 띄워 본다
./gradlew connectedDebugAndroidTest           # 에뮬레이터에서 화면과 처음부터 끝까지
```

첫 번째 시험은 옆 폴더에 `dummy-api`가 있고 `npm ci`를 한 번 했을 때 더미 서버까지 씁니다. 없으면 그 시험만 건너뛴다고 표시합니다. 두 번째 시험은 앱에 적힌 주소의 더미 서버를 쓰므로 Node 더미와 공개 더미에서 모두 돌릴 수 있습니다.

기기 시험은 여섯 가지입니다.

- `FlowTest` 진짜 앱을 손님처럼 눌러 주문을 마친다
- `FitTest` 폭 320·360·412·440dp, 시스템 글자 100·200%, 앱 글자 세 크기에서 잘리거나 겹치거나 낱말 가운데서 줄이 바뀌는 글이 없는지 모든 화면을 잰다
- `LeaveTest` 답을 기다리는 동안 다른 것을 눌러도 화면이 엉뚱하게 바뀌지 않는다
- `RuleTest` 매장이 품절, 멈춤, 기능 스위치, 환불을 바꾼 뒤와 로그인이 풀린 뒤의 화면, ‘수령했어요’
- `FileBoxTest` 저장이 되었는지를 바르게 알리는지
- `TouchShowTest` 휴대폰을 키오스크에 대는 그림이 움직이는지

`node tools/kiosk.mjs http://localhost:8787`은 키오스크를 대신하는 작은 도구입니다. 가격과 줄바꿈 시험의 사례는 `tools/make-cases.mjs`가 계약에서 만듭니다.

요구사항마다 무엇으로 확인했는지는 [확인 표](docs/requirements-check.md)에 있습니다.

글꼴은 [Pretendard](https://github.com/orioncactus/pretendard)입니다. 라이선스는 `licenses/`에 있습니다.
