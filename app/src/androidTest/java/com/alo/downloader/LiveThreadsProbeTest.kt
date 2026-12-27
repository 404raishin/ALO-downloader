package com.alo.downloader

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alo.downloader.engine.instagram.SocialPage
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
        look("https://www.threads.com/@meta/post/DDzbnVKx57R", onScreen = false)
        look("https://www.threads.com/@meta/post/DDzbnVKx57R", onScreen = true)
        look("https://www.threads.com/@zuck", onScreen = true).take(3).forEach { look("https://www.threads.com$it", onScreen = false) }
    }

    private companion object {
        val SHAPE = """
            (function(){
              var scripts = Array.prototype.slice.call(document.querySelectorAll('script[type="application/json"]'));
              var words = ['thread_items','image_versions2','video_versions','carousel_media','barcelona','xdt_api','BarcelonaPostPage','login'];
              var all = scripts.map(function(s){ return s.textContent; }).join('\n');
              function near(w){ var i = all.indexOf(w); return i < 0 ? '' : all.slice(Math.max(0, i - 120), i + 160); }
              var L = window.__aloList || {posts: [], next: {}};
              return JSON.stringify({href: location.href, title: document.title, html: document.documentElement.outerHTML.length,
                scripts: scripts.length, size: all.length, counts: words.map(function(w){ return w + '=' + (all.split(w).length - 1); }).join(' '),
                near: near('image_versions2') || near('thread_items'),
                list: L.posts.map(function(p){ return p.user + '/' + p.code + ':' + p.files.length + (p.files[0].u ? 'u' : '-'); }).slice(0, 12), status: L.status, message: L.message,
                links: Array.prototype.map.call(document.querySelectorAll('a[href*="/post/"]'), function(a){ return a.getAttribute('href'); }).slice(0, 12),
                imgs: document.querySelectorAll('img').length, videos: document.querySelectorAll('video').length,
                text: (document.body ? document.body.innerText : '').replace(/\s+/g, ' ').slice(0, 300)});
            })()
        """.trimIndent()
    }
}
