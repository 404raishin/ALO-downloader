package com.alo.downloader

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alo.downloader.di.AppEntryPoint
import com.alo.downloader.engine.instagram.InstagramPageWork
import com.alo.downloader.engine.instagram.SocialPage
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Logs how Threads' public pages are built, without a login. Reports only; run it when Threads links stop working. */
@RunWith(AndroidJUnit4::class)
class LiveThreadsProbeTest {
    private suspend fun look(url: String, onScreen: Boolean): List<String> = withContext(Dispatchers.Main) {
        val page = SocialPage(Fixtures.context, url)
        try {
            page.open(null, onScreen)
            var links = emptyList<String>()
            for (second in 1..15) {
                delay(1_000)
                if (second != 3 && second != 8 && second != 15) continue
                val seen = page.evaluate(SHAPE).orEmpty()
                seen.chunked(900).forEachIndexed { i, part -> Log.i("ALO-LIVE", "##### THREADS $url ${second}s[$i] http=${page.pageStatus} $part") }
                Log.i("ALO-LIVE", "##### THREADS $url ${second}s post script: ${page.evaluate(InstagramPageWork.SCRIPT.replace("catch(e){}", "catch(e){ S.message = String(e.stack || e); }"))?.take(700)}")
                links = Regex("""/@[\w.]+/post/[\w-]+""").findAll(seen).map { it.value }.distinct().toList()
            }
            links
        } finally {
            page.close()
        }
    }

    @Test
    fun shapeOfThePages() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSites") == "true")
        val browser = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java).instagramBrowser()
        val feed = browser.feed("https://www.threads.com/@zuck")
        val end = feed.load(12) {}
        Log.i("ALO-LIVE", "##### THREADS profile list: $end ${feed.profile.posts.map { p -> "${p.code}:" + p.files.joinToString("") { f -> (if (f.isVideo) "v" else "p") + if (f.url == null) "-" else "+" } }}")
        feed.close()
        val posts = look("https://www.threads.com/@zuck", onScreen = true).take(3)
        for (url in listOf("https://www.threads.com/@meta/post/DDzbnVKx57R") + posts.map { "https://www.threads.com$it" }) {
            val start = System.currentTimeMillis()
            val result = browser.open(url)
            Log.i("ALO-LIVE", "##### THREADS opened in ${System.currentTimeMillis() - start} ms $url: ${result.toString().take(600)}")
            look(url, onScreen = false)
        }
    }

    private companion object {
        val SHAPE = """
            (function(){
              var scripts = Array.prototype.slice.call(document.querySelectorAll('script[type="application/json"]'));
              var words = ['thread_items','image_versions2','video_versions','carousel_media','barcelona','xdt_api','BarcelonaPostPage','login'];
              var all = scripts.map(function(s){ return s.textContent; }).join('\n');
              function paths(list){
                var out = [];
                function walk(o, path){
                  if (!o || typeof o !== 'object' || out.length > 4) return;
                  if (Array.isArray(o.thread_items)) { var p = (o.thread_items[0] || {}).post || {}; out.push(path.length + ' ' + path.slice(-9).join('.') + ' ' + p.code + ' t' + p.media_type + ' i' + ((p.image_versions2 || {}).candidates || []).length + ' v' + (p.video_versions || []).length + ' c' + (p.carousel_media || []).length); return; }
                  for (var k in o) walk(o[k], path.concat(k));
                }
                list.forEach(function(s){ if (/thread_items/.test(s.textContent)) try { walk(JSON.parse(s.textContent), []); } catch(e) { out.push(String(e)); } });
                return out;
              }
              var L = window.__aloList || {posts: [], next: {}};
              return JSON.stringify({href: location.href, title: document.title, html: document.documentElement.outerHTML.length,
                scripts: scripts.length, size: all.length, counts: words.map(function(w){ return w + '=' + (all.split(w).length - 1); }).join(' '),
                codes: (all.match(/"code":"[\w-]+"/g) || []).slice(0, 12).join(' '), paths: paths(scripts),
                list: L.posts.map(function(p){ return p.user + '/' + p.code + ':' + p.files.length + (p.files[0].u ? 'u' : '-'); }).slice(0, 12), status: L.status, message: L.message,
                links: Array.prototype.map.call(document.querySelectorAll('a[href*="/post/"]'), function(a){ return a.getAttribute('href'); }).slice(0, 12),
                imgs: document.querySelectorAll('img').length, videos: document.querySelectorAll('video').length,
                text: (document.body ? document.body.innerText : '').replace(/\s+/g, ' ').slice(0, 300)});
            })()
        """.trimIndent()
    }
}
