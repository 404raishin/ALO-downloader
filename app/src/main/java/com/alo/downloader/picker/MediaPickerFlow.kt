package com.alo.downloader.picker

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PageMedia
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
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
        /** [scanningPage]: the background browser is looking through the page (the last fallback). */
        data class Analysing(val url: String, val scanningPage: Boolean = false, val canDownloadAll: Boolean = true) : State
        data class Picking(
            val url: String,
            val listing: MediaListing,
            val selected: Set<Int>,
            /** The background browser may still look through the page for more. */
            val canScan: Boolean = false,
            /** The background browser was asked and found nothing more. */
            val scanFoundNothing: Boolean = false,
            /**
             * Page-scan batches only: the folder to save in, below the download folder; starts as
             * the automatic name and the user may edit it. Null: no folder (setting off).
             */
            val folderName: String? = null,
        ) : State {
            /** Found by the background browser: may be smaller copies than the originals. */
            val fromBrowser: Boolean get() = listing.engine == EngineType.BROWSER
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
            val listing = withTimeoutOrNull(LIST_TIMEOUT_MS) {
                lister.listForPicker(request.url, options, request.forcedEngine) {
                    if (current === request) _state.value = State.Analysing(request.url, scanningPage = true)
                }
            }
            if (current !== request) return@launch
            if (listing == null) {
                queue(request)
            } else {
                val canScan = listing.engine != EngineType.BROWSER && request.forcedEngine == null && lister.canScan(request.url)
                _state.value = picking(request.url, listing).copy(canScan = canScan)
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
            // The folder as shown (typed or automatic). Page-scan batches: "" when folders are off.
            val folder = if (p.fromBrowser) PageMedia.cleanFolder(p.folderName).orEmpty() else PageMedia.cleanFolder(p.folderName)
            val options = PickerRules.applySelection(base, p.listing, p.selected, folder)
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

    /**
     * Looks through the page of the link in the picker with the background browser, for when the
     * engines' listing misses what the user wants. Keeps the current listing if nothing is found.
     */
    fun scanInBrowser() {
        val p = _state.value as? State.Picking ?: return
        val request = current ?: return
        _state.value = State.Analysing(request.url, scanningPage = true)
        listJob = scope.launch {
            val listing = withTimeoutOrNull(SCAN_TIMEOUT_MS) { lister.scanPage(request.url) }
            if (current !== request) return@launch
            _state.value = if (listing != null) {
                picking(request.url, listing)
            } else {
                p.copy(canScan = false, scanFoundNothing = true)
            }
        }
    }

    /**
     * For a download that failed because neither engine found anything on the page: looks
     * through the page with the background browser and lets the user pick. [done] gets the number
     * of tasks queued, and false when the browser found nothing. Does nothing while another link
     * is being handled.
     */
    fun findInPage(request: DownloadManager.Request, done: (queued: Int, found: Boolean) -> Unit) {
        if (current != null || waiting.isNotEmpty()) return
        current = request
        onFinished = { done(it, true) }
        _state.value = State.Analysing(request.url, scanningPage = true, canDownloadAll = false)
        listJob = scope.launch {
            val listing = withTimeoutOrNull(SCAN_TIMEOUT_MS) { lister.scanPage(request.url) }
            if (current !== request) return@launch
            if (listing == null) {
                current = null
                onFinished = null
                _state.value = State.Idle
                done(0, false)
            } else {
                _state.value = picking(request.url, listing)
            }
        }
    }

    /** The picker for [listing], with the suggested folder when the browser found the items. */
    private suspend fun picking(url: String, listing: MediaListing): State.Picking = State.Picking(
        url,
        listing,
        PickerRules.defaultSelection(listing.items),
        // Page-scan batches and general-website listings (gallery-dl, yt-dlp) get a folder;
        // Telegram keeps saving as before.
        folderName = if (listing.engine == EngineType.BROWSER || PlatformResolver.resolve(url) == Platform.GENERIC) {
            lister.suggestedFolder(url, listing)
        } else {
            null
        },
    )

    /** The user edited the folder name in the picker. */
    fun setFolderName(name: String) = updatePicking { if (it.folderName == null) it else it.copy(folderName = name) }

    /** Leaves the current link out and moves on. */
    fun skip() {
        if (current == null) return
        listJob?.cancel()
        current = null
        next()
    }

    companion object {
        /**
         * Longest wait for a listing (engines, then the page scan); after it the link downloads
         * as usual.
         */
        const val LIST_TIMEOUT_MS = 120_000L

        /** Longest wait for the background browser alone. */
        const val SCAN_TIMEOUT_MS = 60_000L
    }
}

/** Holds a [MediaPickerFlow] for screens without a view model of their own (the share sheet). */
@HiltViewModel
class MediaPickerViewModel @Inject constructor(lister: MediaLister, downloadManager: DownloadManager) : ViewModel() {
    val flow = MediaPickerFlow(viewModelScope, lister, downloadManager)
}
