package com.swipedelete.app.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.swipedelete.app.utils.FileSizeFormatter

@Entity(tableName = "trash_items")
data class TrashItem(
    @PrimaryKey
    val mediaId: Long,
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val size: Long,
    val albumName: String,
    val width: Int,
    val height: Int,
    val duration: Long,
    val trashedAt: Long = System.currentTimeMillis(), // epoch millis
    /** Volume, path, name, size and modification time. Finds the file again if its MediaStore id changes. */
    val fileKey: String? = null,
    /** The original cannot be found right now. Hidden and never offered for deletion. */
    @ColumnInfo(defaultValue = "0")
    val missing: Boolean = false
) {
    val isVideo: Boolean get() = mimeType.startsWith("video/")
    val isImage: Boolean get() = mimeType.startsWith("image/")

    /** Days remaining before auto-delete (15 days default) */
    fun daysRemaining(autoDeleteDays: Int = 15): Int {
        val elapsed = System.currentTimeMillis() - trashedAt
        val elapsedDays = (elapsed / (1000L * 60 * 60 * 24)).toInt()
        return (autoDeleteDays - elapsedDays).coerceAtLeast(0)
    }

    fun fileSizeFormatted(): String = FileSizeFormatter.format(size)
}

