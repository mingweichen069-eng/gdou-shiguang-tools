package com.xingheyuzhuan.shiguangschedule.ui.sync

/**
 * 教务网关（WebVPN）的「真实」登录状态。
 *
 * 为什么需要它：`SyncSession.authorized` 只是内存里的一个标记，退出应用就没了，
 * 而且它只反映「本次运行有没有成功同步过」。于是出现两种错位——
 *   · 网页里其实还登录着（Cookie 有效），卡片却写「未连接」；
 *   · 清掉数据后 Cookie 早没了，卡片还留着上一次的「已授权」。
 *
 * 唯一的可靠证据在 WebView 的 Cookie 罐里：只要 wfw / netcheck / jw 还有会话
 * Cookie，就说明网关那头认得这台设备。所以状态直接读 Cookie，而不是读内存标志。
 */
expect fun hasGatewaySessionCookie(): Boolean

/**
 * 清掉教务网关的登录态（Cookie + 会话）。
 *
 * 这是「清除登录状态」按钮真正干的事：让网关重新签一张票。
 * 网关会话坏掉时（页面一直回「无法访问目标服务器」、或报 ERR_CONNECTION_ABORTED），
 * reload 只是拿旧会话再撞一次墙，只有清掉 Cookie 重来才有用。
 *
 * @return 是否成功发起清除
 */
expect fun clearGatewaySessionCookies(): Boolean
