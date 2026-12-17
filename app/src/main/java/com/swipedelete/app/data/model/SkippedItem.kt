package com.swipedelete.app.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "skipped_items")
data class SkippedItem(
    @PrimaryKey
    val mediaId: Long,
    val skippedAt: Long = System.currentTimeMillis(), // epoch millis
    val hideDurationDays: Int = 30 // configurable per-item at skip time
) {
    /** Returns true if this item should be shown again (hide period expired) */
    fun isExpired(): Boolean {
        val elapsed = System.currentTimeMillis() - skippedAt
        val elapsedDays = elapsed / (1000L * 60 * 60 * 24)
        return elapsedDays >= hideDurationDays
    }
}
