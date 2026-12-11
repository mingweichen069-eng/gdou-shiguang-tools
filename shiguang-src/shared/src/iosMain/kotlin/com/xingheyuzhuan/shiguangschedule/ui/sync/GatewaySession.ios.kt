package com.xingheyuzhuan.shiguangschedule.ui.sync

/**
 * iOS 端的 Web 会话暂未接入（iOS target 未启用网页功能），
 * 恒为未连接、清除视为已完成，避免调用方再判空。
 */
actual fun hasGatewaySessionCookie(): Boolean = false

actual fun clearGatewaySessionCookies(): Boolean = true
