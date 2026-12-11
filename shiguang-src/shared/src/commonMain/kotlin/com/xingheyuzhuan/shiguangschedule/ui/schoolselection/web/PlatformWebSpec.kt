package com.xingheyuzhuan.shiguangschedule.ui.schoolselection.web

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 跨平台系统返回键响应 (Android 端绑定 BackHandler，iOS/Desktop 端为空实现)
 */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/**
 * 跨平台 Web 控制器接口，仅暴露纯粹的 UI 及脚本执行能力
 */
interface WebViewController {
    val currentUrl: String
    fun reload()
    /** 在当前 WebView 内跳转到指定地址 */
    fun loadUrl(url: String)
    fun goBack(): Boolean
    fun canGoBack(): Boolean
    fun setDevToolsEnabled(enabled: Boolean)

    /**
     * 清空本次 WebView 的登录态（Cookie / 缓存 / 历史）。
     *
     * 网关会话坏掉时（页面一直回「目标服务器不可达」），重试是没用的，
     * 必须让网关重新发一张票，也就是丢掉旧会话从头登录一次。
     * 不支持的平台为空实现。
     */
    fun clearSession() {}

    /**
     * 普通单向执行脚本
     */
    fun executeScript(jsCode: String)

    /**
     * 评估 JS 脚本并支持异步获取返回值
     * @param script 待评估的 JS 代码
     * @param callback 执行结果回调
     */
    fun evaluateJavascript(script: String, callback: ((String?) -> Unit)? = null)

    /**
     * 在 WebView 画布坐标（物理像素）处注入一次「真实」触摸点击。
     *
     * 用于登录按钮这类只认可信事件（isTrusted）的页面：JS 里合成的
     * mousedown/click 常被框架忽略，而这里走的是 WebView 自己的
     * dispatchTouchEvent，等价于用户手指按下，不受 DOM 事件系统限制。
     * 不支持的平台为空实现。
     */
    fun tapAt(px: Float, py: Float) {}
}

/**
 * 记住并返回跨平台 WebViewController 实例
 */
@Composable
expect fun rememberWebViewController(): WebViewController

/**
 * 跨平台 Native WebView 渲染组件
 */
@Composable
expect fun PlatformWebView(
    modifier: Modifier = Modifier,
    url: String,
    isDesktopMode: Boolean,
    isDevToolsEnabled: Boolean,
    controller: WebViewController,
    bridgeHandler: WebBridgeHandler,
    onProgressChange: (Float) -> Unit,
    onTitleChange: (String) -> Unit,
    onNavigateToSchedule: () -> Unit,
    /** 页面加载完成回调；空教室适配器用它实现进入页面自动导入 */
    onPageFinished: (String) -> Unit = {},
    onSslError: (failingUrl: String, onProceed: () -> Unit, onCancel: () -> Unit) -> Unit = { _, _, onCancel -> onCancel() },
    /** 主框架加载失败（连接被网关掐断 / DNS 失败等），用于给出「重试 / 换备用入口」提示 */
    onLoadError: (WebLoadError) -> Unit = {}
)