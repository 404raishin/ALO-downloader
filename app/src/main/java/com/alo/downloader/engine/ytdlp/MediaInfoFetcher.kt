package com.alo.downloader.engine.ytdlp

import android.content.Context
import com.alo.downloader.core.engine.ErrorClassifier
import com.alo.downloader.core.engine.Impersonation
import com.alo.downloader.core.engine.YtDlpArgs
import com.alo.downloader.core.media.MediaInfo
import com.alo.downloader.core.media.MediaInfoParser
import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import com.alo.downloader.data.cookie.CookieRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

class MediaInfoException(val error: DownloadError) : Exception(error.message)

/** Asks yt-dlp for title, formats, subtitles and playlist entries without downloading. */
@Singleton
class MediaInfoFetcher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runtime: YtDlpRuntime,
    private val cookies: CookieRepository,
) {
    /**
     * [extraArgs] are added to every query (e.g. a Referer for a manifest); [cookieUrl] picks the
     * stored cookies, when they belong to a page other than [url].
     */
    suspend fun fetch(
        url: String,
        options: DownloadOptions,
        extraArgs: List<String> = emptyList(),
        cookieUrl: String = url,
    ): Result<MediaInfo> = withContext(Dispatchers.IO) {
        if (!runtime.ensureReady()) {
            return@withContext Result.failure(
                MediaInfoException(DownloadError(FailureReason.ENGINE_UNAVAILABLE, runtime.initError.orEmpty(), EngineType.YT_DLP)),
            )
        }
        val dir = File(context.cacheDir, "info-" + UUID.randomUUID())
        val platform = PlatformResolver.resolve(cookieUrl)
        val cookieFile = cookies.writeCookieFile(platform, dir)
        try {
            val fast = if (platform == Platform.YOUTUBE) YtDlpArgs.fastYoutubeArgs(options, cookieFile != null)?.let { extraArgs + it } else null
            // When the JS-free clients fail (non-zero exit or no usable JSON), use the defaults.
            val quick = fast?.let { query(url, options, cookieFile, it) }?.getOrNull()
            val result = quick?.let { Result.success(it) } ?: query(url, options, cookieFile, extraArgs)
            // A site that refuses non-browser clients: ask once more posing as a browser (arm64 builds).
            val error = (result.exceptionOrNull() as? MediaInfoException)?.error
            val retry = error?.let { Impersonation.retryArgs(it.log.ifBlank { it.message }) }
            if (retry != null && runtime.canImpersonate()) query(url, options, cookieFile, extraArgs + retry) else result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(MediaInfoException(DownloadError(FailureReason.UNKNOWN, e.message ?: e.toString(), EngineType.YT_DLP)))
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun query(url: String, options: DownloadOptions, cookieFile: File?, extraArgs: List<String>): Result<MediaInfo> {
        val response = runtime.execute(YtDlpArgs.infoArgs(options, cookieFile) + extraArgs + url, collectOut = true)
        val info = if (response.exitCode == 0) MediaInfoParser.parse(response.out) else null
        return info?.let { Result.success(it) } ?: Result.failure(
            MediaInfoException(
                if (response.canceled) {
                    DownloadError(FailureReason.CANCELED, "Canceled", EngineType.YT_DLP)
                } else {
                    ErrorClassifier.toError(response.err.ifBlank { "yt-dlp exited with code ${response.exitCode}" }, EngineType.YT_DLP, cookieFile != null)
                },
            ),
        )
    }
}
