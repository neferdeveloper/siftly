package com.swipedelete.app.data.repository

import com.swipedelete.app.data.model.TrashItem
import org.junit.Assert.*
import org.junit.Test

class TrashMatcherTest {
    private val item = TrashItem(7, "content://media/7", "a.jpg", "image/jpeg", 100, "Camera", 1, 1, 0,
        trashedAt = 5, fileKey = "external_primary|1:100:DCIM/Camera/a.jpg")

    private fun file(id: Long, name: String = "a.jpg", size: Long = 100, key: String? = item.fileKey) =
        StoredFile(id, "content://media/$id", name, size, key)

    @Test fun matchingFileIsUnchanged() =
        assertEquals(item, TrashMatcher.resolve(item, mapOf(7L to file(7)), emptyMap()))

    @Test fun idGivenToAnotherFileIsMissing() {
        val other = mapOf(7L to file(7, "b.jpg", 100, "x"))
        assertTrue(TrashMatcher.resolve(item, other, emptyMap()).missing)
        assertTrue(TrashMatcher.resolve(item, mapOf(7L to file(7, size = 101, key = "x")), emptyMap()).missing)
    }

    @Test fun reindexedFileKeepsItsTrashDate() {
        val moved = TrashMatcher.resolve(item, emptyMap(), mapOf(item.fileKey!! to file(9)))
        assertEquals(item.copy(mediaId = 9, uri = "content://media/9"), moved)
    }

    @Test fun missingFileComesBack() {
        val hidden = item.copy(missing = true)
        assertEquals(item, TrashMatcher.resolve(hidden, mapOf(7L to file(7)), emptyMap()))
    }

    @Test fun rowWithoutKeyIsNeverGuessed() =
        assertTrue(TrashMatcher.resolve(item.copy(fileKey = null), emptyMap(), mapOf("k" to file(9))).missing)
}
