package com.alo.downloader.engine.browser

import android.app.Application
import android.os.Build
import android.util.Log
import android.webkit.WebView
import java.io.File

/**
 * ALO's background browser (the hidden WebView that plays pages) runs in its own process,
 * declared in the manifest as `android:process=":browser"` on [BackgroundBrowserService].
 *
 * Why: WebView borrows Google Play services' font service. When Play services dies, Android
 * ends every process that uses that service; with the WebView in the main process that was the
 * whole app, downloads included. In its own process only the background browser stops.
 *
 * Android 9+ is needed: two processes may use WebView at once only with separate data folders
 * ([WebView.setDataDirectorySuffix]). On older versions the browser runs in the main process.
 */
object BrowserProcess {
    /** The part after ':' in the manifest's `android:process`. */
    const val NAME = "browser"

    /** WebView data folder of the browser process (cookies, cache), separate from the main one. */
    private const val DATA_DIR_SUFFIX = "background_browser"

    private const val TAG = "BackgroundBrowser"

    /** True when the background browser can run in its own process on this device. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    /** Why pages cannot be opened when it is not [supported]. */
    const val MISSING = "ALO's browser needs Android 9 or newer"

    /** True when this code runs in the background browser process. */
    fun isCurrent(): Boolean = currentProcessName()?.endsWith(":$NAME") == true

    /**
     * Gives this process its own WebView data folder. Must run before anything in the process
     * touches WebView or CookieManager, so it is called first thing in `AloApp.onCreate`.
     */
    fun prepare() {
        if (!supported) return
        runCatching { WebView.setDataDirectorySuffix(DATA_DIR_SUFFIX) }
            .onFailure { Log.w(TAG, "could not set the browser's data folder", it) }
    }

    private fun currentProcessName(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            runCatching { File("/proc/self/cmdline").readText().trim('\u0000', ' ', '\n') }.getOrNull()
        }
}
