package com.xingheyuzhuan.shiguangschedule.ui.schoolselection.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.Destination
import com.xingheyuzhuan.shiguangschedule.data.di.TargetPlatform
import com.xingheyuzhuan.shiguangschedule.data.di.isPlatformSupported
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseConversionRepository
import com.xingheyuzhuan.shiguangschedule.ui.components.CourseTablePickerDialog
import com.xingheyuzhuan.shiguangschedule.ui.components.ToastManager
import com.xingheyuzhuan.shiguangschedule.ui.sync.SYNC_BACKUP_ENTRY_URL
import com.xingheyuzhuan.shiguangschedule.ui.today.RankFilterStore
import com.xingheyuzhuan.shiguangschedule.ui.sync.clearGatewaySessionCookies
import com.xingheyuzhuan.shiguangschedule.ui.sync.hasGatewaySessionCookie
import com.xingheyuzhuan.shiguangschedule.ui.sync.SYNC_GATEWAY_URL
import com.xingheyuzhuan.shiguangschedule.ui.sync.SyncModule
import com.xingheyuzhuan.shiguangschedule.ui.sync.SyncSession
import com.xingheyuzhuan.shiguangschedule.ui.sync.SyncStage
import com.xingheyuzhuan.shiguangschedule.ui.sync.SyncWaitingScreen
import kotlin.coroutines.resume
import kotlin.time.Clock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.receiveAsFlow
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.a11y_back
import shiguangschedule.shared.generated.resources.a11y_cancel_editing
import shiguangschedule.shared.generated.resources.a11y_devtools
import shiguangschedule.shared.generated.resources.a11y_enter_url
import shiguangschedule.shared.generated.resources.a11y_load
import shiguangschedule.shared.generated.resources.a11y_more_options
import shiguangschedule.shared.generated.resources.a11y_refresh
import shiguangschedule.shared.generated.resources.action_execute_import
import shiguangschedule.shared.generated.resources.action_refresh
import shiguangschedule.shared.generated.resources.action_switch_to_desktop_mode
import shiguangschedule.shared.generated.resources.action_switch_to_phone_mode
import shiguangschedule.shared.generated.resources.arrow_back_24px
import shiguangschedule.shared.generated.resources.arrow_forward_24px
import shiguangschedule.shared.generated.resources.build_24px
import shiguangschedule.shared.generated.resources.desktop_windows_24px
import shiguangschedule.shared.generated.resources.dialog_title_select_table_for_import
import shiguangschedule.shared.generated.resources.item_devtools_debug
import shiguangschedule.shared.generated.resources.link_24px
import shiguangschedule.shared.generated.resources.more_vert_24px
import shiguangschedule.shared.generated.resources.phone_android_24px
import shiguangschedule.shared.generated.resources.placeholder_enter_url_full
import shiguangschedule.shared.generated.resources.refresh_24px
import shiguangschedule.shared.generated.resources.status_disabled
import shiguangschedule.shared.generated.resources.status_enabled
import shiguangschedule.shared.generated.resources.text_import_guide
import shiguangschedule.shared.generated.resources.text_import_guide_emptyroom
import shiguangschedule.shared.generated.resources.text_import_guide_exam
import shiguangschedule.shared.generated.resources.title_enter_url
import shiguangschedule.shared.generated.resources.title_loading
import shiguangschedule.shared.generated.resources.toast_devtools_enabled_format
import shiguangschedule.shared.generated.resources.toast_executing_import_script
import shiguangschedule.shared.generated.resources.toast_import_script_not_found
import shiguangschedule.shared.generated.resources.toast_load_import_script_failed
import shiguangschedule.shared.generated.resources.toast_no_script_manual_import
import shiguangschedule.shared.generated.resources.toast_switched_to_desktop
import shiguangschedule.shared.generated.resources.toast_switched_to_phone

/** 把网关相对路径（/https://... 或 //host/...）基于当前 WebView 绝对地址补全 */
private fun resolveRelativeUrl(current: String?, target: String): String {
    val t = target.trim()
    if (t.isEmpty()) return t
    if (t.startsWith("http://") || t.startsWith("https://") || t.startsWith("about:")) return t
    val base = current.orEmpty()
    if (base.isBlank() || base == "about:blank") return t
    return if (t.startsWith("/")) {
        val schemeEnd = base.indexOf("://")
        if (schemeEnd == -1) t else {
            val authorityEnd = base.indexOf('/', schemeEnd + 3)
            val authority = if (authorityEnd == -1) base.substring(schemeEnd + 3) else base.substring(schemeEnd + 3, authorityEnd)
            base.substring(0, schemeEnd + 3) + authority + t
        }
    } else base
}

@Composable
fun WebViewScreen(
    onNavigate: (Destination) -> Unit,
    onBack: () -> Unit,
    initialUrl: String?,
    assetJsPath: String?,
    showImportBar: Boolean = true,
    /** 空教室查询选定日期（yyyy-MM-dd），注入给适配器换算周次/星期 */
    queryDate: String? = null,
    /** 空教室缓存策略：auto / keepAll / drop:yyyy-MM-dd */
    cachePolicy: String? = null,
    /** 全量导入时是否顺带导入当天区间空教室 */
    combineEmptyRoom: Boolean = false,
    /** 今天是否已有空教室缓存（用于一体化导入前询问） */
    emptyRoomTodayExists: Boolean = false,
    /** 数据同步中心驱动的自动同步：自动登录 + 两段导入 + 读条 */
    syncMode: Boolean = false,
    /** V56：同步被收起到后台（1dp）时不接管返回键、也不画等待页，JS 继续在页面里跑 */
    backgroundCollapsed: Boolean = false,
    viewModel: WebViewModel = koinViewModel()
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    val isDeveloperModeEnabled by viewModel.isDeveloperModeEnabled.collectAsState()
    val startedEmpty = remember { initialUrl.isNullOrBlank() || initialUrl == "about:blank" }
    val showAddressBarToggleButton = startedEmpty || isDeveloperModeEnabled

    val titleEnterUrl = stringResource(Res.string.title_enter_url)
    val titleLoading = stringResource(Res.string.title_loading)
    val toastSwitchedToDesktop = stringResource(Res.string.toast_switched_to_desktop)
    val toastSwitchedToPhone = stringResource(Res.string.toast_switched_to_phone)
    val toastNoManualImport = stringResource(Res.string.toast_no_script_manual_import)
    val toastExecutingImport = stringResource(Res.string.toast_executing_import_script)
    val toastImportNotFoundFmt = stringResource(Res.string.toast_import_script_not_found, "%s")
    val toastLoadImportFailedFmt = stringResource(Res.string.toast_load_import_script_failed, "%s")
    val statusEnabled = stringResource(Res.string.status_enabled)
    val statusDisabled = stringResource(Res.string.status_disabled)
    val toastDevToolsEnabled = stringResource(Res.string.toast_devtools_enabled_format, statusEnabled)
    val toastDevToolsDisabled = stringResource(Res.string.toast_devtools_enabled_format, statusDisabled)

    var currentUrl by remember { mutableStateOf(initialUrl ?: "about:blank") }
    var currentAssetJsPath by remember { mutableStateOf(assetJsPath) }
    // V27：空教室页每次加载完成都注入脚本，由脚本判断“登录完成且页面就绪”后只导入一次

    var inputUrl by remember { mutableStateOf(if (startedEmpty) "" else (initialUrl ?: "")) }
    var loadingProgress by remember { mutableFloatStateOf(0f) }
    var pageTitle by remember { mutableStateOf(if (startedEmpty) titleEnterUrl else titleLoading) }

    var expanded by remember { mutableStateOf(false) }
    var isDesktopMode by remember { mutableStateOf(false) }
    // V54：切换电脑版前，若已有登录会话，先问一句要不要清掉重登
    // （手机版会话跳电脑版时经常还落在手机版页面上，清一次最稳）
    var pendingDesktopSwitch by remember { mutableStateOf(false) }
    var isEditingUrl by remember { mutableStateOf(startedEmpty) }
    var isDevToolsEnabled by remember { mutableStateOf(false) }
    var showCourseTablePicker by remember { mutableStateOf(false) }

    // ---------- V31 数据同步中心：自动同步运行态 ----------
    val currentSyncMode by rememberUpdatedState(syncMode)
    var syncOnTaskCompleted by remember { mutableStateOf<(() -> Unit)?>(null) }
    var loginAttempts by remember { mutableStateOf(0) }
    var academicAutoStarted by remember { mutableStateOf(false) }
    var probeCount by remember { mutableStateOf(0) }
    var noticeClicks by remember { mutableStateOf(0) }
    var emptyRoomAttempts by remember { mutableStateOf(0) }
    var lastEmptyRoomUrl by remember { mutableStateOf("") }
    // V53：排名阶段（教务「平均学分绩点排名查询」）
    var rankAttempts by remember { mutableStateOf(0) }
    var lastRankUrl by remember { mutableStateOf("") }
    var lastProbeState by remember { mutableStateOf("") }
    // V40：自动登录改由 Kotlin 侧驱动，这个标记防止重复起循环
    var loginLoopActive by remember { mutableStateOf(false) }
    var loginLoopForEmptyRoom by remember { mutableStateOf(false) }
    // V41：手动登录模式只提示一次，避免日志刷屏
    var manualLoginNotified by remember { mutableStateOf(false) }

    // V43：导入过程中用全屏等待页把网页盖住，避免用户看到接口请求与页面跳转；
    // 只有停在「需要自己登录」的页面时才把网页让出来。
    var showSyncExitConfirm by remember { mutableStateOf(false) }

    // V46：主入口被网关掐断时的错误态。有它时必须让开等待页，
    // 否则用户盯着一块「正在导入」的遮罩，永远看不到真正的原因。
    var loadError by remember { mutableStateOf<WebLoadError?>(null) }
    var loadFailCount by remember { mutableStateOf(0) }
    // 当前用的是不是备用入口（netcheck），用于文案与重试保持一致
    var usingBackupEntry by remember { mutableStateOf(false) }

    val showSyncWaiting = loadError == null &&
        syncMode &&
        (SyncSession.isRunning || SyncSession.stage == SyncStage.DONE) &&
        SyncSession.stage != SyncStage.PREPARING &&
        SyncSession.stage != SyncStage.LOGIN &&
        !SyncSession.loginPageVisible &&
        !SyncSession.needsManualLogin

    val webViewController = rememberWebViewController()

    val coroutineScope = rememberCoroutineScope()
    val courseConversionRepository: CourseConversionRepository = koinInject()
    val appSettingsRepository: AppSettingsRepository = koinInject()
    val uiEventChannel = remember { Channel<WebUiEvent>(Channel.UNLIMITED) }
    val uiEventsFlow = remember(uiEventChannel) { uiEventChannel.receiveAsFlow() }

    val bridgeHandler = remember(coroutineScope, courseConversionRepository, appSettingsRepository, webViewController) {
        WebBridgeHandler(
            coroutineScope = coroutineScope,
            uiEventChannel = uiEventChannel,
            courseConversionRepository = courseConversionRepository,
            appSettingsRepository = appSettingsRepository,
            onTaskCompleted = {
                if (currentSyncMode) {
                    syncOnTaskCompleted?.invoke() ?: onBack()
                } else {
                    onNavigate(Destination.CourseSchedule)
                }
            },
            evaluateJs = { script, callback ->
                webViewController.evaluateJavascript(script, callback)
            },
            onOpenWebUrl = { url, adapterPath ->
                val target = resolveRelativeUrl(webViewController.currentUrl, url)
                if (!adapterPath.isNullOrBlank()) currentAssetJsPath = adapterPath
                webViewController.loadUrl(target)
            }
        )
    }

    fun emptyRoomUrl(): String =
        EMPTY_ROOM_SYNC_URL + "&sgdate=" + SyncSession.runDate + "&sgpolicy=auto"

    /** V53：排名查询页（教务「平均学分绩点排名查询」，目录 cjpmtj） */
    fun rankUrl(): String = RANK_QUERY_URL

    /**
     * V54：排名筛选条件前置注入。
     * 成绩页那张蓝卡的「筛选 → 查询排名」把条件写进 RankFilterStore，
     * 这里拼成 window.__sgRankFilter 交给 gdou_rank.js，由它把教务页的
     * 单选框 / 复选框 / 下拉框调成同样条件后再点「查询」。
     */
    val rankBootstrapScript = remember(RankFilterStore.current, RankFilterStore.importTerms) {
        val f = RankFilterStore.current
        val scopes = f.courseScopes.joinToString("\",\"") { it }
        // 列表为空时必须输出 []，不能输出 [""]，否则脚本会拿到一个空学期组合
        val terms = RankFilterStore.importTerms
            .filter { it.isNotBlank() }
            .joinToString("\",\"") { it.replace("\\", "").replace("\"", "") }
        val termsJson = if (terms.isBlank()) "" else "\"$terms\""
        "window.__sgRankFilter = {\"scope\":\"${f.scope}\",\"startTerm\":\"${f.startTerm}\"," +
            "\"endTerm\":\"${f.endTerm}\",\"statMode\":\"${f.statMode}\"," +
            "\"courseScopes\":[\"$scopes\"],\"importTerms\":[$termsJson]};\n"
    }

    /** 空教室脚本的日期 / 缓存策略前置注入（同步模式下用本次同步中心日期） */
    val effectiveQueryDate = if (syncMode) SyncSession.runDate else queryDate
    val emptyRoomBootstrapScript = remember(effectiveQueryDate, cachePolicy) {
        buildString {
            if (!effectiveQueryDate.isNullOrBlank()) {
                val d = effectiveQueryDate.replace("\\", "").replace("\"", "")
                append("window.__sgQueryDate = \"$d\";\n")
            }
            if (!cachePolicy.isNullOrBlank()) {
                val p = cachePolicy.replace("\\", "").replace("\"", "")
                append("window.__sgCachePolicy = \"$p\";\n")
            }
        }
    }

    /** 读取并执行指定适配器脚本；tableId 为 null 时跳过课表绑定（探测/考试/排名类） */
    val executeAdapterScript: (jsPath: String, tableId: String?) -> Unit = { jsPath, tableId ->
        try {
            val fileSystem = viewModel.fileSystem
            val jsFilePath = viewModel.filesDir / "repo" / "schools" / "resources" / jsPath
            if (fileSystem.exists(jsFilePath)) {
                var jsCode = fileSystem.read(jsFilePath) { readUtf8() }
                // 空教室查询：注入选定日期与缓存策略；其他适配器脚本不受影响。
                if (jsPath.contains("emptyroom")) {
                    jsCode = emptyRoomBootstrapScript + jsCode
                }
                if (jsPath.contains("gdou_rank")) {
                    jsCode = rankBootstrapScript + jsCode
                }
                // V30 一体化导入：把空教室模块与全量导入脚本一起注入。
                // 空教室脚本只定义 window.__sgRunEmptyRoomImport，不自动执行；
                // gdou_wecom 保存课程后调用它，再由它统一 notifyTaskCompletion。
                if (jsPath.contains("gdou_wecom") && combineEmptyRoom) {
                    val emptyRoomFile = viewModel.filesDir / "repo" / "schools" / "resources" / "GDOU/gdou_emptyroom.js"
                    if (fileSystem.exists(emptyRoomFile)) {
                        val emptyRoomCode = fileSystem.read(emptyRoomFile) { readUtf8() }
                        jsCode = buildString {
                            append("window.__sgCombinedImport = true;\n")
                            append("window.__sgEmptyRoomTodayExists = $emptyRoomTodayExists;\n")
                            append(emptyRoomCode)
                            append("\n")
                            append(jsCode)
                        }
                    }
                }
                bridgeHandler.setImportTableId(tableId)
                webViewController.executeScript(wrapAdapterScript(jsCode))
                ToastManager.show(toastExecutingImport)
            } else {
                ToastManager.show(toastImportNotFoundFmt.replace("%s", jsFilePath.toString()))
            }
        } catch (e: Exception) {
            ToastManager.show(toastLoadImportFailedFmt.replace("%s", e.message ?: ""))
        }
    }

    /**
     * V27：空教室自动导入专用执行器。
     * 页面每次加载完成都会注入一次，脚本内部会等待登录完成 / DOM 就绪，并用日期去重，
     * 避免像 V26 那样在登录页就写入旧日期或空数据；不弹“正在执行导入”提示。
     */
    val executeEmptyRoomAutomatically: (String) -> Unit = { jsPath ->
        try {
            val fileSystem = viewModel.fileSystem
            val jsFilePath = viewModel.filesDir / "repo" / "schools" / "resources" / jsPath
            if (fileSystem.exists(jsFilePath)) {
                var jsCode = fileSystem.read(jsFilePath) { readUtf8() }
                if (!emptyRoomBootstrapScript.isEmpty()) {
                    jsCode = emptyRoomBootstrapScript + jsCode
                }
                if (jsPath.contains("gdou_rank")) {
                    jsCode = rankBootstrapScript + jsCode
                }
                bridgeHandler.setImportTableId(null)
                webViewController.executeScript(wrapAdapterScript(jsCode))
            }
        } catch (_: Exception) {
            // 自动导入失败不打断用户浏览，仍保留底部「执行导入」手动重试
        }
    }

    // ---------- V31 数据同步中心：两段式自动导入 ----------

    /** 同步结束回同步中心前稍等一下，让等待页能短暂显示「已完成 / 完成」状态 */
    val leaveAndReturn: () -> Unit = {
        coroutineScope.launch {
            delay(700)
            onBack()
        }
    }

    /** 第二段：等课程/成绩/考试保存完成后，同一登录态直接打开空教室页并注入脚本 */
    val syncTaskHandler = remember<() -> Unit> {
        {
        when (SyncSession.stage) {
            SyncStage.ACADEMIC -> {
                val done = buildList {
                    if (SyncSession.selected.contains(SyncModule.EXAM_GRADE)) add(SyncModule.EXAM_GRADE)
                    if (SyncSession.selected.contains(SyncModule.COURSE)) add(SyncModule.COURSE)
                }
                fun proceed() {
                    if (done.isNotEmpty()) SyncSession.recordSuccess(done)
                    // V53：排名紧接在成绩之后（同一登录态、只多几秒），再走空教室（最慢）
                    if (SyncSession.selected.contains(SyncModule.RANK)) {
                        rankAttempts = 0
                        lastRankUrl = ""
                        SyncSession.markStage(
                            SyncStage.RANK,
                            "正在查询平均学分绩点排名…",
                            0.68f
                        )
                        currentAssetJsPath = "GDOU/gdou_rank.js"
                        SyncSession.log("课程 / 成绩保存完成，准备查询平均学分绩点排名")
                        SyncSession.loginPageVisible = false
                        currentUrl = rankUrl()
                    } else if (SyncSession.selected.contains(SyncModule.EMPTY_ROOM) && !SyncSession.skipEmptyRoom) {
                        loginAttempts = 0
                        SyncSession.markStage(
                            SyncStage.EMPTY_ROOM,
                            "正在导入空教室（约 1 分钟）…",
                            0.74f
                        )
                        currentAssetJsPath = "GDOU/gdou_emptyroom.js"
                        SyncSession.log("课程 / 成绩 / 考试保存完成，准备切到空教室页")
                        SyncSession.loginPageVisible = false
                        currentUrl = emptyRoomUrl()
                    } else {
                        SyncSession.finishSuccess()
                        leaveAndReturn()
                    }
                }

                // 脚本在拿不到课表 / 课程时会置 __sgLastTaskOk = false 并立即回传，
                // 这里区分「真成功」与「空跑一次」，避免把失败显示成同步成功。
                webViewController.evaluateJavascript("window.__sgLastTaskOk === false") { raw ->
                    val failed = raw?.contains("true") == true
                    if (failed) {
                        academicAutoStarted = false
                        if (done.isNotEmpty()) SyncSession.recordFailure(done)
                        // 不直接把用户弹回去：留在页面上给「重试读取」，避免出现
                        // “已回到同步中心、网页里还在读取选课记录”的错位状态。
                        SyncSession.needsManualLogin = true
                        SyncSession.markStage(
                            SyncStage.LOGIN,
                            "未读取到课表数据：请确认网页已进入教学管理平台后重试",
                            0.3f
                        )
                    } else {
                        proceed()
                    }
                }
            }

            SyncStage.RANK -> {
                // 排名阶段结算：脚本置 __sgRankDone 才算成功，之后继续空教室或收尾
                webViewController.evaluateJavascript("window.__sgRankDone === true") { raw ->
                    if (raw?.contains("true") == true) {
                        SyncSession.recordSuccess(listOf(SyncModule.RANK))
                    } else {
                        SyncSession.recordFailure(listOf(SyncModule.RANK))
                    }
                    if (SyncSession.selected.contains(SyncModule.EMPTY_ROOM) && !SyncSession.skipEmptyRoom) {
                        loginAttempts = 0
                        emptyRoomAttempts = 0
                        lastEmptyRoomUrl = ""
                        SyncSession.markStage(
                            SyncStage.EMPTY_ROOM,
                            "正在导入空教室（约 1 分钟）…",
                            0.74f
                        )
                        currentAssetJsPath = "GDOU/gdou_emptyroom.js"
                        SyncSession.log("排名阶段结束，准备切到空教室页")
                        SyncSession.loginPageVisible = false
                        currentUrl = emptyRoomUrl()
                    } else {
                        SyncSession.finishSuccess()
                        leaveAndReturn()
                    }
                }
            }

            SyncStage.EMPTY_ROOM -> {
                SyncSession.recordSuccess(listOf(SyncModule.EMPTY_ROOM))
                SyncSession.finishSuccess()
                leaveAndReturn()
            }

            else -> {
                SyncSession.finishSuccess()
                leaveAndReturn()
            }
        }
        }
    }
    SideEffect { syncOnTaskCompleted = syncTaskHandler }

    /** 第一段：在当前教务页面执行课程/成绩/考试导入 */
    val startAcademicSync: () -> Unit = {
        coroutineScope.launch {
            // 重试时允许重新走一轮自动登录
            loginLoopActive = false
            loginAttempts = 0
            // 只勾选了排名 / 空教室：课程与成绩都不用抓，直接进对应页面
            val hasAcademicTask = SyncSession.selected.contains(SyncModule.EXAM_GRADE) ||
                SyncSession.selected.contains(SyncModule.COURSE)
            if (!hasAcademicTask) {
                if (SyncSession.selected.contains(SyncModule.RANK)) {
                    rankAttempts = 0
                    lastRankUrl = ""
                    SyncSession.markStage(
                        SyncStage.RANK,
                        "正在查询平均学分绩点排名…",
                        0.4f
                    )
                    currentAssetJsPath = "GDOU/gdou_rank.js"
                    SyncSession.log("仅勾选排名，直接进入排名查询页")
                    SyncSession.loginPageVisible = false
                    currentUrl = rankUrl()
                    return@launch
                }
                SyncSession.markStage(SyncStage.EMPTY_ROOM, "正在导入空教室（约 1 分钟）…", 0.3f)
                currentAssetJsPath = "GDOU/gdou_emptyroom.js"
                SyncSession.log("仅勾选空教室，直接进入空教室页")
                currentUrl = emptyRoomUrl()
                return@launch
            }
            val tableId = runCatching {
                appSettingsRepository.getAppSettings().first().currentCourseTableId
            }.getOrNull().orEmpty()
            if (tableId.isNotBlank()) bridgeHandler.setImportTableId(tableId)

            SyncSession.needsManualLogin = false
            SyncSession.log("开始第一段导入：课程 / 成绩 / 考试（课表ID=" + tableId + "）")
            SyncSession.markStage(SyncStage.ACADEMIC, "正在导入课程表与考试日程…", 0.32f)
            try {
                val fileSystem = viewModel.fileSystem
                val path = viewModel.filesDir / "repo" / "schools" / "resources" / "GDOU/gdou_wecom.js"
                if (!fileSystem.exists(path)) {
                    SyncSession.finishFailed("导入脚本缺失，请重新安装应用")
                    onBack()
                    return@launch
                }
                val code = fileSystem.read(path) { readUtf8() }
                val bootstrap = buildString {
                    append("window.__sgSyncAuto = true;\n")
                    if (!SyncSession.selected.contains(SyncModule.COURSE)) {
                        append("window.__sgSyncSkipCourses = true;\n")
                    }
                    append("window.__sgSyncModules = {")
                    append("\"course\":").append(SyncSession.selected.contains(SyncModule.COURSE)).append(',')
                    append("\"examGrade\":").append(SyncSession.selected.contains(SyncModule.EXAM_GRADE)).append(',')
                    append("\"emptyRoom\":").append(SyncSession.selected.contains(SyncModule.EMPTY_ROOM))
                    append("};\n")
                }
                webViewController.executeScript(wrapAdapterScript(bootstrap + code))
            } catch (e: Exception) {
                SyncSession.finishFailed("无法执行导入脚本：${e.message}")
                onBack()
            }
        }
    }

    // 同步超时保护：登录卡住提示手动登录，导入卡住则结算，避免一直停在读条
    LaunchedEffect(syncMode) {
        if (!syncMode) return@LaunchedEffect
        while (SyncSession.isRunning) {
            delay(1000)
            if (!SyncSession.isRunning) break
            if (SyncSession.needsManualLogin) continue
            val elapsed = (Clock.System.now().toEpochMilliseconds() - SyncSession.stageStartedAt) / 1000
            when (SyncSession.stage) {
                SyncStage.PREPARING, SyncStage.LOGIN -> {
                    // 手动登录模式下不设超时：等用户自己登录，登录后页面跳转即自动继续
                    if (!SyncSession.manualLoginMode && elapsed >= 60) SyncSession.needsManualLogin = true
                }
                SyncStage.ACADEMIC -> {
                    if (elapsed >= 240) {
                        SyncSession.recordFailure(
                            buildList {
                                if (SyncSession.selected.contains(SyncModule.EXAM_GRADE)) add(SyncModule.EXAM_GRADE)
                                if (SyncSession.selected.contains(SyncModule.COURSE)) add(SyncModule.COURSE)
                            }
                        )
                        SyncSession.finishFailed("课程 / 成绩导入超时，请重新同步")
                        onBack()
                    }
                }
                SyncStage.RANK -> {
                    if (elapsed >= 180) {
                        SyncSession.recordFailure(listOf(SyncModule.RANK))
                        SyncSession.log("排名：阶段超时，跳过排名")
                        if (SyncSession.selected.contains(SyncModule.EMPTY_ROOM) && !SyncSession.skipEmptyRoom) {
                            loginAttempts = 0
                            emptyRoomAttempts = 0
                            lastEmptyRoomUrl = ""
                            SyncSession.markStage(
                                SyncStage.EMPTY_ROOM,
                                "正在导入空教室（约 1 分钟）…",
                                0.74f
                            )
                            currentAssetJsPath = "GDOU/gdou_emptyroom.js"
                            currentUrl = emptyRoomUrl()
                        } else {
                            SyncSession.finishSuccess()
                            onBack()
                        }
                    }
                }
                SyncStage.EMPTY_ROOM -> {
                    if (elapsed >= 300) {
                        SyncSession.recordFailure(listOf(SyncModule.EMPTY_ROOM))
                        SyncSession.finishSuccess()
                        onBack()
                    }
                }
                else -> Unit
            }
        }
    }

    /** 带超时的 JS 求值：页面跳转时 WebView 可能丢弃回调，必须自己兜底 */
    suspend fun evalJsSuspend(script: String): String {
        val r = withTimeoutOrNull(3000) {
            suspendCancellableCoroutine<String> { cont ->
                webViewController.evaluateJavascript(script) { raw ->
                    if (cont.isActive) cont.resume(raw.orEmpty())
                }
            }
        }
        return r.orEmpty()
    }

    /**
     * V40 自动登录主循环（改由 Kotlin 侧驱动）。
     *
     * V39 及以前靠注入到网页里的 setInterval 守护器提交登录。统一认证页会随着
     * 窗口尺寸在手机版/电脑版之间切换并重建表单，SSO 还会跳转一次 document，
     * 页面里的定时器就随旧文档一起销毁：界面看着账号密码已填好，但再没有谁去
     * 点「登录」，必须用户手动点一下才动（日志里只有「第 1 次自动填写」、
     * 没有后续提交记录，正是这个原因）。
     *
     * 这里改成每轮都由 App 主动注入「填写 → JS 点击 → 原生触摸点击 → 提交表单」，
     * 文档无论重建多少次，下一轮都在新文档上重新执行。
     */
    suspend fun runAutoLoginLoop(
        forEmptyRoom: Boolean,
        expected: SyncStage = if (forEmptyRoom) SyncStage.EMPTY_ROOM else SyncStage.LOGIN,
        onSettled: suspend () -> Unit
    ) {
        val u = SyncSession.username
        val p = SyncSession.password
        var round = 0
        var settled = false
        while (round < 5 && !SyncSession.needsManualLogin) {
            // V53：不再写死「空教室 / 登录」两态，改为跟随调用方给出的阶段
            if (SyncSession.stage != expected) break
            round += 1
            val fill = evalJsSuspend(buildAutoLoginFillScript(u, p)).trim('"')
            if (fill.isBlank() || fill == "null") {
                delay(600)
                continue
            }
            if (fill.startsWith("N")) {
                // 密码框已消失：页面跳走了，交给调用方复探
                SyncSession.log("自动登录：第 $round 轮未找到密码框，页面已变化")
                settled = true
                break
            }
            val col = fill.split("|")
            val pwdOk = col.getOrNull(1) == "1"
            val pwdLen = col.getOrNull(3).orEmpty()
            val btn = col.getOrNull(4).orEmpty()
            if (!pwdOk) {
                SyncSession.log("自动登录：第 $round 轮密码未写入（长度 $pwdLen），准备重填")
                delay(700)
                continue
            }
            SyncSession.log(
                "自动登录：第 $round 轮已填好账号密码" +
                    if (btn.isNotEmpty()) "，发送登录点击" else "，改为提交表单"
            )
            // 先让输入框失焦（收起键盘），否则软键盘会把按钮顶走、原生点击会点偏
            evalJsSuspend(AUTO_LOGIN_BLUR_SCRIPT)
            delay(500)
            evalJsSuspend(AUTO_LOGIN_CLICK_SCRIPT)
            delay(900)
            if (btn.isNotEmpty()) {
                // 点击前重新量一次按钮位置：键盘收起、页面重排后坐标会变
                val rect = evalJsSuspend(AUTO_LOGIN_BTN_RECT_SCRIPT).trim('"')
                val xy = rect.removePrefix("R|").split(",")
                val x = xy.getOrNull(0)?.toFloatOrNull()
                val y = xy.getOrNull(1)?.toFloatOrNull()
                if (x != null && y != null) {
                    // 原生触摸：等价于用户手指点在「登录」按钮上，绕过 isTrusted 限制
                    webViewController.tapAt(x, y)
                    delay(1100)
                }
            }
            evalJsSuspend(AUTO_LOGIN_FORM_SUBMIT_SCRIPT)
            delay(1500)
            val state = evalJsSuspend(SYNC_PAGE_PROBE).trim('"')
            if (!state.contains("login")) {
                settled = true
                break
            }
            SyncSession.log("自动登录：第 $round 轮提交后仍在登录页，继续重试")
        }
        loginLoopActive = false
        if (settled) {
            SyncSession.log("自动登录：页面已离开登录页")
            onSettled()
        } else if (!SyncSession.needsManualLogin) {
            SyncSession.log("自动登录：多轮提交仍未跳转，转手动登录")
            SyncSession.needsManualLogin = true
        }
    }

    /**
     * 页面状态探测：返回 login / notice / academic / portal / unknown。
     * - notice：教务的「课程未通过 / 已阅读」等提示页，自动点掉后重新探测；
     * - academic/portal：已经登录进入平台，可以开始导入。
     */
    fun probeSyncPage() {
        if (!syncMode) return
        webViewController.evaluateJavascript(SYNC_PAGE_PROBE) { raw ->
            val state = raw.orEmpty()
            if (state != lastProbeState) {
                lastProbeState = state
                SyncSession.log("页面状态：" + state.trim('"'))
            }
            when {
                // V46：网关的「无法访问目标服务器」是 HTTP 200 的正常页面，
                // 不会触发 onReceivedError，只能靠内容认出来。这里必须优先命中，
                // 否则会被下面的 portal 兜底当成「已进平台」，脚本在空 DOM 上白跑一轮。
                state.contains("gateway_error") -> {
                    SyncSession.loginPageVisible = true
                    SyncSession.log("页面状态：网关错误页（目标服务器不可达）")
                    SyncSession.markStage(
                        SyncStage.LOGIN,
                        if (usingBackupEntry)
                            "备用入口也提示网关繁忙：请稍后重试，或点右上角回主入口"
                        else
                            "网关提示「目标服务器不可达」：可点右上角换用备用入口",
                        0.12f
                    )
                }

                state.contains("notice") -> {
                    if (noticeClicks < 4) {
                        noticeClicks += 1
                        SyncSession.markStage(SyncStage.LOGIN, "正在跳过教务提示页…", 0.14f)
                        coroutineScope.launch {
                            delay(1800)
                            probeSyncPage()
                        }
                    } else {
                        SyncSession.needsManualLogin = true
                    }
                }

                state.contains("login") -> {
                    // 停在登录页：等待页必须让开，否则用户没法输入账号密码
                    SyncSession.loginPageVisible = true
                    if (SyncSession.manualLoginMode) {
                        // V41：登录交给用户。这里只更新读条文案，不填密码、不点按钮，
                        // 用户登录成功后页面跳转，onPageFinished 会重新探测并自动开始导入。
                        if (!manualLoginNotified) {
                            manualLoginNotified = true
                            SyncSession.log("登录页：等待用户在网页里登录")
                        }
                        SyncSession.markStage(
                            SyncStage.LOGIN,
                            "请在网页输入账号密码登录，登录成功后会自动开始导入",
                            0.12f
                        )
                    } else if (!loginLoopActive) {
                        SyncSession.markStage(SyncStage.LOGIN, "正在登录教务系统…", 0.14f)
                        if (loginAttempts < 2 && SyncSession.canAuthorize) {
                            loginAttempts += 1
                            loginLoopActive = true
                            SyncSession.log("登录页：开始第 " + loginAttempts + " 次自动登录")
                            coroutineScope.launch {
                                runAutoLoginLoop(false) { probeSyncPage() }
                            }
                        } else {
                            SyncSession.log("登录页：多次自动登录仍未通过，转手动")
                            SyncSession.needsManualLogin = true
                        }
                    }
                }

                // 只要没有密码框、也不是提示页，就认为已经进入教务平台：
                // 平台可能是 frameset 或 PC 版，关键词匹配不可靠，直接开始导入，
                // 由脚本自己判断有没有数据（拿不到会立即回传失败）。
                else -> {
                    probeCount += 1
                    SyncSession.loginPageVisible = false
                    val ready = state.contains("academic") ||
                        state.contains("portal") ||
                        probeCount >= 4
                    if (ready) {
                        if (!academicAutoStarted) {
                            academicAutoStarted = true
                            SyncSession.markStage(SyncStage.ACADEMIC, "正在导入课程表与考试日程…", 0.32f)
                            coroutineScope.launch {
                                // 给平台前端一点时间完成渲染，避免脚本在空 DOM 上取数
                                delay(1200)
                                startAcademicSync()
                            }
                        }
                    } else {
                        coroutineScope.launch {
                            delay(1500)
                            probeSyncPage()
                        }
                    }
                }
            }
        }
    }

    /**
     * 空教室阶段：只做「该不该登录」的判断，其余一律注入脚本。
     * 空教室脚本自己会等待页面就绪（15 秒）并去重，比在这里猜页面状态更稳；
     * 25 秒还没完成则重置运行标记再注入一次，避免静默失败。
     */
    fun runEmptyRoomStage() {
        if (!syncMode) return
        SyncSession.markStage(SyncStage.EMPTY_ROOM, "正在导入空教室（约 1 分钟）…", 0.74f)
        SyncSession.log("空教室：开始处理 " + webViewController.currentUrl)
        webViewController.evaluateJavascript(SYNC_PAGE_PROBE) { raw ->
            val state = raw.orEmpty()
            if (state.contains("login") && SyncSession.manualLoginMode) {
                // 空教室阶段遇到登录页：把网页让出来给用户登录，登录后页面跳回空教室页会重新进入本阶段。
                // 清空去重标记，避免登录后回到同一个 URL 被 onPageFinished 跳过。
                lastEmptyRoomUrl = ""
                SyncSession.loginPageVisible = true
                SyncSession.log("空教室：需要登录，等待用户在网页登录")
                SyncSession.markStage(
                    SyncStage.EMPTY_ROOM,
                    "空教室页需要登录：请在网页登录，登录后会自动继续",
                    0.74f
                )
                return@evaluateJavascript
            }
            if (state.contains("login") && loginAttempts >= 4) {
                SyncSession.log("空教室：自动登录两次仍未通过，转手动")
                SyncSession.markStage(
                    SyncStage.EMPTY_ROOM,
                    "空教室页需要登录：请在网页完成登录后点「重试读取」",
                    0.74f
                )
                SyncSession.needsManualLogin = true
                return@evaluateJavascript
            }
            if (state.contains("login") && loginAttempts < 5 && SyncSession.canAuthorize && !loginLoopActive) {
                loginAttempts += 1
                loginLoopActive = true
                SyncSession.log("空教室：检测到登录页（第 " + loginAttempts + " 次），自动登录")
                coroutineScope.launch {
                    runAutoLoginLoop(true) {
                        // 登录成功后 SSO 一般会自动跳回空教室页（onPageFinished 会重新进入本阶段）；
                        // 若停在网关/门户页，就再打开一次空教室页。
                        delay(900)
                        val url = webViewController.currentUrl
                        SyncSession.log("空教室：登录后当前页 " + url.take(70))
                        if (!url.contains("cdjy_cxKxcdlb")) {
                            lastEmptyRoomUrl = ""
                            webViewController.loadUrl(emptyRoomUrl())
                        }
                    }
                }
                return@evaluateJavascript
            }

            SyncSession.log("空教室：状态=" + state.trim('"') + "，注入脚本")
            SyncSession.loginPageVisible = false
            coroutineScope.launch {
                delay(500)
                executeEmptyRoomAutomatically("GDOU/gdou_emptyroom.js")
                delay(25000)
                if (SyncSession.stage == SyncStage.EMPTY_ROOM && emptyRoomAttempts < 1) {
                    emptyRoomAttempts += 1
                    SyncSession.log("空教室：25 秒未完成，重置后重试")
                    webViewController.evaluateJavascript(
                        "window.__sgEmptyRoomRunning=false;window.__sgEmptyRoomDone=null;"
                    ) { }
                    SyncSession.markStage(SyncStage.EMPTY_ROOM, "空教室页面未就绪，正在重试…", 0.82f)
                    delay(600)
                    executeEmptyRoomAutomatically("GDOU/gdou_emptyroom.js")
                }
            }
        }
    }

    /**
     * V53 排名阶段：教务「平均学分绩点排名查询」。
     *
     * 与空教室同样的套路：先只判断「要不要登录」，其余交给脚本。
     * 脚本第一趟负责找页面并跳转（跳转会重载页面，onPageFinished 会再次进到这里），
     * 第二趟负责勾「主修 / 最大值」、点查询、解析表格，并置 __sgRankDone。
     */
    fun runRankStage() {
        if (!syncMode) return
        SyncSession.markStage(SyncStage.RANK, "正在查询平均学分绩点排名…", 0.68f)
        SyncSession.log("排名：开始处理 " + webViewController.currentUrl)
        webViewController.evaluateJavascript(SYNC_PAGE_PROBE) { raw ->
            val state = raw.orEmpty()
            if (state.contains("login") && SyncSession.manualLoginMode) {
                SyncSession.loginPageVisible = true
                SyncSession.log("排名：需要登录，等待用户在网页登录")
                SyncSession.markStage(
                    SyncStage.RANK,
                    "排名页需要登录：请在网页登录，登录后会自动继续",
                    0.68f
                )
                return@evaluateJavascript
            }
            if (state.contains("login") && loginAttempts < 4 && SyncSession.canAuthorize && !loginLoopActive) {
                loginAttempts += 1
                loginLoopActive = true
                SyncSession.log("排名：检测到登录页（第 " + loginAttempts + " 次），自动登录")
                coroutineScope.launch {
                    runAutoLoginLoop(false, SyncStage.RANK) {
                        delay(800)
                        lastRankUrl = ""
                        webViewController.loadUrl(rankUrl())
                    }
                }
                return@evaluateJavascript
            }

            SyncSession.loginPageVisible = false
            coroutineScope.launch {
                delay(400)
                // 复用空教室的注入通道（按资源路径取脚本注入），脚本内部自行判断页面
                executeEmptyRoomAutomatically("GDOU/gdou_rank.js")
                // 轮询脚本结果：1 = 成功，0 = 脚本已明确失败，2 = 还在等页面
                // V56：导入时要一次抓「学期 × 范围 × 统计方式 × 课程范围」矩阵（脚本内 100 秒预算），
                // 轮询放宽到 240 秒，避免抓到一半被判定超时
                var outcome = "2"
                for (i in 0 until 240) {
                    delay(1000)
                    val r = evalJsSuspend(
                        "(window.__sgRankDone===true)?'1':((window.__sgLastTaskOk===false)?'0':'2')"
                    ).trim('"')
                    outcome = r
                    if (r == "1" || r == "0") break
                }
                if (outcome == "1") {
                    SyncSession.log("排名：查询成功")
                    syncOnTaskCompleted?.invoke()
                } else if (rankAttempts < 1) {
                    rankAttempts += 1
                    SyncSession.log("排名：第一次未拿到数据（" + outcome + "），重载页面重试")
                    lastRankUrl = ""
                    webViewController.loadUrl(rankUrl())
                } else {
                    SyncSession.recordFailure(listOf(SyncModule.RANK))
                    SyncSession.log("排名：两次未拿到数据，跳过排名")
                    syncOnTaskCompleted?.invoke()
                }
            }
        }
    }

    // ---------- V46：入口切换 / 连接异常恢复 ----------
    // 进出网页都让同步中心重读一次 Cookie 状态，避免返回后卡片停在旧值
    DisposableEffect(Unit) {
        SyncSession.bumpSessionStamp()
        onDispose {
            SyncSession.bumpSessionStamp()
            // 只查排名的小任务中途被返回键打断时，把同步中心的选择还原
            SyncSession.endRankOnlyRunIfNeeded()
        }
    }

    /** 打开指定入口；同一地址时直接重载，保证真的重新发一次请求 */
    val openEntry: (String) -> Unit = { target ->
        loadError = null
        loadFailCount = 0
        pageTitle = titleLoading
        if (currentUrl != target) {
            currentUrl = target          // 由 PlatformWebView 的 LaunchedEffect 触发加载
        } else {
            webViewController.loadUrl(target)
        }
    }

    val retryLoad: () -> Unit = {
        loadError = null
        pageTitle = titleLoading
        webViewController.reload()
    }

    /** 换备用入口：netcheck 会重新要一张票，从新会话进 wfw */
    val switchToBackupEntry: () -> Unit = {
        usingBackupEntry = true
        SyncSession.log("切换到备用入口（netcheck 发卡机）")
        openEntry(SYNC_BACKUP_ENTRY_URL)
    }

    val switchToMainEntry: () -> Unit = {
        usingBackupEntry = false
        SyncSession.log("切换回主入口（wfw 反代）")
        openEntry(SYNC_GATEWAY_URL)
    }

    /** 会话彻底坏掉时：清 Cookie 让网关重新签票，代价是要重新登录一次 */
    val resetSessionAndReload: () -> Unit = {
        loadError = null
        loadFailCount = 0
        pageTitle = titleLoading
        SyncSession.log("清除 WebView 登录态，重新走一次认证")
        webViewController.clearSession()
    }

    val handleBackAction: () -> Unit = {
        if (showSyncWaiting && SyncSession.isRunning) {
            // 等待页期间返回：先确认，避免误触把正在跑的导入流程杀掉
            showSyncExitConfirm = true
        } else if (syncMode && !SyncSession.isRunning) {
            // 同步已经结束（成功 / 失败）：直接关掉后台页，回到原来的页面
            onBack()
        } else if (isEditingUrl) {
            isEditingUrl = false
            val rawUrl = webViewController.currentUrl
            inputUrl = if (rawUrl.isBlank() || rawUrl == "about:blank") "" else rawUrl
            keyboardController?.hide()
        } else {
            if (webViewController.canGoBack()) {
                webViewController.goBack()
            } else {
                onBack()
            }
        }
    }

    // 收起到后台时不接管返回键：否则用户在别的页面按返回会弹「同步进行中」
    PlatformBackHandler(enabled = !backgroundCollapsed, onBack = handleBackAction)

    val onSearch: (String) -> Unit = { query ->
        val trimmed = query.trim()
        if (trimmed.isNotBlank()) {
            val formattedUrl = if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                "https://$trimmed"
            } else {
                trimmed
            }
            keyboardController?.hide()
            currentUrl = formattedUrl
            isEditingUrl = false
            pageTitle = titleLoading
        }
    }

    // 等待页要盖住顶栏与网页，所以放在 Scaffold 外层
    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = handleBackAction) {
                        Icon(
                            vectorResource(Res.drawable.arrow_back_24px),
                            contentDescription = stringResource(
                                if (isEditingUrl) Res.string.a11y_cancel_editing else Res.string.a11y_back
                            )
                        )
                    }
                },
                title = {
                    if (isEditingUrl) {
                        OutlinedTextField(
                            value = inputUrl,
                            onValueChange = { inputUrl = it },
                            placeholder = { Text(stringResource(Res.string.placeholder_enter_url_full)) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    onSearch(inputUrl)
                                }
                            ),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent,
                                errorBorderColor = Color.Transparent,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                            textStyle = MaterialTheme.typography.bodyLarge,
                        )
                    } else {
                        Text(
                            text = pageTitle,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isEditingUrl) {
                            IconButton(
                                onClick = { onSearch(inputUrl) },
                                enabled = inputUrl.trim().isNotBlank() && inputUrl.trim() != "https://"
                            ) {
                                Icon(vectorResource(Res.drawable.arrow_forward_24px), contentDescription = stringResource(Res.string.a11y_load))
                            }
                        } else if (showAddressBarToggleButton) {
                            IconButton(onClick = {
                                isEditingUrl = true
                                val rawUrl = webViewController.currentUrl
                                inputUrl = if (rawUrl.isBlank() || rawUrl == "about:blank") "" else rawUrl
                                keyboardController?.show()
                            }) {
                                Icon(vectorResource(Res.drawable.link_24px), contentDescription = stringResource(Res.string.a11y_enter_url))
                            }
                        }

                        IconButton(onClick = { expanded = true }) {
                            Icon(vectorResource(Res.drawable.more_vert_24px), contentDescription = stringResource(Res.string.a11y_more_options))
                        }

                        DropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.action_refresh)) },
                                onClick = {
                                    webViewController.reload()
                                    expanded = false
                                },
                                leadingIcon = { Icon(vectorResource(Res.drawable.refresh_24px), contentDescription = stringResource(Res.string.a11y_refresh)) }
                            )

                            if (!isPlatformSupported(TargetPlatform.desktop)) {
                                val switchTextId = if (isDesktopMode) Res.string.action_switch_to_phone_mode else Res.string.action_switch_to_desktop_mode
                                val switchIcon = if (isDesktopMode) vectorResource(Res.drawable.phone_android_24px) else vectorResource(Res.drawable.desktop_windows_24px)

                                DropdownMenuItem(
                                    text = { Text(stringResource(switchTextId)) },
                                    onClick = {
                                        expanded = false
                                        if (!isDesktopMode && hasGatewaySessionCookie()) {
                                            // 已登录时切电脑版，交给用户选「清登录态重登」还是「直接切」
                                            pendingDesktopSwitch = true
                                        } else {
                                            val realUrl = webViewController.currentUrl
                                            if (realUrl.isNotBlank() && realUrl != "about:blank") {
                                                currentUrl = realUrl
                                            }
                                            isDesktopMode = !isDesktopMode
                                            val tText = if (isDesktopMode) toastSwitchedToDesktop else toastSwitchedToPhone
                                            ToastManager.show(tText)
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(
                                            switchIcon,
                                            contentDescription = stringResource(switchTextId)
                                        )
                                    }
                                )
                            }

                            if (isDeveloperModeEnabled) {
                                DropdownMenuItem(
                                    onClick = {
                                        isDevToolsEnabled = !isDevToolsEnabled
                                        webViewController.setDevToolsEnabled(isDevToolsEnabled)

                                        val tText = if (isDevToolsEnabled) toastDevToolsEnabled else toastDevToolsDisabled
                                        ToastManager.show(tText)
                                    },
                                    leadingIcon = { Icon(vectorResource(Res.drawable.build_24px), contentDescription = stringResource(Res.string.a11y_devtools)) },
                                    text = { Text(stringResource(Res.string.item_devtools_debug)) },
                                    trailingIcon = { Switch(checked = isDevToolsEnabled, onCheckedChange = null) }
                                )
                            }
                        }
                    }
                }
            )
        },
        bottomBar = { if (showImportBar) {
            BottomAppBar(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                content = {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val guideRes = when {
                            currentAssetJsPath?.contains("gdou_exam") == true -> Res.string.text_import_guide_exam
                            currentAssetJsPath?.contains("gdou_emptyroom") == true -> Res.string.text_import_guide_emptyroom
                            else -> Res.string.text_import_guide
                        }
                        Text(
                            text = stringResource(guideRes),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(Modifier.width(12.dp))

                        val currentJsPath = currentAssetJsPath
                        val skipTablePicker = currentJsPath != null &&
                            Regex("gdou_(probe|exam|rank|emptyroom)\\.js").containsMatchIn(currentJsPath)
                        Button(
                            onClick = {
                                if (currentJsPath != null) {
                                    if (skipTablePicker) {
                                        executeAdapterScript(currentJsPath, null)
                                    } else {
                                        showCourseTablePicker = true
                                    }
                                } else {
                                    ToastManager.show(toastNoManualImport)
                                }
                            },
                            enabled = currentJsPath != null
                        ) {
                            Text(stringResource(Res.string.action_execute_import))
                        }
                    }
                }
            )
        } }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
        ) {
            PlatformWebView(
                modifier = Modifier.fillMaxSize(),
                url = currentUrl,
                isDesktopMode = isDesktopMode,
                isDevToolsEnabled = isDevToolsEnabled,
                controller = webViewController,
                bridgeHandler = bridgeHandler,
                onProgressChange = { loadingProgress = it },
                onTitleChange = { pageTitle = it },
                onNavigateToSchedule = { onNavigate(Destination.CourseSchedule) },
                onPageFinished = { finishedUrl ->
                    // 错误页本身也会触发 onPageFinished（顺序在 onReceivedError 之后），
                    // 所以不能用回调顺序判断成败，要看页面内容决定错误提示要不要收起。
                    if (loadError != null) {
                        coroutineScope.launch {
                            delay(900)
                            val state = evalJsSuspend(SYNC_PAGE_PROBE).trim('"')
                            if (state.isNotBlank() && !state.contains("gateway_error")) {
                                loadError = null
                                loadFailCount = 0
                            }
                        }
                    }
                    val jsPath = currentAssetJsPath
                    val isEmptyRoomPage = finishedUrl.contains("cdjy_cxKxcdlb") ||
                        finishedUrl.contains("gnmkdm=N2155")

                    if (syncMode) {
                        if (SyncSession.stage == SyncStage.EMPTY_ROOM) {
                            if (finishedUrl != lastEmptyRoomUrl) {
                                lastEmptyRoomUrl = finishedUrl
                                runEmptyRoomStage()
                            }
                        } else if (SyncSession.stage == SyncStage.RANK) {
                            // 排名脚本会自己跳转一次（门户 → 排名页），跳转后重新注入才走「查询」分支
                            if (finishedUrl != lastRankUrl) {
                                lastRankUrl = finishedUrl
                                runRankStage()
                            }
                        } else {
                            // 关键：改按页面内容判断（是否有密码框 / 是否提示页 / 是否已进平台），
                            // 不再看 URL —— 登录成功后地址里仍可能带 login，之前就是卡在这里。
                            probeSyncPage()
                        }
                    } else if (jsPath != null && jsPath.contains("gdou_emptyroom") && isEmptyRoomPage) {
                        // 不在这里判断登录状态：把脚本注入进去，由脚本等待页面就绪并去重。
                        // 登录页执行会安全跳过；登录后跳回空教室页会再次注入并真正导入。
                        executeEmptyRoomAutomatically(jsPath)
                    } else if (jsPath != null && jsPath.contains("gdou_rank") &&
                        !finishedUrl.contains("authserver") && !finishedUrl.contains("login")
                    ) {
                        // V53：「排名」页里的「查询」按钮走这条——每加载完一页就注入，
                        // 脚本自己判断在不在排名页：不在就去菜单里找并跳转，在了就点查询取数。
                        // 登录页不注入，避免脚本在登录表单上找按钮。
                        executeEmptyRoomAutomatically(jsPath)
                    }
                },
                onSslError = { failingUrl, onProceed, onCancel ->
                    uiEventChannel.trySend(
                        WebUiEvent.ShowSslWarning(
                            SslErrorData(
                                primaryErrorUrl = failingUrl,
                                onProceed = onProceed,
                                onCancel = onCancel
                            )
                        )
                    )
                },
                onLoadError = { err ->
                    if (err.recoverable) {
                        loadFailCount += 1
                        loadError = err
                        SyncSession.log("加载失败（${err.code}）：${err.description}")
                        // 同步进行中遇到连接被掐断：把等待页让开，让用户看到真实原因和恢复按钮
                        if (syncMode && SyncSession.isRunning) {
                            SyncSession.markStage(
                                SyncStage.LOGIN,
                                "连接被中断：可重试，或点右上角换用备用入口",
                                0.12f
                            )
                        }
                    }
                }
            )

            if (loadingProgress < 1.0f) {
                LinearProgressIndicator(
                    progress = { loadingProgress },
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color.Transparent
                )
            }

            val currentJsPathForPicker = currentAssetJsPath
            if (showCourseTablePicker && currentJsPathForPicker != null) {
                CourseTablePickerDialog(
                    title = stringResource(Res.string.dialog_title_select_table_for_import),
                    onDismissRequest = { showCourseTablePicker = false },
                    onTableSelected = { selectedTable ->
                        showCourseTablePicker = false
                        executeAdapterScript(currentJsPathForPicker, selectedTable.id)
                    }
                )
            }
            val currentLoadError = loadError
            if (currentLoadError != null) {
                WebLoadErrorCard(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    error = currentLoadError,
                    failCount = loadFailCount,
                    usingBackupEntry = usingBackupEntry,
                    onRetry = retryLoad,
                    onSwitchEntry = {
                        if (usingBackupEntry) switchToMainEntry() else switchToBackupEntry()
                    },
                    onResetSession = resetSessionAndReload,
                    onDismiss = { loadError = null }
                )
            }

            // V54：切电脑版前的登录态选择
            if (pendingDesktopSwitch) {
                AlertDialog(
                    onDismissRequest = { pendingDesktopSwitch = false },
                    title = { Text("切换到电脑版") },
                    text = {
                        Text(
                            "教务系统会按登录时的会话区分电脑版和手机版。直接切换后如果仍是手机版页面，" +
                                "清除登录状态再重新登录一次一般就能拿到完整电脑版；清除后需要重新输入账号密码。"
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingDesktopSwitch = false
                            clearGatewaySessionCookies()
                            SyncSession.log("用户选择清除登录状态后切换电脑版")
                            isDesktopMode = true
                            currentUrl = SYNC_GATEWAY_URL
                            ToastManager.show(toastSwitchedToDesktop)
                        }) { Text("清除并切换") }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            pendingDesktopSwitch = false
                            val realUrl = webViewController.currentUrl
                            if (realUrl.isNotBlank() && realUrl != "about:blank") {
                                currentUrl = realUrl
                            }
                            isDesktopMode = true
                            ToastManager.show(toastSwitchedToDesktop)
                        }) { Text("直接切换") }
                    }
                )
            }

            WebDialogHost(uiEvents = uiEventsFlow)
        }
    }

        // V43：导入阶段整屏遮住 WebView，只显示等待页（登录时这里为 false，网页照常露出）
        // V56：收起到后台时不再画等待页（此时整个 WebView 只有 1dp，画了也看不见，还费性能）
        if (showSyncWaiting && !backgroundCollapsed) {
            SyncWaitingScreen(onRequestExit = { showSyncExitConfirm = true })
        }

        if (showSyncExitConfirm) {
            // 登录这一步必须看着网页操作，只有进入真正导入阶段才允许转到后台
            val canBackground = syncMode &&
                !SyncSession.needsManualLogin &&
                SyncSession.stage != SyncStage.LOGIN &&
                SyncSession.stage != SyncStage.PREPARING
            AlertDialog(
                onDismissRequest = { showSyncExitConfirm = false },
                title = { Text("同步进行中") },
                text = {
                    Text(
                        if (syncMode) {
                            "放到后台后导入会继续跑，跑完自动写入本地数据；" +
                                "底部进度条点一下就能回到这里看进度。"
                        } else {
                            "退出会中断本次同步，已导入的数据会保留。"
                        }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showSyncExitConfirm = false
                        if (syncMode) {
                            // 挂到后台继续，不等它跑完
                            com.xingheyuzhuan.shiguangschedule.ui.sync.BackgroundSync.collapse()
                        }
                    }) { Text(if (canBackground) "转到后台" else "继续看进度") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showSyncExitConfirm = false
                        if (!syncMode) {
                            SyncSession.resetRun()
                            onBack()
                        }
                    }) { Text(if (syncMode) "关闭提示" else "退出") }
                }
            )
        }
    }
}

/** 空教室查询页（与 GDOU 页一致） */
private const val EMPTY_ROOM_SYNC_URL =
    "https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/cdjy/cdjy_cxKxcdlb.html?gnmkdm=N2155"

/**
 * V53：平均学分绩点排名查询页。
 *
 * V53 实测确认的真实地址（用户从浏览器地址栏截取）：
 *   cjpmtj/cjpmtj_cxPjxfjdpmcxIndex.html?gnmkdm=N309106&layout=default
 * 该页在门户里是以 iframe 形式嵌的，所以「查看源代码」只能看到外层框架页，
 * 内页 HTML 取不到 —— 直接按这个 URL 打开内页即可，脚本在页内点「查询」取表。
 */
private const val RANK_QUERY_URL =
    "https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/cjpmtj/cjpmtj_cxPjxfjdpmcxIndex.html?gnmkdm=N309106&layout=default"

/**
 * V40 填写脚本：只在需要时写入账号密码，并把「登录」按钮的中心坐标（物理像素）回传。
 *
 * 返回纯文本，避免 Android evaluateJavascript 对 JSON 的二次转义：
 *   N|..              没找到密码框（页面已离开登录页 / 还没渲染）
 *   F|pwdOk|userOk|密码长度|btnX,btnY
 *
 * 只做一次「真实键入」（focus + execCommand），让页面的框架 model 与 DOM 同步；
 * 之后再清空/重建都只做不聚焦的软写入——反复聚焦会弹键盘、触发统一认证页
 * 在手机版/电脑版之间重建表单，密码被清空的问题就是这么来的。
 */
private fun buildAutoLoginFillScript(user: String, pwd: String): String {
    fun esc(v: String) = v.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "").replace("\r", "")
    return """
        (function(){
          try {
            var U = "${esc(user)}", P = "${esc(pwd)}";
            function vis(el){
              try { var r = el.getBoundingClientRect(); return r.width > 2 && r.height > 2; } catch(e){ return false; }
            }
            function docs(){
              var list = [document];
              try {
                var fs = document.querySelectorAll('iframe');
                for (var i=0;i<fs.length;i++){
                  try { if (fs[i].contentDocument) list.push(fs[i].contentDocument); } catch(e){}
                }
              } catch(e){}
              return list;
            }
            function findPwd(){
              var ds = docs();
              for (var i=0;i<ds.length;i++){
                try {
                  var arr = Array.prototype.slice.call(ds[i].querySelectorAll('input[type=password]')).filter(vis);
                  if (arr.length) return arr[0];
                } catch(e){}
              }
              return null;
            }
            function findUser(pwdEl){
              var doc = pwdEl.ownerDocument;
              var sels = ['#username','#userName','#un','#account','#loginName','#userId','#user',
                          'input[name=username]','input[name=userName]','input[name=account]',
                          'input[name=loginName]','input[name=uname]','input[id*=user]',
                          'input[id*=account]','input[id*=login]'];
              for (var i=0;i<sels.length;i++){
                var e = doc.querySelector(sels[i]);
                if (e && vis(e)) return e;
              }
              var texts = Array.prototype.slice.call(doc.querySelectorAll('input[type=text], input:not([type])')).filter(vis);
              for (var j=0;j<texts.length;j++){
                if (pwdEl.compareDocumentPosition(texts[j]) & Node.DOCUMENT_POSITION_PRECEDING) return texts[j];
              }
              return null;
            }
            function soft(el, v){
              try {
                var d = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value');
                if (d && d.set) d.set.call(el, v); else el.value = v;
              } catch(e){ try { el.value = v; } catch(_){} }
              try {
                el.dispatchEvent(new InputEvent('input', { bubbles: true, data: String(v), inputType: 'insertText' }));
              } catch(e){
                try { el.dispatchEvent(new Event('input', { bubbles: true })); } catch(_){}
              }
              try { el.dispatchEvent(new Event('change', { bubbles: true })); } catch(e){}
            }
            function typed(el, v){
              try { el.focus(); } catch(e){}
              try {
                if (el.setSelectionRange) el.setSelectionRange(0, String(el.value || '').length);
                else if (el.select) el.select();
              } catch(e){}
              var ok = false;
              try { ok = document.execCommand('insertText', false, String(v)); } catch(e){ ok = false; }
              try { el.dispatchEvent(new Event('change', { bubbles: true })); } catch(e){}
              try { el.blur(); } catch(e){}
              return ok;
            }
            var pwd = findPwd();
            if (!pwd) return 'N|0|0|0|';
            var userEl = findUser(pwd);
            var uok = true;
            if (userEl && String(userEl.value) !== U) {
              soft(userEl, U);
              uok = String(userEl.value) === U;
            }
            if (String(pwd.value) !== P) soft(pwd, P);
            // 整页只做一次真实键入；失败就退回软写入
            if (!window.__sgTypedPwd) {
              window.__sgTypedPwd = 1;
              if (String(pwd.value) !== P) typed(pwd, P);
              if (String(pwd.value) !== P) soft(pwd, P);
            }
            var pok = String(pwd.value) === P;
            // 登录按钮坐标：换算到顶层页面坐标系 + 物理像素，供原生触摸点击使用
            var bx = '', by = '';
            try {
              var btn = null, ds2 = docs();
              var idSels = '#loginButton,#loginBtn,#login-submit,#submit,.login-btn,.btn-login,button[type=submit],input[type=submit],input[type=button],input[type=image]';
              for (var d2=0; d2<ds2.length && !btn; d2++){
                try { var b = ds2[d2].querySelector(idSels); if (b && vis(b)) btn = b; } catch(e){}
              }
              if (!btn) {
                var kws = ['登录','登陆','立即登录','登录系统','Login','Signin'];
                function norm(x){ return String(x || '').replace(/\s/g, ''); }
                for (var d3=0; d3<ds2.length && !btn; d3++){
                  try {
                    var all = Array.prototype.slice.call(ds2[d3].querySelectorAll('button,input[type=submit],input[type=button],input[type=image],a,div,span,[role=button]'));
                    for (var k=0;k<all.length && !btn;k++){
                      var el = all[k];
                      var label = norm(el.innerText || el.value || el.getAttribute('aria-label') || el.title);
                      if (!label || label.length > 12) continue;
                      for (var q=0;q<kws.length;q++){
                        if (label === norm(kws[q]) && vis(el)) { btn = el; break; }
                      }
                    }
                  } catch(e){}
                }
              }
              if (btn) {
                var r = btn.getBoundingClientRect();
                var cx = r.left + r.width / 2, cy = r.top + r.height / 2;
                var w = btn.ownerDocument.defaultView;
                for (var g=0; g<3 && w && w.frameElement; g++){
                  try { var fr = w.frameElement.getBoundingClientRect(); cx += fr.left; cy += fr.top; } catch(e){ break; }
                  try { w = w.parent; } catch(e){ break; }
                }
                var dpr = window.devicePixelRatio || 1;
                bx = String(Math.round(cx * dpr));
                by = String(Math.round(cy * dpr));
              }
            } catch(e){}
            return 'F|' + (pok ? '1' : '0') + '|' + (uok ? '1' : '0') + '|' + String(pwd.value).length + '|' + (bx ? bx + ',' + by : '');
          } catch(e){ return 'N|0|0|0|'; }
        })();
    """.trimIndent()
}

/**
 * V40 点击脚本：对「登录」按钮派发一整套指针/触摸/鼠标事件。
 * 页面可能只监听某一种事件，也可能被框架忽略合成事件，
 * 所以 App 之后还会用原生触摸（webView.dispatchTouchEvent）再点一次。
 */
private val AUTO_LOGIN_CLICK_SCRIPT = """
    (function(){
      try {
        function vis(el){ try { var r = el.getBoundingClientRect(); return r.width > 2 && r.height > 2; } catch(e){ return false; } }
        var ds = [document];
        try {
          var fs = document.querySelectorAll('iframe');
          for (var i=0;i<fs.length;i++){ try { if (fs[i].contentDocument) ds.push(fs[i].contentDocument); } catch(e){} }
        } catch(e){}
        var btn = null;
        var idSels = '#loginButton,#loginBtn,#login-submit,#submit,.login-btn,.btn-login,button[type=submit],input[type=submit],input[type=button],input[type=image]';
        for (var d=0; d<ds.length && !btn; d++){
          try { var b = ds[d].querySelector(idSels); if (b && vis(b)) btn = b; } catch(e){}
        }
        if (!btn) {
          var kws = ['登录','登陆','立即登录','登录系统','Login','Signin'];
          function norm(x){ return String(x || '').replace(/\s/g, ''); }
          for (var d2=0; d2<ds.length && !btn; d2++){
            try {
              var all = Array.prototype.slice.call(ds[d2].querySelectorAll('button,input[type=submit],input[type=button],input[type=image],a,div,span,[role=button]'));
              for (var k=0;k<all.length && !btn;k++){
                var el = all[k];
                var label = norm(el.innerText || el.value || el.getAttribute('aria-label') || el.title);
                if (!label || label.length > 12) continue;
                for (var q=0;q<kws.length;q++){ if (label === norm(kws[q]) && vis(el)) { btn = el; break; } }
              }
            } catch(e){}
          }
        }
        if (!btn) return 'C|none';
        try { btn.scrollIntoView({ block: 'center' }); } catch(e){}
        try { btn.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true })); } catch(e){}
        try { btn.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true })); } catch(e){}
        try {
          var t = new Touch({ identifier: 1, target: btn, clientX: 12, clientY: 12 });
          btn.dispatchEvent(new TouchEvent('touchstart', { bubbles: true, cancelable: true, touches: [t], targetTouches: [t], changedTouches: [t] }));
          btn.dispatchEvent(new TouchEvent('touchend', { bubbles: true, cancelable: true, touches: [], targetTouches: [], changedTouches: [t] }));
        } catch(e){}
        try { btn.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, view: window })); } catch(e){}
        try { btn.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, view: window })); } catch(e){}
        try { btn.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window })); } catch(e){}
        try { btn.click(); } catch(e){}
        try { HTMLElement.prototype.click.call(btn); } catch(e){}
        return 'C|' + (btn.tagName || '') + (btn.id ? ('#' + btn.id) : '');
      } catch(e){ return 'C|err'; }
    })();
""".trimIndent()

/** V40 表单提交兜底：requestSubmit 会走页面自己的 onsubmit（含密码加密），比 form.submit() 安全 */
private val AUTO_LOGIN_FORM_SUBMIT_SCRIPT = """
    (function(){
      try {
        var pwd = null;
        try { pwd = document.querySelector('input[type=password]'); } catch(e){}
        var form = pwd ? (pwd.form || (pwd.closest && pwd.closest('form'))) : null;
        if (!form) { var fs = document.querySelectorAll('form'); if (fs.length) form = fs[0]; }
        if (!form) return 'S|none';
        try {
          if (form.requestSubmit) form.requestSubmit();
          else form.submit();
          return 'S|ok';
        } catch(e){ return 'S|err'; }
      } catch(e){ return 'S|err'; }
    })();
""".trimIndent()

/** V40 失焦脚本：收起软键盘，避免它把「登录」按钮顶出可视区导致原生点击点偏 */
private val AUTO_LOGIN_BLUR_SCRIPT = """
    (function(){
      try {
        var a = document.activeElement;
        if (a && a.blur) a.blur();
        var ds = [document];
        try {
          var fs = document.querySelectorAll('iframe');
          for (var i=0;i<fs.length;i++){ try { if (fs[i].contentDocument) ds.push(fs[i].contentDocument); } catch(e){} }
        } catch(e){}
        for (var d=0; d<ds.length; d++){
          try { var b = ds[d].activeElement; if (b && b.blur && b !== ds[d].body) b.blur(); } catch(e){}
        }
        return 'B|ok';
      } catch(e){ return 'B|err'; }
    })();
""".trimIndent()

/** V40 按钮位置：返回顶页面坐标系下的物理像素中心点，供原生触摸点击使用 */
private val AUTO_LOGIN_BTN_RECT_SCRIPT = """
    (function(){
      try {
        function vis(el){ try { var r = el.getBoundingClientRect(); return r.width > 2 && r.height > 2; } catch(e){ return false; } }
        var ds = [document];
        try {
          var fs = document.querySelectorAll('iframe');
          for (var i=0;i<fs.length;i++){ try { if (fs[i].contentDocument) ds.push(fs[i].contentDocument); } catch(e){} }
        } catch(e){}
        var btn = null;
        var idSels = '#loginButton,#loginBtn,#login-submit,#submit,.login-btn,.btn-login,button[type=submit],input[type=submit],input[type=button],input[type=image]';
        for (var d=0; d<ds.length && !btn; d++){
          try { var b = ds[d].querySelector(idSels); if (b && vis(b)) btn = b; } catch(e){}
        }
        if (!btn) {
          var kws = ['登录','登陆','立即登录','登录系统','Login','Signin'];
          function norm(x){ return String(x || '').replace(/\s/g, ''); }
          for (var d2=0; d2<ds.length && !btn; d2++){
            try {
              var all = Array.prototype.slice.call(ds[d2].querySelectorAll('button,input[type=submit],input[type=button],input[type=image],a,div,span,[role=button]'));
              for (var k=0;k<all.length && !btn;k++){
                var el = all[k];
                var label = norm(el.innerText || el.value || el.getAttribute('aria-label') || el.title);
                if (!label || label.length > 12) continue;
                for (var q=0;q<kws.length;q++){ if (label === norm(kws[q]) && vis(el)) { btn = el; break; } }
              }
            } catch(e){}
          }
        }
        if (!btn) return 'R|none';
        try { btn.scrollIntoView({ block: 'center' }); } catch(e){}
        var r = btn.getBoundingClientRect();
        var cx = r.left + r.width / 2, cy = r.top + r.height / 2;
        var w = btn.ownerDocument.defaultView;
        for (var g=0; g<3 && w && w.frameElement; g++){
          try { var fr = w.frameElement.getBoundingClientRect(); cx += fr.left; cy += fr.top; } catch(e){ break; }
          try { w = w.parent; } catch(e){ break; }
        }
        var dpr = window.devicePixelRatio || 1;
        return 'R|' + Math.round(cx * dpr) + ',' + Math.round(cy * dpr);
      } catch(e){ return 'R|none'; }
    })();
""".trimIndent()

/**
 * V46：主框架加载失败的恢复卡片。
 *
 * 三条恢复路径按「代价从小到大」排：
 * 重试（同一会话再请求一次）→ 换入口（重新要一张票）→ 清会话（彻底重登）。
 * 同时把真实错误码露出来，避免用户只看到一片空白，也方便判断是不是网关的锅。
 */
@Composable
private fun WebLoadErrorCard(
    modifier: Modifier = Modifier,
    error: WebLoadError,
    failCount: Int,
    usingBackupEntry: Boolean,
    onRetry: () -> Unit,
    onSwitchEntry: () -> Unit,
    onResetSession: () -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "网页没能打开",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) { Text("关闭") }
            }
            Text(
                if (failCount >= 2) {
                    "已连续失败 $failCount 次。人多时网关会主动掐断连接，单纯重试往往无效，换入口或清除登录状态更容易恢复。"
                } else {
                    "教务网关中断了这次连接。可以先重试；仍然不行就换备用入口，它会重新取一张票。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                error.description.ifBlank { "错误码 ${error.code}" },
                style = MaterialTheme.typography.labelSmall,
                color = cs.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onRetry, shape = RoundedCornerShape(14.dp)) {
                    Text("重试")
                }
                Spacer(Modifier.width(10.dp))
                Button(
                    onClick = onSwitchEntry,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.primary,
                        contentColor = cs.onPrimary
                    )
                ) {
                    Text(if (usingBackupEntry) "回主入口" else "用备用入口")
                }
            }
            TextButton(
                onClick = onResetSession,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text("清除登录状态后重进", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * 同步模式页面探针：只在页面里读状态，不做业务请求。
 * 返回：login（有密码框） / notice（教务提示页，已尝试点「已阅读」） /
 *       academic（已进平台） / portal（网关页且有内容） / unknown。
 */
private val SYNC_PAGE_PROBE = """
(function(){
  function vis(el){
    try {
      var r = el.getBoundingClientRect();
      if (r.width < 2 || r.height < 2) return false;
      var st = getComputedStyle(el);
      return st.visibility !== 'hidden' && st.display !== 'none';
    } catch(e){ return false; }
  }
  function clickText(doc, texts){
    try {
      var all = Array.prototype.slice.call(doc.querySelectorAll('button,a,div,span,input'));
      for (var i=0;i<all.length;i++){
        var el = all[i];
        var t = String(el.innerText || el.value || '').replace(/\s/g,'');
        if (!t || t.length > 12) continue;
        for (var j=0;j<texts.length;j++){
          if (t === texts[j] && vis(el)) { try { el.click(); return true; } catch(e){} }
        }
      }
    } catch(e){}
    return false;
  }
  var docs = [];
  try { docs.push(document); } catch(e){}
  try {
    var frames = document.querySelectorAll('iframe');
    for (var k=0;k<frames.length;k++){
      try { if (frames[k].contentDocument) docs.push(frames[k].contentDocument); } catch(e){}
    }
  } catch(e){}
  var hasPwd = false, text = '', clicked = false;
  for (var d=0; d<docs.length; d++){
    try {
      var doc = docs[d];
      if (Array.prototype.slice.call(doc.querySelectorAll('input[type=password]')).filter(vis).length) hasPwd = true;
      text += ((doc.body && doc.body.innerText) || '') + '\n';
    } catch(e){}
  }
  if (/课程未通过|请点击查看详情|已阅读|学业预警|承诺书|请先阅读/.test(text)) {
    for (var d2=0; d2<docs.length && !clicked; d2++){
      clicked = clickText(docs[d2], ['已阅读','我知道了','知道了','我已知晓']);
    }
  }
  if (clicked) return 'notice';
  if (hasPwd) return 'login';
  if (/无法访问目标服务器|短暂繁忙|请稍候重试|自动重试|网页无法打开|ERR_CONNECTION|ERR_NAME_NOT_RESOLVED|ERR_TIMED_OUT|网络连接已中断/.test(text)) return 'gateway_error';
  if (/教学管理信息服务平台|学生课表|选课|考试安排|成绩查询|培养方案|我的课表/.test(text)) return 'academic';
  var href = '';
  try { href = String(location.href || ''); } catch(e){}
  if (/jw\.gdou\.edu\.cn|wfw\.gdou\.edu\.cn/.test(href) && text.replace(/\s/g,'').length > 80) return 'portal';
  return 'unknown';
})();
""".trimIndent()
