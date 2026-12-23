package com.swipedelete.app.ui.duplicates

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.repository.MediaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal enum class ScanPhase { IDLE, SAVED, RUNNING, FINISHED, FAILED }

internal data class ScanProgress(
    val phase: ScanPhase = ScanPhase.IDLE,
    val scanned: Int = 0,
    val total: Int = 0,
    val reused: Int = 0
) {
    val running get() = phase == ScanPhase.RUNNING
}

// Scanner updates are cumulative per cluster. Its key stays stable even if
// the user deletes the first file or temporarily reduces the group to one.
internal class DuplicateResults {
    private val groups = linkedMapOf<Long, DuplicateGroup>()
    private val removed = hashSetOf<Long>()

    fun snapshot() = groups.values.toList()

    fun merge(changes: Map<Long, DuplicateGroup>) {
        for ((key, next) in changes) {
            val visible = next.withoutRemoved() ?: continue
            groups[key]?.let { visible.selectedIds.addAll(it.selectedIds) }
            groups[key] = visible
        }
    }

    fun delete(items: List<MediaItem>) {
        items.mapTo(removed) { it.id }
        val iterator = groups.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val remaining = entry.value.withoutRemoved()
            if (remaining == null) iterator.remove() else entry.setValue(remaining)
        }
    }

    private fun DuplicateGroup.withoutRemoved(): DuplicateGroup? {
        if (removed.isEmpty() || items.none { it.id in removed }) return this
        val kept = items.filterNot { it.id in removed }
        if (kept.size < 2) return null
        return copy(items = kept, selectedIds = selectedIds.filterNotTo(mutableSetOf()) { it in removed })
    }
}

internal class DuplicateScanViewModel(app: Application) : AndroidViewModel(app) {
    private val state = MutableLiveData(ScanProgress())
    val progress: LiveData<ScanProgress> = state
    private val rows = MutableLiveData<List<DuplicateGroup>>(emptyList())
    val groups: LiveData<List<DuplicateGroup>> = rows
    private var results = DuplicateResults()
    var pendingDeletion: List<MediaItem> = emptyList()

    private var restoring: Job? = null

    // Viewing saved results is read-only. Decoding new media still requires a tap.
    fun restore() {
        if (state.value?.phase != ScanPhase.IDLE || restoring?.isActive == true) return
        restoring = viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                if (!withContext(Dispatchers.IO) { DuplicateCache.exists(app) }) return@launch
                val repo = MediaRepository(app)
                val (media, favorites) = gallery(repo)
                val saved = withContext(Dispatchers.IO) {
                    DuplicateCache(app).use { it.snapshot(media, favorites) }
                }
                if (saved.known == 0 || state.value?.phase != ScanPhase.IDLE) return@launch
                results.merge(saved.groups)
                rows.value = results.snapshot()
                val phase = if (saved.indexed == media.size) ScanPhase.FINISHED else ScanPhase.SAVED
                state.value = ScanProgress(phase, saved.indexed, media.size, saved.known)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("DuplicateScan", "Cannot restore previous results", e)
            }
        }
    }

    private suspend fun gallery(repo: MediaRepository) = coroutineScope {
        val favorites = async { repo.favoriteIds() }
        repo.loadMedia(includeSkipped = true) to favorites.await()
    }

    fun start() {
        if (state.value?.running == true || pendingDeletion.isNotEmpty()) return
        restoring?.cancel()
        results = DuplicateResults()
        state.value = ScanProgress(ScanPhase.RUNNING)
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val repo = MediaRepository(app)
                val (media, favorites) = gallery(repo)
                val scanner = DuplicateScanner(app, favorites)
                var first = true
                scanner.scan(media) { update ->
                    withContext(Dispatchers.Main.immediate) {
                        if (first || update.changes.isNotEmpty()) {
                            results.merge(update.changes)
                            rows.value = results.snapshot()
                            first = false
                        }
                        state.value = ScanProgress(ScanPhase.RUNNING, update.scanned - update.reused,
                            update.total - update.known, update.known)
                    }
                }
                val count = state.value!!.reused
                state.value = ScanProgress(ScanPhase.FINISHED, media.size, media.size, count)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.e("DuplicateScan", "Scan failed", failure)
                state.value = state.value!!.copy(phase = ScanPhase.FAILED)
            }
        }
    }

    fun deleteLegacy(selected: List<MediaItem>) {
        pendingDeletion = selected
        val app = getApplication<Application>()
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                selected.filter {
                    try { app.contentResolver.delete(it.uri, null, null) > 0 } catch (_: Exception) { false }
                }
            }
            finishDeletion(deleted)
            if (deleted.size != selected.size) {
                android.widget.Toast.makeText(app, com.swipedelete.app.R.string.operation_failed, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    fun finishDeletion(deleted: List<MediaItem>) {
        pendingDeletion = emptyList()
        if (deleted.isEmpty()) return
        results.delete(deleted)
        rows.value = results.snapshot()
    }
}
