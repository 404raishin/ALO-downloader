package com.alo.downloader.ui.settings

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.alo.downloader.R
import com.alo.downloader.core.queue.PaceSpeed
import com.alo.downloader.data.settings.AppSettings
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.data.settings.UpdateChannel
import com.alo.downloader.update.EngineUpdateWorker
import com.alo.downloader.update.EngineUpdater
import com.alo.downloader.update.EngineVersions
import com.alo.downloader.update.UpdateResult
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

data class EnginesState(
    val versions: EngineVersions? = null,
    val updatingYtDlp: Boolean = false,
    val updatingGalleryDl: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class EnginesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updater: EngineUpdater,
    private val repository: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(EnginesState())
    val state: StateFlow<EnginesState> = _state.asStateFlow()
    val settings: StateFlow<AppSettings> = repository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    init { refresh() }

    private fun refresh() = viewModelScope.launch {
        _state.value = _state.value.copy(versions = updater.versions())
    }

    fun updateYtDlp() = viewModelScope.launch {
        _state.value = _state.value.copy(updatingYtDlp = true, message = null)
        val result = runCatching { updater.updateYtDlp(settings.value.updateChannel) }
        _state.value = _state.value.copy(updatingYtDlp = false, message = describe("yt-dlp", result))
        refresh()
    }

    fun updateGalleryDl() = viewModelScope.launch {
        _state.value = _state.value.copy(updatingGalleryDl = true, message = null)
        val result = runCatching { updater.updateGalleryDl() }
        _state.value = _state.value.copy(updatingGalleryDl = false, message = describe("gallery-dl", result))
        refresh()
    }

    fun resetYtDlp() = viewModelScope.launch {
        val result = runCatching { updater.resetYtDlp() }
        _state.value = _state.value.copy(message = result.exceptionOrNull()?.let { failure("yt-dlp", it) })
        refresh()
    }

    fun resetGalleryDl() = viewModelScope.launch {
        val result = runCatching { updater.resetGalleryDl() }
        _state.value = _state.value.copy(message = result.exceptionOrNull()?.let { failure("gallery-dl", it) })
        refresh()
    }

    /** Turns one of the download methods on or off (see [com.alo.downloader.core.router.EngineSwitches]). */
    fun setMethod(key: androidx.datastore.preferences.core.Preferences.Key<Boolean>, enabled: Boolean) =
        viewModelScope.launch { repository.set(key, enabled) }

    fun setInstagramSpeed(speed: PaceSpeed) = viewModelScope.launch { repository.setEnum(SettingKeys.instagramSpeed, speed) }

    fun setChannel(channel: UpdateChannel) = viewModelScope.launch { repository.setEnum(SettingKeys.updateChannel, channel) }

    fun setAutoUpdate(enabled: Boolean) = viewModelScope.launch {
        repository.set(SettingKeys.autoUpdateEngines, enabled)
        EngineUpdateWorker.schedule(context, enabled)
    }

    private fun describe(name: String, result: Result<UpdateResult>): String = result.fold(
        onSuccess = {
            when (it) {
                is UpdateResult.Updated -> context.getString(R.string.engine_updated, name, it.version)
                is UpdateResult.UpToDate -> context.getString(R.string.engine_up_to_date, name, it.version ?: "?")
            }
        },
        onFailure = { failure(name, it) },
    )

    private fun failure(name: String, e: Throwable): String =
        if (e is EngineUpdater.EngineBusyException) context.getString(R.string.engines_busy)
        else context.getString(R.string.engine_update_failed, name, e.message ?: e.toString())
}

@Composable
fun EnginesScreen(onBack: () -> Unit, viewModel: EnginesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val loading = stringResource(R.string.loading)
    val context = LocalContext.current
    val failed: (String?) -> String = { context.getString(R.string.engine_start_failed, it ?: "?") }
    SettingsPage(title = stringResource(R.string.settings_engines), onBack = onBack) {
        Text(
            stringResource(R.string.engines_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        PreferenceItem(
            title = "yt-dlp",
            summary = state.versions?.let { it.ytDlp ?: failed(it.ytDlpError) } ?: loading,
            icon = Icons.Outlined.SmartDisplay,
            trailing = { if (state.updatingYtDlp) CircularProgressIndicator(Modifier.size(24.dp)) },
            onClick = if (state.updatingYtDlp) null else { { viewModel.updateYtDlp() } },
        )
        PreferenceItem(
            title = "gallery-dl",
            summary = state.versions?.let { it.galleryDl ?: failed(it.galleryDlError) } ?: loading,
            icon = Icons.Outlined.Collections,
            trailing = { if (state.updatingGalleryDl) CircularProgressIndicator(Modifier.size(24.dp)) },
            onClick = if (state.updatingGalleryDl) null else { { viewModel.updateGalleryDl() } },
        )
        state.message?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        }
        PreferenceCategory(stringResource(R.string.pref_cat_methods))
        SwitchPreference(
            title = stringResource(R.string.pref_use_ytdlp),
            summary = stringResource(R.string.pref_use_ytdlp_summary),
            checked = s.useYtDlp,
            onCheckedChange = { viewModel.setMethod(SettingKeys.useYtDlp, it) },
            icon = Icons.Outlined.SmartDisplay,
        )
        SwitchPreference(
            title = stringResource(R.string.pref_use_gallerydl),
            summary = stringResource(R.string.pref_use_gallerydl_summary),
            checked = s.useGalleryDl,
            onCheckedChange = { viewModel.setMethod(SettingKeys.useGalleryDl, it) },
            icon = Icons.Outlined.Collections,
        )
        SwitchPreference(
            title = stringResource(R.string.pref_use_page_scan),
            summary = stringResource(R.string.pref_use_page_scan_summary),
            checked = s.usePageScan,
            onCheckedChange = { viewModel.setMethod(SettingKeys.usePageScan, it) },
            icon = Icons.Outlined.ImageSearch,
        )
        SwitchPreference(
            title = stringResource(R.string.pref_instagram_browser),
            summary = stringResource(R.string.pref_instagram_browser_summary),
            checked = s.instagramBrowser,
            onCheckedChange = { viewModel.setMethod(SettingKeys.instagramBrowser, it) },
            icon = Icons.Outlined.PhotoCamera,
        )
        ChoicePreference(
            title = stringResource(R.string.pref_instagram_speed),
            value = s.instagramSpeed,
            options = PaceSpeed.entries,
            label = {
                stringResource(
                    when (it) {
                        PaceSpeed.STEADY -> R.string.pref_instagram_speed_steady
                        PaceSpeed.NORMAL -> R.string.pref_instagram_speed_normal
                        PaceSpeed.FAST -> R.string.pref_instagram_speed_fast
                    },
                )
            },
            onSelect = { viewModel.setInstagramSpeed(it) },
            icon = Icons.Outlined.Speed,
        )
        if (s.engineSwitches.allOff) {
            Text(
                stringResource(R.string.pref_methods_all_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
        PreferenceCategory(stringResource(R.string.pref_cat_updates))
        ChoicePreference(
            title = stringResource(R.string.pref_update_channel),
            value = s.updateChannel,
            options = UpdateChannel.entries,
            label = { stringResource(if (it == UpdateChannel.STABLE) R.string.channel_stable else R.string.channel_nightly) },
            onSelect = { viewModel.setChannel(it) },
            icon = Icons.Outlined.NewReleases,
        )
        SwitchPreference(
            title = stringResource(R.string.pref_auto_update),
            summary = if (s.lastEngineUpdateCheck > 0) {
                stringResource(R.string.pref_auto_update_last, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.lastEngineUpdateCheck)))
            } else stringResource(R.string.pref_auto_update_summary),
            checked = s.autoUpdateEngines,
            onCheckedChange = { viewModel.setAutoUpdate(it) },
            icon = Icons.Outlined.Autorenew,
        )
        PreferenceItem(
            title = stringResource(R.string.engine_reset_ytdlp),
            summary = stringResource(R.string.engine_reset_ytdlp_summary),
            icon = Icons.Outlined.RestartAlt,
            onClick = if (state.updatingYtDlp) null else { { viewModel.resetYtDlp() } },
        )
        PreferenceItem(
            title = stringResource(R.string.engine_reset_gallerydl),
            summary = stringResource(R.string.engine_reset_gallerydl_summary),
            icon = Icons.Outlined.RestartAlt,
            onClick = if (state.updatingGalleryDl) null else { { viewModel.resetGalleryDl() } },
        )
    }
}
