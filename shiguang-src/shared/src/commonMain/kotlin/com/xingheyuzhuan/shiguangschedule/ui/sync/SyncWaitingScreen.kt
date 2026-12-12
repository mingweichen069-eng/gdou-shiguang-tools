package com.xingheyuzhuan.shiguangschedule.ui.sync

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.vectorResource
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.arrow_back_24px
import shiguangschedule.shared.generated.resources.check_circle_24px
import shiguangschedule.shared.generated.resources.close_24px
import shiguangschedule.shared.generated.resources.refresh_24px

/** 等待页里单个任务的四种状态 */
private enum class WaitTaskState { DONE, RUNNING, WAITING, FAILED }

/**
 * 同步等待页（V43）。
 *
 * 目的：导入过程中 App 会在教务网页里跳转、请求接口，用户能直接看到后端接口地址和
 * 页面跳转，既不美观也容易被误操作打断。这里用一张全屏等待页把 WebView 完全盖住，
 * 只在「需要用户登录」时让出网页。
 *
 * 配色全部取自 MaterialTheme.colorScheme（主色深浅自动适配浅色/深色主题），
 * 内容严格跟随本次选择的任务：只同步空教室就只显示一条任务、进度是 1 / 1。
 */
@Composable
fun SyncWaitingScreen(
    modifier: Modifier = Modifier,
    onRequestExit: () -> Unit
) {
    val cs = MaterialTheme.colorScheme

    // 头部渐变：浅色主题下主色偏亮，向上调亮避免深色文字看不清；
    // 深色主题下主色偏亮（tone 80），同样按亮度选择加深或提亮的方向。
    val lightPrimary = cs.primary.luminance() > 0.55f
    val gradientTop = if (lightPrimary) lerp(cs.primary, Color.White, 0.16f) else cs.primary
    val gradientBottom = if (lightPrimary) cs.primary else lerp(cs.primary, Color.Black, 0.42f)
    val onHeader = cs.onPrimary

    // 只显示本次真正会被执行的模块（已排除「今天已有缓存 → 跳过空教室」的情况）
    val modules = SyncSession.runModules.ifEmpty { SyncSession.selectedTasks }
    val total = modules.size.coerceAtLeast(1)

    val activeModules = activeModulesOfStage()
    fun stateOf(m: SyncModule): WaitTaskState = when {
        SyncSession.results.any { it.module == m && it.success } -> WaitTaskState.DONE
        SyncSession.results.any { it.module == m && !it.success } -> WaitTaskState.FAILED
        activeModules.contains(m) -> WaitTaskState.RUNNING
        else -> WaitTaskState.WAITING
    }

    val doneCount = modules.count { stateOf(it) == WaitTaskState.DONE }
    val localFraction = stageFraction(total)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(gradientTop, gradientBottom)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // ---------- 顶栏 ----------
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onRequestExit) {
                    Icon(
                        vectorResource(Res.drawable.arrow_back_24px),
                        contentDescription = "退出同步",
                        tint = onHeader.copy(alpha = 0.92f),
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(2.dp))
                Text(
                    "拾光校园",
                    color = onHeader.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = CircleShape,
                    color = onHeader.copy(alpha = 0.18f)
                ) {
                    Text(
                        if (SyncSession.stage == SyncStage.DONE) "已完成" else "同步中",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        color = onHeader.copy(alpha = 0.95f),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            // ---------- 头部：转圈 + 文案 + 进度卡 ----------
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(18.dp))

                val transition = rememberInfiniteTransition()
                val angle by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 2400, easing = LinearEasing)
                    )
                )

                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .background(onHeader.copy(alpha = 0.14f), CircleShape)
                        .border(1.dp, onHeader.copy(alpha = 0.18f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        vectorResource(Res.drawable.refresh_24px),
                        contentDescription = null,
                        tint = onHeader.copy(alpha = 0.95f),
                        modifier = Modifier.size(40.dp).rotate(angle)
                    )
                }

                Spacer(Modifier.height(20.dp))
                Text(
                    "正在整理你的校园数据",
                    color = onHeader,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (SyncSession.stage == SyncStage.FAILED) "遇到了问题，稍后可以重试" else "请稍候，马上就好",
                    color = onHeader.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodyMedium
                )

                Spacer(Modifier.height(22.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = onHeader.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, onHeader.copy(alpha = 0.16f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "当前进度",
                                color = onHeader.copy(alpha = 0.9f),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "$doneCount / $total",
                                color = onHeader,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            modules.forEach { m ->
                                val state = stateOf(m)
                                val fill = when (state) {
                                    WaitTaskState.DONE -> 1f
                                    WaitTaskState.FAILED -> 1f
                                    WaitTaskState.RUNNING -> localFraction
                                    WaitTaskState.WAITING -> 0f
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(6.dp)
                                        .background(onHeader.copy(alpha = 0.22f), RoundedCornerShape(3.dp))
                                ) {
                                    if (fill > 0f) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(fill.coerceIn(0f, 1f))
                                                .height(6.dp)
                                                .background(
                                                    if (state == WaitTaskState.FAILED) cs.error
                                                    else onHeader,
                                                    RoundedCornerShape(3.dp)
                                                )
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            waitingStepText(modules),
                            color = onHeader.copy(alpha = 0.82f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.height(22.dp))
            }

            // ---------- 任务列表 ----------
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
                color = cs.surface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp)
                ) {
                    Text(
                        "同步任务",
                        color = cs.onSurface,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))

                    modules.forEachIndexed { index, module ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = cs.outlineVariant.copy(alpha = 0.5f),
                                thickness = 1.dp
                            )
                        }
                        TaskRow(module = module, state = stateOf(module))
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f), thickness = 1.dp)
                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surfaceContainerHigh, RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            vectorResource(Res.drawable.check_circle_24px),
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "可以先放到后台",
                                color = cs.onSurface,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "点左上角返回可把导入转到后台继续，底部进度条随时点回来；" +
                                    "跑完自动写入本地数据。",
                                color = cs.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 状态行：图标 + 标题/说明 + 右侧状态标签 */
@Composable
private fun TaskRow(module: SyncModule, state: WaitTaskState) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            when (state) {
                WaitTaskState.DONE -> Icon(
                    vectorResource(Res.drawable.check_circle_24px),
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(22.dp)
                )
                WaitTaskState.FAILED -> Icon(
                    vectorResource(Res.drawable.close_24px),
                    contentDescription = null,
                    tint = cs.error,
                    modifier = Modifier.size(20.dp)
                )
                WaitTaskState.RUNNING -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = cs.primary
                )
                WaitTaskState.WAITING -> Box(
                    modifier = Modifier
                        .size(13.dp)
                        .border(2.dp, cs.outlineVariant, CircleShape)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                module.title,
                color = if (state == WaitTaskState.WAITING) cs.onSurfaceVariant else cs.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                taskSubtitle(module, state),
                color = if (state == WaitTaskState.WAITING) cs.onSurfaceVariant.copy(alpha = 0.7f)
                else cs.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        StatusChip(state)
    }
}

@Composable
private fun StatusChip(state: WaitTaskState) {
    val cs = MaterialTheme.colorScheme
    val bg = when (state) {
        WaitTaskState.DONE -> cs.primaryContainer
        WaitTaskState.RUNNING -> cs.secondaryContainer
        WaitTaskState.FAILED -> cs.errorContainer
        WaitTaskState.WAITING -> cs.surfaceContainerHighest
    }
    val fg = when (state) {
        WaitTaskState.DONE -> cs.onPrimaryContainer
        WaitTaskState.RUNNING -> cs.onSecondaryContainer
        WaitTaskState.FAILED -> cs.onErrorContainer
        WaitTaskState.WAITING -> cs.onSurfaceVariant
    }
    val label = when (state) {
        WaitTaskState.DONE -> "完成"
        WaitTaskState.RUNNING -> "进行中"
        WaitTaskState.FAILED -> "未完成"
        WaitTaskState.WAITING -> "等待中"
    }
    Surface(shape = CircleShape, color = bg) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium
        )
    }
}

/** 当前阶段正在处理哪些模块（课程与考试在同一个脚本里跑，会同时「进行中」） */
private fun activeModulesOfStage(): Set<SyncModule> = when (SyncSession.stage) {
    SyncStage.ACADEMIC -> buildSet {
        if (SyncSession.runModules.contains(SyncModule.COURSE)) add(SyncModule.COURSE)
        if (SyncSession.runModules.contains(SyncModule.EXAM_GRADE)) add(SyncModule.EXAM_GRADE)
    }
    SyncStage.RANK -> setOf(SyncModule.RANK)
    SyncStage.EMPTY_ROOM -> setOf(SyncModule.EMPTY_ROOM)
    else -> emptySet()
}

/**
 * 当前任务段内的完成比例。
 * 只有一个任务时直接用总进度（脚本可能一次从 0.3 跳到 0.9），
 * 多个任务时按阶段区间换算，避免第二段一开始就显示满格。
 */
private fun stageFraction(total: Int): Float {
    val p = SyncSession.progress
    if (total <= 1) return p.coerceIn(0.06f, 1f)
    return when (SyncSession.stage) {
        SyncStage.ACADEMIC -> ((p - 0.30f) / 0.36f)
        SyncStage.RANK -> ((p - 0.66f) / 0.10f)
        SyncStage.EMPTY_ROOM -> ((p - 0.74f) / 0.26f)
        else -> p
    }.coerceIn(0.08f, 1f)
}

/** 进度卡下方的一句说明，随所选任务变化 */
private fun waitingStepText(modules: List<SyncModule>): String = when (SyncSession.stage) {
    SyncStage.PREPARING -> "正在连接教务系统……"
    SyncStage.LOGIN -> "正在登录教务系统……"
    SyncStage.ACADEMIC -> when {
        modules.contains(SyncModule.COURSE) && modules.contains(SyncModule.EXAM_GRADE) ->
            "正在获取课表与成绩……"
        modules.contains(SyncModule.COURSE) -> "正在获取课程与作息……"
        else -> "正在获取考试与成绩……"
    }
    SyncStage.RANK -> "正在查询平均学分绩点排名……"
    SyncStage.EMPTY_ROOM -> "正在获取空教室安排……"
    SyncStage.DONE -> "整理完成，正在返回……"
    SyncStage.FAILED -> SyncSession.failure.ifBlank { "同步未完成" }
    else -> SyncSession.stepText.ifBlank { "正在准备……" }
}

private fun taskSubtitle(module: SyncModule, state: WaitTaskState): String = when (state) {
    WaitTaskState.DONE -> when (module) {
        SyncModule.EXAM_GRADE -> "已完成 · 考试与成绩数据已获取"
        SyncModule.RANK -> "已完成 · 官方平均学分绩点与名次已获取"
        SyncModule.COURSE -> "已完成 · 课程与作息已更新"
        SyncModule.EMPTY_ROOM -> "已完成 · 空教室数据已更新"
        SyncModule.PORTAL -> "已完成"
    }
    WaitTaskState.RUNNING -> when (module) {
        SyncModule.EXAM_GRADE -> "正在读取考试时间、考场与成绩信息"
        SyncModule.RANK -> "正在读取教务官方的平均学分绩点与名次"
        SyncModule.COURSE -> "正在读取课程、上课时间与教室"
        SyncModule.EMPTY_ROOM -> "正在汇总近期空教室，约需 1 分钟"
        SyncModule.PORTAL -> "正在打开教务系统"
    }
    WaitTaskState.FAILED -> "未读取到数据，可回到同步中心重试"
    WaitTaskState.WAITING -> "等待前一项任务完成"
}
