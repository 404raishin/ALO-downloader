package com.alo.downloader.ui.common

import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.Options
import com.alo.downloader.core.util.FileNames
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.host.media.MediaTools
import com.alo.downloader.host.media.PixelSize
import com.alo.downloader.net.withProxy
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.fileAt
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okio.Buffer
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** The pictures on every screen, as AloApp.newImageLoader on the phone. */
@Singleton
class Pictures @Inject constructor(
    private val dirs: AppDirs,
    private val http: Lazy<OkHttpClient>,
    private val settings: SettingsRepository,
) {
    @Volatile private var proxy: String? = null

    fun register(scope: CoroutineScope) {
        scope.launch { settings.proxy.collect { proxy = it } }
        SingletonImageLoader.setSafe { context ->
            // Per request, because the proxy setting can change while the loader lives.
            val calls = Call.Factory { request -> http.get().withProxy(proxy).newCall(request) }
            ImageLoader.Builder(context)
                .components {
                    add(OkHttpNetworkFetcherFactory(calls))
                    add(MediaPictures(lazy { MediaTools.find() }))
                }
                .diskCache {
                    DiskCache.Builder().directory(File(dirs.cache, "images").toOkioPath()).maxSizeBytes(200L shl 20).build()
                }
                .build()
        }
    }
}

/** Pictures of downloaded files that only ffmpeg reads: a video's frame, a song's cover, HEIC and AVIF. */
class MediaPictures(tools: kotlin.Lazy<MediaTools?>) : Fetcher.Factory<Uri> {
    private val tools by tools
    private val turns = Semaphore(3)

    /** Asked again each time they are scrolled into view otherwise. */
    private val hopeless: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.scheme != "file") return null
        val file = fileAt(data.toString()) ?: return null
        val type = FileNames.mimeType(file.name)
        val still = type == "image/heic" || type == "image/avif"
        if (!still && !type.startsWith("video/") && !type.startsWith("audio/")) return null
        return Fetcher { fetch(file, still, options, imageLoader.diskCache) }
    }

    private suspend fun fetch(file: File, still: Boolean, options: Options, cache: DiskCache?): FetchResult? = withContext(Dispatchers.IO) {
        val key = "${file.path}|${file.length()}|${file.lastModified()}"
        cache?.openSnapshot(key)?.let { return@withContext result(it, options) }
        val picture = turns.withPermit {
            if (key in hopeless) null else if (still) tools?.picture(file) else tools?.thumbnail(file, THUMBNAIL)
        } ?: run {
            hopeless += key
            error("No picture in ${file.name}")
        }
        val editor = cache?.openEditor(key)
        if (editor != null) {
            runCatching { cache.fileSystem.write(editor.data) { write(picture) } }
                .onSuccess { editor.commitAndOpenSnapshot()?.let { return@withContext result(it, options) } }
                .onFailure { editor.abort() }
        }
        SourceFetchResult(ImageSource(Buffer().write(picture), options.fileSystem), "image/jpeg", DataSource.DISK)
    }

    private fun result(kept: DiskCache.Snapshot, options: Options) =
        SourceFetchResult(ImageSource(kept.data, options.fileSystem, closeable = kept), "image/jpeg", DataSource.DISK)

    private companion object { val THUMBNAIL = PixelSize(640, 640) }
}
