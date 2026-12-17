package com.swipedelete.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TrashItemTest {

    private fun item(trashedAt: Long) = TrashItem(
        mediaId = 1L,
        uri = "content://media/1",
        displayName = "a.jpg",
        mimeType = "image/jpeg",
        size = 10L,
        albumName = "Camera",
        width = 1,
        height = 1,
        duration = 0L,
        trashedAt = trashedAt
    )

    @Test
    fun freshItemHasFullWindow() {
        val now = System.currentTimeMillis()
        assertEquals(15, item(now).daysRemaining(15))
    }

    @Test
    fun expiredItemIsZero() {
        val sixteenDaysAgo = System.currentTimeMillis() - 16L * 24 * 60 * 60 * 1000
        assertEquals(0, item(sixteenDaysAgo).daysRemaining(15))
    }

    @Test
    fun oneDayElapsedLeavesFourteen() {
        val oneDayAgo = System.currentTimeMillis() - 1L * 24 * 60 * 60 * 1000 - 1000
        assertEquals(14, item(oneDayAgo).daysRemaining(15))
    }
}
