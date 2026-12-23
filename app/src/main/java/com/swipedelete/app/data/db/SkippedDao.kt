package com.swipedelete.app.data.db

import androidx.room.*
import com.swipedelete.app.data.model.SkippedItem
import kotlinx.coroutines.flow.Flow

@Dao
interface SkippedDao {

    @Query("SELECT * FROM skipped_items")
    suspend fun getAll(): List<SkippedItem>

    @Query("SELECT mediaId FROM skipped_items")
    suspend fun getAllIds(): List<Long>

    @Query("SELECT * FROM skipped_items WHERE mediaId = :mediaId")
    suspend fun getById(mediaId: Long): SkippedItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: SkippedItem)

    @Query("UPDATE skipped_items SET fileKey = :key WHERE mediaId = :id AND fileKey IS NULL")
    suspend fun attachKey(id: Long, key: String)

    @Transaction
    suspend fun attachKeys(keys: Map<Long, String>) {
        for ((id, key) in keys) attachKey(id, key)
    }

    @Delete
    suspend fun delete(item: SkippedItem)

    @Query("DELETE FROM skipped_items WHERE mediaId = :mediaId")
    suspend fun deleteById(mediaId: Long)

    @Query("DELETE FROM skipped_items")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM skipped_items")
    fun getCount(): Flow<Int>

    /** Remove expired entries so they appear again in the swipe feed */
    @Query("DELETE FROM skipped_items WHERE ((:nowMillis - skippedAt) / 86400000) >= hideDurationDays")
    suspend fun deleteExpired(nowMillis: Long = System.currentTimeMillis())
}
