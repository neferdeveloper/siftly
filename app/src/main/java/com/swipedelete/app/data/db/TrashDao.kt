package com.swipedelete.app.data.db

import androidx.room.*
import com.swipedelete.app.data.model.TrashItem
import kotlinx.coroutines.flow.Flow

@Dao
interface TrashDao {

    @Query("SELECT * FROM trash_items ORDER BY trashedAt DESC")
    fun getAllFlow(): Flow<List<TrashItem>>

    @Query("SELECT * FROM trash_items ORDER BY trashedAt DESC")
    suspend fun getAll(): List<TrashItem>

    @Query("SELECT mediaId FROM trash_items")
    suspend fun getAllIds(): List<Long>

    @Query("SELECT * FROM trash_items WHERE mediaId = :mediaId")
    suspend fun getById(mediaId: Long): TrashItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: TrashItem)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<TrashItem>)

    @Delete
    suspend fun delete(item: TrashItem)

    @Query("DELETE FROM trash_items WHERE mediaId = :mediaId")
    suspend fun deleteById(mediaId: Long)

    @Query("DELETE FROM trash_items WHERE mediaId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM trash_items")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM trash_items")
    fun getCount(): Flow<Int>

    /** Items older than cutoff millis (for auto-delete worker) */
    @Query("SELECT * FROM trash_items WHERE trashedAt < :cutoffMillis")
    suspend fun getExpiredItems(cutoffMillis: Long): List<TrashItem>
}
