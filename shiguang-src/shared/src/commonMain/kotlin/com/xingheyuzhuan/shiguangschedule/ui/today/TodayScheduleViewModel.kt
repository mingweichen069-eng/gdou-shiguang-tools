package com.xingheyuzhuan.shiguangschedule.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseTableConfig
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWithWeeks
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.TimeScheduleRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.core.annotation.KoinViewModel
import kotlin.time.Clock

@KoinViewModel
class TodayScheduleViewModel(
    private val appSettingsRepository: AppSettingsRepository,
    private val courseTableRepository: CourseTableRepository,
    private val styleSettingsRepository: StyleSettingsRepository,
    private val timeScheduleRepository: TimeScheduleRepository
) : ViewModel() {

    companion object {
        private const val DEFAULT_SEMESTER_TOTAL_WEEKS = 20
        private const val MAX_TIME_SORT_KEY = "99:99"
    }

    val gridStyle: StateFlow<ScheduleGridStyle> = styleSettingsRepository.styleFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ScheduleGridStyle())

    private val academicJson = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * 学业概览报告（由网关适配脚本经桥接保存）。
     */
    val academicReport: StateFlow<AcademicReportData?> =
        appSettingsRepository.observeAcademicReportJson()
            .map { json ->
                json?.let {
                    try {
                        academicJson.decodeFromString<AcademicReportData>(it)
                    } catch (e: Exception) {
                        null
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * 空教室查询结果（由网关适配脚本 gdou_emptyroom.js 经桥接保存）。
     * 无数据时为 null，界面显示内置预览数据并明确标注。
     */
    val emptyRoomReport: StateFlow<EmptyRoomReport?> =
        appSettingsRepository.observeEmptyRoomReportJson()
            .map { json ->
                json?.takeIf { it.isNotBlank() }?.let {
                    try {
                        academicJson.decodeFromString<EmptyRoomReport>(it)
                    } catch (e: Exception) {
                        null
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * 手动添加的培养方案规则（与后台自动下发规则同 schema）。
     * 优先于适配脚本内置规则，用于「公选学分进度」的方案要求值。
     */
    val cultivationPlan: StateFlow<CultivationPlan?> =
        appSettingsRepository.observeCultivationPlanJson()
            .map { json ->
                json?.takeIf { it.isNotBlank() }?.let {
                    try {
                        academicJson.decodeFromString<CultivationPlan>(it)
                    } catch (e: Exception) {
                        null
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * 解析并保存手动添加的培养方案（粘贴文档文本或规则 JSON）。
     * @return 是否解析成功
     */
    fun saveCultivationPlan(text: String): Boolean {
        val plan = parseCultivationPlan(text) ?: return false
        viewModelScope.launch {
            appSettingsRepository.saveCultivationPlanJson(
                academicJson.encodeToString(CultivationPlan.serializer(), plan)
            )
        }
        return true
    }

    /** 清除手动培养方案，回退到内置规则。 */
    fun clearCultivationPlan() {
        viewModelScope.launch { appSettingsRepository.saveCultivationPlanJson("") }
    }

    /** 当前选中学期标识（xn|xqm），空表示最新学期。 */
    val activeTerm: StateFlow<String?> = appSettingsRepository.observeActiveTerm()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun setActiveTerm(termKey: String) {
        viewModelScope.launch { appSettingsRepository.saveActiveTerm(termKey) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<TodayUiState> = appSettingsRepository.getAppSettings()
        .flatMapLatest { settings ->
            val tableId = settings.currentCourseTableId
            val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val dayOfWeek = today.dayOfWeek.isoDayNumber

            combine(
                appSettingsRepository.calculateCurrentWeekFromDb(),
                appSettingsRepository.getCourseTableConfigFlow(tableId),
                timeScheduleRepository.observeEffectiveTimeSlots(tableId, today)
            ) { weekIndex: Int?, config: CourseTableConfig?, timeSlots: List<TimeSlot> ->

                val startDate = config?.semesterStartDate?.let {
                    try { LocalDate.parse(it) } catch (e: Exception) { null }
                }

                val totalWeeks = config?.semesterTotalWeeks ?: DEFAULT_SEMESTER_TOTAL_WEEKS
                val firstDayOfWeek = config?.firstDayOfWeek ?: DayOfWeek.MONDAY.isoDayNumber

                // 判定今天是否处于生效的假期中
                val isSkippedDay = settings.holidays.any { holiday ->
                    holiday.isHoliday && holiday.dates.contains(today)
                }

                val status = when {
                    config?.semesterStartDate == null -> TodayStatus.NoSemesterConfig
                    startDate != null && today < startDate -> TodayStatus.Vacation
                    weekIndex == null -> TodayStatus.SemesterEnded
                    else -> TodayStatus.Normal
                }

                // 记录状态与精准计算所需的物理配置
                DataSnapshot(
                    status = status,
                    weekIndex = weekIndex,
                    timeSlots = timeSlots,
                    startDate = startDate,
                    totalWeeks = totalWeeks,
                    firstDayOfWeek = firstDayOfWeek,
                    isSkippedDay = isSkippedDay
                )
            }.flatMapLatest { snapshot ->
                // 只有 Normal 状态且不是跳过日期时才查询数据库
                if (snapshot.status == TodayStatus.Normal && snapshot.weekIndex != null && !snapshot.isSkippedDay) {
                    courseTableRepository.getCoursesForDay(tableId, snapshot.weekIndex, dayOfWeek).map { courses ->
                        createSuccessState(courses, snapshot, today)
                    }
                } else {
                    // 如果是跳过日期或非正常学期状态，直接返回空课程列表
                    flowOf(createSuccessState(emptyList(), snapshot, today))
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TodayUiState.Loading)

    /**
     * 内部辅助快照类
     */
    private data class DataSnapshot(
        val status: TodayStatus,
        val weekIndex: Int?,
        val timeSlots: List<TimeSlot>,
        val startDate: LocalDate?,
        val totalWeeks: Int,
        val firstDayOfWeek: Int,
        val isSkippedDay: Boolean
    )

    private fun createSuccessState(
        courses: List<CourseWithWeeks>,
        snapshot: DataSnapshot,
        today: LocalDate
    ): TodayUiState.Success {
        val slotMap = snapshot.timeSlots.associateBy { it.number }

        val displayModels = courses.map { item ->
            val startSlot = slotMap[item.course.startSection]
            val endSlot = slotMap[item.course.endSection]
            CourseDisplayModel(
                course = item.course,
                startTime = item.course.customStartTime ?: startSlot?.startTime,
                endTime = item.course.customEndTime ?: endSlot?.endTime
            )
        }.sortedWith(
            compareBy<CourseDisplayModel> { it.startTime ?: MAX_TIME_SORT_KEY }
                .thenBy { it.endTime ?: MAX_TIME_SORT_KEY }
        )

        return TodayUiState.Success(
            courses = displayModels,
            weekIndex = snapshot.weekIndex ?: 0,
            today = today,
            status = snapshot.status,
            startDate = snapshot.startDate,
            totalWeeks = snapshot.totalWeeks,
            firstDayOfWeek = snapshot.firstDayOfWeek
        )
    }
}

data class CourseDisplayModel(
    val course: Course,
    val startTime: String?,
    val endTime: String?
)

/** 学业概览：一个统计分组 */
@Serializable
data class AcademicSection(
    val title: String,
    val lines: List<String> = emptyList()
)

/** 学业概览：成绩统计汇总 */
@Serializable
data class GradeStats(
    val earnedCredit: Double = 0.0,
    val avgGradePoint: Double = 0.0,
    val attemptedCredit: Double = 0.0,
    val courseCount: Int = 0,
    /** 本学期口径：已修学分 */
    val earnedCreditCurrent: Double = 0.0,
    /** 本学期口径：平均绩点 */
    val avgGpaCurrent: Double = 0.0,
    /** 本学期课程数 */
    val courseCountCurrent: Int = 0
)

/** 学业概览：单条成绩记录 */
@Serializable
data class GradeItem(
    val term: String = "",
    val course: String = "",
    val score: String = "",
    val credit: Double = 0.0,
    val gradePoint: Double = 0.0,
    val type: String = "",
    val module: String = "",
    val passed: Boolean = false
)

/** 学业概览：成绩页数据（统计 + 明细） */
@Serializable
data class GradeData(
    val stats: GradeStats = GradeStats(),
    val list: List<GradeItem> = emptyList()
)

/** 学业概览：单条考试安排 */
@Serializable
data class ExamItem(
    val term: String = "",
    val course: String = "",
    val time: String = "",
    val place: String = "",
    val seat: String = "",
    /** ISO 日期 yyyy-MM-dd，用于判定已考 / 倒计时；无法解析时为空 */
    val examDate: String = "",
    /** 考试时段原文，如 19:10-21:10 */
    val timeRange: String = ""
)

/** 学业概览：学生身份信息（首页小字 + 培养方案学院比对用） */
@Serializable
data class StudentProfile(
    val name: String = "",
    val className: String = "",
    val studentId: String = "",
    val college: String = ""
)

/** 学业概览：排名信息（学工适配器回传，可在界面隐藏） */
@Serializable
data class RankInfo(
    val majorRank: String = "",
    val majorTotal: String = "",
    val semester: String = "",
    val hidden: Boolean = false
)

/**
 * V53：教务「平均学分绩点排名查询」的结果（原样缓存，不做二次计算）。
 *
 * 这张表是官方口径，App 不再自己算 GPA —— 之前几版反复对不上的根源就是
 * 自算公式和教务评优口径永远差一点。这里只做搬运与展示。
 */
@Serializable
data class RankBoardData(
    /** 抓取时间 yyyy-MM-dd HH:mm */
    val savedAt: String = "",
    /** 统计范围：班级 / 年级专业 */
    val scope: String = "班级",
    /** 学期范围原文，如「全部」或「2025-2026-1」 */
    val termRange: String = "全部",
    /** 课程范围原文，如「主修」 */
    val courseScope: String = "主修",
    /** 统计方式：正考 / 最大值 / 首次通过 */
    val statMode: String = "最大值",
    /** 结果行（教务只返回本人一条） */
    val rows: List<RankRowData> = emptyList()
)

/** 排名表的一行（列与教务页面一致：学号 / 姓名 / 平均学分绩点 / 名次 / 学院 / 年级） */
@Serializable
data class RankRowData(
    val studentId: String = "",
    val name: String = "",
    val gpa: String = "",
    val rank: String = "",
    val college: String = "",
    val grade: String = "",
    val major: String = "",
    val className: String = ""
)

/** 学期可选项（成绩 / 考试页换学期查询） */
@Serializable
data class TermOption(
    val xn: String = "",
    val xqm: String = "",
    val label: String = ""
)

/** 学业概览：公选课模块学分 */
@Serializable
data class PublicCreditModule(
    val name: String = "",
    val credit: Double = 0.0,
    val count: Int = 0,
    val required: Double? = null
)

/** 学业概览：培养方案匹配结果（本地规则命中情况） */
@Serializable
data class PlanInfo(
    val major: String = "",
    val grade: String = "",
    val matched: Boolean = false,
    val manual: Boolean = false,
    val publicElective: Double? = null,
    val totalCredits: Double? = null,
    val innovation: Double? = null,
    val modules: Map<String, Double> = emptyMap(),
    val moduleNames: List<String> = emptyList(),
    /** 教务模块名 → 规则模块名的归一映射（避免别名导致要求匹配不上） */
    val moduleAliases: Map<String, String> = emptyMap(),
    val source: String = ""
)

/** 学业概览：公选学分页数据 */
@Serializable
data class PublicCreditData(
    val total: Double = 0.0,
    val count: Int = 0,
    val modules: List<PublicCreditModule> = emptyList(),
    val plan: PlanInfo? = null
)

/**
 * 学业概览报告（适配脚本保存的结构化 JSON）。
 * v2.0 起新增 grades / exams / publicCredits 三个分区，分别对应
 * 「成绩 / 考试 / 公选学分」三个标签页；旧字段保留，向后兼容。
 */
@Serializable
data class AcademicReportData(
    val savedAt: String = "",
    val summary: List<String> = emptyList(),
    val sections: List<AcademicSection> = emptyList(),
    val grades: GradeData? = null,
    val exams: List<ExamItem> = emptyList(),
    val publicCredits: PublicCreditData? = null,
    val courses: List<CourseCreditItem> = emptyList(),
    /** 学生身份信息 */
    val profile: StudentProfile? = null,
    /** 排名信息 */
    val rank: RankInfo? = null,
    /** V53：教务官方的平均学分绩点排名表（「排名」页展示，原样搬运不做重算） */
    val rankBoard: RankBoardData? = null,
    /** V53：导入时按「统计范围 × 统计方式」抓的全部组合，成绩页筛选只读这里 */
    val rankBoards: List<RankBoardData> = emptyList(),
    /** 教务「起始/终止学年学期」下拉里的全部选项（导入时抓回，筛选弹窗直接照搬） */
    val rankTermChoices: List<String> = emptyList(),
    /** V53：上一次排名同步失败时留下的诊断文本（成绩页排名卡可复制，用于定位页面结构） */
    val rankDebugText: String? = null,
    /** 学期清单（驱动换学期下拉） */
    val terms: List<TermOption> = emptyList(),
    /** 当前选中学期标识 xn|xqm；空表示最新学期 */
    val activeTerm: String = ""
)

// ==================== 空教室查询（V18） ====================

/** 空教室：单个时间段（如「早八 08:00 — 10:00」） */
@Serializable
data class EmptyRoomSlot(
    val key: String = "",
    val name: String = "",
    val timeRange: String = "",
    /** 空闲教室数 */
    val freeCount: Int = 0,
    /** 该时段参与统计的教室总数（进度条分母） */
    val totalCount: Int = 0,
    /** 空闲教室名称列表（点「查看教室」展开） */
    val rooms: List<String> = emptyList()
)

/** 空教室：单栋教学楼 */
@Serializable
data class EmptyRoomBuilding(
    val key: String = "",
    val name: String = "",
    /** 教务楼号 lh 参数 */
    val lh: String = "",
    val slots: List<EmptyRoomSlot> = emptyList()
)

/**
 * 空教室查询结果（gdou_emptyroom.js 经 saveEmptyRoomReport 保存）。
 * isReal=false 表示界面展示的是内置预览数据，probeLog 为探测面板回传的原始请求日志。
 */
/** 单个日期的空教室结果；V28 起一次登录会缓存所选日期前后多天 */
@Serializable
data class EmptyRoomDay(
    val date: String = "",
    val weekInfo: String = "",
    val buildings: List<EmptyRoomBuilding> = emptyList(),
    /** 该天属于哪一次批量导入（用批量中心日期标识），用于按时间段保留缓存 */
    val batchCenter: String = ""
)

@Serializable
data class EmptyRoomReport(
    val date: String = "",
    val weekInfo: String = "",
    val savedAt: String = "",
    val isReal: Boolean = false,
    val buildings: List<EmptyRoomBuilding> = emptyList(),
    /** 多日期缓存；旧版只有顶层 date/buildings，读取时自动兼容 */
    val days: List<EmptyRoomDay> = emptyList(),
    val probeLog: String = ""
)

/** 五个兜底时间段（与教务 1-10 节对应：1-2 / 3-4 / 5-6 / 7-8 / 9-10）；真实数据以脚本读取的节次为准 */
val EMPTY_ROOM_SLOT_TEMPLATE = listOf(
    EmptyRoomSlot(key = "s1", name = "早八", timeRange = "08:00 — 10:00"),
    EmptyRoomSlot(key = "s2", name = "上午第二节", timeRange = "10:00 — 12:00"),
    EmptyRoomSlot(key = "s3", name = "下午第一节", timeRange = "14:00 — 16:00"),
    EmptyRoomSlot(key = "s4", name = "下午第二节", timeRange = "16:00 — 18:00"),
    EmptyRoomSlot(key = "s5", name = "晚上", timeRange = "19:00 — 21:00")
)

/** 三栋教学楼（湖光校区，lh 来自 PC 端「查询空闲教室」页下拉框） */
val EMPTY_ROOM_BUILDINGS = listOf(
    EmptyRoomBuilding(key = "guangxue", name = "广学楼", lh = "18"),
    EmptyRoomBuilding(key = "mingde", name = "明德楼", lh = "1"),
    EmptyRoomBuilding(key = "zhonghai", name = "钟海楼", lh = "17")
)

/** 内置预览数据：结构完整、明确标注为预览，用于无真实数据时展示 UI 效果 */
fun previewEmptyRoomReport(date: String): EmptyRoomReport = EmptyRoomReport(
    date = date,
    weekInfo = "",
    isReal = false,
    buildings = listOf(
        EmptyRoomBuilding(key = "guangxue", name = "广学楼", lh = "18", slots = listOf(
            EMPTY_ROOM_SLOT_TEMPLATE[0].copy(freeCount = 6, totalCount = 12, rooms = listOf("广学楼 101", "广学楼 103", "广学楼 105", "广学楼 201", "广学楼 203", "广学楼 205")),
            EMPTY_ROOM_SLOT_TEMPLATE[1].copy(freeCount = 3, totalCount = 12, rooms = listOf("广学楼 102", "广学楼 104", "广学楼 202")),
            EMPTY_ROOM_SLOT_TEMPLATE[2].copy(freeCount = 9, totalCount = 12, rooms = listOf("广学楼 101", "广学楼 102", "广学楼 103", "广学楼 104", "广学楼 105", "广学楼 201", "广学楼 202", "广学楼 203", "广学楼 205")),
            EMPTY_ROOM_SLOT_TEMPLATE[3].copy(freeCount = 2, totalCount = 12, rooms = listOf("广学楼 201", "广学楼 204")),
            EMPTY_ROOM_SLOT_TEMPLATE[4].copy(freeCount = 7, totalCount = 12, rooms = listOf("广学楼 101", "广学楼 103", "广学楼 105", "广学楼 201", "广学楼 203", "广学楼 204", "广学楼 205"))
        )),
        EmptyRoomBuilding(key = "mingde", name = "明德楼", lh = "1", slots = listOf(
            EMPTY_ROOM_SLOT_TEMPLATE[0].copy(freeCount = 2, totalCount = 10, rooms = listOf("明德楼 B201", "明德楼 B203")),
            EMPTY_ROOM_SLOT_TEMPLATE[1].copy(freeCount = 0, totalCount = 10),
            EMPTY_ROOM_SLOT_TEMPLATE[2].copy(freeCount = 5, totalCount = 10, rooms = listOf("明德楼 A101", "明德楼 A102", "明德楼 B201", "明德楼 B202", "明德楼 B203")),
            EMPTY_ROOM_SLOT_TEMPLATE[3].copy(freeCount = 4, totalCount = 10, rooms = listOf("明德楼 A101", "明德楼 A103", "明德楼 B202", "明德楼 B204")),
            EMPTY_ROOM_SLOT_TEMPLATE[4].copy(freeCount = 6, totalCount = 10, rooms = listOf("明德楼 A101", "明德楼 A102", "明德楼 A103", "明德楼 B201", "明德楼 B203", "明德楼 B204"))
        )),
        EmptyRoomBuilding(key = "zhonghai", name = "钟海楼", lh = "17", slots = listOf(
            EMPTY_ROOM_SLOT_TEMPLATE[0].copy(freeCount = 4, totalCount = 12, rooms = listOf("钟海楼 0301", "钟海楼 0302", "钟海楼 0401", "钟海楼 0503")),
            EMPTY_ROOM_SLOT_TEMPLATE[1].copy(freeCount = 1, totalCount = 12, rooms = listOf("钟海楼 0202")),
            EMPTY_ROOM_SLOT_TEMPLATE[2].copy(freeCount = 8, totalCount = 12, rooms = listOf("钟海楼 0101", "钟海楼 0102", "钟海楼 0201", "钟海楼 0203", "钟海楼 0301", "钟海楼 0303", "钟海楼 0402", "钟海楼 0501")),
            EMPTY_ROOM_SLOT_TEMPLATE[3].copy(freeCount = 0, totalCount = 12),
            EMPTY_ROOM_SLOT_TEMPLATE[4].copy(freeCount = 3, totalCount = 12, rooms = listOf("钟海楼 0103", "钟海楼 0302", "钟海楼 0403"))
        ))
    )
)

/** 学业概览：具体课程学分明细（来自选课记录） */
@Serializable
data class CourseCreditItem(
    val course: String = "",
    val code: String = "",
    val credit: Double = 0.0,
    val term: String = "",
    val xn: String = "",
    val xq: String = "",
    val nature: String = "",
    val category: String = "",
    val module: String = "",
    val teacher: String = "",
    val place: String = ""
)

/**
 * 培养方案规则（schema: plan_rules/v1）。
 * 手动添加入口与后台自动下发共用此结构，后期替换数据来源无需改 UI。
 */
@Serializable
data class CultivationPlan(
    val major: String = "",
    val grade: String = "",
    /** 培养方案所属学院（用于与教务 profile.college 比对） */
    val college: String = "",
    val totalCredits: Double? = null,
    val publicElective: Double? = null,
    val innovation: Double? = null,
    val modules: Map<String, Double> = emptyMap(),
    val moduleNames: List<String> = emptyList(),
    val moduleAliases: Map<String, String> = emptyMap(),
    val source: String = "手动添加"
)

/**
 * 解析培养方案文档文本（与 培养方案工具/解析培养方案.py 同款正则）。
 * 支持：从 PDF 复制出的文字、.txt/.md 文本，或单条规则 JSON。
 */
fun parseCultivationPlan(text: String): CultivationPlan? {
    val t = text.trim()
    if (t.isEmpty()) return null
    if (t.startsWith("{")) {
        return try {
            val j = Json { ignoreUnknownKeys = true; isLenient = true }
            j.decodeFromString<CultivationPlan>(t)
                .takeIf { it.totalCredits != null || it.publicElective != null }
        } catch (e: Exception) {
            null
        }
    }
    // 全部使用 Kotlin 原始字符串，保证 \d / \s 等正则转义按字面传给 Regex 引擎
    var flat = t.replace(Regex("""[ \t]*\n[ \t]*"""), " ").replace(Regex(" {2,}"), " ")
    // PDF 提取常把中文词断开（"大数 据及信息技术类"），归一化
    repeat(2) {
        flat = flat.replace(Regex("""([一-龥])\s+([一-龥])""")) { m ->
            m.groupValues[1] + m.groupValues[2]
        }
    }

    fun pick(pattern: String): Double? =
        Regex(pattern).find(flat)?.groupValues?.get(1)?.toDoubleOrNull()

    val total = pick("""总学分\s*[:：]?\s*(\d+(?:\.\d+)?)\s*分?""")
        ?: pick("""合计\s*(\d+(?:\.\d+)?)\s*100""")
    val public = pick("""通识教育课\s*必修\s*[\d.]+\s*[\d.]+\s*\d+\s*\d+\s*(?:任选|选修)\s*(\d+(?:\.\d+)?)""")
        ?: pick("""(?:任选|选修)\s*(\d+(?:\.\d+)?)\s*学分""")
    val innovation = pick("""通识实践与创新训练\s*必修\s*(\d+(?:\.\d+)?)""")
    val major = Regex("""([一-龥A-Za-z（）()]{2,20}?)专业\s*人才培养方案""")
        .find(flat)?.groupValues?.get(1)?.trim() ?: ""
    val college = Regex("""([一-龥]{2,12}?)学院""")
        .find(flat)?.groupValues?.get(1)?.plus("学院")?.trim() ?: ""
    val grade = Regex("""(20\d{2})\s*(?:级|年|版)""").find(flat)?.groupValues?.get(1) ?: ""

    val modules = mutableMapOf<String, Double>()
    Regex("""([一-龥]{2,12}?)(?:课程)?\s*最低\s*(\d+(?:\.\d+)?)\s*学分""")
        .findAll(flat).forEach { m ->
            val name = m.groupValues[1].trim()
            val v = m.groupValues[2].toDoubleOrNull()
            if (v != null && name.length >= 2) {
                val key = when {
                    name.contains("艺术") -> "人文艺术类"
                    name.contains("大数据") -> "大数据及信息技术类"
                    name.contains("外语") -> "外语拓展类"
                    else -> name
                }
                modules[key] = v
            }
        }
    if (total == null && public == null) return null
    return CultivationPlan(
        major = major, grade = grade, college = college,
        totalCredits = total, publicElective = public,
        innovation = innovation, modules = modules,
        source = "手动添加"
    )
}

/** 考试日程状态：已考 / 待考 / 无日期 */
enum class ExamStatus { Past, Upcoming, Undated }

/** 单场考试的展示派生信息 */
data class ExamDisplay(
    val item: ExamItem,
    val status: ExamStatus,
    /** 距考试天数；0 表示今天；负数为已考；无日期为 null */
    val daysLeft: Long?,
    /** 解析出的 ISO 日期 */
    val date: LocalDate?
)

/** 从考试时间原文解析日期，兼容 2026-12-02(19:10-21:10) / 2026年12月02日 等格式 */
fun parseExamDate(timeText: String): LocalDate? {
    val m = Regex("""(20\d{2})[-/年.](\d{1,2})[-/月.](\d{1,2})""").find(timeText) ?: return null
    return try {
        LocalDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
    } catch (e: Exception) {
        null
    }
}

/** 派生考试展示状态与倒计时（相对今天） */
fun ExamItem.toDisplay(today: LocalDate): ExamDisplay {
    val date = examDate.takeIf { it.isNotBlank() }?.let {
        try { LocalDate.parse(it) } catch (e: Exception) { parseExamDate(time) }
    } ?: parseExamDate(time)
    if (date == null) return ExamDisplay(this, ExamStatus.Undated, null, null)
    val days = today.daysUntil(date).toLong()
    val status = when {
        days < 0 -> ExamStatus.Past
        else -> ExamStatus.Upcoming
    }
    return ExamDisplay(this, status, days, date)
}

// ==================== 学期 / 年级推断 ====================
// 规则（用户定义）：
//   上学期：8/15 - 次年 1/30；下学期：2/15 - 7/30。
//   区间外的寒假(1/31-2/14)就近归下学期、暑假(7/31-8/14)就近归上学期。
//   年级由入学年份（学号前 4 位）相对学年起点推断：起点-入学+1 = 大一/大二/…

/** 学期+年级推断结果。label 形如「大一上」「大二下」，schoolYear 形如「2025-2026」 */
data class TermGradeLabel(
    val schoolYear: String,
    val termNo: Int,
    val gradeLabel: String,
    val label: String
)

private val CN_NUM = arrayOf("", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十")

private fun gradeChinese(n: Int): String =
    if (n in 1..10) CN_NUM[n] else n.toString()

/** 由具体日期推断学期与年级；enrollYear 为空时 gradeLabel 为空，只给学期 */
fun inferTermGrade(date: LocalDate, enrollYear: Int?): TermGradeLabel {
    val y = date.year
    val m = date.monthNumber
    val d = date.dayOfMonth
    val (yearStart, termNo) = when {
        m in 8..12 -> y to 1                       // 秋季学期
        m == 1 && d <= 30 -> (y - 1) to 1          // 1 月仍属上学年秋季
        m == 1 -> (y - 1) to 2                     // 1/31 寒假归春季
        m == 2 -> (y - 1) to 2                     // 2 月（含寒假尾）归春季
        m == 7 && d > 30 -> y to 1                 // 7/31 暑假归秋季
        m in 3..7 -> (y - 1) to 2                  // 春季学期
        else -> (y - 1) to 2                       // 兜底
    }
    return buildLabel(yearStart, termNo, enrollYear)
}

/** 由学年+学期代码推断（课程记录用）。xq: "3"=第1学期，"12"=第2学期，"16"=第3学期 */
fun inferTermGradeFromXnXq(xn: String, xq: String, enrollYear: Int?): TermGradeLabel {
    val yearStart = Regex("(20\\d{2})").find(xn.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
    if (yearStart == null) return TermGradeLabel("", 0, "", "")
    val termNo = when (xq.trim()) {
        "3", "1" -> 1
        "12", "2" -> 2
        "16", "3" -> 3
        else -> 1
    }
    return buildLabel(yearStart, termNo, enrollYear)
}

private fun buildLabel(yearStart: Int, termNo: Int, enrollYear: Int?): TermGradeLabel {
    val schoolYear = "$yearStart-${yearStart + 1}"
    val gradeNum = enrollYear?.let { yearStart - it + 1 }
    val gradeLabel = when {
        gradeNum == null -> ""
        gradeNum in 1..10 -> "大${gradeChinese(gradeNum)}"
        gradeNum > 10 -> "研究生${gradeNum}"
        else -> ""
    }
    val termCn = when (termNo) { 1 -> "上"; 2 -> "下"; else -> "短" }
    val label = if (gradeLabel.isNotBlank()) gradeLabel + termCn else "第${termNo}学期"
    return TermGradeLabel(schoolYear, termNo, gradeLabel, label)
}

/** 从学号取入学年份（前 4 位，合法范围 2000-2099）；取不到返回 null */
fun enrollYearFrom(studentId: String?): Int? {
    if (studentId.isNullOrBlank() || studentId.length < 4) return null
    val y = studentId.take(4).toIntOrNull() ?: return null
    return if (y in 2000..2099) y else null
}

/**
 * V57：入学年份的多来源兜底。
 *
 * 适配脚本的 extractProfile 只回传 专业 / 年级 / 学院，**从来没有写过学号**，
 * 所以 report.profile.studentId 一直是空串——V56 里「按学年推断年级」的分支从未执行，
 * 成绩页仍然是老样子（按位置：最下 = 大一上）。
 *
 * 顺位：profile.studentId → 排名缓存的「年级 / 学号」列 → 登录账号（统一身份认证用学号）。
 * 排名缓存里全班的年级相同，取任意一行都等价；都没有才返回 null（界面会提示按顺序推测）。
 */
fun enrollYearOf(report: AcademicReportData?, fallbackAccount: String? = null): Int? {
    val candidates = buildList {
        add(report?.profile?.studentId.orEmpty())
        val boards = report?.rankBoards.orEmpty().ifEmpty { listOfNotNull(report?.rankBoard) }
        boards.forEach { b ->
            b.rows.forEach {
                add(it.grade)
                add(it.studentId)
            }
        }
        add(fallbackAccount.orEmpty())
    }
    for (c in candidates) {
        val t = c.trim()
        if (t.length < 4) continue
        val y = t.take(4).toIntOrNull() ?: continue
        if (y in 2000..2100) return y
    }
    return null
}

enum class TodayStatus { Normal, NoSemesterConfig, SemesterEnded, Vacation }

sealed class TodayUiState {
    data object Loading : TodayUiState()
    data class Success(
        val courses: List<CourseDisplayModel>,
        val weekIndex: Int,
        val today: LocalDate,
        val status: TodayStatus,
        val startDate: LocalDate?,
        val totalWeeks: Int,
        val firstDayOfWeek: Int
    ) : TodayUiState()
}