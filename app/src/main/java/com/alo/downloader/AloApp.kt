package com.alo.downloader

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.video.VideoFrameDecoder
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.update.AppUpdateCheckWorker
import com.alo.downloader.update.EngineUpdateWorker
import com.alo.downloader.download.DownloadNotifier
import com.alo.downloader.engine.ytdlp.YtDlpRuntime
import com.alo.downloader.telegram.TelegramRepository
import com.alo.downloader.engine.browser.BrowserProcess
import com.alo.downloader.engine.browser.WebViewProxy
import com.alo.downloader.net.withProxy
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import javax.inject.Inject

@HiltAndroidApp
class AloApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    // Lazy, so the background browser process (which skips start-up below) builds none of them.
    @Inject lateinit var notifier: Lazy<DownloadNotifier>
    @Inject lateinit var downloadManager: Lazy<DownloadManager>
    @Inject lateinit var ytDlpRuntime: Lazy<YtDlpRuntime>
    @Inject lateinit var settingsRepository: Lazy<SettingsRepository>
    @Inject lateinit var telegramRepository: Lazy<TelegramRepository>

    @Inject lateinit var http: Lazy<OkHttpClient>

    @Volatile private var proxy: String? = null

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        if (BrowserProcess.isCurrent()) {
            // The background browser's own process: give WebView its own data folder before
            // anything uses it, and start nothing else (no downloads, engines or Telegram).
            BrowserProcess.prepare()
            super.onCreate()
            return
        }
        super.onCreate()
        notifier.get().createChannels()
        appScope.launch {
            // Unpack the engine runtime early so the first download starts faster.
            ytDlpRuntime.get().ensureReady()
        }
        appScope.launch { downloadManager.get().recoverOnStart() }
        telegramRepository.get().warmUp()
        appScope.launch {
            settingsRepository.get().proxy.collect {
                proxy = it
                WebViewProxy.set(it)
            }
        }
        appScope.launch {
            val settings = settingsRepository.get().current()
            EngineUpdateWorker.schedule(this@AloApp, settings.autoUpdateEngines)
            // A debug build has another key and could not be updated.
            AppUpdateCheckWorker.schedule(this@AloApp, settings.checkAppUpdates && !BuildConfig.DEBUG)
        }
    }

    /** Coil loader that can also show frames of downloaded videos in the gallery. */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        // Per request, because the proxy setting can change while the loader lives.
        val calls = Call.Factory { request -> http.get().withProxy(proxy).newCall(request) }
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(calls))
                add(VideoFrameDecoder.Factory())
            }
            .build()
    }
}
