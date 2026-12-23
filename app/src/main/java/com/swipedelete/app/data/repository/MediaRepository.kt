package com.swipedelete.app.data.repository

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.swipedelete.app.data.db.AppDatabase
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.model.SkippedItem
import com.swipedelete.app.data.model.TrashItem
import com.swipedelete.app.utils.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class MediaRepository(private val context: Context) {

    companion object {
        // Shared between feed, album and home repositories. Never wait for an animation to start a write.
        private val swipeWrites = Mutex()
        // Matches the longest trash duration in settings.
        private const val MISSING_KEEP_DAYS = 90
    }

    suspend fun recordSwipe(item: MediaItem, toTrash: Boolean) = withContext(NonCancellable) {
        swipeWrites.withLock {
            if (toTrash) moveToTrash(item) else skipItem(item)
            Unit
        }
    }

    private val db = AppDatabase.getInstance(context)
    private val trashDao = db.trashDao()
    private val skippedDao = db.skippedDao()
    private val prefs = AppPreferences(context)

    // ─────────────────────────────────────────────
    // MediaStore queries
    // ─────────────────────────────────────────────

    suspend fun loadMedia(
        filter: MediaFilter = MediaFilter.ALL,
        fromDate: Long? = null,
        toDate: Long? = null,
        includeSkipped: Boolean = false
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        reconcileTrash()
        // Clean expired skipped items first
        skippedDao.deleteExpired()

        val trashedIds = trashDao.getAllIds().toSet()
        val skipped = SkipIndex(if (includeSkipped) emptyList() else skippedDao.getAll())

        val items = mutableListOf<MediaItem>()

        when (filter) {
            MediaFilter.ALL -> {
                items += queryImages(fromDate, toDate)
                items += queryVideos(fromDate, toDate)
                items.sortByDescending { it.dateModified }
            }
            MediaFilter.IMAGES -> items += queryImages(fromDate, toDate)
            MediaFilter.VIDEOS -> items += queryVideos(fromDate, toDate)
        }

        val visible = items.filter { it.id !in trashedIds && !skipped.contains(it) && inDateRange(it, fromDate, toDate) }
        skipped.saveLegacyKeys()
        visible
    }

    /**
     * Kartta yazan tarihle aynı gün: galeriye eklenme.
     * Çekim veya sonradan düzenleme günü aralığa karışırsa ekranda aralık dışı tarih görünür.
     */
    private fun inDateRange(item: MediaItem, fromDate: Long?, toDate: Long?): Boolean {
        if (fromDate == null && toDate == null) return true
        val millis = epochMillis(item.dateAdded)
        if (millis <= 0L) return false
        return (fromDate == null || millis >= fromDate) && (toDate == null || millis <= toDate)
    }

    private fun epochMillis(raw: Long): Long = when {
        raw <= 0L -> 0L
        raw < 1_000_000_000_000L -> raw * 1000L
        else -> raw
    }

    // A MediaStore rebuild can assign a new id. Avoid treating same-named files in
    // different folders as a match. Only enrich legacy rows whose original ID is visible.
    private fun fileKey(path: String, name: String, size: Long, modified: Long): String? =
        if (path.isBlank() || name.isBlank() || size <= 0 || modified <= 0) null
        else "$modified:$size:${path.trimEnd('/')}/$name"

    private fun MediaItem.key() = fileKey(relativePath, displayName, size, dateModified)

    private inner class SkipIndex(rows: List<SkippedItem>) {
        private val ids = rows.associateBy { it.mediaId }
        private val keys = rows.mapNotNullTo(hashSetOf()) { it.fileKey }
        private val legacy = mutableMapOf<Long, String>()
        val empty get() = ids.isEmpty()
        fun contains(item: MediaItem) = !empty && contains(item.id, item.key())
        fun contains(id: Long, key: String?): Boolean {
            val old = ids[id]
            if (old != null) {
                if (old.fileKey == null && key != null) legacy[id] = key
                return true
            }
            return key != null && key in keys
        }
        suspend fun saveLegacyKeys() {
            if (legacy.isNotEmpty()) skippedDao.attachKeys(legacy)
        }
    }

    data class GallerySummary(val photos: Int, val videos: Int, val favorites: Int, val cover: Uri?)

    /** Counts and a random cover without allocating a MediaItem for every row. */
    suspend fun gallerySummary(): GallerySummary = withContext(Dispatchers.IO) {
        reconcileTrash()
        skippedDao.deleteExpired()
        val trash = trashDao.getAllIds().toHashSet()
        val skipped = SkipIndex(skippedDao.getAll())
        val columns = mutableListOf(MediaStore.MediaColumns._ID)
        if (Build.VERSION.SDK_INT >= 30) columns += MediaStore.MediaColumns.IS_FAVORITE
        val extra = columns.size
        if (!skipped.empty) columns += withPathColumns(MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        var photos = 0
        var videos = 0
        var favorites = 0
        var coverId: Long? = null
        for (video in listOf(false, true)) {
            if (!canRead(video)) continue
            context.contentResolver.query(collection(video), columns.toTypedArray(), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val id = cursor.getLong(0)
                    if (id in trash) continue
                    if (Build.VERSION.SDK_INT >= 30 && cursor.getInt(1) == 1) favorites++
                    if (!skipped.empty && skipped.contains(id, fileKey(readRelativePath(cursor, ""),
                            cursor.getString(extra).orEmpty(), cursor.getLong(extra+1), cursor.getLong(extra+2)))) continue
                    if (video) videos++ else {
                        photos++
                        if (kotlin.random.Random.nextInt(photos) == 0) coverId = id
                    }
                }
            }
        }
        skipped.saveLegacyKeys()
        GallerySummary(photos, videos, favorites, coverId?.let { ContentUris.withAppendedId(collection(false), it) })
    }

    private fun queryImages(fromDate: Long?, toDate: Long?) =
        queryMedia(false, buildDateSelection(fromDate, toDate, MediaStore.MediaColumns.DATE_ADDED), buildDateSelectionArgs(fromDate, toDate))

    private fun queryVideos(fromDate: Long?, toDate: Long?) =
        queryMedia(true, buildDateSelection(fromDate, toDate, MediaStore.MediaColumns.DATE_ADDED), buildDateSelectionArgs(fromDate, toDate))

    /** Shared projection and mapping for the feed, albums and favorites. */
    private fun queryMedia(video: Boolean, selection: String? = null, selectionArgs: Array<String>? = null): List<MediaItem> {
        if (!canRead(video)) return emptyList()
        val collection = collection(video)
        val columns = mutableListOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT, MediaStore.Images.Media.DATE_TAKEN
        )
        if (video) columns += MediaStore.Video.Media.DURATION
        val generationIndex = columns.size
        if (Build.VERSION.SDK_INT >= 30) columns += MediaStore.MediaColumns.GENERATION_MODIFIED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) columns += MediaStore.MediaColumns.VOLUME_NAME
        return queryMediaStore(collection, withPathColumns(*columns.toTypedArray()),
            selection, selectionArgs, "${MediaStore.MediaColumns.DATE_ADDED} DESC") { cursor ->
            val album = cursor.getString(6).orEmpty()
            MediaItem(
                id = cursor.getLong(0), uri = ContentUris.withAppendedId(collection, cursor.getLong(0)),
                displayName = cursor.getString(1).orEmpty(),
                mimeType = cursor.getString(2) ?: if (video) "video/*" else "image/*",
                size = cursor.getLong(3), dateAdded = cursor.getLong(4),
                dateModified = cursor.getLong(5), albumName = album,
                width = cursor.getInt(7), height = cursor.getInt(8), dateTaken = cursor.getLong(9),
                generation = if (Build.VERSION.SDK_INT >= 30) cursor.getLong(generationIndex) else 0L,
                duration = if (video) cursor.getLong(10) else 0L, relativePath = readRelativePath(cursor, album),
                volumeName = readVolume(cursor)
            )
        }
    }

    private fun collection(video: Boolean): Uri = if (video) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    } else {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }

    private fun canRead(video: Boolean): Boolean =
        com.swipedelete.app.utils.PermissionHelper.canReadMedia(context, video)

    private fun withPathColumns(vararg columns: String): Array<String> {
        val list = columns.toMutableList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            list += MediaStore.MediaColumns.RELATIVE_PATH
        } else {
            @Suppress("DEPRECATION")
            list += MediaStore.MediaColumns.DATA
        }
        return list.toTypedArray()
    }

    private fun readRelativePath(cursor: android.database.Cursor, albumName: String): String {
        val relativeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
        if (relativeIdx >= 0) {
            val value = cursor.getString(relativeIdx)
            if (!value.isNullOrBlank()) return value
        }
        @Suppress("DEPRECATION")
        val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
        if (dataIdx >= 0) {
            val data = cursor.getString(dataIdx)
            if (!data.isNullOrBlank()) {
                val cut = data.lastIndexOf('/')
                if (cut >= 0) return data.substring(0, cut + 1)
            }
        }
        return albumName
    }

    private fun readVolume(cursor: android.database.Cursor): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "" // DATA already holds the full path.
        val index = cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
        return if (index >= 0) cursor.getString(index).orEmpty() else ""
    }

    // A copy on an SD card can share path, name, size and date. The volume keeps them apart.
    private fun trashKey(volume: String, fileKey: String?): String? = fileKey?.let { "$volume|$it" }

    private fun <T> queryMediaStore(
        uri: Uri,
        projection: Array<String>,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String,
        mapper: (android.database.Cursor) -> T
    ): List<T> {
        val results = mutableListOf<T>()
        context.contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
            while (cursor.moveToNext()) {
                try {
                    results.add(mapper(cursor))
                } catch (_: Exception) { }
            }
        }
        return results
    }

    private fun buildDateSelection(fromDate: Long?, toDate: Long?, column: String): String? {
        return when {
            fromDate != null && toDate != null -> "$column BETWEEN ? AND ?"
            fromDate != null -> "$column >= ?"
            toDate != null -> "$column <= ?"
            else -> null
        }
    }

    private fun buildDateSelectionArgs(fromDate: Long?, toDate: Long?): Array<String>? {
        val args = mutableListOf<String>()
        // Compare the indexed seconds column directly. Arithmetic expressions lose
        // SQLite numeric affinity when selection arguments are bound as strings.
        if (fromDate != null) args.add((Math.floorDiv(fromDate, 1000L) + if (Math.floorMod(fromDate, 1000L) == 0L) 0L else 1L).toString())
        if (toDate != null) args.add(Math.floorDiv(toDate, 1000L).toString())
        return if (args.isEmpty()) null else args.toTypedArray()
    }

    // ─────────────────────────────────────────────
    // Trash operations
    // ─────────────────────────────────────────────

    /**
     * Checks every trash row against the file MediaStore has now. Rows that no longer match are
     * hidden rather than deleted, because an SD card or a running media scan can bring them back.
     * Also waits for a pending swipe to be saved.
     */
    suspend fun reconcileTrash() = withContext(Dispatchers.IO) {
        swipeWrites.withLock {
            val changes = mutableListOf<Pair<TrashItem, TrashItem>>()
            for ((video, rows) in trashDao.getAllWithMissing().groupBy { it.isVideo }) {
                // Null means MediaStore could not answer. That says nothing about the files.
                val byId = storedFiles(video, rows.map { it.mediaId }) ?: continue
                val lostKeys = rows.filterNot { TrashMatcher.sameFile(it, byId[it.mediaId]) }
                    .mapNotNullTo(hashSetOf()) { it.fileKey }
                val byKey = if (lostKeys.isEmpty()) emptyMap() else storedFiles(video, lostKeys) ?: continue
                rows.forEach { row ->
                    val resolved = TrashMatcher.resolve(row, byId, byKey)
                    if (resolved != row) changes += row to resolved
                }
            }
            if (changes.isNotEmpty()) trashDao.replaceChanged(changes)
            trashDao.deleteMissingBefore(System.currentTimeMillis() - MISSING_KEEP_DAYS * 86_400_000L)
        }
    }

    private suspend fun storedFiles(video: Boolean, ids: List<Long>): Map<Long, StoredFile>? {
        val found = hashMapOf<Long, StoredFile>()
        for (chunk in ids.chunked(500)) {
            val complete = readStoredFiles(video, "${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",")})") {
                found[it.id] = it
            }
            if (!complete) return null
        }
        return found
    }

    private suspend fun storedFiles(video: Boolean, keys: Set<String>): Map<String, StoredFile>? {
        val found = hashMapOf<String, StoredFile>()
        val complete = readStoredFiles(video, null) { file ->
            if (file.key != null && file.key in keys) found[file.key] = file
        }
        return if (complete) found else null
    }

    private suspend fun readStoredFiles(video: Boolean, selection: String?, onFile: (StoredFile) -> Unit): Boolean {
        if (!canRead(video)) return false
        val collection = collection(video)
        val columns = mutableListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) columns += MediaStore.MediaColumns.VOLUME_NAME
        return try {
            val cursor = context.contentResolver.query(
                collection, withPathColumns(*columns.toTypedArray()), selection, null, null) ?: return false
            cursor.use {
                while (it.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val name = it.getString(1).orEmpty()
                    val size = it.getLong(2)
                    onFile(StoredFile(it.getLong(0), ContentUris.withAppendedId(collection, it.getLong(0)).toString(),
                        name, size, trashKey(readVolume(it), fileKey(readRelativePath(it, ""), name, size, it.getLong(3)))))
                }
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    /** Last check before deletion. Anything that cannot be verified is left alone. */
    private suspend fun verified(items: List<TrashItem>): List<TrashItem> =
        items.groupBy { it.isVideo }.flatMap { (video, rows) ->
            val files = storedFiles(video, rows.map { it.mediaId }).orEmpty()
            // Delete the file that was checked, not a URI saved by an earlier install.
            rows.mapNotNull { row ->
                files[row.mediaId]?.takeIf { TrashMatcher.sameFile(row, it) }?.let { row.copy(uri = it.uri) }
            }
        }

    fun getTrashFlow(): Flow<List<TrashItem>> = trashDao.getAllFlow()

    fun getTrashCountFlow(): Flow<Int> = trashDao.getCount()

    suspend fun moveToTrash(item: MediaItem): Boolean = withContext(Dispatchers.IO) {
        val trashItem = TrashItem(
            mediaId = item.id,
            uri = item.uri.toString(),
            displayName = item.displayName,
            mimeType = item.mimeType,
            size = item.size,
            albumName = item.albumName,
            width = item.width,
            height = item.height,
            duration = item.duration,
            trashedAt = System.currentTimeMillis(),
            fileKey = trashKey(item.volumeName, item.key())
        )
        trashDao.insert(trashItem)
        true
    }

    suspend fun restoreFromTrash(trashItem: TrashItem) = withContext(Dispatchers.IO) {
        trashDao.deleteById(trashItem.mediaId)
    }

    suspend fun restoreFromTrashByMediaId(mediaId: Long) = withContext(Dispatchers.IO) {
        trashDao.deleteById(mediaId)
    }

    /**
     * Kalıcı silme - Android 11+ için createDeleteRequest ile sistem onayı gerektirir.
     * DB'den silme işlemi SADECE kullanıcı sistem diyaloğunu onayladıktan sonra yapılır.
     * Activity bu IntentSender'ı startIntentSenderForResult ile kullanır.
     */
    suspend fun permanentlyDelete(trashItem: TrashItem): DeleteResult = permanentlyDeleteMultiple(listOf(trashItem))

    /** Keep records until MediaStore confirms deletion; process large batches in chunks. */
    suspend fun permanentlyDeleteMultiple(requested: List<TrashItem>): DeleteResult = withContext(Dispatchers.IO) {
        if (requested.isEmpty()) return@withContext DeleteResult.Success
        val items = verified(requested)
        if (items.isEmpty()) return@withContext DeleteResult.Error
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val batch = items.take(500)
            return@withContext try {
                val request = MediaStore.createDeleteRequest(context.contentResolver, batch.map { Uri.parse(it.uri) })
                DeleteResult.NeedsPermission(request.intentSender, batch)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                DeleteResult.Error
            }
        }
        for (item in items) {
            currentCoroutineContext().ensureActive()
            try {
                context.contentResolver.delete(Uri.parse(item.uri), null, null)
                trashDao.deleteById(item.mediaId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SecurityException) {
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && error is RecoverableSecurityException) {
                    return@withContext DeleteResult.NeedsPermission(error.userAction.actionIntent.intentSender, listOf(item))
                }
                return@withContext DeleteResult.Error
            } catch (_: Exception) {
                return@withContext DeleteResult.Error
            }
        }
        DeleteResult.Success
    }

    suspend fun confirmDelete(items: List<TrashItem>): DeleteResult = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext permanentlyDeleteMultiple(items)
        trashDao.deleteByIds(items.map { it.mediaId })
        DeleteResult.Success
    }

    suspend fun remainingTrash(items: List<TrashItem>): List<TrashItem> = withContext(Dispatchers.IO) {
        reconcileTrash()
        val remainingIds = trashDao.getAllIds().toSet()
        items.filter { it.mediaId in remainingIds }
    }

    suspend fun emptyTrash(): DeleteResult = withContext(Dispatchers.IO) {
        reconcileTrash()
        val all = trashDao.getAll()
        permanentlyDeleteMultiple(all)
    }

    // ─────────────────────────────────────────────
    // Skip (keep) operations
    // ─────────────────────────────────────────────

    suspend fun skipItem(item: MediaItem) = withContext(Dispatchers.IO) {
        val hideDays = prefs.hideDurationDays
        skippedDao.insert(SkippedItem(
            mediaId = item.id,
            skippedAt = System.currentTimeMillis(),
            fileKey = item.key(),
            hideDurationDays = hideDays
        ))
    }

    suspend fun unskipItem(mediaId: Long) = withContext(Dispatchers.IO) {
        skippedDao.deleteById(mediaId)
    }

    suspend fun resetSkipped() = withContext(Dispatchers.IO) {
        skippedDao.deleteAll()
    }

    // ─────────────────────────────────────────────
    // Favorites - Samsung Gallery dahil tüm galeriler IS_FAVORITE kullanır
    // ─────────────────────────────────────────────

    /**
     * Favori toggle - Android 11+ için createFavoriteRequest veya direkt update
     * Samsung Gallery de IS_FAVORITE alanını okur, bu yüzden MediaStore üzerinden
     * güncelleme yapmak yeterlidir.
     */
    suspend fun toggleFavorite(item: MediaItem): FavoriteResult = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return@withContext try {
                val isFav = readFavorite(item)
                // Android 11+: createFavoriteRequest ile sistem onayı
                val pendingIntent = MediaStore.createFavoriteRequest(
                    context.contentResolver,
                    listOf(item.uri),
                    !isFav
                )
                FavoriteResult.NeedsPermission(pendingIntent.intentSender, !isFav)
            } catch (e: Exception) {
                // Fallback: direkt update dene
                try {
                    val isFav = readFavorite(item)
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_FAVORITE, if (isFav) 0 else 1)
                    }
                    if (context.contentResolver.update(item.uri, values, null, null) > 0)
                        FavoriteResult.Success(!isFav) else FavoriteResult.Error
                } catch (e2: Exception) {
                    FavoriteResult.Error
                }
            }
        } else {
            return@withContext FavoriteResult.Success(false) // Android 10 ve altı desteklemiyor
        }
    }

    suspend fun isItemFavorited(item: MediaItem): Boolean = withContext(Dispatchers.IO) { readFavorite(item) }

    private fun readFavorite(item: MediaItem): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val projection = arrayOf(MediaStore.MediaColumns.IS_FAVORITE)
        context.contentResolver.query(item.uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getInt(0) == 1
            }
        }
        return false
    }

    /** Tüm favori kimlikleri tek sorguda. Öğe başına sorgu ana iş parçacığını kilitliyordu. */
    suspend fun favoriteIds(): Set<Long> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext emptySet()
        val ids = mutableSetOf<Long>()
        fun collect(uri: Uri) {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.IS_FAVORITE} = 1",
                null,
                null
            )?.use { cursor ->
                val column = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) ids += cursor.getLong(column)
            }
        }
        if (canRead(false)) collect(collection(false))
        if (canRead(true)) collect(collection(true))
        ids
    }

    // ─────────────────────────────────────────────
    // Album operations
    // ─────────────────────────────────────────────

    data class AlbumInfo(
        val name: String,
        val coverUri: android.net.Uri,
        val count: Int
    )

    suspend fun loadAlbums(): List<AlbumInfo> = withContext(Dispatchers.IO) {
        val albums = linkedMapOf<String, Pair<Uri, Int>>()
        for (video in listOf(false, true)) {
            if (!canRead(video)) continue
            val collection = collection(video)
            context.contentResolver.query(collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
                null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cursor ->
                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val album = cursor.getString(1).orEmpty()
                    val previous = albums[album]
                    albums[album] = (previous?.first ?: ContentUris.withAppendedId(collection, cursor.getLong(0))) to ((previous?.second ?: 0) + 1)
                }
            }
        }
        albums.map { (name, data) -> AlbumInfo(name, data.first, data.second) }.sortedByDescending { it.count }
    }

    suspend fun loadMediaForAlbum(albumName: String): List<MediaItem> = withContext(Dispatchers.IO) {
        reconcileTrash()
        skippedDao.deleteExpired()
        val excluded = trashDao.getAllIds().toSet()
        val skipped = SkipIndex(skippedDao.getAll())
        val selection = "${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} = ?"
        val visible = (queryMedia(false, selection, arrayOf(albumName)) + queryMedia(true, selection, arrayOf(albumName)))
            .filter { it.id !in excluded && !skipped.contains(it) }.sortedByDescending { it.dateAdded }
        skipped.saveLegacyKeys()
        visible
    }

    suspend fun loadFavorites(): List<MediaItem> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext emptyList()
        reconcileTrash()
        val excluded = trashDao.getAllIds().toSet()
        val selection = "${MediaStore.MediaColumns.IS_FAVORITE} = 1"
        (queryMedia(false, selection) + queryMedia(true, selection))
            .filter { it.id !in excluded }.sortedByDescending { it.dateModified }
    }

    /** Expiry needs foreground system approval; never silently remove trash records. */
    suspend fun expiredTrash(): List<TrashItem> = withContext(Dispatchers.IO) {
        reconcileTrash()
        val cutoff = System.currentTimeMillis() - prefs.trashDurationDays * 86_400_000L
        trashDao.getExpiredItems(cutoff)
    }

    enum class MediaFilter { ALL, IMAGES, VIDEOS }

    sealed class DeleteResult {
        object Success : DeleteResult()
        object Error : DeleteResult()
        data class NeedsPermission(val intentSender: IntentSender, val items: List<TrashItem>) : DeleteResult()
    }

    sealed class FavoriteResult {
        data class Success(val isFavorited: Boolean) : FavoriteResult()
        data class NeedsPermission(val intentSender: IntentSender, val isFavorited: Boolean) : FavoriteResult()
        object Error : FavoriteResult()
    }
}
