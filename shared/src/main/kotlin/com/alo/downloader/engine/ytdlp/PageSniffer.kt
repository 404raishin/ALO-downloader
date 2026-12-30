package com.alo.downloader.engine.ytdlp

import android.util.Log
import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.engine.browser.HiddenPageSpec
import com.alo.downloader.engine.browser.HiddenPages
import com.alo.downloader.engine.browser.OwnSites
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Collections

/** What the hidden browser saw while the page played. */
data class SniffResult(
    /** HLS/DASH manifest URLs the page requested, in request order. */
    val manifests: List<String>,
    /** The page's document title, if it had one. */
    val pageTitle: String?,
)

/**
 * Opens a page in the hidden browser, starts every video on it (muted) and records the HLS `.m3u8`
 * and DASH `.mpd` requests the players make. Players load their full quality list (the master
 * manifest) when playback starts, which is what [PlayCapture] needs.
 *
 * The rest of the app calls [ManifestSniffer].
 */
class PageSniffer(private val pages: HiddenPages) {
    /**
     * Plays [pageUrl] and returns the manifests requested within [timeoutMs]. Stops early once a
     * manifest has been seen and [settleMs] more have passed (a master usually comes first and its
     * variants right after). When [html] is given it is shown as the page instead of loading
     * [pageUrl] (tests).
     */
    suspend fun sniff(
        pageUrl: String,
        html: String? = null,
        timeoutMs: Long = 25_000,
        settleMs: Long = 4_000,
        onManifest: (String) -> Unit = {},
    ): SniffResult = withContext(Dispatchers.Main) {
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val sites = OwnSites(pageUrl)
        val spec = HiddenPageSpec(
            // Desktop-ish, so players lay themselves out.
            width = 1280,
            height = 720,
            pictures = false,
            sites = sites,
            onRequest = { url ->
                if (PlayCapture.isManifestUrl(url) && url !in seen) {
                    Log.i(TAG, "manifest request seen (${seen.size + 1})")
                    seen += url
                    onManifest(url)
                }
            },
        )
        val page = pages.new(spec)
        var title: String? = null
        try {
            page.open(pageUrl, html)

            val start = System.currentTimeMillis()
            var firstSeenAt = 0L
            var iframeTried = false
            withTimeoutOrNull(timeoutMs) {
                while (!page.gone) {
                    delay(TICK_MS)
                    if (page.gone) break
                    page.run(PLAY_JS)
                    val now = System.currentTimeMillis()
                    if (seen.isNotEmpty()) {
                        if (firstSeenAt == 0L) firstSeenAt = now
                        if (now - firstSeenAt >= settleMs) break
                    } else if (!iframeTried && now - start >= IFRAME_AFTER_MS) {
                        // Players often sit in an iframe from another site, where the script
                        // above cannot reach; open the biggest one as the page itself.
                        iframeTried = true
                        val src = page.evaluate(BIGGEST_IFRAME_JS)
                            ?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() as? JsonPrimitive }
                            ?.contentOrNull?.takeIf { it.startsWith("http") }
                        if (src != null) {
                            sites.add(src)
                            Log.i(TAG, "no manifest yet, opening the page's player frame")
                            page.open(src, referer = pageUrl)
                        }
                    }
                }
            }
            if (!page.gone) title = page.title()?.takeIf { it.isNotBlank() && !it.startsWith("http") }
        } finally {
            page.close()
        }
        SniffResult(seen.toList(), title).also { Log.i(TAG, "done: ${it.manifests.size} manifest(s)") }
    }

    companion object {
        private const val TAG = "ManifestSniffer"
        private const val TICK_MS = 1_500L
        private const val IFRAME_AFTER_MS = 9_000L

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
