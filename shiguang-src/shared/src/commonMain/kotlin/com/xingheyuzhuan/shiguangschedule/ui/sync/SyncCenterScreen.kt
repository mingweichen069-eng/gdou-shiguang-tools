package com.xingheyuzhuan.shiguangschedule.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.Destination
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.ui.today.AcademicReportData
import com.xingheyuzhuan.shiguangschedule.ui.today.EmptyRoomReport
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.vectorResource
import org.koin.compose.koinInject
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.arrow_back_24px
import shiguangschedule.shared.generated.resources.award_star_24px
import shiguangschedule.shared.generated.resources.calendar_today_24px
import shiguangschedule.shared.generated.resources.check_24px
import shiguangschedule.shared.generated.resources.check_circle_24px
import shiguangschedule.shared.generated.resources.chevron_right_24px
import shiguangschedule.shared.generated.resources.close_24px
import shiguangschedule.shared.generated.resources.cloud_24px
import shiguangschedule.shared.generated.resources.link_24px
import shiguangschedule.shared.generated.resources.location_on_24px
import shiguangschedule.shared.generated.resources.sync_alt_24px

/** 教务统一入口（与 GDOU 页保持一致） */
const val SYNC_GATEWAY_URL = "https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/"

/** 成功态绿色：浅色/深色主题下都可读 */
private val SuccessGreen = Color(0xFF2E7D32)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncCenterScreen(
    onNavigate: (Destination) -> Unit,
    onBack: () -> Unit,
    appSettingsRepository: AppSettingsRepository = koinInject()
) {
    val json = remember { Json { ignoreUnknownKeys = true } }

    val academicJson by appSettingsRepository.observeAcademicReportJson()
        .collectAsState(initial = null)
    val emptyRoomJson by appSettingsRepository.observeEmptyRoomReportJson()
        .collectAsState(initial = null)
    // 上次课程导入时间：saveLastImportTime 只在「课程表」导入成功时写入，
    // 所以它能准确代表课表数据是否已经导入过。
    val lastImportTime by appSettingsRepository.observeLastImportTime()
        .collectAsState(initial = "")

    val academic = remember(academicJson) {
        academicJson?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString<AcademicReportData>(it) }.getOrNull()
        }
    }
    val emptyRoom = remember(emptyRoomJson) {
        emptyRoomJson?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString<EmptyRoomReport>(it) }.getOrNull()
        }
    }

    val cs = MaterialTheme.colorScheme
    val hasAcademicData = academic != null &&
        (academic.exams.isNotEmpty() || (academic.grades?.list?.isNotEmpty() == true))
    val hasEmptyRoomData = emptyRoom != null &&
        (emptyRoom.days.isNotEmpty() || emptyRoom.buildings.isNotEmpty())
    val emptyRoomToday = emptyRoom?.let { r ->
        val today = SyncSession.todayText()
        r.days.any { it.date == today } || r.date == today
    } == true

    var showEmptyRoomConfirm by remember { mutableStateOf(false) }
    var showRevokeConfirm by remember { mutableStateOf(false) }
    var pendingSkipEmptyRoom by remember { mutableStateOf(false) }

    fun startSync(skipEmptyRoom: Boolean) {
        if (SyncSession.selectedTasks.isEmpty()) return
        SyncSession.beginRun(skipEmptyRoom)
        onNavigate(
            Destination.WebView(
                initialUrl = SYNC_GATEWAY_URL,
                assetJsPath = "GDOU/gdou_wecom.js",
                // 同步流程全部自动执行，底部手动导入栏隐藏，避免入口分散
                showImportBar = false,
                syncMode = true
            )
        )
    }

    fun requestSync() {
        if (SyncSession.selectedTasks.isEmpty()) return
        if (SyncSession.selected.contains(SyncModule.EMPTY_ROOM) && emptyRoomToday) {
            pendingSkipEmptyRoom = false
            showEmptyRoomConfirm = true
        } else {
            startSync(false)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            vectorResource(Res.drawable.arrow_back_24px),
                            contentDescription = "返回"
                        )
                    }
                },
                title = {
                    Column {
                        Text("数据同步中心", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            "统一管理系统 · 统一数据管理",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors()
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ---------- 运行中提示（用户从同步页返回时） ----------
            if (SyncSession.isRunning) {
                item(key = "running") {
                    RunningCard(onRestart = { requestSync() })
                }
            }

            // ---------- 统一授权 ----------
            item(key = "auth") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                    border = androidx.compose.foundation.BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f))
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(cs.primary.copy(alpha = 0.12f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    vectorResource(Res.drawable.sync_alt_24px),
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text("统一授权", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }

                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (SyncSession.authorized) {
                                "教务系统已登录，可直接同步所选数据。"
                            } else {
                                "点击下方按钮打开教务系统登录页，自己登录一次即可同步；登录状态会保留，之后无需再登录。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            lineHeight = 18.sp
                        )

                        Spacer(Modifier.height(14.dp))
                        if (!SyncSession.authorized) {
                            Button(
                                onClick = { requestSync() },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                enabled = SyncSession.selectedTasks.isNotEmpty(),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = cs.onSurface,
                                    contentColor = cs.surface
                                )
                            ) {
                                Icon(
                                    vectorResource(Res.drawable.sync_alt_24px),
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("点击登录并导入", fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "账号密码只在教务网页里输入，应用不保存；登录成功后会自动开始导入。",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.outline,
                                lineHeight = 16.sp
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusChip(text = "已授权", success = true)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "上次授权：${SyncSession.lastAuthText.ifBlank { "本次运行" }}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = { requestSync() },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                enabled = SyncSession.canStartSync,
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = cs.onSurface,
                                    contentColor = cs.surface
                                )
                            ) {
                                Icon(
                                    vectorResource(Res.drawable.sync_alt_24px),
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("一键同步全部数据", fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    selectedSummary(SyncSession.selectedTasks),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant
                                )
                                Spacer(Modifier.weight(1f))
                                StatusChip(text = "连接有效", success = true)
                            }
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = { showRevokeConfirm = true },
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("重新授权 / 解除连接")
                            }
                        }
                    }
                }
            }

            // ---------- 选择同步内容 ----------
            item(key = "select_header") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "选择同步内容",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.weight(1f))
                    val allSelected = SyncSession.selected.containsAll(
                        SyncModule.entries.filter { it.isSyncTask }
                    )
                    TextButton(onClick = {
                        SyncSession.selected = if (allSelected) emptySet() else
                            SyncModule.entries.filter { it.isSyncTask }.toSet()
                    }) {
                        Text(if (allSelected) "取消全选" else "全选")
                    }
                }
            }

            items(
                items = SyncModule.entries,
                key = { "module_${it.key}" }
            ) { module ->
                if (module == SyncModule.PORTAL) {
                    PortalCard(
                        onOpen = {
                            onNavigate(
                                Destination.WebView(
                                    initialUrl = SYNC_GATEWAY_URL,
                                    assetJsPath = null,
                                    showImportBar = false
                                )
                            )
                        }
                    )
                } else {
                    val checked = SyncSession.selected.contains(module)
                    // V42：课程表卡片只认「课程数据」本身，不再借用考试/成绩的报告时间，
                    // 否则只导入考试时课程表也会显示成刚同步过。
                    val hasData = when (module) {
                        SyncModule.EXAM_GRADE -> hasAcademicData
                        SyncModule.COURSE -> lastImportTime.isNotBlank()
                        SyncModule.EMPTY_ROOM -> hasEmptyRoomData
                        else -> false
                    }
                    val lastText = when (module) {
                        SyncModule.EXAM_GRADE ->
                            SyncSession.moduleTimeText[module] ?: formatSavedAt(academic?.savedAt)
                        SyncModule.COURSE ->
                            SyncSession.moduleTimeText[module] ?: formatSavedAt(lastImportTime)
                        SyncModule.EMPTY_ROOM ->
                            SyncSession.moduleTimeText[module] ?: formatSavedAt(emptyRoom?.savedAt)
                        else -> ""
                    }
                    ModuleCard(
                        module = module,
                        checked = checked,
                        hasData = hasData,
                        lastText = lastText,
                        onToggle = {
                            SyncSession.selected = if (checked) {
                                SyncSession.selected - module
                            } else {
                                SyncSession.selected + module
                            }
                        }
                    )
                }
            }

            // ---------- 本次任务 ----------
            item(key = "summary") {
                val tasks = SyncSession.selectedTasks
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh.copy(alpha = 0.6f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("本次同步任务", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    if (tasks.isEmpty()) "尚未选择同步内容" else
                                        "将更新${tasks.size}个数据模块：" +
                                            tasks.joinToString("、") { it.title },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface
                                )
                            }
                            Text(
                                "${tasks.size}/${SyncModule.entries.count { it.isSyncTask }}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { requestSync() },
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            enabled = SyncSession.canStartSync,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.primary,
                                contentColor = cs.onPrimary
                            )
                        ) {
                            Text("开始同步", fontWeight = FontWeight.SemiBold)
                        }
                        if (tasks.isEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "请先在上方勾选要同步的内容。",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.error
                            )
                        }
                    }
                }
            }

            item(key = "hint") {
                Text(
                    "首次同步会打开教务登录页，登录一次即可；登录后自动开始导入，空教室约需 1 分钟，请保持应用在前台。",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.outline,
                    lineHeight = 17.sp
                )
            }
        }
    }

    // 空教室已有今天数据：先询问，避免重复等 1 分钟
    if (showEmptyRoomConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyRoomConfirm = false },
            title = { Text("今天已有空教室数据") },
            text = {
                Text(
                    "空教室导入约需 1 分钟。重新导入会刷新所选日期前后 7 天的缓存，是否继续？",
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showEmptyRoomConfirm = false
                    startSync(false)
                }) { Text("重新导入") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showEmptyRoomConfirm = false
                    startSync(true)
                }) { Text("跳过空教室") }
            }
        )
    }

    if (showRevokeConfirm) {
        AlertDialog(
            onDismissRequest = { showRevokeConfirm = false },
            title = { Text("重新授权 / 解除连接") },
            text = { Text("将清除本次运行的登录标记，下次同步需要重新在网页里登录一次。已同步的数据不会删除。") },
            confirmButton = {
                TextButton(onClick = {
                    showRevokeConfirm = false
                    SyncSession.revoke()
                }) { Text("解除连接") }
            },
            dismissButton = {
                TextButton(onClick = { showRevokeConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun StatusChip(text: String, success: Boolean) {
    val cs = MaterialTheme.colorScheme
    val color = if (success) SuccessGreen else cs.error
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ModuleCard(
    module: SyncModule,
    checked: Boolean,
    hasData: Boolean,
    lastText: String,
    onToggle: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (checked) cs.primary.copy(alpha = 0.06f) else cs.surfaceContainerLow
        ),
        border = androidx.compose.foundation.BorderStroke(
            if (checked) 1.5.dp else 1.dp,
            if (checked) cs.primary.copy(alpha = 0.7f) else cs.outlineVariant.copy(alpha = 0.6f)
        )
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(cs.secondaryContainer.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    vectorResource(
                        when (module) {
                            SyncModule.EXAM_GRADE -> Res.drawable.award_star_24px
                            SyncModule.COURSE -> Res.drawable.calendar_today_24px
                            SyncModule.EMPTY_ROOM -> Res.drawable.location_on_24px
                            else -> Res.drawable.cloud_24px
                        }
                    ),
                    contentDescription = null,
                    tint = cs.onSecondaryContainer,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(module.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(module.subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "上次同步：${lastText.ifBlank { "尚未同步" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.outline
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .background(
                                if (hasData) SuccessGreen.copy(alpha = 0.12f) else cs.surfaceContainerHighest,
                                RoundedCornerShape(50)
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            if (hasData) "已有数据" else "暂无数据",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasData) SuccessGreen else cs.onSurfaceVariant
                        )
                    }
                }
            }
            Checkbox(
                checked = checked,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(checkedColor = cs.primary)
            )
        }
    }
}

@Composable
private fun PortalCard(onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
        border = androidx.compose.foundation.BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(cs.tertiaryContainer.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    vectorResource(Res.drawable.link_24px),
                    contentDescription = null,
                    tint = cs.onTertiaryContainer,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("内置教务系统", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text("打开网页版教务系统办理其他业务", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Icon(
                vectorResource(Res.drawable.chevron_right_24px),
                contentDescription = null,
                tint = cs.outline
            )
        }
    }
}

@Composable
private fun RunningCard(onRestart: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cs.primaryContainer.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = cs.primary
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    SyncSession.stepText.ifBlank { "正在导入…" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onPrimaryContainer
                )
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { SyncSession.progress },
                modifier = Modifier.fillMaxWidth(),
                color = cs.primary,
                trackColor = cs.primary.copy(alpha = 0.15f)
            )
            Spacer(Modifier.height(10.dp))
            TextButton(onClick = onRestart) { Text("重新开始同步") }
        }
    }
}

/** 「12月8日 17:30」形式的模块说明 */
private fun selectedSummary(modules: List<SyncModule>): String =
    if (modules.isEmpty()) "尚未选择同步内容"
    else modules.joinToString(" · ") { it.title }

/** 把 2026/12/8 17:40:42 归一为 12月8日 17:40 */
private fun formatSavedAt(raw: String?): String {
    val s = raw?.trim().orEmpty()
    if (s.isBlank()) return ""
    val parts = s.split(' ')
    val date = parts.getOrNull(0)?.split('/')
    val time = parts.getOrNull(1)?.split(':')
    if (date?.size != 3) return s
    val month = date[1].toIntOrNull() ?: return s
    val day = date[2].toIntOrNull() ?: return s
    val hh = time?.getOrNull(0) ?: ""
    val mm = time?.getOrNull(1) ?: ""
    return if (hh.isNotBlank()) "${month}月${day}日 $hh:$mm" else "${month}月${day}日"
}

private fun formatSeconds(sec: Float): String {
    if (sec <= 0f) return "—"
    val rounded = kotlin.math.round(sec.toDouble() * 10.0).toInt()
    return "${rounded / 10}.${rounded % 10} 秒"
}
