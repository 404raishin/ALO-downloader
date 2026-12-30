package com.alo.downloader.ui.settings

import androidx.datastore.preferences.core.Preferences
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.settings.SettingKeys
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alo.downloader.data.settings.AppSettings
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.update.AppUpdateState
import com.alo.downloader.update.AppUpdater
import com.alo.downloader.update.UpdateWork
import com.alo.downloader.download.OutputStorage
import com.alo.downloader.platform.SaveFolders
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val storage: OutputStorage,
    private val taskDao: TaskDao,
    private val downloadManager: DownloadManager,
    private val appUpdater: AppUpdater,
    private val updateWork: UpdateWork,
    val folders: SaveFolders,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    fun <T> set(key: Preferences.Key<T>, value: T?) {
        viewModelScope.launch { repository.set(key, value) }
    }

    fun <E : Enum<E>> setEnum(key: Preferences.Key<String>, value: E) {
        viewModelScope.launch { repository.setEnum(key, value) }
    }

    /** Waiting links were queued for the old network rule, so they are queued again. */
    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            repository.set(SettingKeys.wifiOnly, enabled)
            if (taskDao.pendingCount() > 0) downloadManager.kick()
            (appUpdater.state.value as? AppUpdateState.Downloading)?.let { updateWork.downloadApp(it.release, enabled) }
        }
    }

    /** Stores the folder the user picked; null goes back to the usual one. */
    fun setDownloadTree(uri: String?) {
        folders.switch(settings.value.customTreeUri, uri)
        set(SettingKeys.customTreeUri, uri)
    }

    /** Forgets which items were downloaded, so they can be downloaded again. */
    fun clearArchives() {
        storage.clearArchives()
    }
}
