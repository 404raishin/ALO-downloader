package com.alo.downloader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.cookie.NetscapeCookies
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.instagram.InstagramFile
import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.instagram.InstagramPost
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PageMediaRef
import com.alo.downloader.data.cookie.CaptureResult
import com.alo.downloader.data.db.DownloadTaskEntity
import com.alo.downloader.di.AppEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Made-up pages in Instagram's shape; Instagram itself is never contacted. */
@RunWith(AndroidJUnit4::class)
class InstagramInstrumentedTest {
    private val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)
    private val postUrl = "https://www.instagram.com/p/ALOtest1/"

    @After
    fun forgetLogin() = runBlocking { graph.cookieRepository().clear(Platform.INSTAGRAM) }

    @Test
    fun postIsReadFromThePageInTheBrowser() = runBlocking {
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
        val result = graph.instagramBrowser().open(postUrl, html = page)
        assertTrue("$result", result is InstagramPageResult.Found)
        val post = (result as InstagramPageResult.Found).post
        assertEquals("alo.test", post.username)
        assertEquals(listOf("https://cdn.example/big.jpg", "https://cdn.example/clip.mp4"), post.files.map { it.url })
    }

    @Test
    fun threadsPostIsReadWithoutALogin() = runBlocking {
        val page = """<!DOCTYPE html><html><body><script type="application/json" data-sjs>
            {"data":{"edges":[{"node":{"thread_items":[
              {"post":{"code":"PARENT1","user":{"username":"else"},"image_versions2":{"candidates":[{"url":"https://cdn.example/no.jpg","width":9,"height":9}]}}},
              {"post":{"code":"ALOthrd","user":{"username":"alo.test"},"caption":{"text":"Hi"},
                "image_versions2":{"candidates":[{"url":"https://cdn.example/yes.jpg","width":9,"height":9}]}}}
            ]}}]}}</script></body></html>"""
        val result = graph.instagramBrowser().open("https://www.threads.com/@alo.test/post/ALOthrd", html = page)
        assertTrue("$result", result is InstagramPageResult.Found)
        assertEquals(listOf("https://cdn.example/yes.jpg"), (result as InstagramPageResult.Found).post.files.map { it.url })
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
        val later = (2..pages).joinToString(",") { "'" + android.util.Base64.encodeToString(answer(it).toByteArray(), android.util.Base64.NO_WRAP) + "'" }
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

    @Test
    fun profileIsListedInParts() = runBlocking {
        val feed = graph.instagramBrowser().feed("https://www.instagram.com/alo.test/", profilePage(3))
        try {
            var parts = 0
            val first = feed.load(5) { parts++ }
            assertEquals("$first", 5, feed.profile.posts.size)
            assertTrue("$first", first.more && first.reason == null && parts >= 2)
            val rest = feed.load(50) {}
            assertEquals("$rest", 12, feed.profile.posts.size)
            assertFalse("$rest", rest.more)
            assertEquals("POST11", feed.profile.posts.first().code)
        } finally {
            feed.close()
        }
    }

    @Test
    fun listingStopsAtACheckAndKeepsWhatItHas() = runBlocking {
        val feed = graph.instagramBrowser().feed("https://www.instagram.com/alo.test/", profilePage(2, """{"message":"checkpoint_required","status":"fail"}"""))
        try {
            val end = feed.load(50) {}
            assertEquals("$end", FailureReason.ACCOUNT_CHECK, end.reason)
            assertEquals(4, feed.profile.posts.size)
            assertTrue(end.more)
        } finally {
            feed.close()
        }
    }

    @Test
    fun pickedPhotosAreSavedWithoutOpeningThePost() = runBlocking {
        val options = Fixtures.quietOptions().copy(
            itemsEngine = EngineType.INSTAGRAM,
            pageMedia = listOf(PageMediaRef(Fixtures.imageUrl, MediaKind.IMAGE, "alo.test ALOtest1 2")),
        )
        val job = Fixtures.job(postUrl, options, platform = Platform.INSTAGRAM)
        val result = graph.instagramEngine().download(job) {}
        assertTrue("$result", result is EngineResult.Success)
        assertEquals(listOf("alo.test ALOtest1 2.png"), (result as EngineResult.Success).files.map { it.name })
    }

    @Test
    fun accountCheckStopsTheBrowser() = runBlocking {
        val result = graph.instagramBrowser().open("https://www.instagram.com/challenge/?next=/", html = "<html><body>Confirm it's you</body></html>")
        assertEquals(FailureReason.ACCOUNT_CHECK, (result as InstagramPageResult.Failed).reason)
    }

    @Test
    fun filesOfAPostAreSaved() = runBlocking {
        val manifest = """<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT2S" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011">
            <Period><AdaptationSet contentType="video" mimeType="video/mp4"><Representation id="v" bandwidth="100000" codecs="avc1.42c01e" width="1280" height="720">
            <BaseURL>${Fixtures.clipUrl}</BaseURL></Representation></AdaptationSet></Period></MPD>"""
        val post = InstagramPost(
            "ALOtest1", "alo.test", "Two files",
            listOf(
                InstagramFile(Fixtures.imageUrl, isVideo = false, height = 100, dashManifest = null),
                // The ready-made file does not exist: only the manifest can deliver this one.
                InstagramFile("${Fixtures.base}/missing.mp4", isVideo = true, height = 360, dashManifest = manifest),
            ),
        )
        val job = Fixtures.job(postUrl, platform = Platform.INSTAGRAM)
        graph.pageMediaEngine().begin(job.taskId)
        val result = graph.instagramEngine().save(post, job) {}
        assertTrue("${(result as? EngineResult.Failure)?.error}", result is EngineResult.Success)
        val files = (result as EngineResult.Success).files
        assertEquals(listOf("alo.test ALOtest1 1.png", "alo.test ALOtest1 2.mp4"), files.map { it.name })
        assertTrue(files.all { it.length() > 0 })
    }

    @Test
    fun loggedOutBrowserKeepsTheSavedLogin() = runBlocking {
        val cookies = graph.cookieRepository()
        cookies.clear(Platform.INSTAGRAM)
        val expires = System.currentTimeMillis() / 1000 + 3_600
        cookies.importCookies(NetscapeCookies.serialize(listOf(CookieEntry(".instagram.com", true, "/", true, expires, "sessionid", "made-up"))))
        val result = cookies.captureFromWebView(Platform.INSTAGRAM)
        assertTrue("$result", result == CaptureResult.NOTHING || result == CaptureResult.KEPT_SAVED_LOGIN)
        assertTrue(cookies.isLoggedIn(Platform.INSTAGRAM))
        cookies.markExpired(Platform.INSTAGRAM)
        assertTrue(cookies.isExpired(Platform.INSTAGRAM))
        cookies.clear(Platform.INSTAGRAM)
        assertFalse(cookies.isExpired(Platform.INSTAGRAM))
    }

    @Test
    fun refusedLoginHoldsTheWaitingPosts() = runBlocking {
        val dao = graph.taskDao()
        val held = DownloadTaskEntity(id = "test-held", url = postUrl, platform = Platform.INSTAGRAM.id, status = DownloadStatus.QUEUED, optionsJson = "{}", createdAt = 1)
        val scheduled = held.copy(id = "test-scheduled", status = DownloadStatus.SCHEDULED, scheduledAt = 2)
        val failed = held.copy(id = "test-failed", status = DownloadStatus.FAILED, errorReason = FailureReason.LOGIN_REQUIRED, finishedAt = 100)
        val other = held.copy(id = "test-other", platform = Platform.GENERIC.id, status = DownloadStatus.PAUSED)
        try {
            dao.insert(held)
            dao.insertAll(listOf(scheduled, failed, other))
            assertEquals(2, dao.holdQueued(Platform.INSTAGRAM.id, FailureReason.COOKIE_EXPIRED))
            suspend fun waiting(platform: Platform, since: Long) = dao.waitingForLogin(platform.id, since).map { it.id }.filter { it.startsWith("test-") }.toSet()
            assertEquals(setOf("test-held", "test-scheduled", "test-failed"), waiting(Platform.INSTAGRAM, 100))
            assertEquals(setOf("test-held", "test-scheduled"), waiting(Platform.INSTAGRAM, 101))
            assertEquals(emptySet<String>(), waiting(Platform.GENERIC, 0))
            dao.startDue("test-scheduled")
            assertEquals(DownloadStatus.PAUSED, dao.get("test-scheduled")?.status)
            dao.reschedule("test-scheduled")
            assertEquals(2L, dao.get("test-scheduled")?.scheduledAt)
            assertEquals(DownloadStatus.SCHEDULED, dao.get("test-scheduled")?.status)
        } finally {
            dao.delete("test-held")
            dao.delete("test-scheduled")
            dao.delete("test-failed")
            dao.delete("test-other")
        }
    }
}
