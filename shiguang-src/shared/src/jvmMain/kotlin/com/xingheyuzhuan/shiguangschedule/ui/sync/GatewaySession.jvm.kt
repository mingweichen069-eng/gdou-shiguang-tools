package com.xingheyuzhuan.shiguangschedule.ui.sync

/** 桌面端没有内嵌 WebView 会话，恒为未连接 */
actual fun hasGatewaySessionCookie(): Boolean = false

actual fun clearGatewaySessionCookies(): Boolean = true
