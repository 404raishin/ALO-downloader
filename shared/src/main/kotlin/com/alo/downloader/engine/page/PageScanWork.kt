package com.alo.downloader.engine.page

import android.util.Log
import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.engine.browser.HiddenPageSpec
import com.alo.downloader.engine.browser.HiddenPages
import com.alo.downloader.engine.browser.OwnSites
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

/** The raw result of a page scan: the page script's JSON and the media requests the page made. */
data class PageScanRaw(val script: String?, val network: List<String>)

/**
 * The work of a page scan in the hidden browser; [PageMediaScanner] is what the rest of the app uses.
 *
 * While the page runs, the scanner scrolls it (lazy galleries load as they come into view), starts
 * its videos muted (players request their HLS/DASH lists on play) and records media requests.
 * Every tick it reads the page's elements; it stops once the page has loaded and the number of
 * finds has not changed for a few ticks.
 */
class PageScanWork(private val pages: HiddenPages) {

    /**
     * Scans [pageUrl] (or [html] shown as that page) for about [timeoutMs]. [onProgress] gets
     * what was found so far whenever it changes, so a caller in another process keeps it even if
     * this process dies.
     */
    suspend fun run(
        pageUrl: String,
        html: String?,
        timeoutMs: Long,
        onProgress: (PageScanRaw) -> Unit = {},
    ): PageScanRaw = withContext(Dispatchers.Main) {
        val network = Collections.synchronizedList(mutableListOf<String>())
        val spec = HiddenPageSpec(
            // A phone-sized page, so sites serve their mobile layout and lazy images load as on a phone.
            width = WIDTH,
            height = HEIGHT,
            // Pictures must load: their real sizes tell photos from icons.
            pictures = true,
            sites = OwnSites(pageUrl),
            onRequest = { url -> if (isMediaRequest(url) && network.size < MAX_NETWORK && url !in network) network += url },
        )
        val page = pages.new(spec)
        var lastRaw: String? = null
        try {
            page.open(pageUrl, html)

            val start = System.currentTimeMillis()
            var lastCount = -1
            var stableTicks = 0
            withTimeoutOrNull(timeoutMs) {
                while (!page.gone) {
                    delay(TICK_MS)
                    if (page.gone) break
                    page.run(SCROLL_AND_PLAY_JS)
                    val raw = page.evaluate(COLLECT_JS)
                    if (raw != null && raw != "null") lastRaw = raw
                    val count = lastRaw?.length?.plus(network.size) ?: 0
                    if (count != lastCount) onProgress(PageScanRaw(lastRaw, network.toList()))
                    stableTicks = if (count == lastCount) stableTicks + 1 else 0
                    lastCount = count
                    val elapsed = System.currentTimeMillis() - start
                    if (page.loaded && elapsed >= MIN_SCAN_MS && stableTicks >= STABLE_TICKS) break
                }
            }
            // One last look after the final scroll.
            if (!page.gone) page.evaluate(COLLECT_JS)?.takeIf { it != "null" }?.let { lastRaw = it }
        } finally {
            page.close()
        }
        PageScanRaw(lastRaw, network.toList()).also {
            Log.i(TAG, "done: ${it.script?.length ?: 0} chars of finds, ${it.network.size} media request(s)")
        }
    }

    private fun isMediaRequest(url: String): Boolean =
        PlayCapture.isManifestUrl(url) || VIDEO_REQUEST.containsMatchIn(url.substringBefore('?').substringBefore('#'))

    companion object {
        private const val TAG = "PageMediaScanner"
        private const val WIDTH = 720
        private const val HEIGHT = 1280
        private const val TICK_MS = 1_500L
        private const val MIN_SCAN_MS = 6_000L
        private const val STABLE_TICKS = 3
        private const val MAX_NETWORK = 200
        private val VIDEO_REQUEST = Regex("""\.(mp4|m4v|mov|webm|mkv)$""", RegexOption.IGNORE_CASE)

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
