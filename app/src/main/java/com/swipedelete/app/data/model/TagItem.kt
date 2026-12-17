package com.swipedelete.app.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "tags")
data class TagItem(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val mediaId: Long,          // MediaStore media ID
    val mediaUriString: String, // content:// URI as string
    val tag: String,
    val createdAt: Long = System.currentTimeMillis()
)