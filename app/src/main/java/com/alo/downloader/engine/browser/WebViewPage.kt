package com.alo.downloader.engine.browser

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.alo.downloader.ui.accounts.LoginWebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [HiddenPage] on a WebView that is never attached to a window; it still loads and runs scripts.
 * Main thread only.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebViewPage(context: Context, private val spec: HiddenPageSpec) : HiddenPage {
    private val webView = WebView(context)

    override var gone = false
        private set

    override var loaded = false
        private set

    init {
        LoginWebView.configure(webView)
        with(webView.settings) {
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = false
            blockNetworkImage = !spec.pictures
            loadsImagesAutomatically = true
            setSupportMultipleWindows(false)
        }
        webView.webViewClient = Client()
        // It gets no size from a layout, and players and lazy images go by it.
        webView.layout(0, 0, spec.width, spec.height)
    }

    override fun open(url: String, html: String?, referer: String?) {
        when {
            html != null -> webView.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
            referer != null -> webView.loadUrl(url, mapOf("Referer" to referer))
            else -> webView.loadUrl(url)
        }
    }

    override fun run(script: String) = webView.evaluateJavascript(script, null)

    override suspend fun evaluate(script: String): String? {
        val result = CompletableDeferred<String?>()
        runCatching { webView.evaluateJavascript(script) { result.complete(it) } }.onFailure { return null }
        return withTimeoutOrNull(EVAL_TIMEOUT_MS) { result.await() }
    }

    override suspend fun title(): String? = webView.title

    /**
     * Stops the page's media and destroys the WebView a moment later, once about:blank has
     * replaced the page. Destroying it while a player is still decoding can crash the app.
     */
    override fun close() {
        if (gone) {
            webView.destroy()
            return
        }
        runCatching {
            webView.evaluateJavascript(STOP_JS, null)
            webView.stopLoading()
            webView.loadUrl("about:blank")
        }
        // Not View.postDelayed: this view is never attached, so that would never run.
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { webView.destroy() } }, DESTROY_DELAY_MS)
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            spec.onRequest(request.url.toString())
            return null
        }

        override fun onPageFinished(view: WebView, url: String?) {
            loaded = true
        }

        // The page's renderer crashed or was killed (memory, a media decoder). Without this,
        // Android ends the whole process along with it.
        @TargetApi(26)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "page renderer gone (crash=${detail.didCrash()}), stopping")
            gone = true
            return true
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.isForMainFrame && !spec.sites.allows(request.url.toString())
    }

    private companion object {
        const val TAG = "WebViewPage"
        const val EVAL_TIMEOUT_MS = 5_000L
        const val DESTROY_DELAY_MS = 1_500L

        /** Pauses every video/audio element and drops its source. */
        const val STOP_JS =
            "document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();m.removeAttribute('src');m.load();}catch(e){}});"
    }
}
