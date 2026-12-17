package com.swipedelete.app.utils

import android.content.Context
import android.content.SharedPreferences

class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("swipe_delete_prefs", Context.MODE_PRIVATE)

    companion object {
        const val KEY_HIDE_DURATION_DAYS = "hide_duration_days"
        const val KEY_TRASH_DURATION_DAYS = "trash_duration_days"
        const val KEY_SWIPE_THRESHOLD_PERCENT = "swipe_threshold_percent"
        const val KEY_LAST_TAB = "last_tab"

        const val DEFAULT_HIDE_DURATION = 45
        const val DEFAULT_TRASH_DURATION = 15
        const val DEFAULT_SWIPE_THRESHOLD = 30  // % of screen width
    }

    /** Days a swiped-right (kept) item is hidden before reappearing */
    var hideDurationDays: Int
        get() = prefs.getInt(KEY_HIDE_DURATION_DAYS, DEFAULT_HIDE_DURATION)
        set(value) = prefs.edit().putInt(KEY_HIDE_DURATION_DAYS, value.coerceIn(1, 365)).apply()

    /** Days before trash items are auto-deleted */
    var trashDurationDays: Int
        get() = prefs.getInt(KEY_TRASH_DURATION_DAYS, DEFAULT_TRASH_DURATION)
        set(value) = prefs.edit().putInt(KEY_TRASH_DURATION_DAYS, value.coerceIn(1, 90)).apply()

    /** Swipe threshold as percentage of screen width (20–60) */
    var swipeThresholdPercent: Int
        get() = prefs.getInt(KEY_SWIPE_THRESHOLD_PERCENT, DEFAULT_SWIPE_THRESHOLD)
        set(value) = prefs.edit().putInt(KEY_SWIPE_THRESHOLD_PERCENT, value.coerceIn(15, 60)).apply()

    /** Last selected tab index (0=ALL, 1=IMAGES, 2=VIDEOS) */
    var lastTab: Int
        get() = prefs.getInt(KEY_LAST_TAB, 0)
        set(value) = prefs.edit().putInt(KEY_LAST_TAB, value).apply()

    /** Save a meme/tag label for a given media ID */
    fun saveMemeTag(mediaId: Long, tag: String) {
        prefs.edit().putString("meme_tag_$mediaId", tag).apply()
    }

    /** Retrieve the meme/tag label for a given media ID (empty string if none) */
    fun getMemeTag(mediaId: Long): String {
        return prefs.getString("meme_tag_$mediaId", "") ?: ""
    }

    /** Get all saved meme tags as map of mediaId → tag */
    fun getAllMemeTags(): Map<Long, String> {
        return prefs.all
            .filter { it.key.startsWith("meme_tag_") }
            .mapNotNull { (key, value) ->
                val id = key.removePrefix("meme_tag_").toLongOrNull() ?: return@mapNotNull null
                id to (value as? String ?: "")
            }.toMap()
    }
}
