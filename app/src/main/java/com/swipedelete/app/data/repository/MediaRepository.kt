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
import kotlinx.coroutines.withContext

class MediaRepository(private val context: Context) {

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
        // Clean expired skipped items first
        skippedDao.deleteExpired()

        val trashedIds = trashDao.getAllIds().toSet()
        val skippedIds = if (includeSkipped) emptySet() else skippedDao.getAllIds().toSet()
        val excludedIds = trashedIds + skippedIds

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

        items
            .asSequence()
            .filter { it.id !in excludedIds }
            .filter { inDateRange(it, fromDate, toDate) }
            .toList()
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

    data class GallerySummary(val photos: Int, val videos: Int, val favorites: Int, val cover: Uri?)

    /** Counts and a random cover without allocating a MediaItem for every row. */
    suspend fun gallerySummary(): GallerySummary = withContext(Dispatchers.IO) {
        skippedDao.deleteExpired()
        val trash = trashDao.getAllIds().toHashSet()
        val skipped = skippedDao.getAllIds().toHashSet()
        val columns = mutableListOf(MediaStore.MediaColumns._ID)
        if (Build.VERSION.SDK_INT >= 30) columns += MediaStore.MediaColumns.IS_FAVORITE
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
                    if (columns.size > 1 && cursor.getInt(1) == 1) favorites++
                    if (id in skipped) continue
                    if (video) videos++ else {
                        photos++
                        if (kotlin.random.Random.nextInt(photos) == 0) coverId = id
                    }
                }
            }
        }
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
                duration = if (video) cursor.getLong(10) else 0L, relativePath = readRelativePath(cursor, album)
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
            trashedAt = System.currentTimeMillis()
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
    suspend fun permanentlyDeleteMultiple(items: List<TrashItem>): DeleteResult = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext DeleteResult.Success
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
        val remainingIds = trashDao.getAllIds().toSet()
        items.filter { it.mediaId in remainingIds }
    }

    suspend fun emptyTrash(): DeleteResult = withContext(Dispatchers.IO) {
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
        skippedDao.deleteExpired()
        val excluded = (trashDao.getAllIds() + skippedDao.getAllIds()).toSet()
        val selection = "${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} = ?"
        (queryMedia(false, selection, arrayOf(albumName)) + queryMedia(true, selection, arrayOf(albumName)))
            .filter { it.id !in excluded }.sortedByDescending { it.dateAdded }
    }

    suspend fun loadFavorites(): List<MediaItem> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext emptyList()
        val excluded = trashDao.getAllIds().toSet()
        val selection = "${MediaStore.MediaColumns.IS_FAVORITE} = 1"
        (queryMedia(false, selection) + queryMedia(true, selection))
            .filter { it.id !in excluded }.sortedByDescending { it.dateModified }
    }

    /** Expiry needs foreground system approval; never silently remove trash records. */
    suspend fun expiredTrash(): List<TrashItem> = withContext(Dispatchers.IO) {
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
