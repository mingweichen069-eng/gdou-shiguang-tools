package com.xingheyuzhuan.shiguangschedule.ui.today

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import com.xingheyuzhuan.shiguangschedule.ui.components.ToastManager
import com.xingheyuzhuan.shiguangschedule.ui.sync.SyncSession
import androidx.compose.foundation.border
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.jetbrains.compose.resources.vectorResource
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.filter_list_24px
import shiguangschedule.shared.generated.resources.refresh_24px
import shiguangschedule.shared.generated.resources.sync_alt_24px
import shiguangschedule.shared.generated.resources.arrow_drop_down_24px
import shiguangschedule.shared.generated.resources.calendar_today_24px
import com.xingheyuzhuan.shiguangschedule.tool.FileManagerCallbacks
import com.xingheyuzhuan.shiguangschedule.tool.extractPdfText
import com.xingheyuzhuan.shiguangschedule.tool.rememberFileManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 学业概览页（原「今日课程」界面）。
 *
 * v3.0：
 * - 修复三个 Tab 点击无响应（Tab 容器缺少 clickable）；
 * - 展示「具体课程学分明细」（来自选课记录 courses）；
 * - 空白 / 未匹配培养方案时提供「手动添加培养方案」入口，可粘贴文档文本或规则 JSON，
 *   由 parseCultivationPlan 解析；后期替换为后台自动下发（schema 不变，见 培养方案工具/）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScheduleScreen(
    onNavigate: (com.xingheyuzhuan.shiguangschedule.Destination) -> Unit,
    onBack: () -> Unit,
    viewModel: TodayScheduleViewModel = org.koin.compose.viewmodel.koinViewModel()
) {
    val report by viewModel.academicReport.collectAsState()
    val plan by viewModel.cultivationPlan.collectAsState()
    val activeTerm by viewModel.activeTerm.collectAsState()
    val emptyRoomReport by viewModel.emptyRoomReport.collectAsState()
    // 顶栏副标题跟随当前 Tab：空教室用自己的刷新时间，其他页用学业数据时间
    var academicTab by remember { mutableStateOf(0) }

    val todayText = Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    val emptyRoomTodayExists = emptyRoomReport?.let { r ->
        r.days.any { it.date == todayText } || r.date == todayText
    } == true

    // V57：把成绩里真实存在的学期交给排名脚本，避免抓到教务下拉里那些未来的空学期
    LaunchedEffect(report?.grades?.list) {
        RankFilterStore.importTerms = report?.grades?.list.orEmpty()
            .map { rankTermCode(it.term) }
            .filter { it.isNotBlank() && it != "全部" }
            .distinct()
            .sortedDescending()
            .take(8)
    }

    // V31：所有导入入口统一收敛到「数据同步中心」，页面内不再散落导入按钮。
    val openFullImport = {
        onNavigate(com.xingheyuzhuan.shiguangschedule.Destination.SyncCenter)
    }

    // 空教室查询：打开教务「查询空闲教室」页面并注入 gdou_emptyroom.js。
    // 把用户选定的日期一并传入，脚本据此把日期换算成周次/星期后再查询，
    // 避免"选任何日期查出来的都是当天数据"的问题。
    val openEmptyRoomQuery: (String, String) -> Unit = { date, policy ->
        // 双通道传日期 / 缓存策略：queryDate、cachePolicy 供 WebView 注入，
        // sgdate、sgpolicy 拼进 URL 供脚本从 location 兜底读取。
        val separator = if (EMPTY_ROOM_QUERY_URL.contains("?")) "&" else "?"
        val urlWithDate = EMPTY_ROOM_QUERY_URL + separator + "sgdate=" + date +
            "&sgpolicy=" + policy
        onNavigate(
            com.xingheyuzhuan.shiguangschedule.Destination.WebView(
                initialUrl = urlWithDate,
                assetJsPath = "GDOU/gdou_emptyroom.js",
                showImportBar = true,
                queryDate = date,
                cachePolicy = policy
            )
        )
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "GDOU",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold
                        )
                        // 副标题：原来这里显示「姓名 · 班级 · 学号 · 学院」，
                        // 网页个人数据读取不全只显示出「— · 学院」，改为数据更新时间。
                        UpdatedAtLine(
                            if (academicTab == 3) emptyRoomReport?.savedAt else report?.savedAt
                        )
                    }
                },
                actions = {
                    // V45：图标从 sync_alt（两个反向箭头，容易被当成「换课表」）改成顺时针 🔃，
                    // 与课表页右上角统一：顺时针刷新 = 数据导入，点击进入数据同步中心。
                    IconButton(onClick = openFullImport) {
                        Icon(
                            imageVector = vectorResource(Res.drawable.refresh_24px),
                            contentDescription = "数据导入",
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors()
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AcademicOverviewContent(
                report = report,
                plan = plan,
                activeTerm = activeTerm,
                // V57：profile 里没有学号，改用多来源兜底（排名缓存 / 登录账号）
                enrollYear = enrollYearOf(report, SyncSession.username),
                onSelectTerm = viewModel::setActiveTerm,
                onOpenImport = openFullImport,
                emptyRoomReport = emptyRoomReport,
                onOpenEmptyRoomQuery = openEmptyRoomQuery,
                // V55：排名筛选只读本地缓存，点「筛选」不再跳教务网页

                onPageChanged = { academicTab = it }
            )
        }
    }
}

/** 顶部小字：数据更新时间（无数据时不显示） */
@Composable
private fun UpdatedAtLine(savedAt: String?) {
    if (savedAt.isNullOrBlank()) return
    Text(
        text = "数据更新于 $savedAt",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline
    )
}

/** 查询空闲教室页面（gnmkdm N2155，来自首页菜单 clickMenu） */
private const val EMPTY_ROOM_QUERY_URL =
    "https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/cdjy/cdjy_cxKxcdlb.html?gnmkdm=N2155"

/** 右上角加号菜单：只保留「教务系统」纯网页入口，导入统一走刷新按钮/中间卡片 */
/** 四标签 + 横向滑动翻页 + 各页内容 */
@Composable
fun AcademicOverviewContent(
    report: AcademicReportData?,
    plan: CultivationPlan? = null,
    activeTerm: String? = null,
    enrollYear: Int? = null,
    onSelectTerm: (String) -> Unit = {},
    onOpenImport: () -> Unit = {},
    emptyRoomReport: EmptyRoomReport? = null,
    onOpenEmptyRoomQuery: (String, String) -> Unit = { _, _ -> },
    onPageChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    // 首页信息入口（V54：恢复四个 Tab）：成绩 / 考试 / 公选学分 / 空教室
    // 排名不再单独占一个 Tab，改成成绩页顶部那张蓝卡 + 右上角「筛选」（见 RankSummaryCard）
    val tabs = listOf("成绩", "考试", "公选学分", "空教室")
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val scope = rememberCoroutineScope()
    // 选中态直接由 pager 当前页驱动。
    // 旧版用「selectedTab ↔ currentPage 双向 LaunchedEffect」：点击第 3/4 个 Tab 时
    // animateScrollToPage 会经过中间页，currentPage 变化立刻触发 Effect 改写 selectedTab，
    // 从而取消正在执行的滚动协程，结果只滑到相邻页。现在点击用独立协程、高亮只读当前页。
    val selectedTab = pagerState.currentPage
    LaunchedEffect(selectedTab) { onPageChanged(selectedTab) }
    val cs = MaterialTheme.colorScheme

    Column(modifier = modifier.fillMaxSize()) {
        // V44：四个 Tab 由「文字 + 下划线」改为胶囊长条（与底部三个导航按钮一致的按钮感）。
        // Tab 行固定在 Pager 外侧，页面上下滑动/左右翻页时位置不会移动；
        // 高亮只读 pagerState.currentPage，翻页动画中不会来回闪。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEachIndexed { idx, name ->
                val selected = selectedTab == idx
                val bg by animateColorAsState(
                    targetValue = if (selected) cs.secondaryContainer else Color.Transparent,
                    label = "tabBg"
                )
                val fg by animateColorAsState(
                    targetValue = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                    label = "tabFg"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .background(bg)
                        .clickable { scope.launch { pagerState.animateScrollToPage(idx) } }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = name,
                        // V53：五个 Tab 后宽度变窄，字号收到 13sp，"公选学分" 四个字仍然放得下
                        fontSize = 13.sp,
                        maxLines = 1,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = fg
                    )
                }
            }
        }

        // 培养方案已改为开发者硬编码并随导入数据自动匹配，不再展示手动添加入口，
        // 也不在成绩/考试 Tab 显示任何培养方案要求提示。

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            pageSpacing = 0.dp
        ) { page ->
            when (tabs[page]) {
                "成绩" -> GradesTab(
                    report = report,
                    enrollYear = enrollYear,
                    onOpenImport = onOpenImport,
                    rankBoard = report?.rankBoard,
                    rankBoards = report?.rankBoards.orEmpty(),
                    selfId = report?.profile?.studentId.orEmpty()
                )
                "考试" -> ExamsTab(report, activeTerm, onSelectTerm, onOpenImport, enrollYear)
                "公选学分" -> PublicCreditsTab(report, enrollYear)
                else -> EmptyRoomTab(
                    report = emptyRoomReport,
                    onOpenEmptyRoomQuery = onOpenEmptyRoomQuery
                )
            }
        }
    }
}

/** 手动添加培养方案入口卡片 */
@Composable
private fun PlanEntryCard(
    plan: CultivationPlan?,
    isEmpty: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        ),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (plan == null) "还没有培养方案要求" else "已手动添加培养方案",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = if (plan == null) {
                        if (isEmpty) "页面暂无数据，可先粘贴培养方案文档解析出要求学分" else "导入数据后可自动匹配；也可手动添加"
                    } else {
                        buildString {
                            if (plan.major.isNotBlank()) append(plan.major)
                            if (plan.grade.isNotBlank()) append(" ${plan.grade} 级")
                            plan.totalCredits?.let { append(" · 总学分 ${fmtDouble(it, 1)}") }
                            plan.publicElective?.let { append(" · 公选 ${fmtDouble(it, 1)}") }
                            if (isEmpty) append(" · 点此修改")
                        }.ifBlank { "点此修改或清除" }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (plan == null) "添加 ›" else "修改 ›",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * 学院比对：解析文本里的学院与教务登录学院不一致时返回警告文案；
 * 任一为空、或可视为匹配（互含 / 去后缀相同）时返回空串。
 */
private fun matchCollegeWarning(text: String, profileCollege: String): String {
    if (profileCollege.isBlank() || text.isBlank()) return ""
    val plan = parseCultivationPlan(text) ?: return ""
    val planCollege = plan.college
    if (planCollege.isBlank()) return ""
    val norm = { s: String -> s.removeSuffix("学院").trim() }
    val a = norm(planCollege); val b = norm(profileCollege)
    if (a == b || a.contains(b) || b.contains(a)) return ""
    return "学院不一致：方案标注「$planCollege」，当前账号为「$profileCollege」，请确认是否选错方案。"
}

/** 手动添加 / 编辑培养方案对话框：选 PDF 或粘贴文档文本 / 规则 JSON 后解析 */
@Composable
private fun PlanEditorDialog(
    current: CultivationPlan?,
    profileCollege: String = "",
    onDismiss: () -> Unit,
    onSave: (String) -> Boolean,
    onClear: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var warn by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    val fileManager = rememberFileManager(
        FileManagerCallbacks(
            onFileImported = { bytes, fileName ->
                if (bytes != null) {
                    scope.launch {
                        val extracted = withContext(Dispatchers.IO) { extractPdfText(bytes) }
                        if (extracted.isNullOrBlank()) {
                            error = "未能从 $fileName 提取文字（可能是扫描件），请复制文字粘贴到下方。"
                        } else {
                            text = extracted
                            error = ""
                            warn = matchCollegeWarning(extracted, profileCollege)
                        }
                    }
                }
            }
        )
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动添加培养方案", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    text = "选择培养方案 PDF，或把文档文字（PDF 复制 / txt）粘贴到下方，也可直接粘贴规则 JSON。" +
                        "解析后用于公选学分进度；规则结构与后台自动下发一致。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    lineHeight = 19.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                TextButton(
                    onClick = { fileManager.importFile(listOf("pdf")) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("选择培养方案 PDF…") }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it; error = ""
                        warn = matchCollegeWarning(it, profileCollege)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    placeholder = {
                        Text(
                            "例：食品科学与工程专业人才培养方案\n总学分 171 分\n通识教育选修 7 学分\n艺术类课程最低 2 学分",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    maxLines = 10
                )
                if (error.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(error, style = MaterialTheme.typography.labelSmall, color = FailRed)
                }
                if (warn.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(warn, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                }
                if (current != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = onClear) { Text("清除已保存的方案") }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val plan = parseCultivationPlan(text)
                if (plan == null) {
                    error = "没识别出培养方案数字，请检查文本（需含「总学分 / 学分要求」等）"
                } else {
                    error = ""
                    onSave(text)
                    onDismiss()
                }
            }) { Text("解析并保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/**
 * 成绩标签页（V20，按概念稿重做，从「选择年级」开始）。
 *
 * 结构：选择年级 → 选择学期 → 学期成绩概览卡 → 课程成绩列表（可排序 / 逐条独立展开）。
 * 所有年级 / 学期均由真实导入数据派生，绝无内置示例分数；无数据显示真实空态。
 * 配色统一取 MaterialTheme.colorScheme（概览卡用 primary 作底，对齐概念稿的深色卡但随主题走）。
 */
@Composable
private fun GradesTab(
    report: AcademicReportData?,
    enrollYear: Int? = null,
    onOpenImport: () -> Unit = {},
    rankBoard: RankBoardData? = null,
    rankBoards: List<RankBoardData> = emptyList(),
    selfId: String = ""
) {
    val allGrades = report?.grades?.list.orEmpty()
    val emptyMode = allGrades.isEmpty()

    // V30：没有成绩也保留完整页面结构，只把数字归零；不再用居中大空态挡住功能。
    val book = remember(allGrades, enrollYear) {
        if (emptyMode) emptyGradeBook(enrollYear) else buildGradeBook(allGrades, enrollYear)
    }
    var selectedYear by remember { mutableStateOf(book.defaultYear) }
    var selectedTerm by remember { mutableStateOf(book.defaultTerm) }
    // 数据刷新后重新落到默认年级 / 学期
    LaunchedEffect(book.signature) {
        selectedYear = book.defaultYear
        selectedTerm = book.defaultTerm
    }
    // 切年级时自动选该年级最新有数据的学期
    LaunchedEffect(selectedYear) {
        val years = book.years.firstOrNull { it.name == selectedYear }
        if (years != null && years.terms.none { it.name == selectedTerm }) {
            selectedTerm = years.terms.firstOrNull()?.name.orEmpty()
        }
    }

    val year = book.years.firstOrNull { it.name == selectedYear }
    val term = year?.terms?.firstOrNull { it.name == selectedTerm }

    // 课程排序：默认成绩从高到低，再次点击切到从低到高
    var sortDesc by remember { mutableStateOf(true) }
    // 每条课程独立展开，key 用「年级|学期|课程名|序号」确保互不联动
    var expandedKeys by remember { mutableStateOf(setOf<String>()) }

    // 排序计算必须放在 LazyColumn 外：LazyListScope 的 content lambda 不是 @Composable，
    // 不能调用 remember / 组合函数（V19 空教室 Tab 已踩过同类坑）。
    val sortedCourses = remember(term?.courses, sortDesc) {
        val list = term?.courses.orEmpty()
        val desc = list.sortedWith(
            compareByDescending<GradeBookCourse> { it.sortScore }.thenBy { it.name }
        )
        if (sortDesc) desc else desc.reversed()
    }

    val cs = MaterialTheme.colorScheme

    // 排名筛选弹窗开关 + 本地筛选条件（只读缓存，不联网）
    var showRankFilter by remember { mutableStateOf(false) }
    var rankFilter by remember { mutableStateOf(RankFilterStore.current) }
    // 导入时按「统计范围 × 统计方式」抓了多份，这里按条件挑一份显示
    val boards = remember(rankBoards, rankBoard) {
        if (rankBoards.isNotEmpty()) rankBoards else listOfNotNull(rankBoard)
    }
    val shownBoard = remember(boards, rankFilter) { pickRankBoard(boards, rankFilter) }
    // 学期下拉：缓存里出现过的学期（导入时按「全部 + 每个单学期」各抓了一份）
    // 学年只保留「入学年 ~ 入学年+3」四届。
    // 学号从 selfId 取，取不到就用排名缓存里的行（卡片上的学号就来自那里）。
    val enrollYear = remember(selfId, boards) {
        val ids = buildList {
            add(selfId)
            boards.forEach { b -> b.rows.forEach { add(it.studentId) } }
        }
        ids.map { it.trim() }
            .firstOrNull { it.length >= 8 && it.take(4).toIntOrNull() in 2000..2100 }
            ?.take(4)
            ?.toIntOrNull()
            ?: (Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).year - 2)
    }
    val rankTermOptions = remember(boards, allGrades, report?.rankTermChoices, enrollYear) {
        buildList {
            add("全部")
            // 下拉只放「单个学期」（2024-2025-1 这种），区间由用户选起止自己拼；
            // 再按入学年过滤，避免出现十几年前或毕业后的学年
            (boards.flatMap { b -> b.termRange.split("~") } +
                report?.rankTermChoices.orEmpty() +
                allGrades.map { rankTermCode(it.term) })
                .map { it.trim() }
                .filter { it.isNotBlank() && it != "全部" && !it.contains("~") }
                .filter { term ->
                    val y = term.take(4).toIntOrNull() ?: return@filter false
                    y in enrollYear..(enrollYear + 3)
                }
                .distinct()
                .sortedDescending()
                .take(8)
                .forEach { add(it) }
        }
    }

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp, top = 8.dp,
            bottom = 88.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---------- 选择年级（大一 / 大二 / 大三 / 大四，有数据的才可选） ----------
        item(key = "year_select") {
            SectionLabel("选择年级")
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                book.allYearNames.forEach { name ->
                    val available = book.years.any { it.name == name }
                    GradePill(
                        text = name,
                        selected = name == selectedYear,
                        enabled = available,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedYear = name }
                    )
                }
            }
            // V57：拿不到入学年时明确告知（否则用户只会看到年级被顺序平移）
            if (enrollYear == null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "未识别到学号，年级按学期先后顺序推测。到数据中心导入一次「课表」或「排名」即可按真实年级显示。",
                    fontSize = 11.sp,
                    color = cs.outline
                )
            }
        }

        // ---------- 平均学分绩点排名卡（教务官方数据 · 右上角常驻筛选） ----------
        item(key = "rank_card") {
            RankSummaryCard(
                board = shownBoard,
                selfId = selfId,
                debugText = report?.rankDebugText,
                onFilterClick = { showRankFilter = true }
            )
        }

        // ---------- 选择学期（第一 / 第二 / 短学期，按该年级实际有数据的显示） ----------
        item(key = "term_select") {
            SectionLabel("选择学期")
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GradeBookTermNames.forEach { name ->
                    val available = year?.terms?.any { it.name == name } == true
                    GradePill(
                        text = name,
                        selected = name == selectedTerm,
                        enabled = available,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedTerm = name }
                    )
                }
            }
        }

        if (term == null) {
            item(key = "term_empty") {
                EmptyTabView(
                    title = "该学期暂无成绩",
                    hint = "切换年级或学期查看，或导入教务系统成绩数据"
                )
            }
        } else {
            // ---------- 课程成绩标题 + 排序切换 ----------
            // V53：按反馈去掉「学期成绩概览」卡（获得学分 / 平均成绩 / 平均绩点）。
            // 官方绩点与名次统一在「排名」页展示，避免本地自算口径和教务打架。
            item(key = "course_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "课程成绩",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { sortDesc = !sortDesc }) {
                        Text(
                            text = if (sortDesc) "⇅ 成绩从高到低" else "⇅ 成绩从低到高",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary
                        )
                    }
                }
            }

            // ---------- 课程列表（逐条独立展开） ----------
            sortedCourses.forEachIndexed { idx, course ->
                val ck = term.name + "|" + course.name + "|" + idx
                item(key = "course_" + ck) {
                    GradeBookCourseCard(
                        course = course,
                        expanded = expandedKeys.contains(ck),
                        onToggle = {
                            expandedKeys = if (expandedKeys.contains(ck)) expandedKeys - ck else expandedKeys + ck
                        }
                    )
                }
            }

            if (emptyMode) {
                item(key = "empty_import") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "数据为空，请点击右上角导入",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.outline
                        )
                    }
                }
            }
        }
    }

    if (showRankFilter) {
        RankFilterDialog(
            initial = rankFilter,
            available = boards,
            termOptions = rankTermOptions,
            onDismiss = { showRankFilter = false },
            onConfirm = { filter ->
                showRankFilter = false
                // 只切本地缓存，不联网、不跳转
                rankFilter = filter
                RankFilterStore.current = filter
            }
        )
    }
}

// ==================== V54：成绩页顶部「平均学分绩点排名」卡 + 筛选弹窗 ====================

/**
 * 成绩页顶部的排名卡。
 *
 * 数据只读 `rankBoard`（教务排名页原样搬回来的表），App 不做二次计算 ——
 * 这版开始 GPA 的唯一来源就是教务，官方给 2.43 就显示 2.43。
 * 没有缓存就明确写「无数据」，不再像旧版那样本地估一个数字出来。
 * 右上角常驻「筛选」，点开是教务那套条件（统计范围 / 学年学期 / 课程范围 / 统计方式）。
 */
@Composable
private fun RankSummaryCard(
    board: RankBoardData?,
    selfId: String,
    debugText: String? = null,
    onFilterClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    // 排名同步失败时教务页面留下的诊断文本，空态下给一个小入口查看 / 复制
    var showDebug by remember { mutableStateOf(false) }
    val rows = board?.rows.orEmpty()
    // 只认「绩点是数字」的行：早期缓存误把表头当数据行存了进来
    // （平均学分绩点 / 名次 / 学号 …），这里直接过滤掉，旧缓存也不会再显示占位文字。
    val validRows = rows.filter { it.gpa.trim().toDoubleOrNull() != null }
    // 优先找本人那一行（缓存里整班都在，第一行不一定是自己）；
    // 有学号但整张表里找不到自己时宁可显示「无数据」，也不拿别人的绩点冒充。
    val me = if (selfId.isNotBlank()) {
        validRows.firstOrNull { it.studentId.trim() == selfId.trim() }
    } else {
        validRows.firstOrNull()
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cs.primary)
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 15.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = "平均学分绩点排名",
                    fontSize = 12.sp,
                    color = cs.onPrimary.copy(alpha = 0.75f),
                    modifier = Modifier.weight(1f)
                )
                // 常驻筛选按钮
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.onPrimary.copy(alpha = 0.16f))
                        .clickable { onFilterClick() }
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = vectorResource(Res.drawable.filter_list_24px),
                        contentDescription = "筛选",
                        modifier = Modifier.size(14.dp),
                        tint = cs.onPrimary
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("筛选", fontSize = 11.sp, color = cs.onPrimary)
                }
            }

            Spacer(Modifier.height(4.dp))

            if (me == null || me.gpa.isBlank()) {
                // ---------- 空态 ----------
                Text(
                    text = "无数据",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = cs.onPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "点右上角「筛选」按条件查询本地缓存的绩点与名次；" +
                        "还没有缓存时，到「数据同步中心」勾选平均学分绩点排名更新一次。",
                    fontSize = 11.sp,
                    color = cs.onPrimary.copy(alpha = 0.75f),
                    lineHeight = 16.sp
                )
                if (!debugText.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "诊断",
                        fontSize = 11.sp,
                        color = cs.onPrimary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(cs.onPrimary.copy(alpha = 0.18f))
                            .clickable { showDebug = true }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            } else {
                // ---------- 有数据 ----------
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = me.gpa,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = cs.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    val mode = board?.statMode.orEmpty()
                    if (mode.isNotBlank()) {
                        Text(
                            text = "${mode}统计",
                            fontSize = 10.sp,
                            color = cs.onPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(cs.onPrimary.copy(alpha = 0.18f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                // 名次和统计范围合并成一行：「年级 182 名 / 班级 12 名」，跟上面的绩点一样加粗
                run {
                    // 名次必须是数字；4 位且以 20 开头的是年级（2024）误填，按「—」处理
                    val rankText = me.rank.trim().takeIf {
                        it.toIntOrNull() != null && !(it.length == 4 && it.startsWith("20"))
                    } ?: "—"
                    val scopeText = board?.scope.orEmpty()
                    val prefix = if (scopeText.contains("班级")) "班级" else "年级"
                    Text(
                        text = if (rankText == "—") "名次 —" else "${prefix}${rankText}名",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = cs.onPrimary
                    )
                }

                // 教务页面上实际生效的条件（学年学期按 2029-2030-1 写法显示），
                // 用来核对筛选是不是真的带进去了，而不是被页面默默回落成「全部」
                val cond = listOf(
                    board?.scope.orEmpty(),
                    board?.termRange.orEmpty(),
                    board?.courseScope.orEmpty(),
                    board?.statMode.orEmpty()
                ).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                if (cond.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = cond,
                        fontSize = 10.sp,
                        color = cs.onPrimary.copy(alpha = 0.72f)
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                        .height(1.dp)
                        .background(cs.onPrimary.copy(alpha = 0.16f))
                )

                val who = run {
                    val firstLine = listOf(me.name, me.major, me.className)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    if (firstLine.isNotBlank()) {
                        firstLine
                    } else {
                        listOf(me.name, me.grade, me.college)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                    }
                }
                if (who.isNotBlank()) {
                    Text(who, fontSize = 11.sp, color = cs.onPrimary.copy(alpha = 0.85f))
                }
                Text(
                    text = "学号 ${me.studentId}",
                    fontSize = 11.sp,
                    color = cs.onPrimary.copy(alpha = 0.72f)
                )
                val savedAt = board?.savedAt.orEmpty()
                if (savedAt.isNotBlank()) {
                    Text(
                        text = "数据更新于 $savedAt",
                        fontSize = 10.sp,
                        color = cs.onPrimary.copy(alpha = 0.6f),
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }

    // 诊断浮层：长按文字可全选复制（内容含学号，仅本地展示，不上传）
    if (showDebug && !debugText.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { showDebug = false },
            title = { Text("排名查询诊断") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        "长按下面的文字 → 全选 → 复制，发给开发者即可定位。",
                        fontSize = 11.sp,
                        color = cs.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text(text = debugText, fontSize = 10.sp, lineHeight = 15.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDebug = false }) { Text("关闭") }
            }
        )
    }
}

/**
 * 筛选弹窗：条件项照教务排名页（p3）来，容器照同步中心的选择框（p2）来。
 *
 * 条件不会在本地过滤 —— 点「查询排名」后会带着这些值打开教务页，
 * 由脚本把页面调成同样条件再查一次，所以结果跟教务网页完全一致。
 */
/**
 * 按筛选条件挑一份本地缓存。
 *
 * 导入时按「统计范围 × 统计方式」抓了多份，这里纯查找：
 * 先精确命中（范围 + 统计方式），再退化到只对范围，最后取第一份。
 * 找不到就返回 null —— 卡片会显示「无数据」，绝不再联网。
 */
/** 学期区间的归一 key：起止排序、任一端是「全部」就视为全部学年 */
private fun rankTermKey(filter: RankFilter): String {
    if (filter.startTerm == "全部" || filter.endTerm == "全部") return "全部"
    val a = filter.startTerm.trim()
    val b = filter.endTerm.trim()
    val sorted = listOf(a, b).sorted()
    return if (sorted[0] == sorted[1]) sorted[0] else "${sorted[0]} ~ ${sorted[1]}"
}

/** 从「2024-2025-1」里取学年起始年，用于同一年内的宽松匹配 */
private fun rankYearOf(term: String): String =
    Regex("(20\\d{2})").find(term)?.groupValues?.get(1).orEmpty()

private fun pickRankBoard(boards: List<RankBoardData>, filter: RankFilter): RankBoardData? {
    if (boards.isEmpty()) return null
    val termKey = rankTermKey(filter)
    val courseKey = RankFilter.MAIN_COURSE

    // 1) 四维全中
    boards.firstOrNull {
        it.scope.trim() == filter.scope.trim() && it.statMode.trim() == filter.statMode.trim() &&
            it.termRange.trim() == termKey && it.courseScope.trim() == courseKey
    }?.let { return it }
    // 2) 学期 + 范围 + 方式（课程范围可能有差异）
    // 兜底只到这一层为止：再往下就会出现「选了 A 区间却显示 B 区间数字」的情况，
    // 宁可显示「无数据」，也不给一个口径不对的分数。
    boards.firstOrNull {
        it.scope.trim() == filter.scope.trim() && it.statMode.trim() == filter.statMode.trim() &&
            it.termRange.trim() == termKey
    }?.let { return it }
    return null
}

/** 严格匹配：四个维度全对上才算「有缓存」（弹窗里判断能不能应用） */
private fun findExactRankBoard(boards: List<RankBoardData>, filter: RankFilter): RankBoardData? {
    val termKey = rankTermKey(filter)
    val courseKey = RankFilter.MAIN_COURSE
    return boards.firstOrNull {
        it.scope.trim() == filter.scope.trim() && it.statMode.trim() == filter.statMode.trim() &&
            it.termRange.trim() == termKey && it.courseScope.trim() == courseKey
    }
}

/**
 * 排名筛选弹窗（V56）。
 *
 * 纯本地筛选：点「查询」只是从导入时抓好的缓存里换一份数据，不打开教务网页、不触发同步，
 * 跟空教室页的筛选行为一致 —— 选完立刻就能看到结果。
 * 课程范围固定「只含主修」（教务这个排名页本身不含第二专业成绩），所以弹窗里不再有这一项。
 */
@Composable
private fun RankFilterDialog(
    initial: RankFilter,
    available: List<RankBoardData>,
    termOptions: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (RankFilter) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var scope by remember { mutableStateOf(initial.scope) }
    var startTerm by remember { mutableStateOf(initial.startTerm) }
    var endTerm by remember { mutableStateOf(initial.endTerm) }
    var statMode by remember { mutableStateOf(initial.statMode) }

    val filter = RankFilter(
        scope = scope,
        startTerm = startTerm,
        endTerm = endTerm,
        // 教务这个页面只统计主修，课程范围不再是可选项
        courseScopes = setOf(RankFilter.MAIN_COURSE),
        statMode = statMode
    )
    val exact = remember(available, filter) { findExactRankBoard(available, filter) }
    // 缺哪一维就说哪一维，别让用户猜「没缓存」是什么意思
    val missReason = remember(available, filter) {
        if (exact != null) {
            ""
        } else {
            val termKey = rankTermKey(filter)
            val sameScope = available.filter { it.scope.trim() == filter.scope.trim() }
            when {
                available.isEmpty() ->
                    "本地还一份排名缓存都没有：到「数据同步中心」同步一次排名。"
                sameScope.isEmpty() ->
                    "「${filter.scope}」这个统计范围没抓到过，重新同步一次排名即可。"
                sameScope.none { it.statMode.trim() == filter.statMode.trim() } ->
                    "「${filter.statMode}」这种统计方式没抓到过，重新同步一次排名即可。"
                else ->
                    "「$termKey」这个学年区间没抓到：同步一次排名会把任意起止的组合都补齐。"
            }
        }
    }

    val cachedScopes = remember(available) { available.map { it.scope.trim() }.toSet() }
    val cachedModes = remember(available) { available.map { it.statMode.trim() }.toSet() }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = cs.surface,
            tonalElevation = 3.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "查询条件",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface
                        )
                        Text(
                            "本页面不包含第二专业成绩（只含主修）",
                            fontSize = 11.sp,
                            color = cs.outline
                        )
                    }
                    Text(
                        text = "取消",
                        fontSize = 13.sp,
                        color = cs.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onDismiss() }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }

                Spacer(Modifier.height(12.dp))

                // ---------- 统计范围 ----------
                RankFilterSection(title = "统计范围") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RankFilter.SCOPE_OPTIONS.forEach { option ->
                            RankSegmentItem(
                                text = if (cachedScopes.contains(option)) option else "$option（未缓存）",
                                selected = scope == option,
                                modifier = Modifier.weight(1f),
                                onClick = { scope = option }
                            )
                        }
                    }
                }

                // ---------- 起始 / 终止学年学期 ----------
                RankFilterSection(title = "学年学期") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("起始学年学期", fontSize = 10.sp, color = cs.outline)
                            Spacer(Modifier.height(3.dp))
                            TermPickerBox(
                                value = startTerm,
                                options = termOptions,
                                onSelect = { picked -> startTerm = picked }
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("终止学年学期", fontSize = 10.sp, color = cs.outline)
                            Spacer(Modifier.height(3.dp))
                            TermPickerBox(
                                value = endTerm,
                                options = termOptions,
                                onSelect = { picked -> endTerm = picked }
                            )
                        }
                    }
                }

                // 课程范围固定「只含主修」，不再提供选项（教务这个页面本身不含第二专业成绩）

                // ---------- 成绩统计方式 ----------
                RankFilterSection(title = "成绩统计方式") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RankFilter.STAT_OPTIONS.forEach { option ->
                            RankChipItem(
                                text = if (cachedModes.contains(option)) option else "$option？",
                                selected = statMode == option,
                                modifier = Modifier.weight(1f),
                                onClick = { statMode = option }
                            )
                        }
                    }
                }

                // 统计方式下面直接就是「查询」；只在没缓存时说一行原因（不进任何卡片）
                if (exact == null && missReason.isNotBlank()) {
                    Text(
                        missReason,
                        fontSize = 11.sp,
                        color = cs.error,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp)
                    )
                }

                Spacer(Modifier.height(4.dp))

                Button(
                    onClick = { onConfirm(filter) },
                    enabled = exact != null,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("查询", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 弹窗里的一块条件区：浅色底 + 小标题 */
@Composable
private fun RankFilterSection(title: String, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.45f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

/** 分段选择（年级专业 / 班级） */
@Composable
private fun RankSegmentItem(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) cs.primary else cs.surface)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) cs.onPrimary else cs.onSurfaceVariant
        )
    }
}

/** 条件小胶囊（课程范围 / 统计方式） */
@Composable
private fun RankChipItem(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) cs.primary else cs.surface)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            maxLines = 1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) cs.onPrimary else cs.onSurfaceVariant
        )
    }
}

/** 学年学期下拉框（选项来自已导入成绩里出现过的学期，外加「全部」） */
@Composable
private fun TermPickerBox(
    value: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(cs.surface)
                .border(1.dp, cs.outlineVariant, RoundedCornerShape(6.dp))
                .clickable { expanded = true }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                fontSize = 12.sp,
                color = cs.onSurface,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            Text("▾", fontSize = 10.sp, color = cs.outline)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option, fontSize = 13.sp) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

/** V30：无成绩时也展示同一套结构，统计全部为 0 */
private fun emptyGradeBook(enrollYear: Int?): GradeBook {    val names = listOf("大一", "大二", "大三", "大四")
    val years = names.map { year ->
        GradeBookYear(
            name = year,
            terms = GradeBookTermNames.map { term ->
                GradeBookTerm(
                    name = term,
                    year = year,
                    average = 0.0,
                    gpa = 0.0,
                    credits = 0.0,
                    courses = emptyList()
                )
            }
        )
    }
    val currentYear = Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault()).year
    val idx = enrollYear?.let { (currentYear - it + 1).coerceIn(1, 4) } ?: 1
    return GradeBook(
        years = years,
        allYearNames = names,
        defaultYear = names[idx - 1],
        defaultTerm = "第一学期",
        signature = "empty"
    )
}

/** 区块小标题（选择年级 / 选择学期） */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

/** 年级 / 学期选择胶囊：选中态填充 primary，禁用态灰显 */
@Composable
private fun GradePill(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val container = when {
        !enabled -> cs.surfaceVariant.copy(alpha = 0.35f)
        selected -> cs.primary
        else -> cs.surfaceVariant.copy(alpha = 0.7f)
    }
    val content = when {
        !enabled -> cs.outline.copy(alpha = 0.6f)
        selected -> cs.onPrimary
        else -> cs.onSurface
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = content,
        modifier = modifier
            .height(48.dp)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

/** 概念稿课程卡：课程名 + 类别标签 + 学分 + 分数 + 圆形展开钮 + 底部成绩进度条 */
@Composable
private fun GradeBookCourseCard(
    course: GradeBookCourse,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceVariant.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = course.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = cs.primaryContainer.copy(alpha = 0.7f),
                            contentColor = cs.onPrimaryContainer
                        ) {
                            Text(
                                text = course.category.ifBlank { "课程" },
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = fmtDouble(course.credit, 1) + " 学分",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant
                        )
                    }
                }

                // 中间圆形展开钮（概念稿样式）
                Surface(
                    shape = CircleShape,
                    color = cs.surface,
                    contentColor = cs.primary,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggle)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = vectorResource(Res.drawable.arrow_drop_down_24px),
                            contentDescription = if (expanded) "收起课程详情" else "展开课程详情",
                            modifier = Modifier.size(22.dp).rotate(if (expanded) 180f else 0f)
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = course.score.ifBlank { "—" },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (course.passed) cs.primary else FailRed
                    )
                    Text(text = "成绩", style = MaterialTheme.typography.labelSmall, color = cs.outline)
                }
            }

            // 底部成绩进度条（按分数比例，主题色）
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(cs.outline.copy(alpha = 0.2f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(course.progress.coerceIn(0f, 1f))
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (course.passed) cs.primary else FailRed)
                )
            }

            // 展开详情：绩点 / 状态（逐条独立，与其他课程无关）
            if (expanded) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        text = "绩点 " + fmtDouble(course.gradePoint, 2),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant
                    )
                    Text(
                        text = if (course.score.isBlank()) "未修读" else if (course.passed) "已通过" else "未通过",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (course.passed) cs.primary else FailRed
                    )
                }
            }
        }
    }
}

/**
 * 学期匹配：未选（key 空）视为全部；优先按 xn/xq 精确匹配，缺字段时按学期文本兜底。
 */
private fun termMatches(
    activeTerm: String?,
    terms: List<TermOption>,
    xn: String,
    xq: String,
    termLabel: String
): Boolean {
    if (activeTerm.isNullOrBlank()) return true
    val opt = terms.firstOrNull { "${it.xn}|${it.xqm}" == activeTerm } ?: return true
    if (xn.isNotBlank() && xq.isNotBlank()) {
        return xn == opt.xn && xq == opt.xqm
    }
    if (opt.xn.isNotBlank() && termLabel.isNotBlank()) {
        return termLabel.contains(opt.xn)
    }
    return true
}

/** 学期切换下拉 */
@Composable
private fun TermSelector(
    terms: List<TermOption>,
    activeTerm: String?,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val current = activeTerm?.let { key -> terms.firstOrNull { "${it.xn}|${it.xqm}" == key } }
        ?: terms.firstOrNull()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("学期", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
        Spacer(modifier = Modifier.width(10.dp))
        Box {
            TextButton(onClick = { expanded = true }) {
                Text(current?.label.orEmpty().ifBlank { "全部学期" })
            }
            androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                terms.forEach { t ->
                    val key = "${t.xn}|${t.xqm}"
                    DropdownMenuItem(
                        text = { Text(t.label) },
                        onClick = { onSelect(key); expanded = false }
                    )
                }
            }
        }
    }
}

/**
 * 空教室标签页（V18，替换原「课程」Tab）。
 *
 * 布局对齐参考设计：查询日期 → 选择教学楼（三选一）→ 当前楼标题 + 状态徽章 +
 * 五个时间段卡片（时段名 / 时间 / 空闲数 / 查看教室 / 进度条）。
 * 配色全部取自 MaterialTheme.colorScheme，跟随软件主题与深浅色，不写死绿色。
 */
/** 一次批量导入形成的缓存时间段（center 为导入时选的日期） */
private data class EmptyRoomCacheWindow(
    val center: String,
    val start: String,
    val end: String,
    val hasToday: Boolean
)

/** 旧版缓存没有 batchCenter 时，用区间起点 +7 天反推一个中心 */
private fun EmptyRoomCacheWindow.centerDate(): LocalDate =
    if (center == "__legacy__") LocalDate.parse(start).plus(DatePeriod(days = 7))
    else LocalDate.parse(center)

/**
 * V29：新导入的 ±7 天区间若与已缓存区间重叠，把中心顺延/前移到相邻的 15 天中点。
 * 例：已缓存 12/01–12/15，选 12/16 → 新区间会与 12/01–12/15 重叠，改为以 12/23 为中心，
 * 新区间 12/16–12/30，既不重叠，也仍然包含用户想看的 12/16。
 */
private fun normalizeEmptyRoomCenter(
    date: LocalDate,
    windows: List<EmptyRoomCacheWindow>
): LocalDate {
    var center = date
    repeat(windows.size + 2) {
        val start = center.plus(DatePeriod(days = -7))
        val end = center.plus(DatePeriod(days = 7))
        val overlaps = windows.filter {
            start <= LocalDate.parse(it.end) && end >= LocalDate.parse(it.start)
        }
        if (overlaps.isEmpty()) return center
        val first = overlaps.minByOrNull { LocalDate.parse(it.start) } ?: return center
        val last = overlaps.maxByOrNull { LocalDate.parse(it.end) } ?: return center
        center = if (center <= first.centerDate()) {
            LocalDate.parse(first.start).plus(DatePeriod(days = -8))
        } else {
            LocalDate.parse(last.end).plus(DatePeriod(days = 8))
        }
    }
    return center
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmptyRoomTab(
    report: EmptyRoomReport?,
    onOpenEmptyRoomQuery: (String, String) -> Unit = { _, _ -> }
) {
    val cs = MaterialTheme.colorScheme
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

    // V19：彻底移除预览数据兜底。没有真实查询结果时显示空态，
    // 绝不展示虚假的空闲教室数字，避免误导。
    val reportData = report?.takeIf { it.days.isNotEmpty() || it.buildings.isNotEmpty() }

    var selectedBuilding by remember { mutableStateOf("zhonghai") }
    var selectedDate by remember { mutableStateOf(today) }
    var showDatePicker by remember { mutableStateOf(false) }
    var expandedSlots by remember { mutableStateOf(setOf<String>()) }
    val listState = rememberLazyListState()

    // V28：一次登录导入多天，切换日期时直接读缓存；旧版单日期报告也能兼容。
    val selectedDateText = selectedDate.toString()
    val dayData: EmptyRoomDay? = reportData?.days?.firstOrNull { it.date == selectedDateText }
        ?: reportData?.takeIf { it.date == selectedDateText && it.buildings.isNotEmpty() }?.let {
            EmptyRoomDay(date = it.date, weekInfo = it.weekInfo, buildings = it.buildings)
        }
    val todayText = today.toString()
    val cacheWindows = remember(reportData, todayText) {
        val days = reportData?.days.orEmpty()
        if (days.isEmpty()) {
            emptyList()
        } else {
            days.groupBy { it.batchCenter.ifBlank { "__legacy__" } }
                .map { (center, list) ->
                    EmptyRoomCacheWindow(
                        center = center,
                        start = list.minOf { it.date },
                        end = list.maxOf { it.date },
                        hasToday = list.any { it.date == todayText }
                    )
                }
                .sortedBy { it.start }
        }
    }
    var showCacheLimitDialog by remember { mutableStateOf(false) }
    var pendingQueryDate by remember { mutableStateOf<String?>(null) }
    var pendingOriginalDate by remember { mutableStateOf<String?>(null) }
    var pendingDeleteCenter by remember { mutableStateOf<String?>(null) }

    // 无数据时仍展示固定的三栋楼选择卡（slots 为空），保证界面可操作
    val building = dayData?.buildings?.firstOrNull { it.key == selectedBuilding }
        ?: dayData?.buildings?.firstOrNull()
        ?: EMPTY_ROOM_BUILDINGS.first()

    // p1 样式日历弹窗：年份 + 月日周几标题、日历网格、取消 / 确定。
    // 配色取 MaterialTheme，跟随软件主题，不写死绿色。
    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = selectedDate.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { ms ->
                        selectedDate = Instant.fromEpochMilliseconds(ms)
                            .toLocalDateTime(TimeZone.UTC).date
                        expandedSlots = emptySet()
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(
                state = datePickerState,
                showModeToggle = false
            )
        }
    }

    // V29：点刷新时先处理区间重叠，再检查缓存时间段数量。
    // - 所选日期已在某段内：刷新原段（用该段中心），避免产生重叠碎片；
    // - 所选日期在段外但与某段 ±7 天重叠：中心顺延/前移到相邻中点；
    // - 已满两个且需要新增第三段：弹窗让用户删除旧段或保留新增。
    val requestRefresh: () -> Unit = {
        val coveredWindow = cacheWindows.firstOrNull {
            selectedDateText >= it.start && selectedDateText <= it.end
        }
        val importCenter = coveredWindow?.centerDate()
            ?: normalizeEmptyRoomCenter(selectedDate, cacheWindows)
        val importText = importCenter.toString()
        if (importText != selectedDateText) {
            ToastManager.show(
                "与已缓存时间段重叠，本次按 $importText 为中心导入（仍包含 $selectedDateText）"
            )
        }
        if (reportData != null && cacheWindows.size >= 2 && coveredWindow == null) {
            pendingOriginalDate = selectedDateText
            pendingQueryDate = importText
            pendingDeleteCenter = cacheWindows.firstOrNull { !it.hasToday }?.center
            showCacheLimitDialog = true
        } else {
            onOpenEmptyRoomQuery(importText, "auto")
        }
    }

    if (showCacheLimitDialog) {
        val deletable = cacheWindows.filter { !it.hasToday }
        val windowText = cacheWindows.joinToString("、") { "${it.start} — ${it.end}" }
        AlertDialog(
            onDismissRequest = { showCacheLimitDialog = false },
            title = { Text("缓存时间段已满") },
            text = {
                Column {
                    val original = pendingOriginalDate
                    val center = pendingQueryDate
                    if (original != null && center != null && original != center) {
                        Text(
                            "所选 $original 与已缓存区间重叠，本次改为以 $center 为中心导入" +
                                "（新区间 15 天，仍包含 $original）。"
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    Text(
                        "当前已缓存 ${cacheWindows.size} 个时间段：$windowText。" +
                            "再导入 ${pendingQueryDate ?: ""} 前后 7 天会超过两个。"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("选择要删除的旧时间段：", fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(4.dp))
                    deletable.forEach { w ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { pendingDeleteCenter = w.center }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = pendingDeleteCenter == w.center,
                                onClick = { pendingDeleteCenter = w.center }
                            )
                            Text("${w.start} — ${w.end}")
                        }
                    }
                    if (deletable.isEmpty()) {
                        Text(
                            "没有可删除的时间段（今天所在时间段受保护）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (cacheWindows.any { it.hasToday }) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "今天 $todayText 所在的时间段会优先保留，不在此处删除。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = pendingDeleteCenter != null,
                    onClick = {
                        val date = pendingQueryDate
                        val center = pendingDeleteCenter
                        if (date != null && center != null) {
                            showCacheLimitDialog = false
                            onOpenEmptyRoomQuery(date, "drop:$center")
                        }
                    }
                ) { Text("删除并导入") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val date = pendingQueryDate
                        if (date != null) {
                            showCacheLimitDialog = false
                            onOpenEmptyRoomQuery(date, "keepAll")
                        }
                    }) { Text("保留并新增") }
                    TextButton(onClick = { showCacheLimitDialog = false }) { Text("取消") }
                }
            }
        )
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp, top = 8.dp,
            bottom = 88.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---------- 查询日期（点开 Material 日历弹窗） ----------
        item(key = "date") {
            Column {
                Text(
                    text = "查询日期",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.outline,
                    modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.surfaceVariant.copy(alpha = 0.5f))
                        .clickable { showDatePicker = true }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = vectorResource(Res.drawable.calendar_today_24px),
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = shortYmdDate(selectedDate),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = vectorResource(Res.drawable.arrow_drop_down_24px),
                        contentDescription = "选择日期",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        // ---------- 选择教学楼 ----------
        item(key = "buildings") {
            Column {
                Text(
                    text = "选择教学楼",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    modifier = Modifier.padding(start = 2.dp, bottom = 12.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    EMPTY_ROOM_BUILDINGS.forEach { b ->
                        val selected = b.key == building.key
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    if (selected) cs.primary else cs.surfaceVariant.copy(alpha = 0.55f)
                                )
                                .clickable {
                                    selectedBuilding = b.key
                                    expandedSlots = emptySet()
                                }
                                .padding(vertical = 14.dp)
                        ) {
                            BuildingSketchIcon(
                                tint = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                                modifier = Modifier.size(30.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = b.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) cs.onPrimary else cs.onSurface
                            )
                        }
                    }
                }
            }
        }

        // ---------- 分隔线 ----------
        item(key = "divider") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(cs.outlineVariant.copy(alpha = 0.6f))
            )
        }

        // ---------- 当前楼标题 ----------
        item(key = "header") {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = building.name,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    // V44：去掉右上角「刷新数据」按钮，空教室数据统一从「数据导入 / 数据同步中心」同步
                }
                if (reportData == null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "数据为空，请点击右上角导入",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.outline
                    )
                }
                if (reportData != null && dayData == null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "所选 $selectedDateText 不在已缓存范围，重新同步会导入该日期前后 7 天",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.error
                    )
                }
            }
        }

        // ---------- 各时间段卡片（各自独立展开） ----------
        if (dayData != null) {
            building.slots.forEach { slot ->
                item(key = "slot_" + building.key + "_" + slot.key) {
                    EmptyRoomSlotCard(
                        slot = slot,
                        expanded = expandedSlots.contains(building.key + "_" + slot.key),
                        onToggle = {
                            val k = building.key + "_" + slot.key
                            expandedSlots = if (expandedSlots.contains(k)) {
                                expandedSlots - k
                            } else {
                                expandedSlots + k
                            }
                        }
                    )
                }
            }
        }
    }
}

/** 单个时间段卡片：时段名 / 时间 / 空闲数 / 查看教室 / 进度条 */
@Composable
private fun EmptyRoomSlotCard(
    slot: EmptyRoomSlot,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val fraction = if (slot.totalCount > 0) {
        (slot.freeCount.toFloat() / slot.totalCount.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = slot.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface
                    )
                    // V30：去掉「早八」下方的时间段小字，只保留时段名与空闲数
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = slot.freeCount.toString(),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = cs.primary
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "间空闲",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.clickable(onClick = onToggle),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (expanded) "收起教室" else "查看教室",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant
                        )
                        Icon(
                            imageVector = vectorResource(Res.drawable.arrow_drop_down_24px),
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(cs.surfaceVariant)
            ) {
                if (fraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(cs.primary)
                    )
                }
            }
            if (expanded) {
                Spacer(modifier = Modifier.height(14.dp))
                if (slot.rooms.isEmpty()) {
                    Text(
                        text = "该时段暂无空闲教室",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.outline
                    )
                } else {
                    // 两列网格排布，利用右侧空白；每行两间教室
                    val rows = slot.rooms.chunked(2)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        rows.forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { room ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = cs.primaryContainer.copy(alpha = 0.45f),
                                        contentColor = cs.onPrimaryContainer,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = room,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 日期显示格式 YY/MM/DD（年份在前，如「26/12/08」） */
private fun shortYmdDate(d: LocalDate): String {
    fun p(v: Int) = v.toString().padStart(2, '0')
    return "${p(d.year % 100)}/${p(d.monthNumber)}/${p(d.dayOfMonth)}"
}

/**
 * 教学楼简笔画图标：一根旗杆的教学楼轮廓（阶梯屋顶 + 窗格 + 门）。
 * 用 Canvas 以线条描边绘制，颜色取 tint，跟随主题，替代原学士帽图标。
 */
@Composable
private fun BuildingSketchIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.055f).coerceAtLeast(1.4f)
        // 楼体（下方矩形）
        val bodyTop = h * 0.42f
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.16f, bodyTop),
            size = Size(w * 0.68f, h * 0.46f),
            style = Stroke(width = stroke)
        )
        // 阶梯屋顶：中间高、两侧低的折线
        val roof = Path().apply {
            moveTo(w * 0.10f, bodyTop)
            lineTo(w * 0.28f, h * 0.30f)
            lineTo(w * 0.72f, h * 0.30f)
            lineTo(w * 0.90f, bodyTop)
        }
        drawPath(roof, color = tint, style = Stroke(width = stroke))
        // 旗杆
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.30f),
            end = Offset(w * 0.50f, h * 0.12f),
            strokeWidth = stroke
        )
        // 小旗
        val flag = Path().apply {
            moveTo(w * 0.50f, h * 0.12f)
            lineTo(w * 0.68f, h * 0.17f)
            lineTo(w * 0.50f, h * 0.22f)
            close()
        }
        drawPath(flag, color = tint)
        // 两扇窗
        val winW = w * 0.13f
        val winH = h * 0.13f
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.26f, h * 0.52f),
            size = Size(winW, winH),
            style = Stroke(width = stroke * 0.8f)
        )
        drawRect(
            color = tint,
            topLeft = Offset(w * 0.61f, h * 0.52f),
            size = Size(winW, winH),
            style = Stroke(width = stroke * 0.8f)
        )
        // 门
        drawLine(
            color = tint,
            start = Offset(w * 0.44f, h * 0.88f),
            end = Offset(w * 0.44f, h * 0.70f),
            strokeWidth = stroke
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.56f, h * 0.88f),
            end = Offset(w * 0.56f, h * 0.70f),
            strokeWidth = stroke
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.44f, h * 0.70f),
            end = Offset(w * 0.56f, h * 0.70f),
            strokeWidth = stroke
        )
    }
}

private fun weekdayCn(d: LocalDate): String = when (d.dayOfWeek.isoDayNumber) {
    1 -> "周一"; 2 -> "周二"; 3 -> "周三"; 4 -> "周四"
    5 -> "周五"; 6 -> "周六"; 7 -> "周日"
    else -> ""
}

// ==================== 成绩概念稿（V20）数据模型 ====================
// 数据源仍为适配脚本保存的 AcademicReportData.grades.list（GradeItem），
// 这里只做内存派生，得到「年级 → 学期 → 课程」三级结构，供概念稿 UI 直接消费。

/** 年级 / 学期选择器固定展示的学期项 */
private val GradeBookTermNames = listOf("第一学期", "第二学期", "短学期")

/** 概念稿课程卡：单条成绩 */
private data class GradeBookCourse(
    val name: String,
    val category: String,
    val credit: Double,
    val score: String,
    val gradePoint: Double,
    val passed: Boolean,
    /** 排序 / 进度条用的数值分（等级制已折算） */
    val sortScore: Double,
    /** 进度条比例 0..1 */
    val progress: Float
)

/** 概念稿学期：一个年级下的一个学期 */
private data class GradeBookTerm(
    val name: String,
    val year: String,
    val average: Double,
    val gpa: Double,
    val credits: Double,
    val courses: List<GradeBookCourse>
)

/** 概念稿年级 */
private data class GradeBookYear(
    val name: String,
    val terms: List<GradeBookTerm>
)

/** 概念稿整本成绩册 */
private data class GradeBook(
    val years: List<GradeBookYear>,
    val allYearNames: List<String>,
    val defaultYear: String,
    val defaultTerm: String,
    /** 数据指纹，变化时让 UI 重新落到默认选中项 */
    val signature: String
)

// ==================== V51：成绩统计口径（三个独立集合，禁止混用） ====================
// 教务接口只逐行返回「成绩 + 学分 + 绩点(jd)」，**没有任何算好的汇总值**
// （gradeItemsFromApi 只取 jd/jcjd/jdmc，items 里不存在 avg/pj 聚合字段），
// 所以获得学分 / 平均绩点 / 平均成绩全部本地派生，必须严格按集合划分：
//   ① 全部选课集合 → 课表与成绩明细（不做任何过滤）
//   ② 已通过集合   → 「获得学分」= Σ学分（缺考 / 不及格 / 修读中一律不算）
//   ③ GPA 集合     → 已通过再剔除辅修 / 免修 / 无绩点课程，分子分母同步过滤
// 之前把 ①②③ 混成一个数字，导致「获得学分」把缺考算进来、GPA 和平均分口径互不一致。

/**
 * 等级制成绩 → 绩点。学校口径查表，**不能**把 (分数−50)/10 套到等级制上。
 * 返回 null 表示该文本不是等级制（交给百分制分支），或本身不计绩点（免修）。
 */
private fun levelGradePoint(text: String): Double? = when (text.trim()) {
    "优秀", "优" -> 4.5
    "良好", "良" -> 3.5
    "中等", "中" -> 2.5
    "及格", "合格", "通过", "P", "p" -> 1.5
    "不及格", "不合格", "不通过", "F", "f" -> 0.0
    "免修", "免听" -> null
    else -> null
}

/**
 * V51：单科绩点。
 *
 * 1. 教务回传的 jd 优先，直接用它（不重算，避免与教务对不上）；
 * 2. 没有 jd 时，等级制严格查表（优 4.5 / 良 3.5 / 中 2.5 / 及格 1.5 / 不及格 0）；
 * 3. 缺考 / 缓考 / 未出分没有绩点，返回 null，既不当 0 拉低平均，也不进分母；
 * 4. 剩下才是百分制：60–99 才落在 (s−50)/10 的线性段，<60 记 0，≥100 记 5。
 *    注意 (s−50)/10 是 60~99 区间内的巧合拟合，不能全局套用（59 分不能算 0.9）。
 */
private fun gradePointOf(item: GradeItem): Double? {
    if (item.gradePoint > 0.0) return item.gradePoint.coerceIn(0.0, 5.0)
    val raw = item.score.trim()
    levelGradePoint(raw)?.let { return it }
    if (raw.contains("缺考") || raw.contains("缓考") || raw.contains("免修") ||
        raw.contains("未出") || raw.contains("待录")
    ) return null
    val score = raw.toDoubleOrNull() ?: return null
    val s = score.roundToInt().toDouble()
    return when {
        s < 60.0 -> 0.0
        s >= 100.0 -> 5.0
        else -> ((s - 50.0) / 10.0).coerceIn(0.0, 5.0)
    }
}

/** ② 已通过：教务 passed 标记为准，旧缓存没写 passed 时用「绩点 > 0」兜底 */
private fun isPassedCourse(item: GradeItem): Boolean {
    if (item.passed) return true
    return (gradePointOf(item) ?: 0.0) > 0.0
}

/** ③ 不计入 GPA 的课程：辅修 / 二学位 / 免修 / 不计绩点 */
private fun isGpaExcludedCourse(item: GradeItem): Boolean {
    val tag = item.type + " " + item.module + " " + item.course
    return tag.contains("辅修") || tag.contains("二学位") ||
        tag.contains("免修") || tag.contains("不计绩点")
}

/** ③ GPA 集合：通过 + 有学分 + 非辅修 + 有绩点，分子分母都只用这一个集合 */
private fun inGpaSet(item: GradeItem): Boolean {
    if (item.credit <= 0.0) return false
    if (!isPassedCourse(item)) return false
    if (isGpaExcludedCourse(item)) return false
    return gradePointOf(item) != null
}

/**
 * V51：学期 GPA = Σ(单科绩点 × 学分) ÷ Σ参与 GPA 的学分（口径 B）
 *
 * 分母**只累计 GPA 集合内的学分**：缺考、不及格、辅修、免修、无绩点课程
 * 分子分母同时剔除。这样 77.26 ÷ 32.3 ≈ 2.39，与教务评优 / 综测口径一致；
 * 若把缺考按 0 计入分母（77.26 ÷ 35.3 ≈ 2.19）属于另一种口径，本 App 不采用。
 */
private fun creditWeightedGpa(items: List<GradeItem>): Double {
    var weighted = 0.0
    var credits = 0.0
    for (item in items) {
        if (!inGpaSet(item)) continue
        val gp = gradePointOf(item) ?: continue
        weighted += gp * item.credit
        credits += item.credit
    }
    return if (credits > 0.0) weighted / credits else 0.0
}

/**
 * V51：「获得学分」只累加已通过课程。
 * 缺考、不及格、修读中都不属于「已获得」，不能把全部选课学分直接求和。
 */
private fun earnedCredits(items: List<GradeItem>): Double =
    items.filter { it.credit > 0.0 && isPassedCourse(it) }.sumOf { it.credit }

/**
 * V51：平均成绩 = Σ(学分 × 百分制成绩) ÷ Σ参与计算的百分制课程学分。
 *
 * 只收能解析成数字的成绩：等级制（优/良/中/及格）与缺考不混进百分制均分，
 * 否则等于私自给等级课编了个等效分，结果谁也复现不出来。
 * 等级课的等效均分若需要展示，应单独另算，不与这里共用一个数字。
 */
private fun creditWeightedAverage(items: List<GradeItem>): Double {
    var sum = 0.0
    var credits = 0.0
    for (item in items) {
        if (item.credit <= 0.0) continue
        val score = item.score.trim().toDoubleOrNull() ?: continue
        sum += score * item.credit
        credits += item.credit
    }
    return if (credits > 0.0) sum / credits else 0.0
}

/** 等级制成绩折算为数值（仅用于排序 / 进度条，展示仍用原始文本） */
private fun gradeLevelScore(text: String): Double = when (text.trim()) {
    "优秀" -> 95.0
    "良好" -> 85.0
    "中等" -> 75.0
    "及格", "合格", "通过" -> 65.0
    else -> 0.0
}

/**
 * 从真实成绩记录派生「年级 → 学期 → 课程」结构。
 * 年级优先按「学年起点 - 入学年 + 1」推断（V56 修：只有大二/大三成绩时不再被顶成大一），
 * 取不到入学年才退回 groupGradesByTerm 的按位置规则（最下面 = 大一上）；
 * 学期由年级标签末字（上/下/短）映射；统计值全部来自真实 GradeItem，不内置任何示例分数。
 */
private fun buildGradeBook(grades: List<GradeItem>, enrollYear: Int? = null): GradeBook {
    val groups = groupGradesByTerm(grades, enrollYear) // 从新到旧
    val byYear = LinkedHashMap<String, MutableList<GradeTermGroup>>()
    for (g in groups) {
        val yearName = Regex("(大[一二三四五六七八九十\\d]+)")
            .find(g.gradeLabel)?.groupValues?.get(1) ?: "其他"
        byYear.getOrPut(yearName) { mutableListOf() }.add(g)
    }
    val years = byYear.map { (yearName, gs) ->
        val terms = gs.map { g ->
            val termName = when {
                g.gradeLabel.endsWith("上") -> "第一学期"
                g.gradeLabel.endsWith("下") -> "第二学期"
                else -> "短学期"
            }
            val courses = g.items.map { item ->
                val numeric = item.score.trim().toDoubleOrNull() ?: gradeLevelScore(item.score)
                GradeBookCourse(
                    name = item.course,
                    category = item.type.ifBlank { item.module },
                    credit = item.credit,
                    score = item.score,
                    gradePoint = gradePointOf(item) ?: 0.0,
                    passed = item.passed,
                    sortScore = numeric,
                    progress = (numeric / 100.0).toFloat().coerceIn(0f, 1f)
                )
            }
            GradeBookTerm(
                name = termName,
                year = yearName,
                // V51：百分制学分加权均分（等级课不混入）；原来是各科分数算术平均
                average = creditWeightedAverage(g.items),
                // V51：GPA 集合（剔除缺考 / 不及格 / 辅修，分子分母同步过滤）
                gpa = creditWeightedGpa(g.items),
                // V51：获得学分只算已通过课程；原来直接 sum 全部选课学分（把缺考算进来了）
                credits = earnedCredits(g.items),
                courses = courses
            )
        }
        GradeBookYear(yearName, terms)
    }
    val baseYears = listOf("大一", "大二", "大三", "大四")
    val allYears = baseYears + years.map { it.name }.filterNot { it in baseYears }
    return GradeBook(
        years = years,
        allYearNames = allYears,
        defaultYear = years.firstOrNull()?.name ?: "",
        defaultTerm = years.firstOrNull()?.terms?.firstOrNull()?.name ?: "",
        signature = grades.joinToString("|") { it.term + ":" + it.course + ":" + it.score }
    )
}

/** 成绩按学期分组后的「夹层」数据 */
private data class GradeTermGroup(
    val key: String,
    val termText: String,
    val gradeLabel: String,
    val termNo: Int,
    val isCurrent: Boolean,
    val sortKey: Int,
    val items: List<GradeItem>
)

/**
 * V54：把成绩里的学期文本规范成教务「学年学期」的写法。
 * 「2025-2026 第1学期」「2024.1」「2024-2025学年第二学期」→「2025-2026-1」这样的 code。
 * 教务排名页下拉框的 option 文字就是 2029-2030-1 这种，弹窗里显示一致，
 * gdou_rank.js 才能按文字精确选中，不会再默默回落到「全部」。
 */
private fun rankTermCode(term: String): String {
    val (year, no) = parseGradeTerm(term)
    if (year == 0) return ""
    return "$year-${year + 1}-$no"
}

/** 学期 code 的排序键，用于「全部」之后按新 → 旧排列（跟教务下拉框一致） */
private fun termSortKey(code: String): Int {
    val parts = code.split("-")
    val y = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val n = parts.getOrNull(2)?.toIntOrNull() ?: 0
    return y * 10 + n
}

/**
 * 从常见学期文本解析（学年起点, 学期序号）。
 * 兼容 "2024.1" / "2024.2" / "2024-2025 1" / "2024-2025学年第1学期" 等写法。
 */
private fun parseGradeTerm(t: String): Pair<Int, Int> {
    val year = Regex("(20\\d{2})").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    // 先扣掉「2024-2025 学年」区间，避免区间里的数字被当成学期号
    val range = Regex("""20\d{2}\s*[-－–—]\s*20\d{2}\s*(?:学年(?:度)?)?""").find(t)
    val rest = if (range != null) t.removeRange(range.range) else t
    val byCn = Regex("""第\s*([123一二三])\s*学期""").find(rest)?.groupValues?.get(1)
    val dot = Regex("""[.．]\s*([123一二三])(?![\d一二三四五六七八九])""").find(rest)?.groupValues?.get(1)
    val byDash = Regex("""[-－–—]\s*([123一二三])\s*$""").find(rest)?.groupValues?.get(1)
    val byNum = Regex("""(?:^|\s)([123一二三])(?=\s|$)""").find(rest)?.groupValues?.get(1)
    val trimmed = rest.trim()
    val no = when {
        byCn != null -> cnTermNo(byCn)
        dot != null -> cnTermNo(dot)
        trimmed.contains("短学期") || trimmed.contains("暑期") -> 3
        trimmed.contains("下学期") -> 2
        trimmed.contains("上学期") -> 1
        byDash != null -> cnTermNo(byDash)
        byNum != null -> cnTermNo(byNum)
        trimmed.endsWith("上") -> 1
        trimmed.endsWith("下") -> 2
        else -> 1
    }
    return year to no.coerceIn(1, 3)
}

/** 「1 / 2 / 3 / 一 / 二 / 三」→ 学期序号 */
private fun cnTermNo(s: String): Int = when (s) {
    "一" -> 1
    "二" -> 2
    "三" -> 3
    else -> s.toIntOrNull() ?: 1
}

/**
 * 按「位置」直接生成年级标签，不依赖学号入学年份或学期文本：
 * 排在最下面（最早）的一层恒为「大一上」，往上依次 大一下 / 大二上 / 大二下 …
 * 每两层升一个年级，奇数位为上学期、偶数位为下学期。
 */
private fun gradeLabelByPosition(bottomIndex: Int): String {
    val cn = arrayOf("一", "二", "三", "四", "五", "六", "七", "八")
    val gradeNo = bottomIndex / 2 + 1
    val g = cn.getOrNull(gradeNo - 1) ?: gradeNo.toString()
    return "大$g" + if (bottomIndex % 2 == 0) "上" else "下"
}

/** 按学期分组并从新到旧排序；年级标签一律按位置生成（最下 = 大一上） */
private fun groupGradesByTerm(
    grades: List<GradeItem>,
    enrollYear: Int? = null
): List<GradeTermGroup> {
    if (grades.isEmpty()) return emptyList()
    val buckets = LinkedHashMap<String, MutableList<GradeItem>>()
    for (g in grades) {
        val key = g.term.ifBlank { "未标注学期" }
        buckets.getOrPut(key) { mutableListOf() }.add(g)
    }
    val sorted = buckets.map { (key, list) ->
        val (year, no) = parseGradeTerm(key)
        GradeTermGroup(
            key = key,
            termText = key,
            gradeLabel = "",
            termNo = no,
            isCurrent = false,
            sortKey = year * 10 + no,
            items = list
        )
    }.sortedByDescending { it.sortKey }
    val last = sorted.size - 1
    // V56 修复：年级按「真实学年 - 入学年 + 1」推断。
    // 旧逻辑一律按位置（最下面 = 大一上），数据里最早只有大二上时就整体上移成大一大二，
    // 于是「大二上 / 大三上」被错放成「大一上 / 大一下」。只有大一大二齐全时才碰巧正确。
    return sorted.mapIndexed { idx, g ->
        val yearStart = g.sortKey / 10
        val byEnroll = enrollYear?.takeIf { yearStart > 0 }?.let { enroll ->
            val gradeNum = yearStart - enroll + 1
            if (gradeNum in 1..10) "大${gradeChineseNum(gradeNum)}" + termSuffix(g.termNo) else null
        }
        g.copy(
            gradeLabel = byEnroll ?: gradeLabelByPosition(last - idx),
            isCurrent = idx == 0
        )
    }
}

/** 1..10 → 一..十；超出直接数字（与 ViewModel 的 gradeChinese 保持一致） */
private fun gradeChineseNum(n: Int): String {
    val cn = arrayOf("", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十")
    return cn.getOrNull(n)?.takeIf { it.isNotBlank() } ?: n.toString()
}

/** 学期序号 → 上 / 下 / 短 */
private fun termSuffix(termNo: Int): String = when (termNo) {
    1 -> "上"
    2 -> "下"
    else -> "短"
}

/** 单个学期的折叠夹层：点标题展开/收起该学期各学科分数 */
@Composable
private fun GradeTermSection(
    group: GradeTermGroup,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Card(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            ),
            shape = MaterialTheme.shapes.medium
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.gradeLabel.ifBlank { "第${group.termNo}学期" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = buildString {
                            append(group.termText)
                            append(" · ").append(group.items.size).append(" 门")
                            // V50：与学期概览卡同一口径（学分加权），避免两处数字对不上
                            val termGpa = creditWeightedGpa(group.items)
                            if (termGpa > 0.0) {
                                append(" · 平均绩点 ").append(fmtDouble(termGpa, 2))
                            }
                            // 最上面一层是本学期，只在副标题里轻量标注，不加深、不做高亮徽章
                            if (group.isCurrent) append(" · 现学期")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Text(
                    text = if (expanded) "收起 ▲" else "展开 ▼",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                group.items.forEach { g -> GradeRow(g, showTerm = false) }
            }
        }
    }
}

/** 单条成绩行。分组夹层内不再重复显示学期文字 */
@Composable
private fun GradeRow(g: GradeItem, showTerm: Boolean = true) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        ),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = g.course,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = buildString {
                        if (showTerm && g.term.isNotBlank()) append(g.term).append(" · ")
                        append("学分 ").append(fmtDouble(g.credit, 1))
                        // V51：没有绩点（缺考 / 缓考 / 免修）显示「—」，不显示 0.00 误导成计入 GPA
                        val gp = gradePointOf(g)
                        append(" · 绩点 ").append(if (gp != null) fmtDouble(gp, 2) else "—")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = g.score.ifBlank { "—" },
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (g.passed) MaterialTheme.colorScheme.onSurface else FailRed
                )
                GradeStatusTag(g)
            }
        }
    }
}

/** 成绩状态标签：已通过 / 不及格 / 缺考 / 修读中 / 未修读 */
@Composable
private fun GradeStatusTag(g: GradeItem) {
    val raw = g.score.trim()
    val failed = raw.contains("缺考") ||
        raw.contains("不及格") || raw.contains("不合格") || raw.contains("不通过") ||
        (raw.toDoubleOrNull()?.let { it < 60.0 } == true)
    val (text, bg, fg) = when {
        raw.isBlank() && !g.passed -> Triple("未修读", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.outline)
        raw.contains("缺考") -> Triple("缺考", FailRed.copy(alpha = 0.12f), FailRed)
        g.passed -> Triple("已通过", MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f), MaterialTheme.colorScheme.primary)
        failed -> Triple("不及格", FailRed.copy(alpha = 0.12f), FailRed)
        else -> Triple("修读中", MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f), MaterialTheme.colorScheme.onSecondaryContainer)
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = bg,
        modifier = Modifier.padding(top = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

/** 单门课程学分明细行 */
@Composable
private fun CourseCreditRow(c: CourseCreditItem) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = c.course.ifBlank { c.code.ifBlank { "未命名课程" } },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = buildString {
                        if (c.code.isNotBlank()) append(c.code).append(" · ")
                        if (c.nature.isNotBlank()) append(c.nature)
                        if (c.module.isNotBlank()) append(" · ").append(c.module)
                        if (c.category.isNotBlank()) append(" · ").append(c.category)
                        if (c.teacher.isNotBlank()) append(" · ").append(c.teacher)
                    }.ifBlank { "选课记录" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${fmtDouble(c.credit, 1)} 学分",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                if (c.term.isNotBlank()) {
                    Text(
                        text = c.term,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
    }
}

/** 考试标签页 */
@Composable
private fun ExamsTab(
    report: AcademicReportData?,
    activeTerm: String?,
    onSelectTerm: (String) -> Unit,
    onOpenImport: () -> Unit = {},
    enrollYear: Int? = null
) {
    val allExams = report?.exams.orEmpty()
    val termList = report?.terms.orEmpty()
    val exams = allExams.filter { termMatches(activeTerm, termList, "", "", it.term) }

    // V30：无考试也保留完整结构（下一场空卡 + 共 0 场 + 筛选 + 导入），
    // 不再用居中大空态替换整页；统计数字自然归零。

    // 精确「现在」（设备本地时区），用于状态判定与倒计时，不写死日期
    val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    val allViews = remember(exams, now.date.toString(), now.hour, now.minute) {
        buildExamViews(exams, now)
    }

    // 筛选：全部 / 待考试 / 已结束（进行中归入待考试）
    // V30：默认打开「待考试」，不再默认「全部」
    var filter by remember { mutableStateOf(ExamFilter.Upcoming) }
    // 每条考试卡独立展开（key = 课程|日期|时段，互不联动）
    var expandedKeys by remember { mutableStateOf(setOf<String>()) }

    val next = allViews.firstOrNull { it.isNext }
    val filtered = when (filter) {
        ExamFilter.All -> allViews
        ExamFilter.Upcoming -> allViews.filter {
            it.status == ExamViewStatus.Upcoming || it.status == ExamViewStatus.Ongoing || it.status == ExamViewStatus.Undated
        }
        ExamFilter.Finished -> allViews.filter { it.status == ExamViewStatus.Finished }
    }.let { list ->
        // V30：全部 / 已结束按日期从新到旧（2026 → 2024）；待考试仍按最近优先
        if (filter == ExamFilter.Upcoming) {
            list.sortedWith(
                compareBy<ExamView> { it.date ?: LocalDate(9999, 12, 31) }
                    .thenBy { it.startText.ifBlank { "99:99" } }
                    .thenBy { it.item.course }
            )
        } else {
            list.sortedWith(
                compareByDescending<ExamView> { it.date ?: LocalDate(1, 1, 1) }
                    .thenByDescending { it.startText.ifBlank { "00:00" } }
                    .thenByDescending { it.item.course }
            )
        }
    }

    // 按「年月」分组 → 月内按日期分组，同日课程归入同一天（时间轴左列）
    val monthGroups = remember(filtered, filter) {
        filtered.groupBy { v ->
            v.date?.let { "${it.year}年${it.monthNumber}月" } ?: "时间待公布"
        }.map { (month, list) ->
            val byDay = LinkedHashMap<LocalDate?, MutableList<ExamView>>()
            list.forEach { byDay.getOrPut(it.date) { mutableListOf() }.add(it) }
            val days = byDay.map { (day, items) ->
                ExamDayGroup(day, items.sortedBy { it.startText.ifBlank { "99:99" } })
            }.sortedWith(
                if (filter == ExamFilter.Upcoming) {
                    compareBy { it.date ?: LocalDate(9999, 12, 31) }
                } else {
                    compareByDescending { it.date ?: LocalDate(1, 1, 1) }
                }
            )
            month to days
        }
    }

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp, top = 8.dp,
            bottom = 88.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // ---------- 下一场考试卡（主题色深卡，醒目） ----------
        item(key = "next_exam") {
            if (next != null) NextExamHeroCard(next) else NextExamEmptyCard()
        }

        // ---------- 考试安排标题 + 场次数 ----------
        item(key = "list_header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "考试安排",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Text(
                        text = "共 ${allViews.size} 场",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }
        }

        // ---------- 状态筛选 Segmented Control ----------
        item(key = "filter") {
            ExamFilterBar(current = filter, onSelect = { filter = it })
        }

        // ---------- 时间轴列表 ----------
        if (filtered.isEmpty()) {
            item(key = "filter_empty") {
                EmptyTabView(
                    title = when (filter) {
                        ExamFilter.Upcoming -> "暂无待考试安排"
                        ExamFilter.Finished -> "暂无已结束考试"
                        ExamFilter.All -> "暂无考试安排"
                    },
                    hint = if (allExams.isEmpty()) {
                        "数据为空，请点击右上角导入"
                    } else {
                        "切换上方筛选查看其他考试"
                    }
                )
            }
        } else {
            monthGroups.forEach { (month, days) ->
                item(key = "month_" + month) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = vectorResource(Res.drawable.calendar_today_24px),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = month,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                days.forEach { group ->
                    item(key = "day_" + (group.date?.toString() ?: "undated")) {
                        ExamTimelineRow(
                            group = group,
                            expandedKeys = expandedKeys,
                            onToggle = { key ->
                                expandedKeys = if (expandedKeys.contains(key)) expandedKeys - key else expandedKeys + key
                            }
                        )
                    }
                }
            }
        }

        // ---------- 底部：数据来源 / 更新时间 / 刷新 ----------
        item(key = "footer") {
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "数据来源：教务系统" + if (report?.savedAt.isNullOrBlank()) "" else " · 更新于 ${report?.savedAt}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "需要更新数据请点击右上角导入",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

/** 考试筛选枚举 */
private enum class ExamFilter { All, Upcoming, Finished }

/** 时间轴「同一天」分组 */
private data class ExamDayGroup(
    val date: LocalDate?,
    val items: List<ExamView>
)

/** 横向 Segmented Control：全部 / 待考试 / 已结束 */
@Composable
private fun ExamFilterBar(current: ExamFilter, onSelect: (ExamFilter) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val items = listOf(
        ExamFilter.All to "全部",
        ExamFilter.Upcoming to "待考试",
        ExamFilter.Finished to "已结束"
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cs.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(4.dp)) {
            items.forEach { (filter, label) ->
                val selected = filter == current
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (selected) cs.surface else Color.Transparent)
                        .clickable { onSelect(filter) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) cs.primary else cs.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 6.dp)
    )
}

/** 下一场考试主卡（概念稿深卡 → 随主题 primary，醒目显示时间与考场） */
@Composable
private fun NextExamHeroCard(v: ExamView) {
    val cs = MaterialTheme.colorScheme
    val e = v.item
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = cs.primary, contentColor = cs.onPrimary),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
            // 顶部：课程名 + 状态胶囊
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = e.course,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onPrimary,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = cs.onPrimary.copy(alpha = 0.18f),
                    contentColor = cs.onPrimary
                ) {
                    Text(
                        text = examStatusText(v),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = buildString {
                    v.date?.let { append(it.monthNumber).append("月").append(it.day).append("日") }
                    if (isNotEmpty() && v.date != null) append(" · ")
                    v.date?.let { append(weekdayCn(it)) }
                }.ifBlank { "时间待公布" },
                style = MaterialTheme.typography.labelMedium,
                color = cs.onPrimary.copy(alpha = 0.85f)
            )
            Spacer(modifier = Modifier.height(16.dp))

            // 考试时间 / 考试地点 两列（时间醒目大字）
            Row {
                Column(modifier = Modifier.weight(1f)) {
                    Text("考试时间", style = MaterialTheme.typography.labelMedium, color = cs.onPrimary.copy(alpha = 0.8f))
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = v.startText.ifBlank { "—" },
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onPrimary
                    )
                    if (v.endText.isNotBlank()) {
                        Text("至 ${v.endText}", style = MaterialTheme.typography.labelMedium, color = cs.onPrimary.copy(alpha = 0.85f))
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("考试地点", style = MaterialTheme.typography.labelMedium, color = cs.onPrimary.copy(alpha = 0.8f))
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = v.classroom.ifBlank { v.locationText }.ifBlank { "—" },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onPrimary
                    )
                    if (v.building.isNotBlank()) {
                        Text(v.building, style = MaterialTheme.typography.labelMedium, color = cs.onPrimary.copy(alpha = 0.85f))
                    }
                }
            }

            // 座位号 / 考试形式 + 倒计时（缺失字段不显示）
            val meta = buildString {
                if (e.seat.isNotBlank()) {
                    append("第 ").append(e.seat).append(" 号座位")
                }
            }
            if (meta.isNotBlank() || v.daysLeft != null) {
                Spacer(modifier = Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (meta.isNotBlank()) {
                        Text(meta, style = MaterialTheme.typography.labelMedium, color = cs.onPrimary.copy(alpha = 0.9f))
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = examCountdown(v),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onPrimary
                    )
                }
            }
        }
    }
}

/** 无待参加考试时的下一场卡空态 */
@Composable
private fun NextExamEmptyCard() {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = cs.primary, contentColor = cs.onPrimary),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = vectorResource(Res.drawable.calendar_today_24px),
                contentDescription = null,
                tint = cs.onPrimary,
                modifier = Modifier.size(36.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text("暂无待参加考试", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "已结束的考试可在下方「已结束」中查看",
                style = MaterialTheme.typography.labelMedium,
                color = cs.onPrimary.copy(alpha = 0.85f)
            )
        }
    }
}

/** 时间轴同一天一组：左侧日期 + 右侧考试卡（同日课程归入一列） */
@Composable
private fun ExamTimelineRow(
    group: ExamDayGroup,
    expandedKeys: Set<String>,
    onToggle: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth()) {
        // 左侧日期列
        Column(
            modifier = Modifier.width(58.dp).padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (group.date != null) {
                Text(
                    text = group.date.day.toString(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary
                )
                Text(
                    text = weekdayCn(group.date),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.outline
                )
            } else {
                Text("--", style = MaterialTheme.typography.titleLarge, color = cs.outline)
            }
        }
        // 时间轴竖线
        Box(
            modifier = Modifier
                .width(2.dp)
                .defaultMinSize(minHeight = 72.dp)
                .background(cs.primary.copy(alpha = 0.25f))
        )
        Spacer(modifier = Modifier.width(10.dp))
        // 右侧卡片列
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            group.items.forEach { v ->
                ExamTimelineCard(
                    v = v,
                    expanded = expandedKeys.contains(v.item.course + "|" + v.item.examDate + "|" + v.item.timeRange),
                    onToggle = { onToggle(v.item.course + "|" + v.item.examDate + "|" + v.item.timeRange) }
                )
            }
        }
    }
}

/** 考试状态文字 */
private fun examStatusText(v: ExamView): String = when (v.status) {
    ExamViewStatus.Upcoming -> "待考试"
    ExamViewStatus.Ongoing -> "进行中"
    ExamViewStatus.Finished -> "已结束"
    ExamViewStatus.Undated -> "待公布"
}

/** 时间轴上的单张考试卡：默认课程/状态/时间/地点，展开看座位号/形式/备注 */
@Composable
private fun ExamTimelineCard(v: ExamView, expanded: Boolean, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val e = v.item
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceVariant.copy(alpha = 0.4f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = e.course,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (v.status == ExamViewStatus.Finished) cs.outline else cs.onSurface,
                    modifier = Modifier.weight(1f)
                )
                val badgeColor = when (v.status) {
                    ExamViewStatus.Finished -> cs.outline
                    ExamViewStatus.Ongoing -> FailRed
                    else -> cs.primary
                }
                Surface(shape = RoundedCornerShape(50), color = badgeColor.copy(alpha = 0.14f), contentColor = badgeColor) {
                    Text(
                        text = examStatusText(v),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            // 时间
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = vectorResource(Res.drawable.calendar_today_24px),
                    contentDescription = null,
                    tint = cs.outline,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = buildString {
                        if (v.startText.isNotBlank()) append(v.startText)
                        if (v.endText.isNotBlank()) append(" — ").append(v.endText)
                    }.ifBlank { "时间待公布" },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
            }
            // 地点（完整显示，如「广学楼 A203」）
            if (v.locationText.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = buildString {
                        if (v.building.isNotBlank()) append(v.building).append(" ")
                        append(v.classroom.ifBlank { v.locationText })
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant
                )
            }
            // 展开详情
            if (expanded) {
                Spacer(modifier = Modifier.height(10.dp))
                if (e.seat.isNotBlank()) {
                    DetailLine("座位号", e.seat)
                }
                // 考试形式 / 备注：接口提供才显示，不编造
                val typeAndRemark = buildString {
                    // ExamItem 无 examType/remark 字段，保留扩展位：未来适配脚本写入后可直接展示
                }
                if (typeAndRemark.isNotBlank()) DetailLine("考试说明", typeAndRemark)
                if (e.seat.isBlank() && typeAndRemark.isBlank()) {
                    Text("教务系统未提供更多详情", style = MaterialTheme.typography.labelSmall, color = cs.outline)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (expanded) "收起详情 ▲" else "查看详情 ▼",
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.width(64.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun examTimeText(e: ExamItem): String {
    if (e.timeRange.isNotBlank()) return e.timeRange
    val m = Regex("""\d{1,2}:\d{2}\s*-\s*\d{1,2}:\d{2}""").find(e.time)
    return m?.value ?: ""
}

// ==================== 考试日程概念稿（V21）派生模型 ====================
// 数据源仍为适配脚本保存的 report.exams（ExamItem），只做内存派生，不改数据源、不落库、
// 不编造缺失字段（考试形式 / 备注 / 教务取消状态在接口未提供时留空，UI 不显示）。

/** 考试精确状态（按开始/结束时刻判断，日期边界安全） */
private enum class ExamViewStatus {
    Upcoming,   // 待考试：当前时间早于开始
    Ongoing,    // 进行中：位于时间区间
    Finished,   // 已结束：晚于结束 / 已过日期
    Undated     // 时间待公布
}

/** 考试视图：一条真实考试 + 派生的显示信息 */
private data class ExamView(
    val item: ExamItem,
    val date: LocalDate?,
    val startText: String,      // 开始时间 HH:MM（原文解析，无则空）
    val endText: String,        // 结束时间 HH:MM
    val building: String,       // 教学楼（从 place 拆出，拆不出则空）
    val classroom: String,      // 教室编号（从 place 拆出）
    val locationText: String,   // 完整地点原文（优先完整展示）
    val status: ExamViewStatus,
    val daysLeft: Long?,        // 距开始天数；已结束为负；无日期为 null
    val isNext: Boolean = false
)

/** 从时间区间原文解析起止时刻，如 "19:10-21:10" / "08:30—10:30" */
private fun parseExamRange(text: String): Pair<String, String> {
    if (text.isBlank()) return "" to ""
    val m = Regex("""(\d{1,2}:\d{2})\s*[-–—~至]\s*(\d{1,2}:\d{2})""").find(text)
        ?: Regex("""(\d{1,2}:\d{2})""").findAll(text).toList().let { ms ->
            if (ms.size >= 2) return ms[0].value to ms[1].value else return (ms.firstOrNull()?.value ?: "") to ""
        }
    return m.groupValues[1] to m.groupValues[2]
}

/** 拆分地点：如「广学楼A203」→（广学楼, A203）；拆不出时楼名空、教室为原文 */
private fun splitExamPlace(place: String): Pair<String, String> {
    if (place.isBlank()) return "" to ""
    val m = Regex("""^(.*?(?:楼|教学楼|实验楼|中心|馆|室|区|栋|座))\s*(.*)$""").find(place.trim())
    return if (m != null && m.groupValues[2].isNotBlank()) {
        m.groupValues[1].trim() to m.groupValues[2].trim()
    } else {
        "" to place.trim()
    }
}

/**
 * 由真实考试记录派生精确状态与倒计时。
 * 时区：以设备当前时区的「现在」为准；考试时刻按同一本地时区解释，避免 UTC 边界偏移。
 */
private fun buildExamViews(exams: List<ExamItem>, now: LocalDateTime): List<ExamView> {
    val today = now.date
    val views = exams.map { e ->
        val date = e.examDate.takeIf { it.isNotBlank() }?.let {
            try { LocalDate.parse(it) } catch (ex: Exception) { parseExamDate(e.time) }
        } ?: parseExamDate(e.time)
        val (startText, endText) = parseExamRange(e.timeRange.ifBlank {
            Regex("""\d{1,2}:\d{2}\s*[-–—~至]\s*\d{1,2}:\d{2}""").find(e.time)?.value ?: ""
        })
        val (building, classroom) = splitExamPlace(e.place)
        val status: ExamViewStatus
        val daysLeft: Long?
        if (date == null) {
            status = ExamViewStatus.Undated
            daysLeft = null
        } else {
            daysLeft = today.daysUntil(date).toLong()
            val startLdt = parseHm(date, startText)
            val endLdt = parseHm(date, endText)
            status = when {
                endLdt != null && now > endLdt -> ExamViewStatus.Finished
                startLdt != null && now >= startLdt && endLdt != null && now <= endLdt -> ExamViewStatus.Ongoing
                startLdt != null && now < startLdt -> ExamViewStatus.Upcoming
                // 有时间文本但解析失败，或仅有日期：按日期粒度兜底
                daysLeft < 0 -> ExamViewStatus.Finished
                daysLeft > 0 -> ExamViewStatus.Upcoming
                else -> ExamViewStatus.Ongoing
            }
        }
        ExamView(
            item = e, date = date, startText = startText, endText = endText,
            building = building, classroom = classroom,
            locationText = e.place.trim(), status = status, daysLeft = daysLeft
        )
    }
    // 下一场：未结束（待考试 / 进行中）中开始最早的；已结束与待公布不参与
    val nextKey = views.filter { it.status == ExamViewStatus.Upcoming || it.status == ExamViewStatus.Ongoing }
        .sortedWith(compareBy<ExamView> { it.date ?: LocalDate(9999, 12, 31) }
            .thenBy { it.startText.ifBlank { "99:99" } })
        .firstOrNull()
        ?.let { it.item.course + "|" + it.item.examDate + "|" + it.item.timeRange }
    return views.map { v ->
        val key = v.item.course + "|" + v.item.examDate + "|" + v.item.timeRange
        v.copy(isNext = key == nextKey)
    }
}

/** 由日期 + "HH:MM" 生成本地时刻 */
private fun parseHm(date: LocalDate, hm: String): LocalDateTime? {
    val m = Regex("""(\d{1,2}):(\d{2})""").find(hm) ?: return null
    val h = m.groupValues[1].toIntOrNull() ?: return null
    val minute = m.groupValues[2].toIntOrNull() ?: return null
    return try { LocalDateTime(date, LocalTime(h, minute)) } catch (ex: Exception) { null }
}

/** 倒计时文案（不写死） */
private fun examCountdown(v: ExamView): String = when (v.status) {
    ExamViewStatus.Undated -> "时间待公布"
    ExamViewStatus.Finished -> "已结束"
    ExamViewStatus.Ongoing -> "进行中"
    ExamViewStatus.Upcoming -> when (v.daysLeft) {
        0L -> "今天考"
        1L -> "明天考"
        else -> "还有 ${v.daysLeft} 天"
    }
}

/** 从课程真实学年派生年级标签（大一/大二/…）；优先按入学年份，缺失时按学年先后 */
private fun courseGradeLabel(c: CourseCreditItem, enrollYear: Int?, sortedYears: List<Int>): String {
    val y = Regex("(20\\d{2})").find(c.xn)?.groupValues?.get(1)?.toIntOrNull() ?: return ""
    val idx = if (enrollYear != null && enrollYear > 0) y - enrollYear + 1
              else sortedYears.indexOf(y) + 1
    val cn = arrayOf("一", "二", "三", "四", "五", "六", "七", "八")
    return if (idx in 1..cn.size) "大${cn[idx - 1]}" else ""
}

/** 年级排序权重：大一=1、大二=2 … */
private fun cnGradeOrder(label: String): Int {
    val cn = arrayOf("一", "二", "三", "四", "五", "六", "七", "八")
    return cn.indexOf(label.removePrefix("大").take(1)) + 1
}

/** 公选学分标签页：纯学分统计，不再做培养方案匹配进度；年级/类别均来自真实课程数据 */
@Composable
private fun PublicCreditsTab(
    report: AcademicReportData?,
    enrollYear: Int? = null
) {
    val cs = MaterialTheme.colorScheme

    // 真实公选课程（有 module 的选课记录）
    // 顶部统计、筛选、明细统一以本列表为唯一数据源，避免与 publicCredits 汇总字段不一致
    // （该汇总字段可能滞后于课程明细，出现过「0.0 分 / 0 门」与下方 5 门课程矛盾的情况）
    val publicCourses = report?.courses.orEmpty()
        .filter { it.module.isNotBlank() && it.module != "无" && it.module != "None" }

    // 从真实课程派生：类别、学年、年级（不硬编码、不造假）
    val categories = remember(publicCourses) {
        listOf("全部类别") + publicCourses.map { it.module }.distinct().sorted()
    }
    val totalCredit = remember(publicCourses) { publicCourses.sumOf { it.credit } }
    val categoryCount = categories.size - 1
    val sortedYears = remember(publicCourses) {
        publicCourses.mapNotNull {
            Regex("(20\\d{2})").find(it.xn)?.groupValues?.get(1)?.toIntOrNull()
        }.distinct().sorted()
    }
    val grades = remember(publicCourses, enrollYear, sortedYears) {
        val labels = publicCourses.map { courseGradeLabel(it, enrollYear, sortedYears) }
            .filter { it.isNotBlank() }.distinct()
            .sortedBy { cnGradeOrder(it) }
        listOf("全部年级") + labels
    }

    var selectedGrade by remember { mutableStateOf("全部年级") }
    var selectedCategory by remember { mutableStateOf("全部类别") }
    var categoryExpanded by remember { mutableStateOf(false) }

    val filteredCourses = remember(publicCourses, selectedGrade, selectedCategory, enrollYear, sortedYears) {
        publicCourses.filter { c ->
            (selectedGrade == "全部年级" || courseGradeLabel(c, enrollYear, sortedYears) == selectedGrade) &&
                (selectedCategory == "全部类别" || c.module == selectedCategory)
        }
    }

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp, top = 8.dp,
            bottom = 88.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---------- 顶部统计卡（主题色，跟随软件；纯统计，无培养方案匹配） ----------
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = cs.primary),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "已修课程",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onPrimary.copy(alpha = 0.85f)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = fmtDouble(totalCredit, 1),
                            style = MaterialTheme.typography.displayMedium,
                            fontWeight = FontWeight.Bold,
                            color = cs.onPrimary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "分",
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onPrimary.copy(alpha = 0.85f),
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "共 ${publicCourses.size} 门 · $categoryCount 个类别",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onPrimary.copy(alpha = 0.85f)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(cs.onPrimary.copy(alpha = 0.25f))
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "由于培养方案匹配困难，因此本页面只提供学分统计，毕业要求请自行查询",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onPrimary.copy(alpha = 0.92f),
                        lineHeight = 19.sp
                    )
                }
            }
        }

        // ---------- 学分筛选 ----------
        item {
            Column {
                Text(
                    text = "学分筛选",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "按年级查看",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.outline
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    grades.forEach { g ->
                        val selected = g == selectedGrade
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) cs.primary else cs.surfaceVariant.copy(alpha = 0.6f))
                                .clickable { selectedGrade = g }
                                .padding(horizontal = 18.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = g,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) cs.onPrimary else cs.onSurface
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "按课程类别查看",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.outline
                )
                Spacer(modifier = Modifier.height(8.dp))
                Box {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
                            .clickable { categoryExpanded = true }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedCategory,
                            style = MaterialTheme.typography.bodyLarge,
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = vectorResource(Res.drawable.arrow_drop_down_24px),
                            contentDescription = "选择课程类别",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = categoryExpanded,
                        onDismissRequest = { categoryExpanded = false }
                    ) {
                        categories.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(cat) },
                                onClick = { selectedCategory = cat; categoryExpanded = false }
                            )
                        }
                    }
                }
            }
        }

        // ---------- 公选课程明细（按筛选条件展示真实选课记录） ----------
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "公选课程明细",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${filteredCourses.size} 门课程",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.outline
                )
            }
        }
        if (filteredCourses.isNotEmpty()) {
            items(filteredCourses.size) { idx ->
                PublicCourseRow(filteredCourses[idx])
            }
        } else if (publicCourses.isEmpty()) {
            item {
                EmptyTabView(
                    title = "暂无公选学分数据",
                    hint = "数据为空，请点击右上角导入"
                )
            }
        } else {
            item {
                EmptyTabView(
                    title = "当前筛选下没有课程",
                    hint = "换个年级或课程类别试试"
                )
            }
        }
    }
}

/** 已修公选课程行：课程名 + 模块 + 学分 */
@Composable
private fun PublicCourseRow(c: CourseCreditItem) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
        ),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = c.course.ifBlank { c.code.ifBlank { "未命名课程" } },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (c.module.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = c.module,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
            Text(
                text = fmtDouble(c.credit, 1),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

// ==================== 通用小组件 ====================

private val FailRed = Color(0xFFE05A4E)

/** 空态视图（用于 LazyColumn item 内，不用 fillMaxSize 以免测量异常） */
@Composable
private fun EmptyTabView(title: String, hint: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium,
            lineHeight = 22.sp,
            color = MaterialTheme.colorScheme.outline,
            textAlign = TextAlign.Center
        )
    }
}

/** 纯 common 的定长小数格式化（commonMain 不能用 JVM 的 String.format） */
private fun fmtDouble(v: Double, digits: Int): String {
    val factor = 10.0.pow(digits)
    val r = (v * factor).roundToInt()
    val intPart = r / factor.toInt()
    val frac = r % factor.toInt()
    return if (digits == 0) {
        intPart.toString()
    } else {
        intPart.toString() + "." + frac.toString().padStart(digits, '0')
    }
}
