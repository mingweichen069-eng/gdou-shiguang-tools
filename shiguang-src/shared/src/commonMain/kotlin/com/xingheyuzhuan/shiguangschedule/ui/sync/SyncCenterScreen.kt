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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.xingheyuzhuan.shiguangschedule.tool.UpdateChecker
import com.xingheyuzhuan.shiguangschedule.tool.UpdateDownloader
import com.xingheyuzhuan.shiguangschedule.tool.UpdatePlatform
import com.xingheyuzhuan.shiguangschedule.tool.UpdateStatus
import com.xingheyuzhuan.shiguangschedule.ui.settings.additional.DownloadChannelDialog
import com.xingheyuzhuan.shiguangschedule.ui.settings.additional.UpdateResultDialog
import com.xingheyuzhuan.shiguangschedule.ui.today.AcademicReportData
import com.xingheyuzhuan.shiguangschedule.ui.today.EmptyRoomReport
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.vectorResource
import org.koin.compose.koinInject
import org.koin.core.qualifier.named
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.arrow_back_24px
import shiguangschedule.shared.generated.resources.check_24px
import shiguangschedule.shared.generated.resources.check_circle_24px
import shiguangschedule.shared.generated.resources.chevron_right_24px
import shiguangschedule.shared.generated.resources.close_24px
import shiguangschedule.shared.generated.resources.link_24px
import shiguangschedule.shared.generated.resources.sync_alt_24px
import shiguangschedule.shared.generated.resources.update_24px

/** 教务统一入口（与 GDOU 页保持一致） */
const val SYNC_GATEWAY_URL = "https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/"

/**
 * 备用入口：学校通知里给的那台「发卡机」。
 *
 * 它只做一件事——向统一认证要一张一次性票，然后 302 到 wfw。
 * 主入口被网关掐断（ERR_CONNECTION_ABORTED）或网关回「目标服务器不可达」时，
 * 从这条路重新拿一张票，往往能绕开坏掉的旧会话。
 *
 * 代价也很明确：它自己排在链条最前面、并发最差，高峰期反而更容易排队，
 * 所以只在主入口失败时用，不做默认入口。
 */
const val SYNC_BACKUP_ENTRY_URL = "https://netcheck.gdou.edu.cn/go.php?code=jw"

/** 成功态绿色：浅色/深色主题下都可读 */
private val SuccessGreen = Color(0xFF2E7D32)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncCenterScreen(
    onNavigate: (Destination) -> Unit,
    onBack: () -> Unit,
    appSettingsRepository: AppSettingsRepository = koinInject(),
    updateChecker: UpdateChecker = koinInject()
) {
    val json = remember { Json { ignoreUnknownKeys = true } }
    val coroutineScope = rememberCoroutineScope()
    // 版本号与「更多设置」共用同一个注入源，只从构建配置读取，不在代码里硬编码
    val appVersionName: String = koinInject(named("AppVersionName"))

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

    // V49：同步内容清单不再常驻页面，改为点「更新数据」后弹出的小框
    var showPicker by remember { mutableStateOf(false) }
    // V56：勾「排名 / 空教室」时提示一次「导入较慢」，避免用户不知道要等
    var showSlowHint by remember { mutableStateOf(false) }
    var pendingSlowModule by remember { mutableStateOf<SyncModule?>(null) }

    // 内置教务系统卡下方的「检查版本更新」：只查本版本仓库，不走官方渠道
    var updateStatus by remember { mutableStateOf<UpdateStatus>(UpdateStatus.Idle) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    // V57：点「下载并安装」先选下载方式，再走应用内下载（能看到速度、能换线路）
    var showDownloadChannelDialog by remember { mutableStateOf(false) }
    var pendingDownloadUrl by remember { mutableStateOf("") }

    // V47：连接状态不再读内存里的 SyncSession.authorized，而是直接读 WebView 的 Cookie 罐。
    // 每次进入本页重新探测：从网页返回、清完数据回来，判断都会跟着更新。
    // 之前那种「显示未连接、点导入却已经登录」的错位，根因就是内存标志和真实会话脱节。
    var sessionAlive by remember { mutableStateOf(false) }
    // 探测触发器：每次进入本页 + 每次清完登录态都重新读一遍 Cookie。
    // 清除接口是异步落盘的，所以触发后稍等再读，避免读到旧值。
    var sessionCheckKey by remember { mutableStateOf(0) }
    LaunchedEffect(sessionCheckKey, SyncSession.sessionStamp) {
        if (sessionCheckKey > 0) delay(250)
        sessionAlive = hasGatewaySessionCookie()
    }
    val connected = sessionAlive || SyncSession.authorized

    // 「上次同步」用持久化的时间，不用内存里的 lastAuthText——重启应用不该丢
    val lastSyncText = remember(lastImportTime, academicJson, emptyRoomJson) {
        latestSavedAtText(academic?.savedAt, emptyRoom?.savedAt, lastImportTime)
    }

    /** 某个模块本地是否已有数据（弹窗里给「已有数据 / 暂无数据」用） */
    fun moduleHasData(module: SyncModule): Boolean = when (module) {
        SyncModule.EXAM_GRADE -> hasAcademicData
        SyncModule.RANK -> !academic?.rankBoard?.rows.isNullOrEmpty()
        SyncModule.COURSE -> lastImportTime.isNotBlank()
        SyncModule.EMPTY_ROOM -> hasEmptyRoomData
        else -> false
    }

    /** 某个模块的上次同步时间文本 */
    fun moduleLastText(module: SyncModule): String = when (module) {
        SyncModule.EXAM_GRADE ->
            SyncSession.moduleTimeText[module] ?: formatSavedAt(academic?.savedAt)
        SyncModule.RANK ->
            SyncSession.moduleTimeText[module] ?: formatSavedAt(academic?.rankBoard?.savedAt)
        SyncModule.COURSE ->
            SyncSession.moduleTimeText[module] ?: formatSavedAt(lastImportTime)
        SyncModule.EMPTY_ROOM ->
            SyncSession.moduleTimeText[module] ?: formatSavedAt(emptyRoom?.savedAt)
        else -> ""
    }

    fun startUpdateCheck() {
        updateStatus = UpdateStatus.Checking
        showUpdateDialog = true
        coroutineScope.launch {
            // 加超时：提示框在「检查中」状态是关不掉的，
            // 万一 api.github.com 连不上，不能让用户一直卡在转圈里。
            updateStatus = withTimeoutOrNull(20_000) {
                updateChecker.checkUpdate(UpdatePlatform.MY_BUILD, appVersionName)
            } ?: UpdateStatus.Error("检查超时，请检查网络后重试，或直接打开仓库下载")
        }
    }

    fun startSync(skipEmptyRoom: Boolean) {
        if (SyncSession.selectedTasks.isEmpty()) return
        SyncSession.beginRun(skipEmptyRoom)
        // V56：不再跳到导航栈里的网页，而是挂到根布局的后台宿主上。
        // 这样点完「更新数据」可以直接去别的页面，导入在后台继续跑。
        BackgroundSync.launch()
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
                            "如果教务系统网页无法进入请清除登录状态重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            lineHeight = 18.sp
                        )

                        Spacer(Modifier.height(14.dp))
                        if (!connected) {
                            Button(
                                onClick = { showPicker = true },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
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
                                StatusChip(text = "已连接", success = true)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "上次同步：${lastSyncText.ifBlank { "暂无记录" }}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = { showPicker = true },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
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
                                Text("更新数据", fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                selectedSummary(SyncSession.selectedTasks),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                                lineHeight = 17.sp
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = { showRevokeConfirm = true },
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("清除登录状态")
                            }
                        }
                    }
                }
            }

            // ---------- 内置教务系统（网页入口，不参与同步计数） ----------
            item(key = "portal") {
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
            }

            // ---------- 检查版本更新（只查本版本仓库的 release） ----------
            item(key = "update") {
                OutlinedButton(
                    onClick = { startUpdateCheck() },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(
                        vectorResource(Res.drawable.update_24px),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("检查版本更新", fontWeight = FontWeight.Medium)
                }
            }

            item(key = "hint") {
                Text(
                    "点「更新数据」可以勾选要更新的模块；导入会转到后台继续，" +
                        "你可以先去别的页面，跑完了自动写入本地数据，底部进度条点一下可以看进度。",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.outline,
                    lineHeight = 17.sp
                )
            }
        }
    }

    // 选择同步内容：点「开始同步选中数据」后才弹出，页面本身不常驻清单
    if (showPicker) {
        val pickerTasks = SyncModule.entries.filter { it.isSyncTask }
        val allSelected = SyncSession.selected.containsAll(pickerTasks)
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("选择同步内容") },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "勾选这次要更新的数据",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            SyncSession.selected = if (allSelected) emptySet() else pickerTasks.toSet()
                        }) {
                            Text(
                                if (allSelected) "取消全选" else "全选",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    pickerTasks.forEach { module ->
                        val checked = SyncSession.selected.contains(module)
                        val hasData = moduleHasData(module)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val willCheck = !checked
                                    val slow = module == SyncModule.RANK || module == SyncModule.EMPTY_ROOM
                                    if (willCheck && slow && !SyncSession.slowModuleHintShown) {
                                        // 先弹一次提示，用户确认后再勾上
                                        pendingSlowModule = module
                                        showSlowHint = true
                                    } else {
                                        SyncSession.selected = if (checked) {
                                            SyncSession.selected - module
                                        } else {
                                            SyncSession.selected + module
                                        }
                                    }
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                                colors = CheckboxDefaults.colors(checkedColor = cs.primary)
                            )
                            Spacer(Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    module.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "上次同步：${moduleLastText(module).ifBlank { "尚未同步" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.outline
                                )
                            }
                            Text(
                                if (hasData) "已有数据" else "暂无数据",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasData) SuccessGreen else cs.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPicker = false
                        requestSync()
                    },
                    enabled = SyncSession.selectedTasks.isNotEmpty()
                ) {
                    Text("开始同步", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text("取消") }
            }
        )
    }

    // 勾选「排名 / 空教室」时提示一次：这两项慢，但可以后台跑
    if (showSlowHint) {
        val target = pendingSlowModule
        AlertDialog(
            onDismissRequest = {
                showSlowHint = false
                pendingSlowModule = null
                SyncSession.slowModuleHintShown = true
            },
            title = { Text("这两项导入较慢") },
            text = {
                Text(
                    "平均学分绩点排名约需 1.5–2 分钟，空教室约需 1 分钟。\n" +
                        "点「更新数据」后会转到后台导入，你可以先去别的页面，跑完自动写入，" +
                        "底部进度条点一下就能看进度。\n\n是否继续选中？",
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showSlowHint = false
                    SyncSession.slowModuleHintShown = true
                    if (target != null) SyncSession.selected = SyncSession.selected + target
                    pendingSlowModule = null
                }) { Text("继续选中") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showSlowHint = false
                    SyncSession.slowModuleHintShown = true
                    pendingSlowModule = null
                }) { Text("暂不选中") }
            }
        )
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
            title = { Text("清除登录状态") },
            text = {
                Text(
                    "会清掉教务网关的 Cookie 与会话，下次导入需要在网页里重新登录一次。" +
                        "网页打不开、一直提示「目标服务器不可达」时，先清一次再试通常就能恢复。" +
                        "已同步到本地的数据不会删除。",
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRevokeConfirm = false
                    SyncSession.revoke()
                    clearGatewaySessionCookies()
                    sessionCheckKey += 1
                }) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { showRevokeConfirm = false }) { Text("取消") }
            }
        )
    }

    // 版本检查结果：复用「更多设置」里的同一个弹窗，渠道固定为本版本仓库
    UpdateResultDialog(
        showDialog = showUpdateDialog,
        updateStatus = updateStatus,
        onDismiss = {
            showUpdateDialog = false
            if (updateStatus !is UpdateStatus.Found) updateStatus = UpdateStatus.Idle
        },
        onDownloadClick = { targetUrl ->
            showUpdateDialog = false
            // 只有拿到真正的 .apk 直链才走应用内下载；官方通道回退的是 release 网页，直接开浏览器
            val isApk = targetUrl.substringBefore('?').endsWith(".apk", ignoreCase = true)
            if (UpdateDownloader.isSupported && isApk) {
                pendingDownloadUrl = targetUrl
                showDownloadChannelDialog = true
            } else {
                updateChecker.launchUpdate(targetUrl)
            }
        }
    )

    DownloadChannelDialog(
        show = showDownloadChannelDialog,
        onDismiss = { showDownloadChannelDialog = false },
        onConfirm = { mode ->
            showDownloadChannelDialog = false
            UpdateDownloader.start(UpdateDownloader.sourcesFor(pendingDownloadUrl, mode))
        }
    )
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

/** 授权卡里的那行摘要：直接说清这次会同步几项、分别是哪几项 */
private fun selectedSummary(modules: List<SyncModule>): String =
    if (modules.isEmpty()) "尚未选择同步内容，点上方按钮可重新选择"
    else "本次将同步 ${modules.size} 项：" + modules.joinToString("、") { it.title }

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

/** 把 "2026/12/8 17:40:42" 压成一个可直接比较大小的整数（无填充月份也能正确排序） */
private fun savedAtScore(raw: String?): Int {
    val s = raw?.trim().orEmpty()
    if (s.isBlank()) return 0
    val parts = s.split(' ')
    val d = parts.getOrNull(0)?.split('/') ?: return 0
    if (d.size != 3) return 0
    val t = parts.getOrNull(1)?.split(':')
    val year = d[0].toIntOrNull() ?: return 0
    val month = d[1].toIntOrNull() ?: 0
    val day = d[2].toIntOrNull() ?: 0
    val hh = t?.getOrNull(0)?.toIntOrNull() ?: 0
    val mm = t?.getOrNull(1)?.toIntOrNull() ?: 0
    return year * 100_000_000 + month * 1_000_000 + day * 10_000 + hh * 100 + mm
}

/**
 * 在几个「上次同步时间」里取最新的一个。
 *
 * 不能直接按字符串 max，因为日期没有零填充（"2026/12/9" 会排在 "2026/12/12" 之后），
 * 所以先转成数字再比。
 */
private fun latestSavedAtText(vararg raws: String?): String {
    val best = raws.filter { !it.isNullOrBlank() }.maxByOrNull { savedAtScore(it) } ?: return ""
    return formatSavedAt(best)
}
