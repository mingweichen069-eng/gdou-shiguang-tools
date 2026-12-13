package com.xingheyuzhuan.shiguangschedule.ui.agenda

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.data.db.main.AgendaItem
import com.xingheyuzhuan.shiguangschedule.data.model.DualColor
import com.xingheyuzhuan.shiguangschedule.data.model.ScheduleGridStyle
import com.xingheyuzhuan.shiguangschedule.ui.components.LocalScaffoldPadding
import com.xingheyuzhuan.shiguangschedule.ui.theme.LocalIsDarkTheme
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.vectorResource
import org.koin.compose.viewmodel.koinViewModel
import shiguangschedule.shared.generated.resources.Res
import shiguangschedule.shared.generated.resources.add_24px
import shiguangschedule.shared.generated.resources.award_star_24px
import shiguangschedule.shared.generated.resources.build_24px
import shiguangschedule.shared.generated.resources.calendar_today_24px
import shiguangschedule.shared.generated.resources.check_circle_24px
import shiguangschedule.shared.generated.resources.chevron_right_24px
import shiguangschedule.shared.generated.resources.close_24px
import shiguangschedule.shared.generated.resources.delete_24px
import shiguangschedule.shared.generated.resources.info_24px
import shiguangschedule.shared.generated.resources.schedule_24px
import shiguangschedule.shared.generated.resources.sticky_note_2_24px
import kotlin.time.Clock

/**
 * 「日程」一级页面。
 *
 * 版面参考：日程类 App 的「重要事项 · 一目了然」首页（周条 + 类型筛选 + 分组列表 + 添加按钮），
 * 课程区块沿用原拾光课程表「今日课表」的时间轴卡片（左侧时间、右侧浅色卡片）。
 *
 * 数据来源：
 * - 事项：本地 agenda_items（用户添加 + 考试安排自动同步）
 * - 课程：选中日期的课表课程
 */
@Composable
fun AgendaScreen(
    viewModel: AgendaViewModel = koinViewModel()
) {
    val items by viewModel.items.collectAsState()
    val courses by viewModel.courses.collectAsState()
    val selectedDate by viewModel.selectedDate.collectAsState()
    val filter by viewModel.filter.collectAsState()
    val weekNumber by viewModel.weekNumber.collectAsState()
    val gridStyle by viewModel.gridStyle.collectAsState()

    val today = viewModel.today

    // null 表示弹窗关闭；AgendaDraft 为空 id 表示新增
    var editing by remember { mutableStateOf<AgendaDraft?>(null) }

    val scaffoldPadding = LocalScaffoldPadding.current
    val cs = MaterialTheme.colorScheme

    val sections = remember(items, filter, selectedDate, today) {
        buildAgendaSections(items, filter, selectedDate, today)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surface)
            .padding(top = scaffoldPadding.calculateTopPadding())
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            AgendaHeader()

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    bottom = scaffoldPadding.calculateBottomPadding() + 76.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item("week") {
                    AgendaWeekStrip(
                        selectedDate = selectedDate,
                        today = today,
                        items = items,
                        onSelect = viewModel::selectDate
                    )
                }
                item("filter") {
                    AgendaFilterRow(
                        filter = filter,
                        onSelect = viewModel::selectFilter
                    )
                }

                // 课程区块：只在「全部类型」下展示，筛选某一类型时不干扰
                if (filter == null && courses.isNotEmpty()) {
                    item("courses") {
                        CourseSection(
                            courses = courses,
                            date = selectedDate,
                            weekNumber = weekNumber,
                            gridStyle = gridStyle,
                            today = today
                        )
                    }
                }

                sections.forEach { section ->
                    item("section-${section.key}") {
                        SectionHeader(section = section)
                    }
                    items(section.items, key = { it.id }) { item ->
                        AgendaItemRow(
                            item = item,
                            today = today,
                            section = section,
                            onClick = { editing = AgendaDraft.from(item) }
                        )
                    }
                }

                if (sections.isEmpty() && (filter != null || courses.isEmpty())) {
                    item("empty") { EmptyAgendaHint(filter) }
                }

                item("footer") { Spacer(modifier = Modifier.height(8.dp)) }
            }
        }

        // 底部：提示条 + 添加日程
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = scaffoldPadding.calculateBottomPadding() + 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(cs.surfaceContainerHighest.copy(alpha = 0.75f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = vectorResource(Res.drawable.info_24px),
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "考试会自动显示，也可手动添加",
                    fontSize = 11.sp,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    lineHeight = 15.sp
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = cs.primary,
                modifier = Modifier.clickable {
                    editing = AgendaDraft.newOn(selectedDate)
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = vectorResource(Res.drawable.add_24px),
                        contentDescription = null,
                        tint = cs.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "添加日程",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onPrimary
                    )
                }
            }
        }
    }

    editing?.let { draft ->
        AgendaEditorDialog(
            draft = draft,
            onDismiss = { editing = null },
            onSave = { item ->
                viewModel.saveItem(item)
                editing = null
            },
            onDelete = { id ->
                viewModel.deleteItem(id)
                editing = null
            },
            onComplete = { id ->
                viewModel.setCompleted(id, true)
                editing = null
            }
        )
    }
}

/** 页头：日程 + 副标题 */
@Composable
private fun AgendaHeader() {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp)
    ) {
        Text(
            text = "日程",
            fontSize = 26.sp,
            fontWeight = FontWeight.ExtraBold,
            color = cs.onSurface
        )
        Text(
            text = "重要事项 · 一目了然",
            fontSize = 12.sp,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

/** 顶部一周日期条：点击切换选中日期，圆点表示当天有事项 */
@Composable
private fun AgendaWeekStrip(
    selectedDate: LocalDate,
    today: LocalDate,
    items: List<AgendaItem>,
    onSelect: (LocalDate) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val weekStart = remember(selectedDate) {
        selectedDate.minus(DatePeriod(days = selectedDate.dayOfWeek.isoDayNumber - 1))
    }
    val days = remember(weekStart) { (0..6).map { weekStart.plus(DatePeriod(days = it)) } }

    // 每天的重磅程度：有重要事项 → 红点；有普通事项 → 蓝点；没有 → 灰点
    val dotColors = remember(items, days) {
        days.map { day ->
            val dayItems = items.filter { it.date == day.toString() }
            when {
                dayItems.isEmpty() -> cs.outlineVariant
                dayItems.any { it.priority >= AgendaItem.IMPORTANT_PRIORITY } -> cs.error
                else -> cs.primary
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        days.forEachIndexed { index, day ->
            val selected = day == selectedDate
            val bg by animateColorAsState(
                targetValue = if (selected) cs.primary else Color.Transparent,
                label = "dayBg"
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(bg)
                    .clickable { onSelect(day) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = weekdayShort(day),
                    fontSize = 11.sp,
                    color = if (selected) cs.onPrimary.copy(alpha = 0.9f) else cs.onSurfaceVariant
                )
                Text(
                    text = "${day.month.number}.${day.day}",
                    fontSize = 14.sp,
                    fontWeight = if (selected || day == today) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        selected -> cs.onPrimary
                        day == today -> cs.primary
                        else -> cs.onSurface
                    },
                    modifier = Modifier.padding(top = 2.dp)
                )
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (selected) cs.onPrimary else dotColors[index])
                )
            }
        }
    }
}

/** 类型筛选：全部 + 五种类型 */
@Composable
private fun AgendaFilterRow(
    filter: AgendaType?,
    onSelect: (AgendaType?) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val options = remember { listOf<AgendaType?>(null) + AgendaType.entries }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { type ->
            val selected = filter == type
            val label = type?.label ?: "全部"
            val icon = typeIcon(type)
            val bg by animateColorAsState(
                targetValue = if (selected) cs.primary else cs.surfaceContainerHighest.copy(alpha = 0.7f),
                label = "chipBg"
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(bg)
                    .clickable { onSelect(type) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) cs.onPrimary else typeTint(type),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) cs.onPrimary else cs.onSurfaceVariant
                )
            }
        }
    }
}

/** 分组标题：图标 + 标题 + 小字 + 右侧数量 */
@Composable
private fun SectionHeader(section: AgendaSectionData) {
    val cs = MaterialTheme.colorScheme
    val tint = sectionTint(section.key)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = sectionIcon(section.key),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = section.title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = cs.onSurface
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = section.hint,
            fontSize = 11.sp,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Surface(
            shape = RoundedCornerShape(50),
            color = tint.copy(alpha = 0.14f)
        ) {
            Text(
                text = "${section.items.size} 项",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = tint,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

/** 单条事项 */
@Composable
private fun AgendaItemRow(
    item: AgendaItem,
    today: LocalDate,
    section: AgendaSectionData,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val type = AgendaType.of(item.type)
    val tint = typeTint(type)
    val background = if (section.key == SECTION_IMPORTANT) {
        cs.errorContainer.copy(alpha = 0.35f)
    } else {
        cs.surfaceContainerLow
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = background,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = typeIcon(type),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val sub = listOfNotNull(
                    type.label.takeIf { it.isNotBlank() },
                    item.note.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        fontSize = 11.sp,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${monthDayText(item.date)} ${weekdayShort(item.date)}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (section.key == SECTION_IMPORTANT) cs.error else cs.primary
                )
                Text(
                    text = relativeText(item.date, today, important = section.key == SECTION_IMPORTANT),
                    fontSize = 11.sp,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Icon(
                imageVector = vectorResource(Res.drawable.chevron_right_24px),
                contentDescription = null,
                tint = cs.outline,
                modifier = Modifier
                    .padding(start = 2.dp)
                    .size(18.dp)
            )
        }
    }
}

/** 当天课程区块（原拾光课程表「今日课表」样式） */
@Composable
private fun CourseSection(
    courses: List<AgendaCourse>,
    date: LocalDate,
    weekNumber: Int?,
    gridStyle: ScheduleGridStyle,
    today: LocalDate
) {
    val cs = MaterialTheme.colorScheme
    val isDark = LocalIsDarkTheme.current
    val titleTail = buildString {
        append(weekdayShort(date))
        if (date == today) append(" · 今天")
        if (weekNumber != null) append(" · 第${weekNumber}周")
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(cs.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = vectorResource(Res.drawable.schedule_24px),
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text("当天课程", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = titleTail,
                fontSize = 11.sp,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Surface(shape = RoundedCornerShape(50), color = cs.primary.copy(alpha = 0.12f)) {
                Text(
                    text = "${courses.size} 节",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = cs.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            courses.forEach { entry ->
                Row(verticalAlignment = Alignment.Top) {
                    Column(
                        modifier = Modifier.width(52.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = entry.startTime ?: "--:--",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface
                        )
                        Text(
                            text = entry.endTime ?: "",
                            fontSize = 11.sp,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    val blockColor = courseColor(entry, gridStyle, isDark)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = blockColor,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(
                                text = entry.course.name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = cs.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (entry.course.position.isNotBlank()) {
                                Text(
                                    text = "地点：${entry.course.position}",
                                    fontSize = 11.sp,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 3.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (entry.course.teacher.isNotBlank()) {
                                Text(
                                    text = "老师：${entry.course.teacher}",
                                    fontSize = 11.sp,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 1.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyAgendaHint(filter: AgendaType?) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = vectorResource(Res.drawable.calendar_today_24px),
            contentDescription = null,
            tint = cs.outline,
            modifier = Modifier.size(36.dp)
        )
        Text(
            text = if (filter == null) "暂无日程" else "没有「${filter.label}」类事项",
            fontSize = 14.sp,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp)
        )
        Text(
            text = "点右下角「添加日程」记一笔",
            fontSize = 11.sp,
            color = cs.outline,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

// ==================== 分组逻辑 ====================

const val SECTION_TODAY = "today"
const val SECTION_IMPORTANT = "important"
const val SECTION_SOON = "soon"
const val SECTION_MINE = "mine"
const val SECTION_OTHER = "other"

data class AgendaSectionData(
    val key: String,
    val title: String,
    val hint: String,
    val items: List<AgendaItem>
)

/**
 * 分组规则（与参考版一致）：
 * 1. 重要事项：priority >= 4（考试默认落在这里），即使时间较远也置顶；
 * 2. 近期事项：系统事项（考试/作业等）且 7 天内；
 * 3. 我的添加：用户自己添加的普通事项；
 * 4. 其他重要任务：系统事项里时间较远的。
 * 已完成事项不再出现在主列表。
 */
private fun buildAgendaSections(
    items: List<AgendaItem>,
    filter: AgendaType?,
    selectedDate: LocalDate,
    today: LocalDate
): List<AgendaSectionData> {
    val visible = items
        .filter { !it.isCompleted }
        .filter { filter == null || it.type == filter.key }
        .sortedWith(compareBy({ it.date }, { it.startTime ?: "99:99" }))

    fun daysFromToday(item: AgendaItem): Int =
        today.daysUntil(parseDate(item.date) ?: today)

    val selectedKey = selectedDate.toString()
    // 选中那一天的事项单独置顶（和「当天课程」对应）
    val onSelectedDay = visible.filter { it.date == selectedKey }
    val rest = visible.filter { it.date != selectedKey }

    val important = rest.filter { it.priority >= AgendaItem.IMPORTANT_PRIORITY }
    val mine = rest.filter {
        it.priority < AgendaItem.IMPORTANT_PRIORITY && it.source == AgendaItem.SOURCE_USER
    }
    val systemNormal = rest.filter {
        it.priority < AgendaItem.IMPORTANT_PRIORITY && it.source != AgendaItem.SOURCE_USER
    }
    val soon = systemNormal.filter { daysFromToday(it) <= 7 }
    val other = systemNormal.filter { daysFromToday(it) > 7 }

    return buildList {
        if (onSelectedDay.isNotEmpty()) add(
            AgendaSectionData(
                key = SECTION_TODAY,
                title = "当天事项",
                hint = "${selectedDate.month.number}月${selectedDate.day}日 ${weekdayShort(selectedDate)}",
                items = onSelectedDay
            )
        )
        if (important.isNotEmpty()) add(
            AgendaSectionData(
                key = SECTION_IMPORTANT,
                title = "重要事项",
                hint = "即使时间较远，也请留意",
                items = important
            )
        )
        if (soon.isNotEmpty()) add(
            AgendaSectionData(
                key = SECTION_SOON,
                title = "近期事项",
                hint = "临近的任务，尽快处理",
                items = soon
            )
        )
        if (mine.isNotEmpty()) add(
            AgendaSectionData(
                key = SECTION_MINE,
                title = "我的添加",
                hint = "你自己添加的事项",
                items = mine
            )
        )
        if (other.isNotEmpty()) add(
            AgendaSectionData(
                key = SECTION_OTHER,
                title = "其他重要任务",
                hint = "考试等系统任务，建议关注",
                items = other
            )
        )
    }
}

/** 分组对应的图标与主色 */
@Composable
private fun sectionIcon(key: String): ImageVector = when (key) {
    SECTION_TODAY -> vectorResource(Res.drawable.calendar_today_24px)
    SECTION_IMPORTANT -> vectorResource(Res.drawable.award_star_24px)
    SECTION_SOON -> vectorResource(Res.drawable.schedule_24px)
    SECTION_MINE -> vectorResource(Res.drawable.add_24px)
    else -> vectorResource(Res.drawable.info_24px)
}

@Composable
private fun sectionTint(key: String): Color {
    val cs = MaterialTheme.colorScheme
    return when (key) {
        SECTION_TODAY -> cs.primary
        SECTION_IMPORTANT -> cs.error
        SECTION_SOON -> cs.primary
        SECTION_MINE -> cs.tertiary
        else -> cs.outline
    }
}

// ==================== 添加 / 编辑弹窗 ====================

/** 弹窗编辑中的草稿；id 为空表示新增 */
data class AgendaDraft(
    val id: String = "",
    val title: String = "",
    val date: LocalDate,
    val type: AgendaType = AgendaType.CUSTOM,
    val note: String = "",
    val important: Boolean = false,
    val isCompleted: Boolean = false,
    val source: String = AgendaItem.SOURCE_USER
) {
    val isNew: Boolean get() = id.isBlank()

    fun toItem(): AgendaItem = AgendaItem(
        id = id.ifBlank { "u-" + date.toString() + "-" + Clock.System.now().toEpochMilliseconds() },
        title = title.trim(),
        date = date.toString(),
        type = type.key,
        note = note.trim(),
        priority = if (important) AgendaItem.IMPORTANT_PRIORITY else 1,
        source = source,
        isCompleted = isCompleted
    )

    companion object {
        fun newOn(date: LocalDate) = AgendaDraft(date = date)

        fun from(item: AgendaItem) = AgendaDraft(
            id = item.id,
            title = item.title,
            date = parseDate(item.date) ?: LocalDate(1970, 1, 1),
            type = AgendaType.of(item.type),
            note = item.note,
            important = item.priority >= AgendaItem.IMPORTANT_PRIORITY,
            isCompleted = item.isCompleted,
            source = item.source
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgendaEditorDialog(
    draft: AgendaDraft,
    onDismiss: () -> Unit,
    onSave: (AgendaItem) -> Unit,
    onDelete: (String) -> Unit,
    onComplete: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var title by remember(draft.id, draft.date) { mutableStateOf(draft.title) }
    var note by remember(draft.id, draft.date) { mutableStateOf(draft.note) }
    var type by remember(draft.id) { mutableStateOf(draft.type) }
    var important by remember(draft.id) { mutableStateOf(draft.important) }
    var date by remember(draft.id) { mutableStateOf(draft.date) }
    var showDatePicker by remember { mutableStateOf(false) }

    val canSave = title.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (draft.isNew) "添加日程" else "编辑日程",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= 60) title = it },
                    label = { Text("标题") },
                    placeholder = { Text("例如：食品化学期末考试") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // 日期
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = cs.surfaceContainerHighest.copy(alpha = 0.6f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showDatePicker = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = vectorResource(Res.drawable.calendar_today_24px),
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${date.year}年${date.month.number}月${date.day}日 ${weekdayShort(date)}",
                            fontSize = 14.sp,
                            color = cs.onSurface
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Icon(
                            imageVector = vectorResource(Res.drawable.chevron_right_24px),
                            contentDescription = null,
                            tint = cs.outline,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // 类型
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AgendaType.entries.forEach { entry ->
                        val selected = type == entry
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (selected) cs.primary else cs.surfaceContainerHighest.copy(alpha = 0.7f),
                            modifier = Modifier.clickable { type = entry }
                        ) {
                            Text(
                                text = entry.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { if (it.length <= 80) note = it },
                    label = { Text("备注（可选）") },
                    placeholder = { Text("需提前复习 / 打印报告") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("标为重要事项", fontSize = 14.sp, color = cs.onSurface)
                        Text(
                            "会在顶部「重要事项」中优先提醒",
                            fontSize = 11.sp,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Switch(checked = important, onCheckedChange = { important = it })
                }

                if (!draft.isNew) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { onComplete(draft.id) }
                        ) {
                            Icon(
                                imageVector = vectorResource(Res.drawable.check_circle_24px),
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("标记完成", fontSize = 13.sp, color = cs.primary)
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                onDelete(draft.id)
                                onDismiss()
                            }
                        ) {
                            Icon(
                                imageVector = vectorResource(Res.drawable.delete_24px),
                                contentDescription = null,
                                tint = cs.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("删除", fontSize = 13.sp, color = cs.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    onSave(
                        draft.copy(
                            title = title,
                            note = note,
                            type = type,
                            important = important,
                            date = date
                        ).toItem()
                    )
                }
            ) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Icon(
                    imageVector = vectorResource(Res.drawable.close_24px),
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("取消", fontSize = 13.sp)
            }
        }
    )

    if (showDatePicker) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = remember(date) {
                date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
            }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        runCatching {
                            Instant.fromEpochMilliseconds(millis)
                                .toLocalDateTime(TimeZone.UTC).date
                        }.getOrNull()?.let { date = it }
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = state, showModeToggle = false)
        }
    }
}

// ==================== 小工具 ====================

private fun parseDate(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()

private fun weekdayShort(date: LocalDate): String = when (date.dayOfWeek.isoDayNumber) {
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    else -> "周日"
}

private fun weekdayShort(dateText: String): String =
    parseDate(dateText)?.let { weekdayShort(it) } ?: ""

private fun monthDayText(dateText: String): String =
    parseDate(dateText)?.let { "${it.month.number}.${it.day}" } ?: dateText

/** 「还有 8 天 / 今天 / 3 天后 / 已过 2 天」 */
private fun relativeText(dateText: String, today: LocalDate, important: Boolean): String {
    val date = parseDate(dateText) ?: return ""
    val diff = today.daysUntil(date)
    return when {
        diff == 0 -> "今天"
        diff == 1 -> if (important) "还有 1 天" else "明天"
        diff == 2 -> if (important) "还有 2 天" else "后天"
        diff > 2 -> if (important) "还有 $diff 天" else "$diff 天后"
        diff == -1 -> "已过 1 天"
        else -> "已过 ${-diff} 天"
    }
}

@Composable
private fun typeIcon(type: AgendaType?): ImageVector = when (type) {
    AgendaType.EXAM -> vectorResource(Res.drawable.award_star_24px)
    AgendaType.HOMEWORK -> vectorResource(Res.drawable.sticky_note_2_24px)
    AgendaType.EXPERIMENT -> vectorResource(Res.drawable.build_24px)
    AgendaType.CUSTOM -> vectorResource(Res.drawable.add_24px)
    AgendaType.OTHER, null -> vectorResource(Res.drawable.info_24px)
}

@Composable
private fun typeTint(type: AgendaType?): Color {
    val cs = MaterialTheme.colorScheme
    return when (type) {
        AgendaType.EXAM -> cs.error
        AgendaType.HOMEWORK -> cs.primary
        AgendaType.EXPERIMENT -> cs.tertiary
        AgendaType.CUSTOM -> cs.primary
        AgendaType.OTHER, null -> cs.outline
    }
}

/** 课程卡配色：沿用课程表配色，浅色加深一点保证文字可读 */
private fun courseColor(
    entry: AgendaCourse,
    style: ScheduleGridStyle,
    isDark: Boolean
): Color {
    val dual: DualColor? = style.courseColorMaps.getOrNull(entry.course.colorInt)
    val fallback = style.courseColorMaps.firstOrNull()
    val chosen = dual ?: fallback ?: return Color.Unspecified
    val base = if (isDark) chosen.dark else chosen.light
    return if (isDark) base.copy(alpha = 0.55f) else base.copy(alpha = 0.75f)
}
