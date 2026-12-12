package com.xingheyuzhuan.shiguangschedule.ui.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** 数据同步中心可同步的数据模块 */
enum class SyncModule(val key: String, val title: String, val subtitle: String) {
    /** 考试日程与成绩（同一次教务页面抓取，合并为一个卡片） */
    EXAM_GRADE("exam_grade", "考试日程与成绩", "考试日期、考场、成绩与学分"),

    /** 平均学分绩点排名（教务「平均学分绩点排名查询」页，含官方绩点与名次） */
    RANK("rank", "平均学分绩点排名", "官方平均学分绩点、名次与学院年级"),

    /** 课程表（课程、上课时间、教室、作息、学期配置） */
    COURSE("course", "课程表", "课程、上课时间与教室"),

    /** 空教室（三栋教学楼 × 全部节次） */
    EMPTY_ROOM("empty_room", "空教室", "广学楼、明德楼、钟海楼"),

    /** 内置教务系统：纯网页入口，不参与同步计数 */
    PORTAL("portal", "内置教务系统", "打开网页版教务系统办理其他业务");

    /** 是否计入「本次同步任务」数量 */
    val isSyncTask: Boolean get() = this != PORTAL
}

/** 同步阶段（驱动进度条与步骤文案） */
enum class SyncStage {
    IDLE, PREPARING, LOGIN, ACADEMIC, RANK, EMPTY_ROOM, DONE, FAILED;

    val isRunning: Boolean
        get() = this == PREPARING || this == LOGIN || this == ACADEMIC ||
            this == RANK || this == EMPTY_ROOM
}

/** 单个模块的最近一次同步结果 */
data class ModuleSyncResult(
    val module: SyncModule,
    val success: Boolean,
    val timeText: String
)

/**
 * 全局同步会话（内存态，不落盘）。
 *
 * 说明：
 * - 账号密码只保存在内存，退出应用即失效，不写入 DataStore / 数据库；
 * - 同步中心与 WebView 通过该对象共享进度，实现「输入密码 → 读条 → 完成」的闭环。
 */
object SyncSession {

    /** 教务系统账号（内存态） */
    var username by mutableStateOf("")

    /** 教务系统密码（内存态，绝不落盘） */
    var password by mutableStateOf("")

    /** 是否已授权（本次运行内有效） */
    var authorized by mutableStateOf(false)

    /** 上次授权时间文本，如「12月8日 18:20」 */
    var lastAuthText by mutableStateOf("")

    /**
     * 当前选中的同步模块。
     * V56：默认只选「考试日程与成绩 + 课程表」这两项快任务；
     * 排名和空教室要一两分钟，用户手动勾选时先提示一次。
     */
    var selected by mutableStateOf(
        setOf(
            SyncModule.EXAM_GRADE,
            SyncModule.COURSE
        )
    )

    /** 「排名 / 空教室导入较慢，是否继续选中」这类提示只弹一次 */
    var slowModuleHintShown by mutableStateOf(false)

    /** 本次是否跳过空教室（用户在选择弹窗里选择跳过） */
    var skipEmptyRoom by mutableStateOf(false)

    /**
     * V53：成绩页「筛选 → 查询排名」发起的只查排名小任务。
     *
     * 走的是同步中心同一条流水线（复用登录态 / 读条 / 自动保存），
     * 但只勾 RANK 一项，跑完把用户原本的同步选择还原，
     * 不会因为点了一次筛选就把同步中心的选择改成只剩排名。
     */
    var rankOnlyRun by mutableStateOf(false)
        private set

    private var selectionBackup: Set<SyncModule>? = null

    fun beginRankOnlyRun() {
        if (selectionBackup == null) selectionBackup = selected
        rankOnlyRun = true
        selected = setOf(SyncModule.RANK)
        beginRun(false)
    }

    /** 中途退出（返回键 / 关闭网页）也要把同步中心的选择还原，不能把用户的选择改掉 */
    fun endRankOnlyRunIfNeeded() {
        restoreRankOnlySelection()
    }

    private fun restoreRankOnlySelection() {
        if (!rankOnlyRun) return
        rankOnlyRun = false
        selectionBackup?.let { selected = it }
        selectionBackup = null
    }

    /** 本次空教室导入的中心日期（yyyy-MM-dd） */
    var runDate by mutableStateOf("")

    /**
     * 本次实际要执行的模块（已排除「今天已有空教室缓存 → 跳过空教室」）。
     * 等待页按它渲染任务列表：只同步一项时就是 1 条任务、进度 1 / 1。
     */
    var runModules by mutableStateOf<List<SyncModule>>(emptyList())
        private set

    /** 网页此刻停在登录页：必须把网页露出来交给用户登录，等待页不能盖住 */
    var loginPageVisible by mutableStateOf(false)

    var stage by mutableStateOf(SyncStage.IDLE)
        private set

    var progress by mutableFloatStateOf(0f)
        private set

    var stepText by mutableStateOf("")
        private set

    /** 本次同步开始时刻（毫秒） */
    var startedAt by mutableStateOf(0L)
        private set

    /** 当前阶段开始时刻（毫秒），用于单阶段超时判断 */
    var stageStartedAt by mutableStateOf(0L)
        private set

    /** 本次同步结果 */
    var results by mutableStateOf<List<ModuleSyncResult>>(emptyList())
        private set

    /** 最近一次同步耗时（秒） */
    var lastDurationSeconds by mutableFloatStateOf(0f)
        private set

    /** 最近一次同步说明（例如「全部成功」/「空教室失败」） */
    var lastSummary by mutableStateOf("")
        private set

    /** 失败原因 */
    var failure by mutableStateOf("")
        private set

    /** 自动登录未完成，提示用户手动登录 */
    var needsManualLogin by mutableStateOf(false)

    /**
     * 会话状态戳。
     *
     * 网页每打开 / 关闭一次就 +1，同步中心据此重新读一遍 Cookie。
     * 没有它，从网页返回时卡片会停在进来时那一刻的状态——
     * 明明是刚登录完，卡片还写着「未连接」。
     */
    var sessionStamp by mutableStateOf(0)
        private set

    fun bumpSessionStamp() {
        sessionStamp += 1
    }

    /**
     * V41：改为「用户在网页里自己登录一次」的模式。
     *
     * 统一身份认证页的自动提交始终不稳定（页面会随窗口切手机/电脑版并重建表单），
     * 但登录状态本身能保持——那就把登录这一步交还给用户：
     * 首次在教务网页里输一次账号密码，之后同步都不再需要登录。
     */
    var manualLoginMode by mutableStateOf(true)

    /** 本次同步的过程日志（便于定位卡点，最多保留 40 条） */
    var logs by mutableStateOf<List<String>>(emptyList())
        private set

    /** 历史模块同步时间（跨页面展示用，如「12月8日 17:30」） */
    var moduleTimeText by mutableStateOf<Map<SyncModule, String>>(emptyMap())
        private set

    val isRunning: Boolean get() = stage.isRunning

    /** 已选中的同步任务模块（不含内置教务系统） */
    val selectedTasks: List<SyncModule>
        get() = SyncModule.entries.filter { it.isSyncTask && selected.contains(it) }

    /** 今天的 yyyy-MM-dd */
    fun todayText(): String {
        val d = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        fun p(v: Int) = v.toString().padStart(2, '0')
        return "${d.year}-${p(d.monthNumber)}-${p(d.dayOfMonth)}"
    }

    /** 开始一次同步；返回本次将要执行的模块 */
    fun beginRun(skipEmpty: Boolean): List<SyncModule> {
        // 跳过空教室时不计入本次任务列表，等待页也就不会出现「空教室」这一条
        val tasks = selectedTasks.filter { !(skipEmpty && it == SyncModule.EMPTY_ROOM) }
        skipEmptyRoom = skipEmpty
        runModules = tasks
        runDate = todayText()
        stage = SyncStage.PREPARING
        progress = 0.04f
        stepText = "正在准备同步…"
        startedAt = Clock.System.now().toEpochMilliseconds()
        stageStartedAt = startedAt
        results = emptyList()
        failure = ""
        needsManualLogin = false
        loginPageVisible = false
        logs = emptyList()
        return tasks
    }

    fun log(message: String) {
        logs = (logs + "[${nowClockText()}] $message").takeLast(40)
    }

    fun markStage(next: SyncStage, text: String, value: Float) {
        stage = next
        stepText = text
        progress = value
        stageStartedAt = Clock.System.now().toEpochMilliseconds()
    }

    /** 记录某个模块同步成功 */
    fun recordSuccess(modules: List<SyncModule>) {
        val now = nowClockText()
        val added = modules.map { ModuleSyncResult(it, true, now) }
        results = results.filterNot { r -> modules.contains(r.module) } + added
        moduleTimeText = moduleTimeText + modules.associateWith { shortTimeText() }
    }

    /** 记录某个模块同步失败 */
    fun recordFailure(modules: List<SyncModule>) {
        val now = nowClockText()
        val added = modules.map { ModuleSyncResult(it, false, now) }
        results = results.filterNot { r -> modules.contains(r.module) } + added
    }

    /** 结算本次同步 */
    fun finishFailed(reason: String) {
        failure = reason
        stage = SyncStage.FAILED
        progress = 1f
        stepText = reason
        val end = Clock.System.now().toEpochMilliseconds()
        lastDurationSeconds = if (startedAt > 0) (end - startedAt) / 1000f else 0f
        lastSummary = if (results.isEmpty()) "同步失败" else "部分成功"
        needsManualLogin = false
        loginPageVisible = false
        restoreRankOnlySelection()
    }

    /** 结算本次同步（成功或部分成功） */
    fun finishSuccess() {
        stage = SyncStage.DONE
        progress = 1f
        stepText = "同步完成"
        val end = Clock.System.now().toEpochMilliseconds()
        lastDurationSeconds = if (startedAt > 0) (end - startedAt) / 1000f else 0f
        val failed = results.count { !it.success }
        lastSummary = when {
            results.isEmpty() -> "没有需要同步的内容"
            failed == 0 -> "全部成功"
            else -> "$failed 项未成功"
        }
        needsManualLogin = false
        loginPageVisible = false
        authorized = true
        if (lastAuthText.isBlank()) lastAuthText = shortTimeText()
        restoreRankOnlySelection()
    }

    /** 重置运行态（保留授权与历史） */
    fun resetRun() {
        stage = SyncStage.IDLE
        progress = 0f
        stepText = ""
        failure = ""
        needsManualLogin = false
        loginPageVisible = false
    }

    /** 解除授权：清空账号密码 */
    fun revoke() {
        authorized = false
        username = ""
        password = ""
        lastAuthText = ""
        resetRun()
    }

    /** 密码字段是否有内容（用于「自动授权」模式的按钮可用性） */
    val canAuthorize: Boolean
        get() = username.isNotBlank() && password.isNotBlank()

    /** 是否可以开始同步：手动登录模式下只要选了模块就能开始，登录在网页里完成 */
    val canStartSync: Boolean
        get() = selectedTasks.isNotEmpty()

    private fun shortTimeText(): String {
        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val h = now.hour.toString().padStart(2, '0')
        val m = now.minute.toString().padStart(2, '0')
        return "${now.monthNumber}月${now.dayOfMonth}日 $h:$m"
    }

    private fun nowClockText(): String {
        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val h = now.hour.toString().padStart(2, '0')
        val m = now.minute.toString().padStart(2, '0')
        return "${now.monthNumber}月${now.dayOfMonth}日 $h:$m"
    }
}
