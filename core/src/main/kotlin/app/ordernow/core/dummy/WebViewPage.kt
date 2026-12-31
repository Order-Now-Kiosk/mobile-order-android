package app.ordernow.core.dummy

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.serialization.json.JsonPrimitive

private const val READY_MS = 10_000L

/** 숨긴 WebView 에 bridge.html 을 띄운다. 화면에 붙이지 않으므로 손님에게 보이지 않는다 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface", "AddJavascriptInterface")
class WebViewPage(private val context: Context, private val address: String, private val transport: BridgeTransport) : BridgePage {
    private val main = Handler(Looper.getMainLooper())
    private var view: WebView? = null
    private var ready = false
    private var startedAt = 0L
    private val queue = ArrayDeque<String>()

    override fun post(message: String) {
        main.post {
            if (!ready && view != null && SystemClock.elapsedRealtime() - startedAt > READY_MS) drop()
            if (view == null) view = load()
            if (ready) deliver(message) else queue += message
        }
    }

    private fun deliver(message: String) {
        view?.evaluateJavascript("window.ordernowBridge.receive(${JsonPrimitive(message)})", null)
    }

    private fun load() = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        addJavascriptInterface(Host(), "OrderNowHost")
        startedAt = SystemClock.elapsedRealtime()
        webViewClient = object : WebViewClient() {
            // 다리 말고 다른 곳으로는 가지 않는다. OrderNowHost 를 남에게 내주지 않는다
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) drop()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) drop()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                drop()
                return true
            }
        }
        loadUrl(address)
    }

    private fun drop() {
        view?.destroy()
        view = null
        ready = false
        queue.clear()
        transport.lost()
    }

    private inner class Host {
        @JavascriptInterface
        fun postMessage(message: String) {
            main.post {
                if (!ready && message.contains("\"ready\"")) {
                    ready = true
                    while (queue.isNotEmpty()) deliver(queue.removeFirst())
                }
            }
            transport.receive(message)
        }
    }
}
