package com.alo.downloader.update

import android.util.Log
import com.alo.downloader.BuildConfig
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadNotifier
import com.alo.downloader.host.windows.Shell
import com.alo.downloader.host.windows.UpdateInstaller
import com.alo.downloader.net.NetworkState
import com.alo.downloader.platform.AppWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Looks for updates while ALO is open and installs its own. */
@Singleton
class UpdateWork @Inject constructor(
    private val updater: AppUpdater,
    private val engines: EngineUpdater,
    private val packages: WindowsPackages,
    private val settings: SettingsRepository,
    private val network: NetworkState,
    private val notifier: DownloadNotifier,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var appCheck: Job? = null
    private var engineCheck: Job? = null
    private var download: Job? = null

    /** At once and then every day; tells the user about each version once. */
    @Synchronized
    fun checkApp(enabled: Boolean) {
        appCheck?.cancel()
        if (!enabled || BuildConfig.DEBUG) return
        appCheck = scope.launch {
            while (true) {
                val state = updater.check()
                val found = (state as? AppUpdateState.Available)?.release ?: (state as? AppUpdateState.Ready)?.release
                if (found != null && settings.current().lastAppUpdateNotified != found.version) {
                    notifier.showAppUpdate(found.version)
                    settings.set(SettingKeys.lastAppUpdateNotified, found.version)
                }
                delay(if (state is AppUpdateState.CheckFailed) 1.hours else 1.days)
            }
        }
    }

    /** Weekly, on a free connection, never under a running download. */
    @Synchronized
    fun checkEngines(enabled: Boolean) {
        engineCheck?.cancel()
        if (!enabled) return
        engineCheck = scope.launch {
            delay(15.minutes)
            while (true) {
                val due = System.currentTimeMillis() - settings.current().lastEngineUpdateCheck > 7.days.inWholeMilliseconds
                if (due && network.online && !network.metered && !engines.downloadsRunning()) engines.updateAll()
                delay(1.hours)
            }
        }
    }

    @Synchronized
    fun downloadApp(release: AppRelease, wifiOnly: Boolean) {
        download?.cancel()
        download = scope.launch {
            var problem: AppUpdateProblem? = AppUpdateProblem.NETWORK
            for (attempt in 0..MAX_RETRIES) {
                updater.waiting(release)
                while (!network.online || wifiOnly && network.metered) delay(5.seconds)
                problem = updater.download(release)
                if (problem != AppUpdateProblem.NETWORK) break
                if (attempt < MAX_RETRIES) {
                    updater.waiting(release)
                    delay(10.seconds)
                }
            }
            if (problem == null) notifier.showAppUpdateReady(release.version) else notifier.showAppUpdateStopped(release.version)
        }
    }

    @Synchronized
    fun cancelAppDownload() {
        download?.cancel()
    }

    /** Ends ALO, which opens again when the installer is done. A copy that was not installed only shows the new one. */
    fun installApp(file: File): Boolean {
        if (packages.isPortable) return Shell.reveal(file)
        val program = WindowsPackages.program ?: return false
        try {
            UpdateInstaller.start(file, program)
        } catch (e: IOException) {
            Log.e("UpdateWork", "Could not start the installer", e)
            return false
        }
        AppWindow.quit()
        return true
    }

    private companion object {
        const val MAX_RETRIES = 10
    }
}
