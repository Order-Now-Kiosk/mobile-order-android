# 숨긴 WebView 가 이름으로 부른다
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
