package com.xingheyuzhuan.shiguangschedule.ui.sync

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.Destination
import com.xingheyuzhuan.shiguangschedule.ui.schoolselection.web.WebViewScreen
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.vectorResource
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.check_24px
import shiguangschedule.shared.generated.resources.close_24px
import shiguangschedule.shared.generated.resources.refresh_24px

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
            SyncCornerBadge(onExpand = { BackgroundSync.expand() })
        }
    }
}

/**
 * 收起后的右上角角标：上方是百分比数字，下方是不停旋转的刷新图标，点一下回到全屏。
 *
 * 原来贴在底部的横条会被底部导航的三个 Tab 盖住一半，所以整体挪到右上角；
 * 尺寸压到 40dp 左右，避开页面顶栏的操作按钮，跑完由转圈变成「完成 / 未完成」。
 */
@Composable
private fun SyncCornerBadge(onExpand: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val running = SyncSession.isRunning
    val stage = SyncSession.stage
    val progress = SyncSession.progress

    val pct = (progress * 100f).toInt().coerceIn(0, 100)
    val finished = !running && (stage == SyncStage.DONE || stage == SyncStage.FAILED)

    // 只在跑的时候转，结束时静止，避免「已经完成但还在转」的错觉
    val angle = if (running) {
        val transition = rememberInfiniteTransition(label = "bgSyncRotate")
        val a by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "bgSyncAngle"
        )
        a
    } else {
        0f
    }

    val label = when {
        running -> "$pct%"
        stage == SyncStage.DONE -> "完成"
        stage == SyncStage.FAILED -> "未完成"
        else -> "同步"
    }
    val tint = if (finished && stage == SyncStage.FAILED) cs.error else cs.primary
    val icon = when {
        !finished -> vectorResource(Res.drawable.refresh_24px)
        stage == SyncStage.DONE -> vectorResource(Res.drawable.check_24px)
        else -> vectorResource(Res.drawable.close_24px)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 6.dp, end = 12.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable { onExpand() },
            shape = RoundedCornerShape(14.dp),
            color = cs.surfaceContainerHigh.copy(alpha = 0.95f),
            tonalElevation = 3.dp,
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .background(cs.surfaceContainerHigh.copy(alpha = 0.95f))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    label,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = tint,
                    lineHeight = 11.sp,
                    maxLines = 1
                )
                Spacer(Modifier.height(2.dp))
                Icon(
                    imageVector = icon,
                    contentDescription = "后台导入进度，点击查看",
                    tint = tint,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(angle)
                )
            }
        }
    }
}
