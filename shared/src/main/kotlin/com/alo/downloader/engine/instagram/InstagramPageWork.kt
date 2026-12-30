package com.alo.downloader.engine.instagram

import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.core.instagram.InstagramPage
import com.alo.downloader.core.instagram.InstagramPageRaw
import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.model.FailureReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens one Instagram or Threads post in a [SocialPage] and reads its media from the page.
 *
 * It only reads: when the site shows its login page or one of its checks, it stops.
 */
class InstagramPageWork(private val newPage: (String) -> SocialPage) {
    suspend fun run(url: String, html: String?, timeoutMs: Long): InstagramPageRaw = withContext(Dispatchers.Main) {
        val page = newPage(url)
        var script: String? = null
        try {
            page.open(html, onScreen = false)
            withTimeoutOrNull(timeoutMs) {
                while (!page.rendererGone) {
                    delay(TICK_MS)
                    page.evaluate(SCRIPT)?.takeIf { it != "null" }?.let { script = it }
                    val seen = InstagramPage.read(InstagramPageRaw(script, page.pageStatus, sessionAlive = true))
                    // "Nothing yet" keeps waiting; media, a check or an error status ends it.
                    if (seen is InstagramPageResult.Found || (seen as InstagramPageResult.Failed).final ||
                        InstagramPage.stopReason(page.currentUrl) != null || page.pageStatus >= 400 ||
                        InstagramLinks.page(page.currentUrl.orEmpty()) != null // a share link that led to a profile
                    ) break
                }
            }
            page.raw(script)
        } finally {
            page.close()
        }
    }

    companion object {
        fun result(raw: InstagramPageRaw): InstagramPageResult {
            val result = InstagramPage.read(raw)
            val finalUrl = raw.finalUrl.orEmpty()
            if (result is InstagramPageResult.Failed && result.reason == FailureReason.NO_MEDIA && InstagramLinks.page(finalUrl) != null) {
                return InstagramPageResult.Failed(FailureReason.NO_MEDIA, "This link leads to a profile. Paste its address to pick from it: ${finalUrl.substringBefore('?')}")
            }
            return result
        }

        private const val TICK_MS = 500L

        /**
         * Returns `{href, item, status, message}`. The page's own data normally holds the post, so
         * nothing extra is requested. Only when it is still missing after a few seconds the page asks
         * Instagram's web API once for this post, as Instagram's own page does.
         */
        private val SCRIPT = """
            (function(){
              var S = window.__alo || (window.__alo = {since: Date.now()});
              var waited = Date.now() - S.since;
              function largest(list){
                return (list || []).slice().sort(function(a, b){ return (b.width||0)*(b.height||0) - (a.width||0)*(a.height||0); })[0] || {};
              }
              function file(m){
                var i = largest((m.image_versions2 || {}).candidates), v = largest(m.video_versions);
                return {i: i.url || '', ih: i.height || 0, v: v.url || '', vh: v.height || 0, d: m.video_dash_manifest || ''};
              }
              function slim(p){
                // A Threads post may carry an Instagram post instead of files of its own.
                var inner = (p.text_post_app_info || {}).linked_inline_media;
                if (inner && !file(p).i && !file(p).v && !(p.carousel_media || []).length) inner = Object.assign({}, inner, {code: p.code, user: p.user, caption: p.caption}), p = inner;
                var list = p.carousel_media && p.carousel_media.length ? p.carousel_media : [p];
                // Only the cover of a video: not the post yet.
                if (list.some(function(m){ return m.media_type === 2 && !file(m).v; })) return null;
                return {code: p.code || '', user: (p.user || {}).username || '',
                  caption: ((p.caption || {}).text || '').slice(0, 300), files: list.map(file)};
              }
              var path = location.pathname;
              if (/^\/share\//.test(path)) {
                // Its code is not the post's; the page may name the real address.
                var real = document.querySelector('link[rel="canonical"],meta[property="og:url"]');
                path = String((real && (real.href || real.content)) || '').replace(/^https?:\/\/[^\/]+/, '');
                if (/^\/share\//.test(path)) path = '';
              }
              var m = /\/(?:p|reels?|tv|post|t)\/([A-Za-z0-9_-]+)/.exec(path), code = m ? m[1] : '';
              function find(o, depth){
                if (!o || typeof o !== 'object' || depth > 60) return null;
                var info = o.xdt_api__v1__media__shortcode__web_info;
                if (info && info.items) {
                  for (var n = 0; n < info.items.length; n++) if (!code || info.items[n].code === code) return info.items[n];
                }
                if (code && Array.isArray(o.thread_items)) {
                  for (var t = 0; t < o.thread_items.length; t++) if (((o.thread_items[t] || {}).post || {}).code === code) return o.thread_items[t].post;
                }
                // A Threads post's own page holds the post by itself. An album without its files is only a preview.
                if (code && o.code === code && 'image_versions2' in o && !(o.media_type === 8 && !(o.carousel_media || []).length)) return o;
                for (var k in o) { var r = find(o[k], depth + 1); if (r) return r; }
                return null;
              }
              if (!S.item) {
                document.querySelectorAll('script[type="application/json"]').forEach(function(s){
                  if (S.item || !/media__shortcode__web_info|thread_items|image_versions2/.test(s.textContent)) return;
                  try { var p = find(JSON.parse(s.textContent), 0); if (p) S.item = slim(p); } catch(e){}
                });
              }
              // What the page loaded by itself (see profile-list.js).
              var known = waited >= 2000 && window.__aloList && window.__aloList.byKey[code];
              if (!S.item && known && known.full && known.files.every(function(f){ return f.u; })) {
                S.item = {code: code, user: known.user, caption: known.cap, files: known.files.map(function(f){
                  return {i: f.vid ? f.t : f.u, ih: f.h, v: f.vid ? f.u : '', vh: f.h, d: ''}; })};
              }
              if (!S.item && !S.asked && /(^|\.)instagram\.com$/.test(location.hostname) && code && code.length <= 28 && waited >= 4000) {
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
              // The answer crosses to the app's process, which takes about 0.5 MB.
              if (text.length > 200000 && out.item) { out.item.files.forEach(function(f){ f.d = ''; }); text = JSON.stringify(out); }
              return text;
            })();
        """.trimIndent()
    }
}
