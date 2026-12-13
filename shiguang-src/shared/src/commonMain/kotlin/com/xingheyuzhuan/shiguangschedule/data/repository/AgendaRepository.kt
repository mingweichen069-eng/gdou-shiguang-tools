package com.xingheyuzhuan.shiguangschedule.data.repository

import com.xingheyuzhuan.shiguangschedule.data.db.main.AgendaDao
import com.xingheyuzhuan.shiguangschedule.data.db.main.AgendaItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Single
import kotlin.time.Clock

/**
 * 由教务数据自动生成的系统事项种子（目前来自「考试安排」）。
 * 放在 data 层，避免 repository 反向依赖 UI 层的 ExamItem。
 */
data class SystemAgendaSeed(
    val externalKey: String,
    val title: String,
    val date: String,
    val note: String = "",
    val startTime: String? = null,
    val endTime: String? = null,
    val type: String = AgendaItem.TYPE_OTHER,
    val priority: Int = 1
)

/**
 * 「日程」事项仓库。
 *
 * 两张数据来源：
 * 1. 用户手动添加 / 编辑 / 完成 / 删除（source = user）；
 * 2. 考试安排等自动同步（source = system，按 externalKey 去重）。
 */
@Single
class AgendaRepository(
    private val agendaDao: AgendaDao
) {

    fun observeAll(): Flow<List<AgendaItem>> = agendaDao.observeAll()

    /** 未完成事项：日程页主列表只关心这些 */
    fun observePending(): Flow<List<AgendaItem>> =
        agendaDao.observeAll().map { list -> list.filter { !it.isCompleted } }

    fun observeByDate(date: String): Flow<List<AgendaItem>> = agendaDao.observeByDate(date)

    suspend fun getAllOnce(): List<AgendaItem> = agendaDao.getAll()

    suspend fun save(item: AgendaItem) {
        val now = Clock.System.now().toEpochMilliseconds()
        agendaDao.upsert(
            item.copy(
                createdAt = if (item.createdAt == 0L) now else item.createdAt,
                updatedAt = now
            )
        )
    }

    suspend fun delete(id: String) = agendaDao.deleteById(id)

    suspend fun setCompleted(id: String, done: Boolean) {
        agendaDao.setCompleted(id, done, Clock.System.now().toEpochMilliseconds())
    }

    /**
     * 把教务同步来的系统事项写进日程表。
     *
     * - 已存在的（externalKey 相同）只更新标题 / 日期 / 备注，保留用户的完成状态；
     * - 不存在的新增；
     * - 清单里已经没有的旧系统事项顺手清掉（用户事项不受影响）。
     */
    suspend fun syncSystemItems(seeds: List<SystemAgendaSeed>) {
        if (seeds.isEmpty()) return
        val now = Clock.System.now().toEpochMilliseconds()
        val existing = agendaDao.getSystemItems()
            .mapNotNull { item -> item.externalKey?.let { it to item } }
            .toMap()

        val pendingUpserts = mutableListOf<AgendaItem>()
        seeds.distinctBy { it.externalKey }.forEach { seed ->
            val old = existing[seed.externalKey]
            if (old == null) {
                pendingUpserts += AgendaItem(
                    id = "sys-" + seed.externalKey.hashCode().toUInt().toString(16) + "-" + seed.date,
                    title = seed.title,
                    date = seed.date,
                    startTime = seed.startTime,
                    endTime = seed.endTime,
                    type = seed.type,
                    note = seed.note,
                    priority = seed.priority,
                    source = AgendaItem.SOURCE_SYSTEM,
                    externalKey = seed.externalKey,
                    isCompleted = false,
                    createdAt = now,
                    updatedAt = now
                )
            } else {
                val changed = old.title != seed.title ||
                    old.date != seed.date ||
                    old.note != seed.note ||
                    old.startTime != seed.startTime ||
                    old.endTime != seed.endTime
                if (changed) {
                    pendingUpserts += old.copy(
                        title = seed.title,
                        date = seed.date,
                        note = seed.note,
                        startTime = seed.startTime,
                        endTime = seed.endTime,
                        priority = seed.priority,
                        updatedAt = now
                    )
                }
            }
        }
        if (pendingUpserts.isNotEmpty()) agendaDao.upsertAll(pendingUpserts)
        agendaDao.deleteSystemItemsExcept(seeds.map { it.externalKey }.distinct())
    }
}
