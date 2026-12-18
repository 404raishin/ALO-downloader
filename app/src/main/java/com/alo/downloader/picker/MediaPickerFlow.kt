package com.alo.downloader.picker

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.MediaListing
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.download.DownloadManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Queues download requests, but first lists website and Telegram links that may hold many
 * files and lets the user tick the ones to keep. Links one at a time; everything else is
 * queued straight away, as before.
 */
class MediaPickerFlow(
    private val scope: CoroutineScope,
    private val lister: MediaLister,
    private val downloadManager: DownloadManager,
) {
    sealed interface State {
        data object Idle : State
        data class Analysing(val url: String) : State
        data class Picking(val url: String, val listing: MediaListing, val selected: Set<Int>) : State {
            val kinds: List<MediaKind> get() = listing.items.map { it.kind }.distinct()
            fun allOf(kind: MediaKind): Boolean = listing.items.filter { it.kind == kind }.all { it.index in selected }
        }
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val waiting = ArrayDeque<DownloadManager.Request>()
    private var current: DownloadManager.Request? = null
    private var listJob: Job? = null
    private var queued = 0
    private var onFinished: ((Int) -> Unit)? = null

    /** True when at least one of [requests] would be listed first. */
    suspend fun needsListing(requests: List<DownloadManager.Request>): Boolean = requests.any { lister.wantsListing(it.url) }

    /**
     * Queues [requests]. Links worth listing are shown in the picker first. [finished] gets the
     * number of tasks queued once every link has been handled (0 if the user skipped them all).
     */
    fun submit(requests: List<DownloadManager.Request>, finished: (Int) -> Unit) {
        scope.launch {
            val (check, direct) = requests.partition { lister.wantsListing(it.url) }
            if (direct.isNotEmpty()) queued += downloadManager.enqueue(direct).size
            waiting += check
            onFinished = finished
            if (current == null) next()
        }
    }

    private fun next() {
        val request = waiting.removeFirstOrNull()
        current = request
        if (request == null) {
            _state.value = State.Idle
            val done = queued
            queued = 0
            onFinished?.also { onFinished = null }?.invoke(done)
            return
        }
        _state.value = State.Analysing(request.url)
        listJob = scope.launch {
            val options = request.options ?: downloadManager.defaultOptions()
            val listing = withTimeoutOrNull(LIST_TIMEOUT_MS) { lister.listForPicker(request.url, options, request.forcedEngine) }
            if (current !== request) return@launch
            if (listing == null) {
                queue(request)
            } else {
                _state.value = State.Picking(request.url, listing, PickerRules.defaultSelection(listing.items))
            }
        }
    }

    private fun queue(request: DownloadManager.Request) {
        scope.launch {
            queued += downloadManager.enqueue(listOf(request)).size
            next()
        }
    }

    fun toggle(index: Int) = updatePicking { it.copy(selected = if (index in it.selected) it.selected - index else it.selected + index) }

    fun selectAll(all: Boolean) = updatePicking { p -> p.copy(selected = if (all) p.listing.items.map { it.index }.toSet() else emptySet()) }

    /** Ticks every item of [kind], or unticks them all when they are all ticked already. */
    fun toggleKind(kind: MediaKind) = updatePicking { p ->
        val ofKind = p.listing.items.filter { it.kind == kind }.map { it.index }.toSet()
        p.copy(selected = if (p.allOf(kind)) p.selected - ofKind else p.selected + ofKind)
    }

    private fun updatePicking(change: (State.Picking) -> State.Picking) {
        val p = _state.value as? State.Picking ?: return
        _state.value = change(p)
    }

    /** Queues the ticked items of the link in the picker. */
    fun confirm() {
        val p = _state.value as? State.Picking ?: return
        val request = current ?: return
        if (p.selected.isEmpty()) return
        // Hide the sheet at once so a second tap cannot queue the link twice.
        current = null
        _state.value = State.Idle
        scope.launch {
            val base = request.options ?: downloadManager.defaultOptions()
            val options = PickerRules.applySelection(base, p.listing, p.selected)
            if (options != null) {
                queued += downloadManager.enqueue(
                    listOf(
                        request.copy(
                            options = options,
                            forcedEngine = p.listing.engine,
                            title = request.title ?: p.listing.title,
                        ),
                    ),
                ).size
            }
            next()
        }
    }

    /** Stops looking and downloads the link as it would have been without the picker. */
    fun downloadAll() {
        val request = current ?: return
        listJob?.cancel()
        current = null
        _state.value = State.Idle
        scope.launch {
            queued += downloadManager.enqueue(listOf(request)).size
            next()
        }
    }

    /** Leaves the current link out and moves on. */
    fun skip() {
        if (current == null) return
        listJob?.cancel()
        current = null
        next()
    }

    companion object {
        /** Longest wait for a listing; after it the link downloads as usual. */
        const val LIST_TIMEOUT_MS = 60_000L
    }
}

/** Holds a [MediaPickerFlow] for screens without a view model of their own (the share sheet). */
@HiltViewModel
class MediaPickerViewModel @Inject constructor(lister: MediaLister, downloadManager: DownloadManager) : ViewModel() {
    val flow = MediaPickerFlow(viewModelScope, lister, downloadManager)
}
