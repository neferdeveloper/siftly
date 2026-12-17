package com.swipedelete.app.data.search

import android.content.Context
import android.os.PowerManager
import com.swipedelete.app.data.db.AppDatabase
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.utils.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

internal data class Entry(val item: MediaItem, val text: SearchText, val scanned: Boolean)
internal data class ResultItem(val item: MediaItem, val match: Match)
internal enum class Filter { ALL, VIDEO, PHOTO, FAVORITES }
internal data class Library(
    val entries: List<Entry>, val tags: List<String>, val favorites: Set<Long>
) {
    val scanned = entries.count { it.scanned }

    suspend fun find(query: MemeQuery, filter: Filter, favorites: Set<Long>) = withContext(Dispatchers.Default) {
        val results = ArrayList<ResultItem>()
        entries.forEachIndexed { index, entry ->
            if (index % 128 == 0) ensureActive()
            val item = entry.item
            if (filter == Filter.VIDEO && !item.isVideo || filter == Filter.PHOTO && item.isVideo ||
                filter == Filter.FAVORITES && item.id !in favorites) return@forEachIndexed
            val match = query.match(entry.text, item.isVideo) ?: return@forEachIndexed
            results += ResultItem(item, match)
        }
        results.sortByDescending { it.match.score }
        results
    }
}

internal data class ScanProgress(val done: Int, val total: Int, val failed: Int)

internal class MemeRepository(private val context: Context) {
    val media = MediaRepository(context)

    suspend fun load() = withContext(Dispatchers.IO) {
        val items = media.loadMedia(includeSkipped = true)
        val favorites = media.favoriteIds()
        val legacy = AppPreferences(context).getAllMemeTags()
        val saved = AppDatabase.getInstance(context).tagDao().getAllTags().groupBy { it.mediaUriString }
        val hints = SceneCache(context).use { it.load(items) }
        val filters = linkedSetOf<String>()
        val entries = items.map { item ->
            ensureActive()
            val tags = saved[item.uri.toString()].orEmpty().map { it.tag } + listOfNotNull(legacy[item.id])
            if (filters.size < 16) filters += tags.filter { it.isNotBlank() && it.length <= 32 && normalize(it).isNotBlank() }
            val cached = hints[item.cacheKey()]
            val text = SearchText(
                normalize(item.displayName + " " + item.albumName), normalize(tags.joinToString(" ")),
                cached?.caption.orEmpty(), cached?.scene.orEmpty()
            )
            Entry(item, text, cached != null)
        }
        Library(entries, filters.take(16), favorites)
    }

    suspend fun clear() = withContext(Dispatchers.IO) { SceneCache(context).use { it.clear() } }

    // The caller collects only while the screen is visible. Failed files remain retryable.
    fun scan(items: List<MediaItem>) = flow {
        val power = context.getSystemService(PowerManager::class.java)
        fun checkPower() {
            if (power.isPowerSaveMode || (android.os.Build.VERSION.SDK_INT >= 29 &&
                    power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)) throw PowerLimit()
        }
        checkPower()
        val batch = items.take(BATCH_SIZE)
        var failed = 0
        SceneCache(context).use { cache ->
            SceneScanner(context).use { scanner ->
                batch.forEachIndexed { index, item ->
                    currentCoroutineContext().ensureActive()
                    checkPower()
                    val hints = try {
                        scanner.scan(item)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed++
                        null
                    }
                    currentCoroutineContext().ensureActive()
                    if (hints != null) cache.save(item, hints)
                    emit(ScanProgress(index + 1, batch.size, failed))
                    delay(100)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    class PowerLimit : Exception()

    companion object {
        const val BATCH_SIZE = 24
    }
}
