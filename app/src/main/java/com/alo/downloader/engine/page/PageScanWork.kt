package com.alo.downloader.engine.page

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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

/** The raw result of a page scan: the page script's JSON and the media requests the page made. */
data class PageScanRaw(val script: String?, val network: List<String>)

/**
 * The WebView work of a page scan, on a never-attached WebView. On Android 9 and newer it runs in
 * ALO's separate background browser process (see `BackgroundBrowserService`, which loads the
 * user's login cookies first); [BrowserPageMediaScanner] decides where it runs.
 *
 * While the page runs, the scanner scrolls it (lazy galleries load as they come into view), starts
 * its videos muted (players request their HLS/DASH lists on play) and records media requests.
 * Every tick it reads the page's elements; it stops once the page has loaded and the number of
 * finds has not changed for a few ticks.
 */
class PageScanWork(private val context: Context) {

    /**
     * Scans [pageUrl] (or [html] shown as that page) for about [timeoutMs]. [onProgress] gets
     * what was found so far whenever it changes, so a caller in another process keeps it even if
     * this process dies.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun run(
        pageUrl: String,
        html: String?,
        timeoutMs: Long,
        onProgress: (PageScanRaw) -> Unit = {},
    ): PageScanRaw = withContext(Dispatchers.Main) {
        val network = Collections.synchronizedList(mutableListOf<String>())
        val allowedHosts = mutableSetOf<String>().apply { Uri.parse(pageUrl).host?.let(::add) }
        val webView = WebView(context)
        var rendererGone = false
        var loaded = false
        var lastRaw: String? = null
        try {
            LoginWebView.configure(webView)
            with(webView.settings) {
                javaScriptCanOpenWindowsAutomatically = false
                mediaPlaybackRequiresUserGesture = false
                // Pictures must load: their real sizes tell photos from icons.
                blockNetworkImage = false
                loadsImagesAutomatically = true
                setSupportMultipleWindows(false)
            }
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val url = request.url.toString()
                    if (isMediaRequest(url) && network.size < MAX_NETWORK && url !in network) network += url
                    return null
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    loaded = true
                }

                // A renderer crash must not take the app down with it.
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
            // A phone-sized page, so sites serve their mobile layout and lazy images load as on a phone.
            webView.layout(0, 0, WIDTH, HEIGHT)
            if (html != null) {
                webView.loadDataWithBaseURL(pageUrl, html, "text/html", "utf-8", pageUrl)
            } else {
                webView.loadUrl(pageUrl)
            }

            val start = System.currentTimeMillis()
            var lastCount = -1
            var stableTicks = 0
            withTimeoutOrNull(timeoutMs) {
                while (!rendererGone) {
                    delay(TICK_MS)
                    if (rendererGone) break
                    webView.evaluateJavascript(SCROLL_AND_PLAY_JS, null)
                    val raw = evaluate(webView, COLLECT_JS)
                    if (raw != null && raw != "null") lastRaw = raw
                    val count = lastRaw?.length?.plus(network.size) ?: 0
                    if (count != lastCount) onProgress(PageScanRaw(lastRaw, network.toList()))
                    stableTicks = if (count == lastCount) stableTicks + 1 else 0
                    lastCount = count
                    val elapsed = System.currentTimeMillis() - start
                    if (loaded && elapsed >= MIN_SCAN_MS && stableTicks >= STABLE_TICKS) break
                }
            }
            // One last look after the final scroll.
            if (!rendererGone) evaluate(webView, COLLECT_JS)?.takeIf { it != "null" }?.let { lastRaw = it }
        } finally {
            tearDown(webView, rendererGone)
        }
        PageScanRaw(lastRaw, network.toList()).also {
            Log.i(TAG, "done: ${it.script?.length ?: 0} chars of finds, ${it.network.size} media request(s)")
        }
    }

    private suspend fun evaluate(webView: WebView, script: String): String? {
        val result = CompletableDeferred<String?>()
        runCatching { webView.evaluateJavascript(script) { result.complete(it) } }.onFailure { return null }
        return withTimeoutOrNull(EVAL_TIMEOUT_MS) { result.await() }
    }

    /** Stops the page's media and destroys the WebView a moment later, once about:blank has replaced the page. */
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

    private fun isMediaRequest(url: String): Boolean =
        PlayCapture.isManifestUrl(url) || VIDEO_REQUEST.containsMatchIn(url.substringBefore('?').substringBefore('#'))

    private fun sameSite(a: String, b: String): Boolean {
        fun base(h: String) = h.lowercase().split('.').takeLast(2).joinToString(".")
        return base(a) == base(b)
    }

    companion object {
        private const val TAG = "PageMediaScanner"
        private const val WIDTH = 720
        private const val HEIGHT = 1280
        private const val TICK_MS = 1_500L
        private const val MIN_SCAN_MS = 6_000L
        private const val STABLE_TICKS = 3
        private const val EVAL_TIMEOUT_MS = 5_000L
        private const val DESTROY_DELAY_MS = 1_500L
        private const val MAX_NETWORK = 200
        private val VIDEO_REQUEST = Regex("""\.(mp4|m4v|mov|webm|mkv)$""", RegexOption.IGNORE_CASE)

        private const val STOP_JS =
            "document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();m.removeAttribute('src');m.load();}catch(e){}});"

        /** Scrolls one screen further (lazy loading) and starts every video muted, once per big play button. */
        private val SCROLL_AND_PLAY_JS = """
            (function(){
              try { window.scrollBy(0, Math.max(window.innerHeight, 600)); } catch(e){}
              function play(doc){
                try {
                  doc.querySelectorAll('video').forEach(function(m){
                    try { m.muted = true; if (m.paused) { var p = m.play(); if (p && p.catch) p.catch(function(){}); } } catch(e){}
                  });
                  var sel = '.vjs-big-play-button,.jw-display-icon-container,.plyr__control--overlaid,[aria-label="Play"],[title="Play"],button.play,.play-button,.btn-play,.fp-play';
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

        /**
         * Reads every picture and video the page shows or points at and returns
         * `{"title": ..., "items": [{"u", "s", "w", "h", "p", "k"}]}` (see `PageMedia.parseScript`).
         */
        private val COLLECT_JS = """
            (function(){
              var out = [], seen = {};
              function abs(u, doc){ try { return u ? new URL(u, doc.baseURI).href : ''; } catch(e){ return ''; } }
              function add(u, s, w, h, p, k){
                if (!u || out.length >= 1500) return;
                var key = s + '|' + u; if (seen[key]) return; seen[key] = 1;
                out.push({u: u, s: s, w: w || 0, h: h || 0, p: p || '', k: k || ''});
              }
              function best(srcset, doc){
                var bestU = '', bestN = -1;
                (srcset || '').split(',').forEach(function(part){
                  var bits = part.trim().split(/\s+/); if (!bits[0]) return;
                  var d = bits[1] || '1x', n = parseFloat(d) || 1;
                  if (d.slice(-1) !== 'w') n = n * 1000;
                  if (n > bestN) { bestN = n; bestU = bits[0]; }
                });
                return abs(bestU, doc);
              }
              function scan(doc){
                doc.querySelectorAll('img').forEach(function(i){
                  var w = i.naturalWidth || i.width, h = i.naturalHeight || i.height;
                  var big = best(i.getAttribute('srcset') || i.getAttribute('data-srcset'), doc);
                  var lazy = abs(i.getAttribute('data-src') || i.getAttribute('data-original') || i.getAttribute('data-lazy-src') ||
                    i.getAttribute('data-full') || i.getAttribute('data-large') || i.getAttribute('data-zoom-image'), doc);
                  var cur = i.currentSrc || i.src;
                  add(big || lazy || cur, 'img', w, h);
                  if (lazy && lazy !== big) add(lazy, 'img', w, h);
                  if (cur && cur !== big && cur !== lazy && cur.indexOf('data:') !== 0 && !big && !lazy) add(cur, 'img', w, h);
                });
                doc.querySelectorAll('picture source[srcset]').forEach(function(s){ add(best(s.getAttribute('srcset'), doc), 'img'); });
                doc.querySelectorAll('video').forEach(function(v){
                  var w = v.videoWidth, h = v.videoHeight, p = v.poster;
                  add(v.currentSrc || v.src, 'video', w, h, p);
                  v.querySelectorAll('source[src]').forEach(function(s){ add(abs(s.getAttribute('src'), doc), 'video', w, h, p); });
                });
                doc.querySelectorAll('audio').forEach(function(a){
                  add(a.currentSrc || a.src, 'audio');
                  a.querySelectorAll('source[src]').forEach(function(s){ add(abs(s.getAttribute('src'), doc), 'audio'); });
                });
                var metas = {'og:image': 'image', 'og:image:url': 'image', 'og:image:secure_url': 'image', 'twitter:image': 'image',
                  'og:video': 'video', 'og:video:url': 'video', 'og:video:secure_url': 'video', 'twitter:player:stream': 'video'};
                doc.querySelectorAll('meta[property],meta[name]').forEach(function(m){
                  var k = metas[(m.getAttribute('property') || m.getAttribute('name') || '').toLowerCase()];
                  if (k) add(abs(m.getAttribute('content'), doc), 'meta', 0, 0, '', k);
                });
                var links = doc.querySelectorAll('a[href]');
                for (var n = 0; n < links.length && n < 3000; n++) add(abs(links[n].getAttribute('href'), doc), 'link');
                doc.querySelectorAll('iframe').forEach(function(f){ try { if (f.contentDocument) scan(f.contentDocument); } catch(e){} });
              }
              try { scan(document); } catch(e){}
              return JSON.stringify({title: document.title || '', items: out});
            })();
        """.trimIndent()
    }
}
