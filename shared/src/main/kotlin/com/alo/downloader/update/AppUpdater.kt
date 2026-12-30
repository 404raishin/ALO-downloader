package com.alo.downloader.update

import android.util.Log
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.core.update.Sha256Sums
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.net.withProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** What an ALO update is on this device: an APK on the phone, an installer on Windows. */
interface AppPackages {
    val feedUrl: String

    /** Where downloaded versions wait to be installed. */
    val folder: File

    /** The newest version for this device in GitHub's release list; null when this is it. */
    fun newest(releases: String): AppRelease?

    /** The version that [file] in [folder] holds; null when it is none, or not newer than this ALO. */
    fun release(file: File): AppRelease?

    /** Why [file], whose checksum is right, must not be installed. */
    fun refusal(file: File): AppUpdateProblem?
}

/** Finds, downloads and checks new versions of ALO. The system's own installer puts them in place. */
@Singleton
class AppUpdater @Inject constructor(
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
    private val packages: AppPackages,
) {
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    /** Version whose card on the home screen the user closed. */
    val dismissed = MutableStateFlow<String?>(null)

    private val checking = Mutex()
    private val downloading = Mutex()
    @Volatile private var lastCheck = 0L
    private val dir = packages.folder

    /** For opening the app: phones that stop background work would never see the daily check. */
    suspend fun checkIfDue() {
        restore()
        if (settings.current().checkAppUpdates && System.currentTimeMillis() - lastCheck > RECHECK_MS) check()
    }

    /** A finished download from before the app was closed; needs no network. */
    private suspend fun restore() = withContext(Dispatchers.IO) {
        val ready = dir.listFiles().orEmpty().firstNotNullOfOrNull { file ->
            packages.release(file)?.let { AppUpdateState.Ready(it, file) }
        }
        if (ready != null) _state.update { if (it is AppUpdateState.Idle) ready else it }
    }

    suspend fun check(): AppUpdateState = checking.withLock {
        restore()
        val before = _state.value
        if (before is AppUpdateState.Downloading) return@withLock before
        val known = before is AppUpdateState.Available || before is AppUpdateState.Ready
        if (!known) _state.value = AppUpdateState.Checking
        var after: AppUpdateState = if (known) before else AppUpdateState.Idle
        try {
            val release = packages.newest(fetchText(packages.feedUrl))
            lastCheck = System.currentTimeMillis()
            after = when {
                release == null -> AppUpdateState.UpToDate
                file(release).exists() -> AppUpdateState.Ready(release, file(release))
                before is AppUpdateState.Available && before.release == release -> before
                else -> AppUpdateState.Available(release)
            }
            // Not under a download the user started during the check.
            if (downloading.tryLock()) try { tidy(release) } finally { downloading.unlock() }
        } catch (e: IOException) {
            Log.i(TAG, "Update check failed: $e")
            if (!known) after = AppUpdateState.CheckFailed
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Update check failed: $e")
            if (!known) after = AppUpdateState.CheckFailed
        } finally {
            // A download that resumed after a restart may have begun meanwhile.
            _state.update { if (it is AppUpdateState.Downloading) it else after }
        }
        _state.value
    }

    fun waiting(release: AppRelease) {
        _state.value = AppUpdateState.Downloading(release, null)
    }

    /** Back to "available", for a download that was cancelled or given up. */
    fun stopped(release: AppRelease, problem: AppUpdateProblem? = null) {
        _state.value = AppUpdateState.Available(release, problem)
    }

    /**
     * Downloads [release], going on where a broken download ended, and checks it. Returns null
     * when it is ready to install.
     */
    suspend fun download(release: AppRelease, onProgress: suspend (Int) -> Unit = {}): AppUpdateProblem? =
        // One at a time: a cancelled download may still hold the file when the next one starts.
        downloading.withLock { withContext(Dispatchers.IO) {
            waiting(release)
            val target = file(release)
            val problem = try {
                if (!target.exists()) fetch(release, target, onProgress) else null
            } catch (e: CancellationException) {
                // Stopped by Android when the network left; it starts again by itself.
                progress(null)
                throw e
            } catch (e: IOException) {
                Log.w(TAG, "Update download failed: $e")
                if (dir.usableSpace < MIN_FREE_BYTES) AppUpdateProblem.STORAGE else AppUpdateProblem.NETWORK
            }
            if (problem == null) _state.value = AppUpdateState.Ready(release, target) else stopped(release, problem)
            problem
        } }

    /** Leaves the state alone once the user has cancelled. */
    private fun progress(percent: Int?) = _state.update { if (it is AppUpdateState.Downloading) it.copy(percent = percent) else it }

    private suspend fun fetch(release: AppRelease, target: File, onProgress: suspend (Int) -> Unit): AppUpdateProblem? {
        if (!dir.isDirectory && !dir.mkdirs()) return AppUpdateProblem.STORAGE
        val expected = Sha256Sums.find(fetchText(release.checksumsUrl), release.fileName) ?: return AppUpdateProblem.DAMAGED
        val part = File(dir, release.fileName + PART)
        // A complete part (the app ended before the check) must not ask for bytes past its end.
        if (release.size == null || part.length() != release.size) transfer(release, part, onProgress)
        val problem = if (!part.sha256().equals(expected, ignoreCase = true)) AppUpdateProblem.DAMAGED else packages.refusal(part)
        if (problem != null) {
            part.delete()
            return problem
        }
        return if (part.renameTo(target)) null else AppUpdateProblem.STORAGE
    }

    private suspend fun transfer(release: AppRelease, part: File, onProgress: suspend (Int) -> Unit) {
        val have = part.length()
        val request = Request.Builder().url(release.url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        client().newCall(request).execute().use { response ->
            if (response.code == 416) part.delete()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("empty answer")
            val resumed = response.code == 206
            var done = if (resumed) have else 0L
            val total = release.size ?: (body.contentLength().takeIf { it > 0 }?.plus(done))
            var shown = -1
            FileOutputStream(part, resumed).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        val percent = if (total != null && total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                        if (percent != shown) {
                            shown = percent
                            progress(percent)
                            onProgress(percent)
                        }
                    }
                }
            }
        }
    }

    private fun file(release: AppRelease) = File(dir, release.fileName)

    /** A version is 100 MB and more: keep only what belongs to [release]. */
    private fun tidy(release: AppRelease?) {
        val keep = release?.let { setOf(it.fileName, it.fileName + PART) }.orEmpty()
        dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
    }

    private suspend fun client() = http.withProxy(settings.current().activeProxy)

    private suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
        client().newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body?.string().orEmpty()
        }
    }

    private companion object {
        const val TAG = "AppUpdater"
        const val PART = ".part"
        const val RECHECK_MS = 12 * 60 * 60 * 1000L
        const val MIN_FREE_BYTES = 20L * 1024 * 1024
    }
}
