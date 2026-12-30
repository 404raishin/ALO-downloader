package com.alo.downloader.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.core.update.AppReleases
import com.alo.downloader.core.update.Sha256Sums
import com.alo.downloader.core.update.Versions
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.net.withProxy
import dagger.hilt.android.qualifiers.ApplicationContext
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

/** Where updates come from and what runs now; the tests use their own. */
data class AppUpdateConfig(val feedUrl: String, val installed: String, val abi: String)

enum class AppUpdateProblem { NETWORK, DAMAGED, OTHER_KEY, STORAGE }

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data object CheckFailed : AppUpdateState

    /** [problem]: why the last download of it failed. */
    data class Available(val release: AppRelease, val problem: AppUpdateProblem? = null) : AppUpdateState

    /** [percent] is null while it waits for the network or the server. */
    data class Downloading(val release: AppRelease, val percent: Int?) : AppUpdateState
    data class Ready(val release: AppRelease, val file: File) : AppUpdateState
}

/** Finds, downloads and checks new versions of ALO. Android's own installer puts them in place. */
@Singleton
class AppUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
    private val config: AppUpdateConfig,
) {
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    /** Version whose card on the home screen the user closed. */
    val dismissed = MutableStateFlow<String?>(null)

    private val checking = Mutex()
    private val downloading = Mutex()
    @Volatile private var lastCheck = 0L
    private val dir = File(context.filesDir, "updates")

    /** For opening the app: phones that stop background work would never see the daily check. */
    suspend fun checkIfDue() {
        restore()
        if (settings.current().checkAppUpdates && System.currentTimeMillis() - lastCheck > RECHECK_MS) check()
    }

    /** A finished download from before the app was closed; needs no network. */
    private suspend fun restore() = withContext(Dispatchers.IO) {
        val name = Regex("ALO-v(.+)-${Regex.escape(config.abi)}-release\\.apk")
        val ready = dir.listFiles().orEmpty().firstNotNullOfOrNull { file ->
            val version = name.matchEntire(file.name)?.groupValues?.get(1)?.takeIf { Versions.isNewer(it, config.installed) }
            version?.let { AppUpdateState.Ready(AppRelease(it, file.name, "", "", file.length()), file) }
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
            val release = AppReleases.newest(fetchText(config.feedUrl), config.installed, config.abi)
            lastCheck = System.currentTimeMillis()
            after = when {
                release == null -> AppUpdateState.UpToDate
                apk(release).exists() -> AppUpdateState.Ready(release, apk(release))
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
            val target = apk(release)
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
        val problem = if (!part.sha256().equals(expected, ignoreCase = true)) AppUpdateProblem.DAMAGED else refusal(part)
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

    /**
     * Android refuses a wrong APK too, but only after its install dialog and without a reason.
     * A signature that cannot be read is left for Android to judge.
     */
    private fun refusal(file: File): AppUpdateProblem? {
        val packages = context.packageManager
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)
        val found = packages.getPackageArchiveInfo(file.path, flags) ?: return AppUpdateProblem.DAMAGED
        val own = packages.getPackageInfo(context.packageName, flags)
        if (found.packageName != own.packageName) return AppUpdateProblem.DAMAGED
        val theirs = signers(found)
        if (theirs.isNotEmpty() && theirs != signers(own)) return AppUpdateProblem.OTHER_KEY
        if (PackageInfoCompat.getLongVersionCode(found) <= PackageInfoCompat.getLongVersionCode(own)) return AppUpdateProblem.DAMAGED
        return null
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<Signature> {
        val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else null
        return (current ?: info.signatures).orEmpty().filterNotNull().toSet()
    }

    /** Opens Android's installer, which asks for the "install unknown apps" permission itself. */
    fun installIntent(file: File): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(context, context.packageName + ".files", file), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun apk(release: AppRelease) = File(dir, release.fileName)

    /** An APK is 100 MB: keep only what belongs to [release]. */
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
