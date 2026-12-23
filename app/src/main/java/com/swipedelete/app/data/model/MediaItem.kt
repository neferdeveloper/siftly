package com.swipedelete.app.data.model

import com.swipedelete.app.utils.FileSizeFormatter

data class MediaItem(
    val id: Long,
    val uri: android.net.Uri,
    val displayName: String,
    val mimeType: String,
    val size: Long,          // bytes
    val dateAdded: Long,     // epoch seconds
    val dateModified: Long,  // epoch seconds
    val albumName: String,
    val width: Int,
    val height: Int,
    val duration: Long = 0,  // milliseconds, 0 for images
    val relativePath: String = "",
    val dateTaken: Long = 0,
    val generation: Long = 0,
    val volumeName: String = ""
) {
    val isVideo: Boolean get() = mimeType.startsWith("video/")
    val isImage: Boolean get() = mimeType.startsWith("image/")

    val folderKey: String
        get() = relativePath.ifBlank { albumName }.ifBlank { "Bilinmiyor" }

    val folderDisplay: String
        get() = albumName.ifBlank {
            relativePath.trim('/').substringAfterLast('/').ifBlank { "Bilinmiyor" }
        }

    fun fileSizeFormatted(): String = FileSizeFormatter.format(size)

    /** "26 Haz 2026" — dosyanın galeriye eklenme tarihi */
    fun dateAddedFormatted(): String {
        val sdf = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale("tr"))
        return sdf.format(java.util.Date(dateAdded * 1000L))
    }
}

