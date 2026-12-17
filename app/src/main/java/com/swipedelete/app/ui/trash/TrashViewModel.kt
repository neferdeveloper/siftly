package com.swipedelete.app.ui.trash

import android.app.Application
import android.content.IntentSender
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.LiveData
import androidx.lifecycle.viewModelScope
import com.swipedelete.app.data.model.TrashItem
import com.swipedelete.app.data.repository.MediaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TrashViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = MediaRepository(application)
    val trashItems = repo.getTrashFlow().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _error = MutableLiveData<Boolean>()
    val error: LiveData<Boolean> = _error
    private var deleteQueue: List<TrashItem> = emptyList()
    private var pendingBatch: List<TrashItem> = emptyList()
    private var busy = false

    fun consumeError() { _error.value = false }

    fun restore(item: TrashItem, onDone: (() -> Unit)? = null) = restoreMultiple(listOf(item), onDone)

    fun restoreMultiple(items: List<TrashItem>, onDone: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                items.forEach { repo.restoreFromTrash(it) }
                onDone?.invoke()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _error.value = true }
        }
    }

    fun deletePermanently(item: TrashItem, onDone: (() -> Unit)? = null,
        onNeedsPermission: ((IntentSender) -> Unit)? = null) = deleteMultiple(listOf(item), onDone, onNeedsPermission)

    fun deleteMultiple(items: List<TrashItem>, onDone: (() -> Unit)? = null,
        onNeedsPermission: ((IntentSender) -> Unit)? = null) {
        if (busy || pendingBatch.isNotEmpty()) return
        deleteQueue = items.toList()
        continueDeletion(onDone, onNeedsPermission)
    }

    fun emptyTrash(onDone: (() -> Unit)? = null, onNeedsPermission: ((IntentSender) -> Unit)? = null) =
        deleteMultiple(trashItems.value, onDone, onNeedsPermission)

    /** The pending batch belongs to the ViewModel so rotation cannot lose the system result. */
    fun completePendingDelete(approved: Boolean, onDone: (() -> Unit)? = null,
        onNeedsPermission: ((IntentSender) -> Unit)? = null) {
        if (busy) return
        if (!approved) {
            pendingBatch = emptyList()
            deleteQueue = emptyList()
            return
        }
        val batch = pendingBatch
        if (batch.isEmpty()) return
        pendingBatch = emptyList()
        continueDeletion(onDone, onNeedsPermission, batch)
    }

    private fun continueDeletion(onDone: (() -> Unit)?, onNeedsPermission: ((IntentSender) -> Unit)?,
        confirmed: List<TrashItem> = emptyList()) {
        busy = true
        viewModelScope.launch {
            try {
                val confirmation = if (confirmed.isEmpty()) MediaRepository.DeleteResult.Success else repo.confirmDelete(confirmed)
                val result = if (confirmation is MediaRepository.DeleteResult.Success) {
                    deleteQueue = repo.remainingTrash(deleteQueue)
                    repo.permanentlyDeleteMultiple(deleteQueue)
                } else confirmation
                when (result) {
                    MediaRepository.DeleteResult.Success -> {
                        deleteQueue = emptyList()
                        onDone?.invoke()
                    }
                    MediaRepository.DeleteResult.Error -> _error.value = true
                    is MediaRepository.DeleteResult.NeedsPermission -> {
                        pendingBatch = result.items
                        onNeedsPermission?.invoke(result.intentSender)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _error.value = true }
            finally { busy = false }
        }
    }
}
