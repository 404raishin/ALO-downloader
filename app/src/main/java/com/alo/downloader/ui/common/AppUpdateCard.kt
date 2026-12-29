package com.alo.downloader.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.alo.downloader.R
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.ui.home.openLink
import com.alo.downloader.ui.settings.SOURCE_URL
import com.alo.downloader.update.AppUpdateCheckWorker
import com.alo.downloader.update.AppUpdateDownloadWorker
import com.alo.downloader.update.AppUpdateProblem
import com.alo.downloader.update.AppUpdateState
import com.alo.downloader.update.AppUpdater
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
class AppUpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updater: AppUpdater,
    private val settings: SettingsRepository,
    private val taskDao: TaskDao,
) : ViewModel() {
    val state: StateFlow<AppUpdateState> = updater.state

    /** Whether the home screen shows the card: there is a version and the user has not closed it. */
    val onHome: StateFlow<Boolean> = combine(updater.state, updater.dismissed) { state, dismissed ->
        when (state) {
            is AppUpdateState.Available -> state.release.version != dismissed
            is AppUpdateState.Ready -> state.release.version != dismissed
            is AppUpdateState.Downloading -> true
            else -> false
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val wifiOnly: StateFlow<Boolean> = settings.settings.map { it.wifiOnly }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val automatic: StateFlow<Boolean> = settings.settings.map { it.checkAppUpdates }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun check() = viewModelScope.launch { updater.check() }

    fun setAutomatic(enabled: Boolean) = viewModelScope.launch {
        settings.set(SettingKeys.checkAppUpdates, enabled)
        AppUpdateCheckWorker.schedule(context, enabled)
    }

    fun download(release: AppRelease) = viewModelScope.launch {
        updater.waiting(release)
        AppUpdateDownloadWorker.start(context, release, settings.current().wifiOnly)
    }

    fun cancel(release: AppRelease) {
        AppUpdateDownloadWorker.cancel(context)
        updater.stopped(release)
    }

    /** Installing ends ALO, so running downloads go first. */
    fun install(file: File) = viewModelScope.launch {
        if (taskDao.runningCount() > 0) {
            Toast.makeText(context, R.string.app_update_busy, Toast.LENGTH_LONG).show()
            return@launch
        }
        try {
            context.startActivity(updater.installIntent(file))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, R.string.app_update_no_installer, Toast.LENGTH_LONG).show()
        }
    }

    fun dismiss(release: AppRelease) { updater.dismissed.value = release.version }
}

/** A new version of ALO: download it, then install it. Shows nothing when there is none. */
@Composable
fun AppUpdateCard(
    modifier: Modifier = Modifier,
    dismissable: Boolean = false,
    viewModel: AppUpdateViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val wifiOnly by viewModel.wifiOnly.collectAsStateWithLifecycle()
    val s = state
    val release = when (s) {
        is AppUpdateState.Available -> s.release
        is AppUpdateState.Downloading -> s.release
        is AppUpdateState.Ready -> s.release
        else -> return
    }
    val color = MaterialTheme.colorScheme.onSecondaryContainer
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.SystemUpdate, null, Modifier.size(20.dp), tint = color)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(if (s is AppUpdateState.Ready) R.string.app_update_ready else R.string.app_update_available, release.version),
                    style = MaterialTheme.typography.titleSmall,
                    color = color,
                    modifier = Modifier.weight(1f),
                )
                if (dismissable && s !is AppUpdateState.Downloading) {
                    IconButton(onClick = { viewModel.dismiss(release) }) { Icon(Icons.Rounded.Close, stringResource(R.string.dismiss)) }
                }
            }
            Text(
                when (s) {
                    is AppUpdateState.Downloading ->
                        s.percent?.let { stringResource(R.string.app_update_progress, it) } ?: stringResource(if (wifiOnly) R.string.app_update_waiting_wifi else R.string.app_update_waiting)
                    is AppUpdateState.Ready -> stringResource(R.string.app_update_ready_body)
                    is AppUpdateState.Available -> s.problem?.let { stringResource(problemText(it)) }
                        ?: release.size?.let { stringResource(R.string.app_update_body, Formatter.formatShortFileSize(context, it)) }
                        ?: stringResource(R.string.app_update_ready_body)
                    else -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = color,
                modifier = Modifier.padding(end = 12.dp),
            )
            if (s is AppUpdateState.Downloading) {
                val bar = Modifier.fillMaxWidth().padding(top = 12.dp, end = 12.dp)
                val percent = s.percent
                if (percent == null) LinearProgressIndicator(bar) else LinearProgressIndicator(progress = { percent / 100f }, modifier = bar)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { openLink(context, "$SOURCE_URL/releases/tag/v${release.version}") }) {
                    Text(stringResource(R.string.app_update_notes))
                }
                when (s) {
                    is AppUpdateState.Downloading ->
                        TextButton(onClick = { viewModel.cancel(release) }) { Text(stringResource(R.string.cancel)) }
                    is AppUpdateState.Ready ->
                        TextButton(onClick = { viewModel.install(s.file) }) { Text(stringResource(R.string.app_update_install)) }
                    else ->
                        TextButton(onClick = { viewModel.download(release) }) { Text(stringResource(R.string.app_update_download)) }
                }
            }
        }
    }
}

private fun problemText(problem: AppUpdateProblem): Int = when (problem) {
    AppUpdateProblem.NETWORK -> R.string.app_update_error_network
    AppUpdateProblem.DAMAGED -> R.string.app_update_error_damaged
    AppUpdateProblem.OTHER_KEY -> R.string.app_update_error_key
    AppUpdateProblem.STORAGE -> R.string.app_update_error_storage
}
