package com.swipedelete.app.data.db

import androidx.room.*
import com.swipedelete.app.data.model.TrashItem
import kotlinx.coroutines.flow.Flow

@Dao
interface TrashDao {

    @Query("SELECT * FROM trash_items WHERE missing = 0 ORDER BY trashedAt DESC")
    fun getAllFlow(): Flow<List<TrashItem>>

    @Query("SELECT * FROM trash_items WHERE missing = 0 ORDER BY trashedAt DESC")
    suspend fun getAll(): List<TrashItem>

    /** Includes rows whose original cannot be found right now. */
    @Query("SELECT * FROM trash_items")
    suspend fun getAllWithMissing(): List<TrashItem>

    @Query("SELECT mediaId FROM trash_items WHERE missing = 0")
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

    /** Rows restored or deleted since they were read are skipped, never written back. */
    @Transaction
    suspend fun replaceChanged(changes: List<Pair<TrashItem, TrashItem>>) {
        val current = changes.filter { (before, _) -> getById(before.mediaId) == before }
        current.forEach { (before, _) -> deleteById(before.mediaId) }
        // Found files go last: they win if a missing row still holds the same id.
        insertAll(current.map { it.second }.sortedByDescending { it.missing })
    }

    @Query("DELETE FROM trash_items WHERE missing = 1 AND trashedAt < :cutoffMillis")
    suspend fun deleteMissingBefore(cutoffMillis: Long)

    @Query("DELETE FROM trash_items")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM trash_items WHERE missing = 0")
    fun getCount(): Flow<Int>

    /** Items older than cutoff millis (for auto-delete worker) */
    @Query("SELECT * FROM trash_items WHERE missing = 0 AND trashedAt < :cutoffMillis")
    suspend fun getExpiredItems(cutoffMillis: Long): List<TrashItem>
}
