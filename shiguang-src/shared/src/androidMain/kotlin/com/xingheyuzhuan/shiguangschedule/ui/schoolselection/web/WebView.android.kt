package com.xingheyuzhuan.shiguangschedule.ui.schoolselection.web

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

/**
 * Android 端的 WebViewController 实现
 */
class AndroidWebViewController : WebViewController {
    var webViewInstance: WebView? = null

    override val currentUrl: String
        get() = webViewInstance?.url ?: ""

    override fun reload() {
        webViewInstance?.reload()
    }

    override fun loadUrl(url: String) {
        webViewInstance?.post { webViewInstance?.loadUrl(url) }
    }

    override fun goBack(): Boolean {
        return if (webViewInstance?.canGoBack() == true) {
            webViewInstance?.goBack()
            true
        } else {
            false
        }
    }

    override fun canGoBack(): Boolean {
        return webViewInstance?.canGoBack() == true
    }

    override fun setDevToolsEnabled(enabled: Boolean) {
        WebView.setWebContentsDebuggingEnabled(enabled)
    }

    /**
     * 丢弃整个 WebView 的登录态，强制网关重新签票。
     *
     * WebVPN 的会话一旦被判失效，页面会一直回「无法访问目标服务器」，
     * 这时 reload 只是拿旧会话再撞一次墙；必须清掉 Cookie 从头认证。
     */
    override fun clearSession() {
        val wv = webViewInstance
        wv?.post {
            try {
                wv.stopLoading()
                val cookieManager = android.webkit.CookieManager.getInstance()
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                    cookieManager.removeAllCookies(null)
                } else {
                    @Suppress("DEPRECATION")
                    cookieManager.removeAllCookie()
                }
                cookieManager.flush()
                wv.clearCache(true)
                wv.clearFormData()
                wv.clearHistory()
                wv.clearSslPreferences()
                wv.reload()
            } catch (_: Throwable) {
            }
        }
    }

    override fun executeScript(jsCode: String) {
        evaluateJavascript(jsCode, null)
    }

    override fun evaluateJavascript(script: String, callback: ((String?) -> Unit)?) {
        webViewInstance?.post {
            val finalScript = if (script.contains("_shiguangBridgeInjected")) {
                script
            } else {
                """
                $JS_BRIDGE_INIT
                $script
                """.trimIndent()
            }

            webViewInstance?.evaluateJavascript(finalScript) { res ->
                callback?.invoke(res)
            }
        }
    }

    /**
     * 真实触摸点击：直接给 WebView 派发 DOWN/UP，绕过 DOM 合成事件的
     * isTrusted 限制。坐标是物理像素（由页面 JS 用 devicePixelRatio 换算后传入）。
     */
    override fun tapAt(px: Float, py: Float) {
        val wv = webViewInstance ?: return
        wv.post {
            try {
                if (!wv.isAttachedToWindow || wv.width <= 0 || wv.height <= 0) return@post
                val x = px.coerceIn(1f, (wv.width - 1).toFloat())
                val y = py.coerceIn(1f, (wv.height - 1).toFloat())
                val t0 = android.os.SystemClock.uptimeMillis()
                val down = android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
                val up = android.view.MotionEvent.obtain(t0, t0 + 80, android.view.MotionEvent.ACTION_UP, x, y, 0)
                down.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                up.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                wv.dispatchTouchEvent(down)
                wv.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
            } catch (_: Throwable) {
            }
        }
    }
}

@Composable
actual fun rememberWebViewController(): WebViewController {
    return remember { AndroidWebViewController() }
}

class NativeBridge(private val handler: WebBridgeHandler) {
    @JavascriptInterface
    @Suppress("Unused")
    fun postMessage(jsonMessage: String) {
        handler.onMessageReceived(jsonMessage)
    }
}

@SuppressLint("JavascriptInterface", "SetJavaScriptEnabled")
@Composable
actual fun PlatformWebView(
    modifier: Modifier,
    url: String,
    isDesktopMode: Boolean,
    isDevToolsEnabled: Boolean,
    controller: WebViewController,
    bridgeHandler: WebBridgeHandler,
    onProgressChange: (Float) -> Unit,
    onTitleChange: (String) -> Unit,
    onNavigateToSchedule: () -> Unit,
    onPageFinished: (String) -> Unit,
    onSslError: (failingUrl: String, onProceed: () -> Unit, onCancel: () -> Unit) -> Unit,
    onLoadError: (WebLoadError) -> Unit
) {
    val androidController = controller as? AndroidWebViewController

    val currentOnProgressChange by rememberUpdatedState(onProgressChange)
    val currentOnTitleChange by rememberUpdatedState(onTitleChange)
    val currentIsDesktopMode by rememberUpdatedState(isDesktopMode)
    val currentOnPageFinished by rememberUpdatedState(onPageFinished)
    val currentOnSslError by rememberUpdatedState(onSslError)
    val currentOnLoadError by rememberUpdatedState(onLoadError)

    var loadedBaseUrl by remember { mutableStateOf("") }
    var isFirstLaunch by remember { mutableStateOf(true) }

    // 监听外部强制 URL 变更
    LaunchedEffect(url) {
        if (url.isNotBlank() && url != "about:blank" && url != loadedBaseUrl) {
            loadedBaseUrl = url
            androidController?.webViewInstance?.let { wv ->
                if (wv.url != url) {
                    wv.loadUrl(url)
                }
            }
        }
    }

    // 监听 桌面/移动 模式动态切换
    LaunchedEffect(isDesktopMode) {
        if (isFirstLaunch) {
            isFirstLaunch = false
            return@LaunchedEffect
        }

        androidController?.webViewInstance?.let { wv ->
            val delegate = WebCompatDelegate(wv)
            delegate.enhanceSettings(isDesktopMode)
            if (isDesktopMode) {
                wv.setInitialScale(100)
            } else {
                wv.setInitialScale(0)
            }

            val currentRealUrl = wv.url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: url
            if (currentRealUrl.isNotBlank() && currentRealUrl != "about:blank") {
                wv.loadUrl(currentRealUrl)
            }
        }
    }

    // 监听开发者工具开关
    LaunchedEffect(isDevToolsEnabled) {
        WebView.setWebContentsDebuggingEnabled(isDevToolsEnabled)
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )

                    if (isDesktopMode) {
                        setInitialScale(100)
                    } else {
                        setInitialScale(0)
                    }

                    androidController?.webViewInstance = this

                    val delegate = WebCompatDelegate(this)
                    delegate.enhanceSettings(isDesktopMode)

                    addJavascriptInterface(NativeBridge(bridgeHandler), "_shiguangNativeBridge")

                    val baseChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            currentOnProgressChange(newProgress / 100f)
                        }

                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            if (!title.isNullOrBlank() && !title.startsWith("http")) {
                                currentOnTitleChange(title)
                            }
                        }
                    }

                    val baseViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            currentOnProgressChange(0.1f)
                        }

                        /**
                         * 只报主框架失败：子资源（图片/CSS）失败不该弹「换入口」提示。
                         * ERR_CONNECTION_ABORTED 是网关在高峰期主动掐断连接的典型表现，
                         * 页面本身会一直是空白，必须让用户知道可以换条路走。
                         */
                        override fun onReceivedError(
                            view: WebView?,
                            request: android.webkit.WebResourceRequest?,
                            error: android.webkit.WebResourceError?
                        ) {
                            if (request == null || !request.isForMainFrame) return
                            val code = error?.errorCode ?: 0
                            val desc = error?.description?.toString().orEmpty()
                            val failing = request.url?.toString().orEmpty()
                            // WebView 只暴露包装后的错误码，把 net::ERR_CONNECTION_ABORTED
                            // 归到 ERROR_IO(-7)；再用手上的描述兜一层，避免漏判。
                            val recoverable = when (code) {
                                WebViewClient.ERROR_HOST_LOOKUP,
                                WebViewClient.ERROR_CONNECT,
                                WebViewClient.ERROR_IO,
                                WebViewClient.ERROR_TIMEOUT,
                                WebViewClient.ERROR_UNKNOWN,
                                WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> true
                                else -> desc.contains("ERR_CONNECTION", true) ||
                                    desc.contains("ERR_NETWORK", true) ||
                                    desc.contains("ERR_ADDRESS", true)
                            }
                            currentOnProgressChange(1.0f)
                            currentOnLoadError(
                                WebLoadError(
                                    code = code,
                                    description = desc,
                                    failingUrl = failing,
                                    recoverable = recoverable
                                )
                            )
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            currentOnProgressChange(1.0f)
                            currentOnPageFinished(url ?: view?.url.orEmpty())
                            view?.evaluateJavascript("document.title") { value ->
                                val unquoted = value?.trim('"')?.replace("\\\"", "\"")?.trim() ?: ""
                                if (unquoted.isNotBlank() && unquoted != "null") {
                                    currentOnTitleChange(unquoted)
                                }
                            }
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?
                        ) {
                            val failingUrl = error?.url ?: view?.url ?: ""
                            currentOnSslError(
                                failingUrl,
                                { handler?.proceed() },
                                { handler?.cancel() }
                            )
                        }
                    }

                    webChromeClient = delegate.wrapWebChromeClient(baseChromeClient) { progressInt ->
                        currentOnProgressChange(progressInt.toFloat())
                    }

                    webViewClient = delegate.wrapWebViewClient(baseViewClient) { currentIsDesktopMode }

                    if (url.isNotBlank() && url != "about:blank") {
                        loadedBaseUrl = url
                        loadUrl(url)
                    }
                }
            },
            update = { webView ->
                androidController?.webViewInstance = webView
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            androidController?.webViewInstance?.let { wv ->
                wv.stopLoading()
                wv.webChromeClient = null
                wv.webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?
                    ): Boolean {
                        return true
                    }
                }

                (wv.parent as? ViewGroup)?.removeView(wv)

                wv.clearHistory()
                wv.clearCache(true)
                wv.clearFormData()
                wv.clearSslPreferences()
                wv.destroy()
            }

            // V28：保留登录 Cookie，避免每次刷新都重新登录；
            // 只 flush 落盘，不 removeAllCookies。用户仍可在教务页面主动退出登录。
            val cookieManager = android.webkit.CookieManager.getInstance()
            cookieManager.flush()

            androidController?.webViewInstance = null
        }
    }
}