package com.xingheyuzhuan.shiguangschedule.ui.sync

import android.webkit.CookieManager

/** 广海教务链路上会种会话 Cookie 的三个域 */
private val GATEWAY_URLS = listOf(
    "https://wfw.gdou.edu.cn/",
    "https://netcheck.gdou.edu.cn/",
    "https://jw.gdou.edu.cn/"
)

/**
 * 只要 Cookie 罐里还有东西就当作「连接着」。
 *
 * 刻意选择宽松判断：误报「已连接」的代价是用户点一下导入、看到登录页自己退回来；
 * 而误报「未连接」会让人以为必须重新登录，实际上点导入直接就进去了——后者才是
 * 用户体感最差的一种错。所以宁可宽松。
 */
actual fun hasGatewaySessionCookie(): Boolean {
    return runCatching {
        val cm = CookieManager.getInstance()
        GATEWAY_URLS.any { url -> !cm.getCookie(url).isNullOrBlank() }
    }.getOrDefault(false)
}

actual fun clearGatewaySessionCookies(): Boolean {
    return runCatching {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        // 按域逐个清，避免误伤别的站点；removeAllCookies 作为兜底
        var cleared = false
        GATEWAY_URLS.forEach { url ->
            val raw = cm.getCookie(url)
            if (!raw.isNullOrBlank()) {
                raw.split(";").forEach { pair ->
                    val name = pair.substringBefore("=").trim()
                    if (name.isNotEmpty()) {
                        cm.setCookie(url, "$name=; Max-Age=0; Path=/")
                        cleared = true
                    }
                }
            }
        }
        cm.removeAllCookies(null)
        cm.flush()
        cleared
    }.getOrDefault(false)
}
