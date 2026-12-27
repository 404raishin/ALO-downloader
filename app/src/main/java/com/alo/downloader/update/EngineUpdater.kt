package com.alo.downloader.update

import android.util.Log
import com.alo.downloader.core.update.GitHubRelease
import com.alo.downloader.core.update.PyPiRelease
import com.alo.downloader.core.update.Sha256Sums
import com.alo.downloader.core.update.Versions
import com.alo.downloader.core.update.YtDlpReleases
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.data.settings.UpdateChannel
import com.alo.downloader.engine.gallerydl.GalleryDlRuntime
import com.alo.downloader.engine.ytdlp.YtDlpRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class EngineVersions(
    val ytDlp: String?,
    val galleryDl: String?,
    /** Why an engine could not start, shown instead of a version. */
    val ytDlpError: String? = null,
    val galleryDlError: String? = null,
    /** curl_cffi's version when yt-dlp can impersonate browsers (arm64 builds), else null. */
    val curlCffi: String? = null,
)

sealed interface UpdateResult {
    data class Updated(val version: String) : UpdateResult
    data class UpToDate(val version: String?) : UpdateResult
}

/**
 * Updates the download engines in place, so sites that change their pages keep working
 * without reinstalling ALO: yt-dlp by fetching the official zipapp from its GitHub release,
 * gallery-dl by fetching the newest wheel from PyPI, both checksum verified, into the app's
 * private storage. Both run in the app's Python, which imports the newest copy.
 */
@Singleton
class EngineUpdater @Inject constructor(
    private val ytDlp: YtDlpRuntime,
    private val galleryDl: GalleryDlRuntime,
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
    private val taskDao: TaskDao,
) {
    /** Thrown when an update would replace an engine that a running download is using. */
    class EngineBusyException : IOException("Downloads are running. Pause or finish them before updating the engines.")

    suspend fun downloadsRunning(): Boolean = taskDao.runningCount() > 0

    /** [busyAllowance] running tasks are tolerated: the one that asked for the update. */
    private suspend fun requireIdle(busyAllowance: Int = 0) {
        if (taskDao.runningCount() > busyAllowance) throw EngineBusyException()
    }

    suspend fun versions(): EngineVersions = withContext(Dispatchers.IO) {
        ytDlp.ensureReady()
        val yt = ytDlp.version()
        val gdl = galleryDl.version()
        EngineVersions(
            ytDlp = yt,
            galleryDl = gdl,
            ytDlpError = if (yt == null) ytDlp.initError ?: "yt-dlp did not start" else null,
            galleryDlError = if (gdl == null) galleryDl.initError ?: "gallery-dl did not start" else null,
            curlCffi = ytDlp.curlCffiVersion(),
        )
    }

    suspend fun updateYtDlp(channel: UpdateChannel, busyAllowance: Int = 0): UpdateResult = withContext(Dispatchers.IO) {
        // A running download imports yt-dlp's modules lazily from the zipapp it started with.
        requireIdle(busyAllowance)
        if (!ytDlp.ensureReady()) throw IOException(ytDlp.initError ?: "yt-dlp is not available")
        val current = ytDlp.version()
        val api = if (channel == UpdateChannel.NIGHTLY) YtDlpReleases.NIGHTLY else YtDlpReleases.STABLE
        val release = GitHubRelease.parse(fetchText(api)) ?: throw IOException("Unexpected answer from GitHub")
        if (!Versions.isNewer(release.tag, current)) return@withContext UpdateResult.UpToDate(current)

        val zipapp = release.asset(YtDlpReleases.ZIPAPP) ?: throw IOException("yt-dlp ${release.tag} has no zipapp")
        val checksums = release.asset(YtDlpReleases.CHECKSUMS) ?: throw IOException("yt-dlp ${release.tag} has no checksums")
        val expected = Sha256Sums.find(fetchText(checksums.url), YtDlpReleases.ZIPAPP)
            ?: throw IOException("No checksum for the yt-dlp zipapp")

        val dir = ytDlp.updateDir
        val name = "yt-dlp-" + release.tag.replace(Regex("[^0-9A-Za-z._-]"), "_") + ".zip"
        val partial = File(dir, "$name.part")
        download(zipapp.url, partial)
        val problem = when {
            zipapp.size != null && partial.length() != zipapp.size -> "size ${partial.length()}, expected ${zipapp.size}"
            !sha256(partial).equals(expected, ignoreCase = true) -> "checksum mismatch"
            !YtDlpReleases.looksLikeZipapp(head(partial)) -> "not a zipapp"
            else -> null
        }
        if (problem != null) {
            partial.delete()
            throw IOException("yt-dlp ${release.tag} download rejected: $problem")
        }
        val target = File(dir, name)
        target.delete()
        if (!partial.renameTo(target)) throw IOException("Cannot store $name")
        target.setLastModified(System.currentTimeMillis())

        // Python switches to the newest zipapp (or deletes it when it does not import).
        val loaded = ytDlp.version()
        val loadedFrom = ytDlp.loadedFrom()
        when {
            loaded != null && Versions.compare(loaded, release.tag) == 0 -> UpdateResult.Updated(release.tag)
            // Another run was still active, so the switch happens before the next run.
            target.exists() && loadedFrom != target.absolutePath -> UpdateResult.Updated(release.tag)
            else -> {
                target.delete()
                ytDlp.version()
                throw IOException("yt-dlp ${release.tag} could not be loaded")
            }
        }
    }

    /** Removes in-app updates and returns to the yt-dlp version bundled with the APK. */
    suspend fun resetYtDlp() = withContext(Dispatchers.IO) {
        requireIdle()
        ytDlp.updateDir.listFiles()?.forEach { it.delete() }
        // Asking for the version makes the bridge drop the removed zipapp and load the bundled copy.
        ytDlp.version()
        Unit
    }

    private fun head(file: File): ByteArray {
        val buffer = ByteArray(256)
        val n = file.inputStream().use { it.read(buffer) }
        return if (n <= 0) ByteArray(0) else buffer.copyOf(n)
    }

    private fun fetchText(url: String): String =
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} from $url")
            response.body?.string().orEmpty()
        }

    private fun download(url: String, file: File) {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download failed: HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty download")
            file.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }
        }
    }

    suspend fun updateGalleryDl(busyAllowance: Int = 0): UpdateResult = withContext(Dispatchers.IO) {
        requireIdle(busyAllowance)
        val current = galleryDl.version()
        val release = http.newCall(Request.Builder().url(PYPI_URL).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("PyPI returned HTTP ${response.code}")
            PyPiRelease.parse(response.body?.string().orEmpty()) ?: throw IOException("No wheel found on PyPI")
        }
        if (!Versions.isNewer(release.version, current)) return@withContext UpdateResult.UpToDate(current)

        val dir = galleryDl.wheelDir
        val partial = File(dir, release.fileName + ".part")
        http.newCall(Request.Builder().url(release.url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download failed: HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty download")
            partial.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }
        }
        release.sha256?.let { expected ->
            val actual = sha256(partial)
            if (!actual.equals(expected, ignoreCase = true)) {
                partial.delete()
                throw IOException("Checksum mismatch for ${release.fileName}")
            }
        }
        val wheel = File(dir, release.fileName)
        if (!partial.renameTo(wheel)) throw IOException("Cannot store ${release.fileName}")
        dir.listFiles()?.filter { it.name.endsWith(".whl") && it != wheel }?.forEach { it.delete() }
        val loaded = galleryDl.version()
        if (loaded != release.version) {
            // The wheel did not import; fall back to the bundled copy.
            wheel.delete()
            throw IOException("gallery-dl ${release.version} could not be loaded")
        }
        UpdateResult.Updated(release.version)
    }

    /** Removes in-app updates and returns to the gallery-dl version bundled with the APK. */
    suspend fun resetGalleryDl() = withContext(Dispatchers.IO) {
        requireIdle()
        galleryDl.wheelDir.listFiles()?.forEach { it.delete() }
        // Asking for the version makes the bridge forget the removed wheel.
        galleryDl.version()
        Unit
    }

    /** Runs both updates, ignoring individual failures; used by the periodic worker. */
    suspend fun updateAll(): List<Result<UpdateResult>> {
        val channel = settings.current().updateChannel
        val results = listOf(runCatching { updateYtDlp(channel) }, runCatching { updateGalleryDl() })
        if (results.any { it.isSuccess }) settings.set(SettingKeys.lastEngineUpdateCheck, System.currentTimeMillis())
        return results
    }

    /**
     * Called by the queue when a download failed in a way a newer engine may fix (see
     * SelfUpdatePolicy). The failed task is still marked running, so one running task is
     * allowed; with other downloads running nothing is replaced. True when an engine changed.
     */
    suspend fun updateForRetry(): Boolean {
        if (taskDao.runningCount() > 1) return false
        settings.set(SettingKeys.lastEngineSelfUpdate, System.currentTimeMillis())
        val channel = settings.current().updateChannel
        val results = listOf(
            runCatching { updateYtDlp(channel, busyAllowance = 1) },
            runCatching { updateGalleryDl(busyAllowance = 1) },
        )
        Log.i(TAG, "Engine update before retry: ${results.map { it.getOrNull() ?: it.exceptionOrNull()?.toString() }}")
        return results.any { it.getOrNull() is UpdateResult.Updated }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "EngineUpdater"
        const val PYPI_URL = "https://pypi.org/pypi/gallery-dl/json"
    }
}
