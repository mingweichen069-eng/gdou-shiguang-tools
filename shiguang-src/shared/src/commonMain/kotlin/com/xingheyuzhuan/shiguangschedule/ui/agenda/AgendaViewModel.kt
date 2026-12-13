package com.xingheyuzhuan.shiguangschedule.ui.agenda

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xingheyuzhuan.shiguangschedule.data.db.main.AgendaItem
import com.xingheyuzhuan.shiguangschedule.data.db.main.Course
import com.xingheyuzhuan.shiguangschedule.data.db.main.CourseWithWeeks
import com.xingheyuzhuan.shiguangschedule.data.db.main.TimeSlot
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.data.repository.AgendaRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.AppSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.CourseTableRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.StyleSettingsRepository
import com.xingheyuzhuan.shiguangschedule.data.repository.SystemAgendaSeed
import com.xingheyuzhuan.shiguangschedule.data.repository.TimeScheduleRepository
import com.xingheyuzhuan.shiguangschedule.ui.today.AcademicReportData
import com.xingheyuzhuan.shiguangschedule.ui.today.ExamItem
import com.xingheyuzhuan.shiguangschedule.ui.today.parseExamDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import org.koin.core.annotation.KoinViewModel
import kotlin.time.Clock

/** 日程页里的一节课（左侧时间 + 右侧课程卡） */
data class AgendaCourse(
    val course: Course,
    val startTime: String?,
    val endTime: String?
)

/**
 * 「日程」页 ViewModel。
 *
 * - 事项：来自本地 agenda_items 表（用户添加 + 考试自动同步）
 * - 课程：选中日期当天的课表课程（读课表配置 + 作息时间）
 *
 * 节假日调休：与今日课程页一致，假期当天不显示课程。
 */
@KoinViewModel
class AgendaViewModel(
    private val agendaRepository: AgendaRepository,
    private val appSettingsRepository: AppSettingsRepository,
    private val courseTableRepository: CourseTableRepository,
    private val styleSettingsRepository: StyleSettingsRepository,
    private val timeScheduleRepository: TimeScheduleRepository
) : ViewModel() {

    private companion object {
        const val MAX_TIME_SORT_KEY = "99:99"
    }

    private val academicJson = Json { ignoreUnknownKeys = true; isLenient = true }

    val today: LocalDate =
        Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

    private val _selectedDate = MutableStateFlow(today)
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    /** 课表配色（课程卡沿用课程表里的颜色） */
    val gridStyle: StateFlow<ScheduleGridStyle> = styleSettingsRepository.styleFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ScheduleGridStyle())

    /** null = 全部类型 */
    private val _filter = MutableStateFlow<AgendaType?>(null)
    val filter: StateFlow<AgendaType?> = _filter.asStateFlow()

    val items: StateFlow<List<AgendaItem>> = agendaRepository.observePending()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 选中日期所在周次（第 N 周） */
    @OptIn(ExperimentalCoroutinesApi::class)
    val weekNumber: StateFlow<Int?> = combine(
        appSettingsRepository.getAppSettings(),
        _selectedDate
    ) { settings, date ->
        settings.currentCourseTableId to date
    }.flatMapLatest { (tableId, date) ->
        if (tableId.isEmpty()) {
            flowOf(null)
        } else {
            appSettingsRepository.getCourseTableConfigFlow(tableId).map { config ->
                val startDate = config?.semesterStartDate
                if (startDate.isNullOrEmpty() || config == null) {
                    null
                } else {
                    appSettingsRepository.getWeekIndexAtDate(
                        targetDate = date,
                        startDateStr = startDate,
                        firstDayOfWeekInt = config.firstDayOfWeek
                    )?.takeIf { it in 1..config.semesterTotalWeeks }
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 选中日期当天的课程（按开始时间排序） */
    @OptIn(ExperimentalCoroutinesApi::class)
    val courses: StateFlow<List<AgendaCourse>> = combine(
        appSettingsRepository.getAppSettings(),
        _selectedDate
    ) { settings, date ->
        Triple(settings.currentCourseTableId, date, settings.holidays)
    }.flatMapLatest { (tableId, date, holidays) ->
        if (tableId.isEmpty()) {
            flowOf(emptyList())
        } else {
            val isHoliday = holidays.any { it.isHoliday && it.dates.contains(date) }
            if (isHoliday) {
                flowOf(emptyList())
            } else {
                appSettingsRepository.getCourseTableConfigFlow(tableId).flatMapLatest { config ->
                    if (config == null || config.semesterStartDate.isNullOrEmpty()) {
                        flowOf(emptyList())
                    } else {
                        combine(
                            courseTableRepository.getCoursesWithWeeksByDate(tableId, date, config),
                            timeScheduleRepository.observeEffectiveTimeSlots(tableId, date)
                        ) { courses, slots ->
                            toAgendaCourses(courses, slots, date)
                        }
                    }
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        // 每次进入日程页都把考试安排同步成系统事项（幂等，重复导入不会重复）
        viewModelScope.launch {
            appSettingsRepository.observeAcademicReportJson()
                .map { raw ->
                    raw?.takeIf { it.isNotBlank() }?.let {
                        try {
                            academicJson.decodeFromString<AcademicReportData>(it)
                        } catch (e: Exception) {
                            null
                        }
                    }?.exams.orEmpty()
                }
                .distinctUntilChanged()
                .collect { exams ->
                    if (exams.isNotEmpty()) {
                        agendaRepository.syncSystemItems(exams.mapNotNull(::toSystemSeed))
                    }
                }
        }
    }

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
    }

    fun selectFilter(type: AgendaType?) {
        _filter.value = type
    }

    fun saveItem(item: AgendaItem) {
        viewModelScope.launch { agendaRepository.save(item) }
    }

    fun deleteItem(id: String) {
        viewModelScope.launch { agendaRepository.delete(id) }
    }

    fun setCompleted(id: String, done: Boolean) {
        viewModelScope.launch { agendaRepository.setCompleted(id, done) }
    }

    private fun toAgendaCourses(
        courses: List<CourseWithWeeks>,
        slots: List<TimeSlot>,
        date: LocalDate
    ): List<AgendaCourse> {
        val slotMap = slots.associateBy { it.number }
        val day = date.dayOfWeek.isoDayNumber
        return courses
            .filter { it.course.day == day }
            .map { item ->
                val startSlot = slotMap[item.course.startSection]
                val endSlot = slotMap[item.course.endSection]
                AgendaCourse(
                    course = item.course,
                    startTime = item.course.customStartTime ?: startSlot?.startTime,
                    endTime = item.course.customEndTime ?: endSlot?.endTime
                )
            }
            .sortedWith(
                compareBy<AgendaCourse> { it.startTime ?: MAX_TIME_SORT_KEY }
                    .thenBy { it.endTime ?: MAX_TIME_SORT_KEY }
            )
    }

    /** 考试 → 系统日程事项（source = system） */
    private fun toSystemSeed(exam: ExamItem): SystemAgendaSeed? {
        val date = exam.examDate.ifBlank { parseExamDate(exam.time)?.toString() ?: "" }
        if (date.isBlank()) return null
        // 考完的考试不再进日程，避免历史场次把「重要事项」堆满
        val examDay = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
        if (examDay < today) return null

        val timeRange = exam.timeRange.ifBlank { exam.time }
        val match = Regex("""(\d{1,2}:\d{2})\s*[-~—至]\s*(\d{1,2}:\d{2})""").find(timeRange)
        val note = buildList {
            add("考试")
            if (exam.place.isNotBlank()) add("地点 " + exam.place)
            if (exam.seat.isNotBlank()) add("座位 " + exam.seat)
        }.joinToString(" · ")

        return SystemAgendaSeed(
            externalKey = "exam:${exam.course}:$date:$timeRange",
            title = "《${exam.course}》考试",
            date = date,
            note = note,
            startTime = match?.groupValues?.get(1),
            endTime = match?.groupValues?.get(2),
            type = AgendaItem.TYPE_EXAM,
            priority = AgendaItem.IMPORTANT_PRIORITY
        )
    }
}

/** 日程类型：顺序即筛选条的显示顺序 */
enum class AgendaType(val key: String, val label: String) {
    EXAM(AgendaItem.TYPE_EXAM, "考试"),
    HOMEWORK(AgendaItem.TYPE_HOMEWORK, "作业"),
    EXPERIMENT(AgendaItem.TYPE_EXPERIMENT, "实验"),
    CUSTOM(AgendaItem.TYPE_CUSTOM, "自定义"),
    OTHER(AgendaItem.TYPE_OTHER, "其他");

    companion object {
        fun of(key: String?): AgendaType =
            entries.firstOrNull { it.key == key } ?: CUSTOM
    }
}
