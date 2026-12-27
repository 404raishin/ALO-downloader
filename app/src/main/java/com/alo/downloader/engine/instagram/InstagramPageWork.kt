package com.alo.downloader.engine.instagram

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.alo.downloader.core.instagram.InstagramPage
import com.alo.downloader.core.instagram.InstagramPageRaw
import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import com.alo.downloader.ui.accounts.LoginWebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens one Instagram post in a hidden WebView set up like the login page (same browser, same
 * user agent, the user's session) and reads its media from the page. Runs in the background
 * browser's process where there is one, like the page scan.
 *
 * It only reads: when Instagram shows its login page or one of its checks, it stops.
 */
class InstagramPageWork(private val context: Context) {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun run(url: String, html: String?, timeoutMs: Long): InstagramPageRaw = withContext(Dispatchers.Main) {
        val webView = WebView(context)
        var rendererGone = false
        var pageStatus = 0
        var script: String? = null
        var finalUrl: String? = null
        try {
            LoginWebView.configure(webView)
            webView.webViewClient = object : WebViewClient() {
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame) pageStatus = response.statusCode
                }

                // Stay on Instagram; its pages also try to open the app with intent links.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame &&
                        PlatformResolver.fromHost(request.url.host.orEmpty()) != Platform.INSTAGRAM

                // Without this a renderer crash ends the whole process.
                @TargetApi(26)
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    Log.w(TAG, "page renderer gone (crash=${detail.didCrash()})")
                    rendererGone = true
                    return true
                }
            }
            webView.layout(0, 0, WIDTH, HEIGHT)
            if (html != null) webView.loadDataWithBaseURL(url, html, "text/html", "utf-8", url) else webView.loadUrl(url)

            withTimeoutOrNull(timeoutMs) {
                while (!rendererGone) {
                    delay(TICK_MS)
                    evaluate(webView)?.takeIf { it != "null" }?.let { script = it }
                    val seen = InstagramPage.read(InstagramPageRaw(script, pageStatus, sessionAlive = true))
                    // "Nothing yet" keeps waiting; media, a check or an error status ends it.
                    if (seen is InstagramPageResult.Found || InstagramPage.stopReason(webView.url) != null || pageStatus >= 400) break
                }
            }
            if (!rendererGone) finalUrl = webView.url
        } finally {
            if (!rendererGone) {
                runCatching { webView.stopLoading(); webView.loadUrl("about:blank") }
                // Not View.postDelayed: this view is never attached, so that would never run.
                Handler(Looper.getMainLooper()).postDelayed({ runCatching { webView.destroy() } }, DESTROY_DELAY_MS)
            } else {
                webView.destroy()
            }
        }
        InstagramPageRaw(script, pageStatus, sessionAlive = html != null || hasSession(), finalUrl = finalUrl)
    }

    private fun hasSession(): Boolean =
        CookieManager.getInstance().getCookie("https://www.instagram.com/").orEmpty()
            .split(';').any { it.trim().startsWith("sessionid=") && it.substringAfter('=').isNotBlank() }

    private suspend fun evaluate(webView: WebView): String? {
        val result = CompletableDeferred<String?>()
        runCatching { webView.evaluateJavascript(SCRIPT) { result.complete(it) } }.onFailure { return null }
        return withTimeoutOrNull(EVAL_TIMEOUT_MS) { result.await() }
    }

    private companion object {
        const val TAG = "InstagramPage"
        const val WIDTH = 1080
        const val HEIGHT = 2200
        const val TICK_MS = 1_000L
        const val EVAL_TIMEOUT_MS = 5_000L
        const val DESTROY_DELAY_MS = 1_500L

        /**
         * Returns `{href, item, status, message}`. The page's own data normally holds the post, so
         * nothing extra is requested. Only when it is still missing after a few ticks the page asks
         * Instagram's web API once for this post, as Instagram's own page does.
         */
        val SCRIPT = """
            (function(){
              var S = window.__alo || (window.__alo = {ticks: 0});
              S.ticks++;
              function largest(list){
                return (list || []).slice().sort(function(a, b){ return (b.width||0)*(b.height||0) - (a.width||0)*(a.height||0); })[0] || {};
              }
              function file(m){
                var i = largest((m.image_versions2 || {}).candidates), v = largest(m.video_versions);
                return {i: i.url || '', ih: i.height || 0, v: v.url || '', vh: v.height || 0, d: m.video_dash_manifest || ''};
              }
              function slim(p){
                var list = p.carousel_media && p.carousel_media.length ? p.carousel_media : [p];
                return {code: p.code || '', user: (p.user || {}).username || '',
                  caption: ((p.caption || {}).text || '').slice(0, 300), files: list.map(file)};
              }
              var m = /\/(?:p|reels?|tv)\/([A-Za-z0-9_-]+)/.exec(location.pathname), code = m ? m[1] : '';
              function find(o, depth){
                if (!o || typeof o !== 'object' || depth > 60) return null;
                var info = o.xdt_api__v1__media__shortcode__web_info;
                if (info && info.items) {
                  for (var n = 0; n < info.items.length; n++) if (!code || info.items[n].code === code) return info.items[n];
                }
                for (var k in o) { var r = find(o[k], depth + 1); if (r) return r; }
                return null;
              }
              if (!S.item) {
                document.querySelectorAll('script[type="application/json"]').forEach(function(s){
                  if (S.item || s.textContent.indexOf('media__shortcode__web_info') < 0) return;
                  try { var p = find(JSON.parse(s.textContent), 0); if (p) S.item = slim(p); } catch(e){}
                });
              }
              if (!S.item && !S.asked && code && code.length <= 28 && S.ticks >= 5) {
                S.asked = true;
                try {
                  var abc = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_', id = BigInt(0);
                  for (var c = 0; c < code.length; c++) id = id * BigInt(64) + BigInt(abc.indexOf(code[c]));
                  var app = /"(?:X-IG-App-ID|APP_ID|appId)"\s*:\s*"(\d{12,})"/.exec(document.documentElement.innerHTML);
                  var csrf = /(?:^|;\s*)csrftoken=([^;]+)/.exec(document.cookie);
                  fetch('/api/v1/media/' + id + '/info/', {credentials: 'include', headers: {
                    'X-IG-App-ID': app ? app[1] : '936619743392459', 'X-CSRFToken': csrf ? csrf[1] : '', 'X-Requested-With': 'XMLHttpRequest'
                  }}).then(function(r){ S.status = r.status; return r.text(); }).then(function(t){
                    var j = {}; try { j = JSON.parse(t); } catch(e){}
                    if (j.items && j.items[0]) S.item = slim(j.items[0]);
                    S.message = String(j.message || '');
                  }).catch(function(e){ S.message = String(e); });
                } catch(e) { S.message = String(e); }
              }
              var out = {href: location.href, item: S.item || null, status: S.status || 0, message: S.message || ''};
              var text = JSON.stringify(out);
              // The answer crosses to the app's process, which takes less than 1 MB.
              if (text.length > 300000 && out.item) { out.item.files.forEach(function(f){ f.d = ''; }); text = JSON.stringify(out); }
              return text;
            })();
        """.trimIndent()
    }
}
