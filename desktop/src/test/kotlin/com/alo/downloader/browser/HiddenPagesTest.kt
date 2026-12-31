package com.alo.downloader.browser

import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PageMedia
import com.alo.downloader.engine.browser.BackgroundBrowser
import com.alo.downloader.engine.instagram.InstagramBrowser
import com.alo.downloader.engine.page.BrowserPageMediaScanner
import com.alo.downloader.engine.ytdlp.ManifestSniffer
import com.alo.downloader.host.browser.BrowserTestRule
import com.alo.downloader.host.browser.BrowserTestRule.Companion.cookie
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The phone's browser tests (app/src/androidTest) on Edge or Chrome. No real site is contacted. */
class HiddenPagesTest {
    @get:Rule val computer = BrowserTestRule()

    private var saved = listOf(cookie(".instagram.com", "sessionid", "made-up", httpOnly = true))
    private lateinit var browser: BackgroundBrowser

    private fun withBrowser(work: suspend () -> Unit) = runBlocking {
        browser = BackgroundBrowser(computer.hidden(), { saved }, { null })
        try { work() } finally { browser.stop() }
    }

    @Test
    fun playsThePageAndFindsTheQualityList() = withBrowser {
        val page = computer.fixture("alo-test-play-page.html")
        val master = computer.fixture("alo-test-hls/master.m3u8")
        val result = ManifestSniffer(browser).sniff(page, timeoutMs = 20_000, settleMs = 1_000)
        assertEquals(listOf(master), result.manifests)
        assertEquals("ALO play to find qualities test page", result.pageTitle)
    }

    @Test
    fun opensAPlayerFromAnotherSiteOnItsOwn() = withBrowser {
        computer.fixture("alo-test-play-page.html")
        computer.page("/watch", "<iframe width=600 height=400 src='${computer.otherSite}/testdata/alo-test-play-page.html'></iframe>")
        val result = ManifestSniffer(browser).sniff("${computer.site}/watch", timeoutMs = 25_000, settleMs = 500)
        assertEquals(listOf("${computer.otherSite}/testdata/alo-test-hls/master.m3u8"), result.manifests)
        val asked = computer.asked.last { it.first == "/testdata/alo-test-play-page.html" }.second
        assertTrue(asked.getValue("Referer").single().startsWith(computer.site), "$asked")
    }

    @Test
    fun scanFindsWhatOnlyScriptsShow() = withBrowser {
        computer.fixture("alo-test-image.png")
        computer.fixture("alo-test-clip.mp4")
        val listing = PageMedia.listing(BrowserPageMediaScanner(browser).scan(computer.fixture("alo-test-scan-page.html"), timeoutMs = 20_000))
        assertEquals("ALO page scan test", listing.title)
        val base = "${computer.site}/testdata"
        assertEquals(setOf("$base/alo-test-clip.mp4?from=script", "$base/alo-test-image.png?from=script"), listing.items.map { it.url }.toSet())
        assertEquals(MediaKind.VIDEO, listing.items.first().kind)
    }

    @Test
    fun postIsReadFromThePage() = withBrowser {
        val page = """<!DOCTYPE html><html><body><script type="application/json" data-sjs>
            {"require":[{"result":{"data":{"xdt_api__v1__media__shortcode__web_info":{"items":[{
              "code":"ALOtest1","user":{"username":"alo.test"},"caption":{"text":"Two files"},
              "carousel_media":[
                {"image_versions2":{"candidates":[{"url":"https://cdn.example/small.jpg","width":320,"height":320},
                                                  {"url":"https://cdn.example/big.jpg","width":1440,"height":1440}]}},
                {"image_versions2":{"candidates":[{"url":"https://cdn.example/cover.jpg","width":720,"height":1280}]},
                 "video_versions":[{"url":"https://cdn.example/clip.mp4","width":720,"height":1280}]}
              ]}]}}}}]}
            </script></body></html>"""
        val threads = """<!DOCTYPE html><html><body><script type="application/json" data-sjs>
            {"data":{"edges":[{"node":{"thread_items":[
              {"post":{"code":"PARENT1","user":{"username":"else"},"image_versions2":{"candidates":[{"url":"https://cdn.example/no.jpg","width":9,"height":9}]}}},
              {"post":{"code":"ALOthrd","user":{"username":"alo.test"},"caption":{"text":"Hi"},
                "image_versions2":{"candidates":[{"url":"https://cdn.example/yes.jpg","width":9,"height":9}]}}}
            ]}}]}}</script></body></html>"""
        coroutineScope {
            val post = async { InstagramBrowser(browser).open("https://www.instagram.com/p/ALOtest1/", html = page) }
            val thread = async { InstagramBrowser(browser).open("https://www.threads.com/@alo.test/post/ALOthrd", html = threads) }
            val found = post.await() as InstagramPageResult.Found
            assertEquals("alo.test", found.post.username)
            assertEquals(listOf("https://cdn.example/big.jpg", "https://cdn.example/clip.mp4"), found.post.files.map { it.url })
            assertEquals(listOf("https://cdn.example/yes.jpg"), (thread.await() as InstagramPageResult.Found).post.files.map { it.url })
        }
    }

    @Test
    fun profileIsListedInPartsAlsoAfterACrash() = withBrowser {
        val feed = InstagramBrowser(browser).feed("https://www.instagram.com/alo.test/", profilePage(3))
        try {
            var parts = 0
            val first = feed.load(5) { parts++ }
            assertEquals(5, feed.profile.posts.size, "$first")
            assertTrue(first.more && first.reason == null && parts >= 2, "$first")
            browser.stop()
            val rest = feed.load(50) {}
            assertEquals(12, feed.profile.posts.map { it.code }.toSet().size, "$rest")
            assertEquals(12, feed.profile.posts.size, "$rest")
            assertFalse(rest.more, "$rest")
            assertEquals("POST11", feed.profile.posts.first().code)
        } finally {
            feed.close()
        }
    }

    @Test
    fun listingStopsAtACheckAndKeepsWhatItHas() = withBrowser {
        val feed = InstagramBrowser(browser).feed("https://www.instagram.com/alo.test/", profilePage(2, """{"message":"checkpoint_required","status":"fail"}"""))
        try {
            val end = feed.load(50) {}
            assertEquals(FailureReason.ACCOUNT_CHECK, end.reason, "$end")
            assertEquals(4, feed.profile.posts.size)
            assertTrue(end.more)
        } finally {
            feed.close()
        }
    }

    @Test
    fun accountCheckStopsTheBrowser() = withBrowser {
        val result = InstagramBrowser(browser).open("https://www.instagram.com/challenge/?next=/", html = "<html><body>Confirm it's you</body></html>")
        assertEquals(FailureReason.ACCOUNT_CHECK, (result as InstagramPageResult.Failed).reason)
    }

    @Test
    fun anEndedBrowserIsReportedAndNotThrown() = withBrowser {
        val result = coroutineScope {
            val open = async { InstagramBrowser(browser).open("https://www.instagram.com/p/ALOtest1/", html = "<p>nothing") }
            BrowserTestRule.until("started") { computer.browserPid() != null }
            kotlinx.coroutines.delay(1_500)
            ProcessHandle.of(computer.browserPid()!!).get().destroyForcibly()
            open.await()
        }
        assertEquals(FailureReason.ENGINE_UNAVAILABLE, (result as InstagramPageResult.Failed).reason)
    }

    /** A grid of four posts that fetches four more whenever its end scrolls into view, [pages] times in all. */
    private fun profilePage(pages: Int, lastAnswer: String? = null): String {
        fun answer(n: Int): String {
            if (n == pages && lastAnswer != null) return lastAnswer
            val nodes = (1..4).joinToString(",") { i ->
                """{"node":{"code":"POST$n$i","user":{"username":"alo.test"},"media_type":1,"image_versions2":{"candidates":[{"url":"https://cdn.example/$n$i.jpg","width":1080,"height":1080}]}}}"""
            }
            return """{"data":{"timeline":{"edges":[$nodes],"page_info":{"has_next_page":${n < pages}}}}}"""
        }
        val later = (2..pages).joinToString(",") { "'" + Base64.getEncoder().encodeToString(answer(it).toByteArray()) + "'" }
        return """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width"></head><body>
            <script type="application/json">${answer(1)}</script>
            <div id="grid"><div style="height:1600px">first</div></div><div id="end" style="height:20px"></div>
            <script>
              var later = [$later];
              new IntersectionObserver(function(seen) {
                if (!seen[0].isIntersecting || !later.length) return;
                fetch('data:application/json;base64,' + later.shift()).then(function(r) { return r.json(); }).then(function() {
                  var d = document.createElement('div'); d.style.height = '1600px'; document.getElementById('grid').appendChild(d);
                });
              }).observe(document.getElementById('end'));
            </script></body></html>"""
    }
}
