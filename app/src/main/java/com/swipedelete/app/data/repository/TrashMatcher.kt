package com.swipedelete.app.data.repository

import com.swipedelete.app.data.model.TrashItem

/** What MediaStore currently says about one file. */
data class StoredFile(val id: Long, val uri: String, val name: String, val size: Long, val key: String?)

/**
 * MediaStore ids are not permanent. A reindex, or restoring a backup on another phone,
 * can give a trashed id to an unrelated file. An id alone never identifies a file here.
 */
object TrashMatcher {

    fun sameFile(item: TrashItem, file: StoredFile?): Boolean =
        file != null && file.id == item.mediaId && file.name == item.displayName && file.size == item.size

    /** Returns the row pointing at the right file, or the same row marked missing. */
    fun resolve(item: TrashItem, byId: Map<Long, StoredFile>, byKey: Map<String, StoredFile>): TrashItem {
        val file = byId[item.mediaId].takeIf { sameFile(item, it) }
            ?: item.fileKey?.let(byKey::get)
            ?: return item.copy(missing = true)
        return item.copy(mediaId = file.id, uri = file.uri, fileKey = file.key ?: item.fileKey, missing = false)
    }
}
