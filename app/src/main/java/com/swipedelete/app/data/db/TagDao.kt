package com.swipedelete.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.swipedelete.app.data.model.TagItem

@Dao
interface TagDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTag(tag: TagItem)

    @Query("SELECT * FROM tags WHERE mediaId = :mediaId ORDER BY createdAt DESC")
    suspend fun getTagsForMedia(mediaId: Long): List<TagItem>

    @Query("SELECT * FROM tags ORDER BY createdAt DESC")
    suspend fun getAllTags(): List<TagItem>

    @Query("DELETE FROM tags WHERE id = :tagId")
    suspend fun deleteTag(tagId: Long)

    @Query("DELETE FROM tags WHERE mediaId = :mediaId")
    suspend fun deleteAllTagsForMedia(mediaId: Long)
}