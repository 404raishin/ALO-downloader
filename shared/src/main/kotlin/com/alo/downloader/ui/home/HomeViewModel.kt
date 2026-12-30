package com.alo.downloader.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alo.downloader.core.link.LinkExtractor
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.DownloadOptionsCodec
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.db.TaskWithFiles
import com.alo.downloader.data.settings.AppSettings
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.download.LiveStatus
import com.alo.downloader.picker.MediaLister
import com.alo.downloader.picker.MediaPickerFlow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val downloadManager: DownloadManager,
    private val taskDao: TaskDao,
    private val settingsRepository: SettingsRepository,
    liveStatus: LiveStatus,
    mediaLister: MediaLister,
) : ViewModel() {

    /** Lists website and Telegram links first so the user can pick what to download. */
    val picker = MediaPickerFlow(viewModelScope, mediaLister, downloadManager)

    val queue: StateFlow<List<TaskWithFiles>> = taskDao.observeUnfinished()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val live: StateFlow<Map<String, LiveStatus.Entry>> = liveStatus.entries

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _input = MutableStateFlow("")
    val input: StateFlow<String> = _input.asStateFlow()

    /** Per-session override of the "audio only" default. */
    private val _audioOnly = MutableStateFlow<Boolean?>(null)
    val audioOnly: StateFlow<Boolean?> = _audioOnly.asStateFlow()

    /** Link found in the clipboard that the user has not acted on yet. */
    private val _clipboardLink = MutableStateFlow<String?>(null)
    val clipboardLink: StateFlow<String?> = _clipboardLink.asStateFlow()
    private val seenClipboard = mutableSetOf<String>()

    /** [read] runs only with the setting on: Android shows a notice whenever an app reads the clipboard. */
    suspend fun checkClipboard(read: () -> String?) {
        if (!settingsRepository.current().clipboardDetection) return
        val link = LinkExtractor.extractFirst(read()) ?: return
        if (link in seenClipboard || link in LinkExtractor.extractAll(_input.value)) return
        _clipboardLink.value = link
    }

    fun dismissClipboard() {
        _clipboardLink.value?.let(seenClipboard::add)
        _clipboardLink.value = null
    }

    /** Links queued from this screen are not offered again when they are still in the clipboard. */
    private fun markQueued(links: List<String>) {
        seenClipboard += links
        if (_clipboardLink.value in links) _clipboardLink.value = null
    }

    private suspend fun currentOptions(): DownloadOptions {
        val options = downloadManager.defaultOptions()
        return _audioOnly.value?.let { options.copy(audioOnly = it) } ?: options
    }

    fun downloadClipboard(onQueued: (Int) -> Unit) {
        val link = _clipboardLink.value ?: return
        dismissClipboard()
        viewModelScope.launch {
            val request = DownloadManager.Request(link, options = currentOptions())
            picker.submit(listOf(request)) { if (it > 0) onQueued(it) }
        }
    }

    fun setInput(text: String) { _input.value = text }

    fun toggleAudioOnly() { _audioOnly.value = !(_audioOnly.value ?: settings.value.audioOnly) }

    /** Queues every link in the input box; returns how many were queued. */
    fun downloadInput(onQueued: (Int) -> Unit) {
        val links = LinkExtractor.extractAll(_input.value)
        if (links.isEmpty()) { onQueued(0); return }
        viewModelScope.launch {
            val options = currentOptions()
            _input.value = ""
            markQueued(links)
            // Nothing queued here means the user left every link out in the picker: no toast.
            picker.submit(links.map { DownloadManager.Request(it, options = options) }) { if (it > 0) onQueued(it) }
        }
    }

    /** Downloads the input box, or runs [configure] unless it holds one profile: that has its own picker. */
    fun downloadOrConfigure(onQueued: (Int) -> Unit, configure: () -> Unit) = viewModelScope.launch {
        val link = LinkExtractor.extractAll(_input.value).singleOrNull()
        if (link != null && picker.isProfile(link)) downloadInput(onQueued) else configure()
    }

    /** The format sheet queued the links in [text]. */
    fun onSheetQueued(text: String) {
        markQueued(LinkExtractor.extractAll(text))
        if (text == _input.value) _input.value = ""
    }

    fun resumeAll() = viewModelScope.launch {
        queue.value.filter { it.task.status == DownloadStatus.PAUSED }.forEach { downloadManager.resume(it.task.id) }
    }

    fun pause(id: String) = viewModelScope.launch { downloadManager.pause(id) }
    fun resume(id: String) = viewModelScope.launch { downloadManager.resume(id) }
    fun cancel(id: String) = viewModelScope.launch { downloadManager.cancel(id) }
    fun retry(id: String) = viewModelScope.launch { downloadManager.retry(id) }
    fun delete(id: String) = viewModelScope.launch { downloadManager.delete(id, deleteFiles = false) }
    fun clearFinished() = viewModelScope.launch { downloadManager.clearFinished() }

    /**
     * For a website download where neither engine found anything: looks through the page in the
     * background browser and lets the user pick. Once the picked files are queued, the failed
     * task is removed (the new one replaces it). [nothingFound] runs when the page had nothing.
     */
    fun findInPage(id: String, nothingFound: () -> Unit) = viewModelScope.launch {
        val task = taskDao.get(id) ?: return@launch
        val options = DownloadOptionsCodec.decode(task.optionsJson).copy(
            itemsEngine = null,
            playlistItems = null,
            pageMedia = emptyList(),
        )
        val request = DownloadManager.Request(task.url, options = options, title = task.title)
        picker.findInPage(request) { queued, found ->
            if (!found) nothingFound()
            if (queued > 0) viewModelScope.launch { downloadManager.delete(id, deleteFiles = false) }
        }
    }
}
