package com.alo.downloader.picker

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alo.downloader.core.instagram.ListEnd
import com.alo.downloader.core.instagram.ListedProfile
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.engine.instagram.InstagramFeed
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
import kotlinx.coroutines.isActive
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
        data class Analysing(
            val url: String,
            val scanningPage: Boolean = false,
            val canDownloadAll: Boolean = true,
            /** The picker "Look in browser" was tapped in; Cancel goes back to it. */
            val from: Picking? = null,
            /** ALO's browser is opening a profile or story. */
            val openingProfile: Boolean = false,
        ) : State

        /** The site stopped ALO's browser before it showed a single post. */
        data class Refused(val url: String, val reason: FailureReason) : State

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
            /** Set for a profile or story, whose posts are listed in parts. */
            val feed: Feed? = null,
        ) : State {
            /** Found by the background browser: may be smaller copies than the originals. */
            val fromBrowser: Boolean get() = listing.engine == EngineType.BROWSER
            val kinds: List<MediaKind> get() = listing.items.map { it.kind }.distinct()
            fun allOf(kind: MediaKind): Boolean = listing.items.filter { it.kind == kind }.all { it.index in selected }
        }
    }

    /** How far a profile has been listed. */
    data class Feed(
        val posts: Int,
        val loading: Boolean,
        /** Going on until the end of the profile. */
        val loadingAll: Boolean = false,
        val more: Boolean = true,
        /** Posts per go; 0 when the setting is "no limit". */
        val limit: Int = 0,
        /** Why listing stopped early, if it did. */
        val reason: FailureReason? = null,
    ) {
        /** The site stopped ALO: asking again would make things worse. */
        val refused: Boolean get() = reason in REFUSALS
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The links of one [submit], which reports once all of them are handled. */
    private class Batch(val finished: (Int) -> Unit) {
        var left = 0
        var queued = 0
    }

    private class Link(val request: DownloadManager.Request, val batch: Batch)

    private val waiting = ArrayDeque<Link>()

    /** Stays set until the link is queued or skipped, so no other link can start in between. */
    private var current: Link? = null
    private var listJob: Job? = null
    private var openBatches = 0
    private var feed: InstagramFeed? = null

    init {
        // The page must not stay open when the screen goes away.
        scope.coroutineContext[Job]?.invokeOnCompletion { feed?.close() }
    }

    /** True when every submitted link has been handled. */
    val isIdle: Boolean get() = openBatches == 0

    /** Whether [url] is a profile or story, which always goes through the picker. */
    suspend fun isProfile(url: String): Boolean = lister.wantsFeed(url)

    /** True when at least one of [requests] would be listed first. */
    suspend fun needsListing(requests: List<DownloadManager.Request>): Boolean = requests.any { lister.wantsListing(it.url) }

    /**
     * Queues [requests]. Links worth listing are shown in the picker first, after those already
     * waiting there. [finished] gets the number of tasks queued from [requests] once every one of
     * them has been handled (0 if the user skipped them all).
     */
    fun submit(requests: List<DownloadManager.Request>, finished: (Int) -> Unit) {
        val batch = Batch(finished)
        openBatches++
        scope.launch {
            val (check, direct) = requests.partition { lister.wantsListing(it.url) }
            if (direct.isNotEmpty()) batch.queued += downloadManager.enqueue(direct).size
            batch.left = check.size
            waiting += check.map { Link(it, batch) }
            if (check.isEmpty()) finish(batch)
            next()
        }
    }

    private fun finish(batch: Batch) {
        openBatches--
        batch.finished(batch.queued)
    }

    /** Ends the current link, of which [queued] tasks were made, and moves on. */
    private fun handled(link: Link, queued: Int) {
        current = null
        closeFeed()
        _state.value = State.Idle
        link.batch.queued += queued
        link.batch.left--
        if (link.batch.left == 0) finish(link.batch)
        next()
    }

    private fun next() {
        if (current != null) return
        val link = waiting.removeFirstOrNull() ?: return
        val request = link.request
        current = link
        _state.value = State.Analysing(request.url)
        listJob = scope.launch {
            if (request.forcedEngine == null && lister.wantsFeed(request.url)) {
                openFeed(link)
                return@launch
            }
            val options = request.options ?: downloadManager.defaultOptions()
            val listing = withTimeoutOrNull(LIST_TIMEOUT_MS) {
                lister.listForPicker(request.url, options, request.forcedEngine) {
                    if (isActive) _state.value = State.Analysing(request.url, scanningPage = true)
                }
            }
            if (!isActive) return@launch
            if (listing == null) {
                queue(link)
            } else {
                val canScan = listing.engine != EngineType.BROWSER && request.forcedEngine == null && lister.canScan(request.url)
                _state.value = picking(request.url, listing).copy(canScan = canScan)
            }
        }
    }

    private suspend fun openFeed(link: Link) {
        val url = link.request.url
        _state.value = State.Analysing(url, canDownloadAll = false, openingProfile = true)
        val opened = lister.openFeed(url)
        feed = opened
        val end = load(link, opened, all = false)
        if (current !== link || opened.profile.posts.isNotEmpty()) return
        // Another method must not knock again after a refusal. When there was simply nothing ALO
        // could read, gallery-dl may still know the page.
        val stop = end.reason?.takeIf { it in REFUSALS }
        when {
            stop != null -> _state.value = State.Refused(url, stop)
            PlatformResolver.resolve(url) == Platform.INSTAGRAM -> queue(link)
            else -> _state.value = State.Refused(url, end.reason ?: FailureReason.NO_MEDIA)
        }
    }

    /** One go of listing, or all of them; shows the posts as they come. */
    private suspend fun load(link: Link, open: InstagramFeed, all: Boolean): ListEnd {
        val limit = lister.feedLimit()
        val toEnd = all || limit == 0
        updateFeed { it.copy(loading = true, loadingAll = toEnd, reason = null) }
        var end: ListEnd
        do {
            val before = open.profile.posts.size
            end = lister.load(link.request.url, open, if (limit == 0) DEFAULT_GO else limit) { profile ->
                // Not after a tap on Download or Cancel: that would bring the sheet back.
                if (current === link && feed === open && _state.value != State.Idle) showPosts(link.request.url, profile, Feed(profile.posts.size, loading = true, toEnd, limit = limit))
            }
            end.reason?.let { downloadManager.holdAccount(PlatformResolver.resolve(link.request.url), it) }
            val loadingAll = (_state.value as? State.Picking)?.feed?.loadingAll == true
        } while (toEnd && loadingAll && end.more && end.reason == null && open.profile.posts.size > before)
        updateFeed { it.copy(loading = false, loadingAll = false, more = end.more, reason = end.reason) }
        return end
    }

    private fun updateFeed(change: (Feed) -> Feed) = updatePicking { p -> p.feed?.let { p.copy(feed = change(it)) } ?: p }

    /** New files are ticked when everything of their kind was, so "only photos" keeps its meaning. */
    private fun showPosts(url: String, profile: ListedProfile, feed: Feed) {
        val listing = profile.listing()
        val shown = _state.value as? State.Picking
        if (shown == null) {
            _state.value = State.Picking(url, listing, listing.items.map { it.index }.toSet(), feed = feed)
            return
        }
        val known = shown.listing.items.size
        val everything = shown.selected.size == known
        val fresh = listing.items.drop(known).filter { if (it.kind in shown.kinds) shown.allOf(it.kind) else everything }
        // Stop may have been pressed since this part was asked for.
        val all = feed.loadingAll && (shown.feed?.loadingAll ?: true)
        _state.value = shown.copy(listing = listing, selected = shown.selected + fresh.map { it.index }, feed = feed.copy(loadingAll = all))
    }

    /** Lists the next part of the profile, or with [all] everything that is left. */
    fun loadMore(all: Boolean) {
        val link = current ?: return
        val open = feed ?: return
        if ((_state.value as? State.Picking)?.feed?.loading != false) return
        updateFeed { it.copy(loading = true, loadingAll = all) }
        listJob = scope.launch { load(link, open, all) }
    }

    /** Stops listing; what is there stays. */
    fun stopLoading() {
        updateFeed { it.copy(loadingAll = false) }
        val open = feed ?: return
        scope.launch { open.stop() }
    }

    private fun closeFeed() {
        feed?.close()
        feed = null
    }

    private fun queue(link: Link) {
        // Hide the dialog at once so a second tap cannot queue the link twice.
        _state.value = State.Idle
        scope.launch { handled(link, downloadManager.enqueue(listOf(link.request)).size) }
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
        val link = current ?: return
        val request = link.request
        if (p.selected.isEmpty()) return
        // Hide the sheet at once so a second tap cannot queue the link twice.
        _state.value = State.Idle
        val profile = feed?.profile
        if (profile != null) {
            listJob?.cancel()
            scope.launch {
                val picks = profile.picks(p.selected, request.options ?: downloadManager.defaultOptions())
                val requests = picks.map { request.copy(url = it.url, options = it.options, title = it.title, thumbnailUrl = it.thumbnail) }
                handled(link, downloadManager.enqueue(requests).size)
            }
            return
        }
        scope.launch {
            val base = request.options ?: downloadManager.defaultOptions()
            // The folder as shown (typed or automatic). Page-scan batches: "" when folders are off.
            val folder = if (p.fromBrowser) PageMedia.cleanFolder(p.folderName).orEmpty() else PageMedia.cleanFolder(p.folderName)
            val options = PickerRules.applySelection(base, p.listing, p.selected, folder)
            val queued = if (options != null) {
                downloadManager.enqueue(
                    listOf(
                        request.copy(
                            options = options,
                            forcedEngine = p.listing.engine,
                            title = request.title ?: p.listing.title,
                        ),
                    ),
                ).size
            } else {
                0
            }
            handled(link, queued)
        }
    }

    /** Stops looking and downloads the link as it would have been without the picker. */
    fun downloadAll() {
        val link = current ?: return
        if (_state.value !is State.Analysing) return
        listJob?.cancel()
        queue(link)
    }

    /**
     * Looks through the page of the link in the picker with the background browser, for when the
     * engines' listing misses what the user wants. Keeps the current listing if nothing is found.
     */
    fun scanInBrowser() {
        val p = _state.value as? State.Picking ?: return
        val request = current?.request ?: return
        _state.value = State.Analysing(request.url, scanningPage = true, from = p)
        listJob = scope.launch {
            val listing = withTimeoutOrNull(SCAN_TIMEOUT_MS) { lister.scanPage(request.url) }
            if (!isActive) return@launch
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
        if (!isIdle) return
        var found = true
        val link = Link(request, Batch { done(it, found) }.apply { left = 1 })
        openBatches++
        current = link
        _state.value = State.Analysing(request.url, scanningPage = true, canDownloadAll = false)
        listJob = scope.launch {
            val listing = withTimeoutOrNull(SCAN_TIMEOUT_MS) { lister.scanPage(request.url) }
            if (!isActive) return@launch
            if (listing == null) {
                found = false
                handled(link, 0)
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

    /** Leaves the current link out and moves on; from a look in the browser, back to the picker. */
    fun skip() {
        val link = current ?: return
        val shown = _state.value
        if (shown == State.Idle) return // already being queued
        listJob?.cancel()
        val from = (shown as? State.Analysing)?.from
        if (from != null) _state.value = from else handled(link, 0)
    }

    companion object {
        /**
         * Longest wait for a listing (engines, then the page scan); after it the link downloads
         * as usual.
         */
        const val LIST_TIMEOUT_MS = 120_000L

        /** Posts per go when the user set no limit. */
        private const val DEFAULT_GO = 50

        /** Answers after which nothing else may ask the site. */
        private val REFUSALS = setOf(
            FailureReason.ACCOUNT_CHECK, FailureReason.COOKIE_EXPIRED, FailureReason.RATE_LIMITED, FailureReason.LOGIN_REQUIRED,
        )

        /** Longest wait for the background browser alone. */
        const val SCAN_TIMEOUT_MS = 60_000L
    }
}

/** Holds a [MediaPickerFlow] for screens without a view model of their own (the share sheet). */
@HiltViewModel
class MediaPickerViewModel @Inject constructor(lister: MediaLister, downloadManager: DownloadManager) : ViewModel() {
    val flow = MediaPickerFlow(viewModelScope, lister, downloadManager)
}
