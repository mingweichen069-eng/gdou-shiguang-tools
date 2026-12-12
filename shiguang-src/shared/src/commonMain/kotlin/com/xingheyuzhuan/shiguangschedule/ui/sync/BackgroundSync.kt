package com.xingheyuzhuan.shiguangschedule.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.Destination
import com.xingheyuzhuan.shiguangschedule.ui.schoolselection.web.WebViewScreen
import kotlinx.coroutines.delay

/**
 * 后台导入宿主。
 *
 * 数据中心点「更新数据」后，同步不再在导航栈里开一个新页面，而是挂在这个常驻宿主上：
 * - 收起时只留 1dp 的 WebView（页面还在窗口里，JS 照常跑，所以导入不会中断）；
 * - 底部留一条进度条，告诉用户「还在跑」；点它可以随时拉回全屏；
 * - 跑完自动收起并卸载 WebView，数据由桥接回写本地缓存。
 *
 * 这样用户点完「更新数据」就可以去别的页面，不用干等着。
 */
object BackgroundSync {

    /** 宿主是否在运行（一旦为 true，根布局会挂一个 WebView） */
    var hosted by mutableStateOf(false)
        private set

    /** 是否收起成后台（1dp + 底部进度条） */
    var collapsed by mutableStateOf(false)
        private set

    /** 每次重新开始同步都换一个 key，让 WebView 重新创建一次（避免复用上一轮的状态） */
    var runId by mutableIntStateOf(0)
        private set

    fun launch() {
        runId += 1
        hosted = true
        collapsed = false
    }

    /** 收起：还在跑就留后台，已经结束就直接卸掉 */
    fun collapse() {
        if (!hosted) return
        // 登录还没完成时不能藏起来：这一步需要用户看着网页操作
        val loginPending = SyncSession.needsManualLogin ||
            SyncSession.stage == SyncStage.LOGIN ||
            SyncSession.stage == SyncStage.PREPARING
        if (loginPending) return
        if (SyncSession.isRunning) collapsed = true else dismiss()
    }

    fun expand() {
        if (hosted) collapsed = false
    }

    fun dismiss() {
        hosted = false
        collapsed = false
    }
}

/**
 * 根布局里的后台导入层，挂在所有页面之上（全屏时盖住页面，收起时只留底部进度条）。
 */
@Composable
fun BackgroundSyncHost(onNavigate: (Destination) -> Unit) {
    if (!BackgroundSync.hosted) return
    val collapsed = BackgroundSync.collapsed
    val stage = SyncSession.stage
    val running = SyncSession.isRunning

    // 收起状态下跑完：留 6 秒结果提示，然后卸载 WebView（数据已经写进本地缓存）
    LaunchedEffect(stage, collapsed) {
        if (collapsed && !running && (stage == SyncStage.DONE || stage == SyncStage.FAILED)) {
            delay(6000)
            BackgroundSync.dismiss()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = if (collapsed) {
                Modifier.size(1.dp).alpha(0.01f)
            } else {
                Modifier.fillMaxSize()
            }
        ) {
            key(BackgroundSync.runId) {
                WebViewScreen(
                    onNavigate = onNavigate,
                    onBack = {
                        // 同步还在跑：收起到后台继续；已经结束（成功 / 失败）：直接关掉回原页面
                        if (SyncSession.isRunning) BackgroundSync.collapse() else BackgroundSync.dismiss()
                    },
                    initialUrl = SYNC_GATEWAY_URL,
                    assetJsPath = "GDOU/gdou_wecom.js",
                    showImportBar = false,
                    syncMode = true,
                    backgroundCollapsed = collapsed
                )
            }
        }

        if (collapsed) {
            SyncMiniBar(onExpand = { BackgroundSync.expand() })
        }
    }
}

/** 收起后的底部进度条：显示阶段文案与百分比，点一下回到全屏 */
@Composable
private fun SyncMiniBar(onExpand: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val running = SyncSession.isRunning
    val stage = SyncSession.stage
    val progress = SyncSession.progress

    val title = when {
        running -> "正在后台导入…"
        stage == SyncStage.DONE -> "后台导入完成"
        stage == SyncStage.FAILED -> "后台导入未完成"
        else -> "同步"
    }
    val subtitle = when {
        running -> SyncSession.stepText.ifBlank { "正在准备同步…" }
        stage == SyncStage.DONE -> SyncSession.lastSummary.ifBlank { "已完成" }
        stage == SyncStage.FAILED -> SyncSession.failure.ifBlank { "未完成，可回数据中心重试" }
        else -> ""
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .clickable { onExpand() },
            shape = RoundedCornerShape(18.dp),
            color = cs.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 10.dp
        ) {
            Column(
                modifier = Modifier
                    .background(cs.surfaceContainerHigh)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        if (running) "${(progress * 100).toInt()}% · 查看" else "点此查看",
                        fontSize = 12.sp,
                        color = cs.primary
                    )
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        fontSize = 11.sp,
                        color = cs.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                if (running) {
                    Spacer(Modifier.height(2.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
