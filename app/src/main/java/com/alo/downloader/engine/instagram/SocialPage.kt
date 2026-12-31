package com.alo.downloader.engine.instagram

import android.annotation.TargetApi
import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.alo.downloader.core.instagram.InstagramPageRaw
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import com.alo.downloader.ui.accounts.LoginWebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A hidden WebView on one Instagram or Threads page, set up like the login page (same browser,
 * same user agent, the user's session). It stays on the site and never fills in or taps anything.
 * Main thread only; call [close] when done.
 */
class SocialPage(private val context: Context, private val url: String) {
    private val site = PlatformResolver.resolve(url).takeIf { it == Platform.THREADS } ?: Platform.INSTAGRAM
    private val main = Handler(Looper.getMainLooper())
    private val webView = WebView(context)
    private var screen: VirtualScreen? = null
    private var listScript: String? = null
    private var fixture = false

    /** The cookie jar is only complete once the service has loaded it, which is before this runs. */
    private val hadLogin = hasSession()

    var rendererGone = false
        private set

    /** HTTP status of the page itself when it was an error, else 0. */
    var pageStatus = 0
        private set

    val currentUrl: String? get() = if (rendererGone) null else webView.url

    init {
        LoginWebView.configure(webView)
        webView.webViewClient = Client()
        listScript = runCatching { context.assets.open(LIST_SCRIPT).bufferedReader().use { it.readText() } }.getOrNull()
        val script = listScript
        if (script != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*"))
            listScript = null
        }
    }

    /** [onScreen]: the page only loads more while it is really drawn. [html] replaces the page (tests). */
    suspend fun open(html: String?, onScreen: Boolean) {
        if (onScreen) {
            screen = runCatching { VirtualScreen(context, webView) }
                .onFailure { Log.w(TAG, "no virtual screen, the page may not load more posts", it) }.getOrNull()
        }
        if (screen == null) webView.layout(0, 0, WIDTH, HEIGHT)
        fixture = html != null
        if (html != null) webView.loadDataWithBaseURL(url, html, "text/html", "utf-8", url) else webView.loadUrl(url)
    }

    suspend fun evaluate(script: String): String? {
        if (rendererGone) return null
        val result = CompletableDeferred<String?>()
        // Older WebViews cannot run it before the page's own scripts; it skips itself when it is there.
        val late = listScript?.let { "$it\n" }.orEmpty()
        runCatching { webView.evaluateJavascript(late + script) { result.complete(it) } }.onFailure { return null }
        return withTimeoutOrNull(EVAL_TIMEOUT_MS) { result.await() }
    }

    suspend fun raw(script: String?) = InstagramPageRaw(
        script = script,
        pageStatus = pageStatus,
        sessionAlive = fixture || !hadLogin || hasSession(),
        finalUrl = currentUrl,
        hadLogin = fixture || hadLogin,
    )

    fun close() {
        screen?.close()
        screen = null
        if (rendererGone) {
            webView.destroy()
            return
        }
        runCatching { webView.stopLoading(); webView.loadUrl("about:blank") }
        // Not View.postDelayed: a view that is not attached never runs it.
        main.postDelayed({ runCatching { webView.destroy() } }, DESTROY_DELAY_MS)
    }

    private fun hasSession(): Boolean =
        CookieManager.getInstance().getCookie("https://www.${if (site == Platform.THREADS) "threads" else "instagram"}.com/").orEmpty()
            .split(';').any { it.trim().startsWith("sessionid=") && it.substringAfter('=').isNotBlank() }

    private inner class Client : WebViewClient() {
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) pageStatus = response.statusCode
        }

        // The pages also try to open the app with intent links.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.isForMainFrame && PlatformResolver.fromHost(request.url.host.orEmpty()) != site

        // Without this a renderer crash ends the whole process.
        @TargetApi(26)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "page renderer gone (crash=${detail.didCrash()})")
            rendererGone = true
            return true
        }
    }

    /** A private display nobody sees. In a view that is never drawn, pages do not notice scrolling. */
    private class VirtualScreen(context: Context, view: WebView) {
        // The phone's own size, so the page lays itself out as in the login browser.
        private val metrics = context.resources.displayMetrics
        private val frames = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
        private var display: VirtualDisplay? = null
        private var window: Presentation? = null

        init {
            try {
                frames.setOnImageAvailableListener({ r -> runCatching { r.acquireLatestImage()?.close() } }, Handler(Looper.getMainLooper()))
                val manager = checkNotNull(context.getSystemService(DisplayManager::class.java))
                val made = checkNotNull(
                    manager.createVirtualDisplay("alo-browser", metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, frames.surface, 0),
                )
                display = made
                window = Presentation(context, made.display).apply {
                    setContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    show()
                }
            } catch (e: Exception) {
                close()
                (view.parent as? ViewGroup)?.removeView(view)
                throw e
            }
        }

        fun close() {
            runCatching { window?.dismiss() }
            runCatching { display?.release() }
            runCatching { frames.close() }
        }
    }

    private companion object {
        const val TAG = "SocialPage"
        const val LIST_SCRIPT = "page/profile-list.js"
        const val WIDTH = 1080
        const val HEIGHT = 2200
        const val EVAL_TIMEOUT_MS = 5_000L
        const val DESTROY_DELAY_MS = 1_500L
    }
}
