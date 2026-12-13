package com.xingheyuzhuan.shiguangschedule.data.db.main

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Room 数据访问对象 (DAO)，用于操作「日程事项」(AgendaItem) 数据表。
 */
@Dao
interface AgendaDao {

    /** 全部事项（按日期、时间升序），供日程页与备份使用 */
    @Query("SELECT * FROM agenda_items ORDER BY date ASC, startTime ASC")
    fun observeAll(): Flow<List<AgendaItem>>

    @Query("SELECT * FROM agenda_items ORDER BY date ASC, startTime ASC")
    suspend fun getAll(): List<AgendaItem>

    @Query("SELECT * FROM agenda_items WHERE externalKey = :key LIMIT 1")
    suspend fun findByExternalKey(key: String): AgendaItem?

    @Query("SELECT * FROM agenda_items WHERE source = 'system'")
    suspend fun getSystemItems(): List<AgendaItem>

    @Query("SELECT * FROM agenda_items WHERE date = :date ORDER BY startTime ASC")
    fun observeByDate(date: String): Flow<List<AgendaItem>>

    @Upsert
    suspend fun upsert(item: AgendaItem)

    @Upsert
    suspend fun upsertAll(items: List<AgendaItem>)

    @Query("UPDATE agenda_items SET isCompleted = :done, updatedAt = :now WHERE id = :id")
    suspend fun setCompleted(id: String, done: Boolean, now: Long)

    @Query("DELETE FROM agenda_items WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM agenda_items WHERE externalKey = :key")
    suspend fun deleteByExternalKey(key: String)

    /** 清理已经不在最新考试清单里的系统事项（避免旧考试一直挂着） */
    @Query("DELETE FROM agenda_items WHERE source = 'system' AND externalKey NOT IN (:keys)")
    suspend fun deleteSystemItemsExcept(keys: List<String>)
}
