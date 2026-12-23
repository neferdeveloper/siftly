package com.swipedelete.app.ui.main

import android.app.Application
import android.content.IntentSender
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.repository.MediaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class SwipeViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = MediaRepository(application)

    private val _mediaItems = MutableLiveData<List<MediaItem>>(emptyList())
    val mediaItems: LiveData<List<MediaItem>> = _mediaItems

    private val _currentIndex = MutableLiveData(0)
    val currentIndex: LiveData<Int> = _currentIndex

    private val _isLoading = MutableLiveData(false)
    val isLoading: LiveData<Boolean> = _isLoading

    val trashCountFlow = repo.getTrashCountFlow()

    private val _canUndo = MutableLiveData(false)
    val canUndo: LiveData<Boolean> = _canUndo

    private data class SwipeAction(val item: MediaItem, val index: Int, val toTrash: Boolean)
    private val undoStack = ArrayDeque<SwipeAction>()
    var keptCount = 0
        private set
    var trashedCount = 0
        private set

    var currentFilter = MediaRepository.MediaFilter.ALL
        private set
    var fromDate: Long? = null
        private set
    var toDate: Long? = null
        private set
    var hideFavorites = false
        private set
    private var loadGeneration = 0
    private var loadJob: kotlinx.coroutines.Job? = null
    var mutationInProgress = false
        private set
    private val _error = MutableLiveData<Boolean>()
    val error: LiveData<Boolean> = _error
    fun consumeError() { _error.value = false }

    fun setHideFavorites(hide: Boolean) {
        if (hideFavorites == hide) return
        hideFavorites = hide
        loadMedia()
    }

    fun loadMedia(
        filter: MediaRepository.MediaFilter = currentFilter,
        fromDate: Long? = this.fromDate,
        toDate: Long? = this.toDate
    ) {
        this.currentFilter = filter
        this.fromDate = fromDate
        this.toDate = toDate
        val generation = ++loadGeneration

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _isLoading.value = true
            try {
                val loaded = repo.loadMedia(filter, fromDate, toDate)
                if (generation != loadGeneration) return@launch
                val items = if (!hideFavorites || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    loaded
                } else {
                    val favorites = repo.favoriteIds()
                    loaded.filter { it.id !in favorites }
                }
                if (generation != loadGeneration) return@launch
                undoStack.clear()
                keptCount = 0
                trashedCount = 0
                _canUndo.value = false
                _mediaItems.value = items
                _currentIndex.value = 0
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _error.value = true
            } finally {
                if (generation == loadGeneration) _isLoading.value = false
            }
        }
    }

    fun currentItem(): MediaItem? {
        val list = _mediaItems.value ?: return null
        val idx = _currentIndex.value ?: return null
        return list.getOrNull(idx)
    }

    fun swipeLeft(item: MediaItem) = performSwipe(item, true)
    fun swipeRight(item: MediaItem) = performSwipe(item, false)

    private fun performSwipe(item: MediaItem, toTrash: Boolean): Boolean {
        if (mutationInProgress || _isLoading.value == true || currentItem()?.uri != item.uri) return false
        mutationInProgress = true
        val index = _currentIndex.value ?: 0
        val generation = loadGeneration
        viewModelScope.launch {
            try {
                val started = android.os.SystemClock.uptimeMillis()
                repo.recordSwipe(item, toTrash)
                kotlinx.coroutines.delay((280 - (android.os.SystemClock.uptimeMillis() - started)).coerceAtLeast(0))
                if (generation != loadGeneration) return@launch
                undoStack.addLast(SwipeAction(item, index, toTrash))
                if (undoStack.size > 100) undoStack.removeFirst()
                if (toTrash) trashedCount++ else keptCount++
                _canUndo.value = true
                advance()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                _error.value = true
                _currentIndex.value = index
            } finally { mutationInProgress = false }
        }
        return true
    }

    /**
     * Son kaydırmayı geri alır: çöpten veya saklananlardan çıkarır
     * ve aynı kartı yeniden gösterir.
     */
    fun undo(onDone: ((MediaItem) -> Unit)? = null) {
        if (mutationInProgress || _isLoading.value == true) return
        val action = undoStack.lastOrNull() ?: return
        mutationInProgress = true
        viewModelScope.launch {
            try {
                if (action.toTrash) repo.restoreFromTrashByMediaId(action.item.id) else repo.unskipItem(action.item.id)
                if (undoStack.lastOrNull() != action) return@launch
                undoStack.removeLast()
                if (action.toTrash) trashedCount = (trashedCount - 1).coerceAtLeast(0)
                else keptCount = (keptCount - 1).coerceAtLeast(0)
                _currentIndex.value = action.index
                _canUndo.value = undoStack.isNotEmpty()
                onDone?.invoke(action.item)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _error.value = true }
            finally { mutationInProgress = false }
        }
    }

    private fun advance() {
        val idx = (_currentIndex.value ?: 0) + 1
        _currentIndex.value = idx
    }

    /**
     * Toggle favorite. Callback'ler ile sonucu iletir.
     * onNeedsPermission: Android 11+ için sistem onayı IntentSender
     * onSuccess: favori durumu (true = favorilendi)
     */
    fun toggleFavorite(
        item: MediaItem,
        onSuccess: ((isFavorited: Boolean) -> Unit)? = null,
        onNeedsPermission: ((IntentSender, isFavorited: Boolean) -> Unit)? = null
    ) {
        viewModelScope.launch {
            when (val result = repo.toggleFavorite(item)) {
                is MediaRepository.FavoriteResult.Success -> onSuccess?.invoke(result.isFavorited)
                is MediaRepository.FavoriteResult.NeedsPermission ->
                    onNeedsPermission?.invoke(result.intentSender, result.isFavorited)
                is MediaRepository.FavoriteResult.Error -> onSuccess?.invoke(false)
            }
        }
    }

    suspend fun isItemFavorited(item: MediaItem): Boolean = repo.isItemFavorited(item)
}
