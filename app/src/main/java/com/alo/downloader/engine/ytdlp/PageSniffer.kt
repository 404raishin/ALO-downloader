package com.alo.downloader.engine.ytdlp

import android.os.Handler
import android.os.Looper
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.ui.accounts.LoginWebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.util.Collections

/**
 * Opens a page in a hidden WebView, starts every video on it (muted) and records the HLS `.m3u8`
 * and DASH `.mpd` requests the players make. Players load their full quality list (the master
 * manifest) when playback starts, which is what [PlayCapture] needs.
 *
 * This is the WebView work itself. On Android 9 and newer it runs in ALO's separate background
 * browser process ([com.alo.downloader.engine.browser.BackgroundBrowserService]); the rest of the
 * app calls [ManifestSniffer], which decides where it runs.
 */
class PageSniffer(private val context: Context) {
    /**
     * Plays [pageUrl] and returns the manifests requested within [timeoutMs]. Stops early once a
     * manifest has been seen and [settleMs] more have passed (a master usually comes first and its
     * variants right after). When [html] is given it is shown as the page instead of loading
     * [pageUrl] (tests).
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniff(
        pageUrl: String,
        html: String? = null,
        timeoutMs: Long = 25_000,
        settleMs: Long = 4_000,
        onManifest: (String) -> Unit = {},
    ): SniffResult = withContext(Dispatchers.Main) {
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val allowedHosts = mutableSetOf<String>().apply { Uri.parse(pageUrl).host?.let(::add) }
        val webView = WebView(context)
        var title: String? = null
        var rendererGone = false
        var finished = false
        try {
            LoginWebView.configure(webView)
            with(webView.settings) {
                javaScriptCanOpenWindowsAutomatically = false
                mediaPlaybackRequiresUserGesture = false
                blockNetworkImage = true
                setSupportMultipleWindows(false)
            }
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val url = request.url.toString()
                    if (PlayCapture.isManifestUrl(url) && url !in seen) {
                        Log.i(TAG, "manifest request seen (${seen.size + 1})")
                        seen += url
                        onManifest(url)
                    }
                    return null
                }

                // The page's renderer crashed or was killed (memory, a media decoder). Without
                // this, Android ends the whole app along with it.
                @TargetApi(26)
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    Log.w(TAG, "page renderer gone (crash=${detail.didCrash()}), stopping")
                    rendererGone = true
                    return true
                }

                // Stay on the page: ad scripts and click handlers like to navigate elsewhere.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val host = request.url.host ?: return true
                    return allowedHosts.none { sameSite(host, it) }
                }
            }
            // A WebView that is never attached to a window still loads and runs scripts; give it
            // a desktop-ish size so players lay themselves out.
            webView.layout(0, 0, 1280, 720)
            if (html != null) {
                webView.loadDataWithBaseURL(pageUrl, html, "text/html", "utf-8", pageUrl)
            } else {
                webView.loadUrl(pageUrl)
            }

            val start = System.currentTimeMillis()
            var firstSeenAt = 0L
            var iframeTried = false
            withTimeoutOrNull(timeoutMs) {
                while (!rendererGone) {
                    delay(TICK_MS)
                    if (rendererGone) break
                    webView.evaluateJavascript(PLAY_JS, null)
                    val now = System.currentTimeMillis()
                    if (seen.isNotEmpty()) {
                        if (firstSeenAt == 0L) firstSeenAt = now
                        if (now - firstSeenAt >= settleMs) break
                    } else if (!iframeTried && now - start >= IFRAME_AFTER_MS) {
                        // Players often sit in an iframe from another site, where the script
                        // above cannot reach; open the biggest one as the page itself.
                        iframeTried = true
                        webView.evaluateJavascript(BIGGEST_IFRAME_JS) { raw ->
                            if (finished) return@evaluateJavascript
                            val src = runCatching { JSONArray("[$raw]").optString(0) }.getOrNull()
                                ?.takeIf { it.startsWith("http") }
                            if (src != null) {
                                Uri.parse(src).host?.let(allowedHosts::add)
                                Log.i(TAG, "no manifest yet, opening the page's player frame")
                                webView.loadUrl(src, mapOf("Referer" to pageUrl))
                            }
                        }
                    }
                }
            }
            if (!rendererGone) title = webView.title?.takeIf { it.isNotBlank() && !it.startsWith("http") }
        } finally {
            finished = true
            tearDown(webView, rendererGone)
        }
        SniffResult(seen.toList(), title).also { Log.i(TAG, "done: ${it.manifests.size} manifest(s)") }
    }

    /**
     * Stops the page's media and destroys the WebView a moment later, once about:blank has
     * replaced the page. Destroying it while a player is still decoding can crash the app.
     */
    private fun tearDown(webView: WebView, rendererGone: Boolean) {
        if (rendererGone) {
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

    private fun sameSite(a: String, b: String): Boolean {
        fun base(h: String) = h.lowercase().split('.').takeLast(2).joinToString(".")
        return base(a) == base(b)
    }

    companion object {
        private const val TAG = "ManifestSniffer"
        private const val TICK_MS = 1_500L
        private const val IFRAME_AFTER_MS = 9_000L
        private const val DESTROY_DELAY_MS = 1_500L

        /** Pauses every video/audio element and drops its source. */
        private const val STOP_JS =
            "document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();m.removeAttribute('src');m.load();}catch(e){}});"

        /**
         * Mutes and plays every video/audio element (also in same-origin frames) and presses the
         * usual big play buttons of common players once each.
         */
        private val PLAY_JS = """
            (function(){
              function play(doc){
                try {
                  doc.querySelectorAll('video,audio').forEach(function(m){
                    try { m.muted = true; if (m.paused) { var p = m.play(); if (p && p.catch) p.catch(function(){}); } } catch(e){}
                  });
                  var sel = '.vjs-big-play-button,.jw-display-icon-container,.jw-icon-playback,.plyr__control--overlaid,' +
                    '[aria-label="Play"],[aria-label="play"],[title="Play"],button.play,.play-button,.btn-play,.mgp_playIcon,.fp-play,.ytp-large-play-button';
                  doc.querySelectorAll(sel).forEach(function(b){
                    if (!b.__aloClicked) { b.__aloClicked = true; try { b.click(); } catch(e){} }
                  });
                  doc.querySelectorAll('iframe').forEach(function(f){
                    try { if (f.contentDocument) play(f.contentDocument); } catch(e){}
                  });
                } catch(e){}
              }
              play(document);
            })();
        """.trimIndent()

        /** The src of the largest iframe on the page, or "". */
        private val BIGGEST_IFRAME_JS = """
            (function(){
              var best = '', area = 0;
              document.querySelectorAll('iframe[src]').forEach(function(f){
                var r = f.getBoundingClientRect(), a = r.width * r.height;
                if (a > area && /^https?:/.test(f.src)) { area = a; best = f.src; }
              });
              return best;
            })();
        """.trimIndent()
    }
}
