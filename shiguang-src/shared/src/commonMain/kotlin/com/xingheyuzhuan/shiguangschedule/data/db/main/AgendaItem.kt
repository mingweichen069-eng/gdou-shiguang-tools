package com.xingheyuzhuan.shiguangschedule.data.db.main

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * Room 实体类，代表「日程」里的一条事项。
 *
 * 设计要点（与用户给出的 JSON 建议对齐）：
 * - `date` 统一存 ISO 字符串 yyyy-MM-dd，便于排序 / 区间查询，也和其他表的日期字段一致；
 * - `type` 用字符串而不是枚举，方便以后从教务脚本直接下发新的类型（如「论文」「实习」）；
 * - `priority` 保留 1..5 的整数，`>= 4` 视为「重要事项」；
 * - `source` 区分 user（用户自己添加）与 system（考试等自动同步生成），
 *   系统事项用 `externalKey` 去重，重复导入不会堆出多份；
 * - `isCompleted` 只做「已处理」标记，列表默认不显示已完成事项。
 */
@Serializable
@Entity(
    tableName = "agenda_items",
    indices = [
        Index(value = ["date"]),
        Index(value = ["externalKey"], unique = true)
    ]
)
data class AgendaItem(
    @PrimaryKey
    val id: String,
    /** 事项标题，如《食品化学》期末考试 */
    val title: String,
    /** 日期，ISO yyyy-MM-dd */
    val date: String,
    /** 可选开始时间 HH:mm */
    val startTime: String? = null,
    /** 可选结束时间 HH:mm */
    val endTime: String? = null,
    /** exam / homework / experiment / custom / other */
    val type: String = TYPE_CUSTOM,
    /** 副标题补充说明，如「需提前复习」「打印干燥特性曲线」 */
    val note: String = "",
    /** 1..5，>= 4 归入「重要事项」 */
    val priority: Int = 1,
    /** user = 用户添加；system = 考试等自动同步 */
    val source: String = SOURCE_USER,
    /** 系统事项去重键，用户事项为空 */
    val externalKey: String? = null,
    /** 是否已完成（完成后不在主列表展示） */
    val isCompleted: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    companion object {
        const val TYPE_EXAM = "exam"
        const val TYPE_HOMEWORK = "homework"
        const val TYPE_EXPERIMENT = "experiment"
        const val TYPE_CUSTOM = "custom"
        const val TYPE_OTHER = "other"

        const val SOURCE_USER = "user"
        const val SOURCE_SYSTEM = "system"

        /** 重要事项阈值：priority >= 4 视为重要 */
        const val IMPORTANT_PRIORITY = 4
    }
}
