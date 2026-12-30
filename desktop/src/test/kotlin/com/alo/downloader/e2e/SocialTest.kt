package com.alo.downloader.e2e

import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.e2e.TestInternet.reply
import com.alo.downloader.picker.MediaPickerFlow
import com.alo.downloader.ui.accounts.AccountsViewModel
import com.alo.downloader.ui.home.HomeViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Instagram and Threads through Edge, from the login to the saved file, against [TestInternet]. */
class SocialTest : EndToEnd() {
    @Before
    fun quick() {
        if (System.getenv("ALO_E2E") == "1") runBlocking { set(SettingKeys.instagramSpeed, "FAST") }
    }

    @After
    fun logOut() {
        if (System.getenv("ALO_E2E") == "1") runBlocking { listOf(Platform.INSTAGRAM, Platform.THREADS, Platform.GENERIC).forEach { app.cookies().clear(it) } }
    }

    /** The way of the Accounts screen: a cookies.txt the user picked. */
    private suspend fun importLogin(value: String = "made-up"): Set<Platform> {
        val until = System.currentTimeMillis() / 1000 + 86_400
        val text = "# Netscape HTTP Cookie File\n" +
            "#HttpOnly_.instagram.com\tTRUE\t/\tTRUE\t$until\tsessionid\t$value\n" +
            ".instagram.com\tTRUE\t/\tTRUE\t$until\tds_user_id\t1\n"
        val done = CompletableDeferred<Set<Platform>>()
        val accounts = screen<AccountsViewModel>()
        accounts.import({ text }) { result -> done.complete(result.getOrThrow().perPlatform.keys) }
        return done.await()
    }

    private fun post(code: String, files: Int) {
        val list = (1..files).joinToString(",") { """{"image_versions2":{"candidates":[{"url":"https://${web.CDN}/$code-$it.jpg","width":1080,"height":1080}]}}""" }
        (1..files).forEach { web.file("${web.CDN}/$code-$it.jpg", Shared.picture(1080, 1080, "jpg")) }
        web.page(
            "www.instagram.com/p/$code/",
            """<script type="application/json" data-sjs>{"data":{"xdt_api__v1__media__shortcode__web_info":{"items":[{
               "code":"$code","user":{"username":"alo.test"},"caption":{"text":"两张 pictures"},"carousel_media":[$list]}]}}}</script>""",
        )
    }

    @Test
    fun `an Instagram post is read with the imported login, which the file servers never see`(): Unit = runBlocking {
        assertEquals(setOf(Platform.INSTAGRAM), importLogin())
        assertTrue(app.cookies().accounts.value.single { it.platform == Platform.INSTAGRAM }.loggedIn)
        post("ALOtest1", files = 2)
        val done = download("https://www.instagram.com/p/ALOtest1/")
        assertEquals(EngineType.INSTAGRAM.id, done.engine)
        assertEquals(listOf("Instagram/alo.test ALOtest1 1.jpg", "Instagram/alo.test ALOtest1 2.jpg"), saved())
        val page = web.asked("www.instagram.com/p/ALOtest1/").first()
        assertTrue("$page ${page.headers}", "sessionid=made-up" in page.headers["cookie"].orEmpty())
        assertFalse(page.headers["user-agent"], "Headless" in page.headers["user-agent"].orEmpty())
        val pictures = synchronized(web.seen) { web.seen.filter { it.host == web.CDN } }
        assertTrue(pictures.size >= 2 && pictures.none { "cookie" in it.headers })
        assertTrue(download("https://www.instagram.com/p/ALOtest1/").alreadyDownloaded)
        assertEquals(1, web.asked("www.instagram.com/p/ALOtest1/").size)
    }

    @Test
    fun `a refusal holds the queue and a new login lets it go on`(): Unit = runBlocking {
        importLogin("old")
        web.answer("www.instagram.com/p/ALOold1/") { it.reply(302, "", headers = arrayOf("Location" to "/accounts/login/")) }
        web.page("www.instagram.com/accounts/login/", "<form>Log in</form>")
        post("ALOnext1", files = 1)
        val (first, second) = queue("https://www.instagram.com/p/ALOold1/", "https://www.instagram.com/p/ALOnext1/")
        assertEquals(FailureReason.COOKIE_EXPIRED, finished(first, DownloadStatus.FAILED).errorReason)
        until("the other is held") { task(second).status == DownloadStatus.PAUSED }
        assertEquals(FailureReason.COOKIE_EXPIRED, task(second).errorReason)
        assertTrue(web.asked("www.instagram.com/p/ALOnext1/").isEmpty())
        assertTrue(app.cookies().isExpired(Platform.INSTAGRAM))
        post("ALOold1", files = 1)
        web.answer("www.instagram.com/p/ALOold1/") { it.reply(302, "", headers = arrayOf("Location" to "/p/ALOold1/?ok=1")) }
        importLogin("new")
        finished(second)
        assertTrue("sessionid=new" in web.asked("www.instagram.com/p/ALOnext1/").first().headers["cookie"].orEmpty())
        assertFalse(app.cookies().isExpired(Platform.INSTAGRAM))
    }

    @Test
    fun `a check stops everything on the account`(): Unit = runBlocking {
        importLogin()
        web.answer("www.instagram.com/p/ALOchk1/") { it.reply(302, "", headers = arrayOf("Location" to "/challenge/?next=/p/ALOchk1/")) }
        web.page("www.instagram.com/challenge/", "Confirm it's you")
        post("ALOnext2", files = 1)
        val (first, second) = queue("https://www.instagram.com/p/ALOchk1/", "https://www.instagram.com/p/ALOnext2/")
        assertEquals(FailureReason.ACCOUNT_CHECK, finished(first, DownloadStatus.FAILED).errorReason)
        until("the other is held") { task(second).status == DownloadStatus.PAUSED }
        assertEquals(1, web.asked("www.instagram.com/challenge/").size)
    }

    @Test
    fun `a public Threads post needs no login`(): Unit = runBlocking {
        web.file("${web.CDN}/thread.jpg", Shared.picture(1080, 1080, "jpg"))
        web.page(
            "www.threads.com/@alo.test/post/ALOthrd",
            """<script type="application/json" data-sjs>{"data":{"edges":[{"node":{"thread_items":[{"post":{"code":"ALOthrd","user":{"username":"alo.test"},
               "caption":{"text":"Hi"},"image_versions2":{"candidates":[{"url":"https://${web.CDN}/thread.jpg","width":1080,"height":1080}]}}}]}}]}}</script>""",
        )
        download("https://www.threads.com/@alo.test/post/ALOthrd")
        assertEquals(listOf("Threads/alo.test ALOthrd.jpg"), saved())
    }

    @Test
    fun `a profile is listed and two of its posts picked`(): Unit = runBlocking {
        importLogin()
        val nodes = (1..4).joinToString(",") { """{"node":{"code":"PROF$it","user":{"username":"alo.test"},"media_type":1,"image_versions2":{"candidates":[{"url":"https://${web.CDN}/prof$it.jpg","width":1080,"height":1080}]}}}""" }
        (1..4).forEach { web.file("${web.CDN}/prof$it.jpg", Shared.picture(1080, 1080, "jpg")) }
        web.page(
            "www.instagram.com/alo.test/",
            """<script type="application/json">{"data":{"timeline":{"edges":[$nodes],"page_info":{"has_next_page":false}}}}</script><div style="height:900px">4 posts</div>""",
        )
        val home = screen<HomeViewModel>()
        withContext(Dispatchers.Main) {
            home.setInput("https://www.instagram.com/alo.test/")
            home.downloadInput {}
        }
        val shown = home.picker.state.first { it is MediaPickerFlow.State.Picking && it.feed?.loading == false } as MediaPickerFlow.State.Picking
        assertEquals("${shown.listing}", 4, shown.listing.items.size)
        withContext(Dispatchers.Main) {
            home.picker.selectAll(false)
            shown.listing.items.take(2).forEach { home.picker.toggle(it.index) }
            home.picker.confirm()
        }
        until("both are queued") { app.taskDao().allIds().size == 2 }
        app.taskDao().allIds().forEach { finished(it) }
        assertEquals("${saved()}", 2, saved().size)
    }

    @Test
    fun `yt-dlp and gallery-dl get the login of the site they ask, and no other`(): Unit = runBlocking {
        importLogin()
        app.cookies().importCookies("# Netscape HTTP Cookie File\n${web.SITE}\tFALSE\t/\tFALSE\t0\tmember\tyes\n")
        download(web.file("${web.SITE}/members.mp4", Shared.clip))
        web.file("${web.SITE}/members.png", Shared.picture(640, 640))
        finished(app.downloadManager().enqueue(listOf(DownloadManager.Request("http://${web.SITE}/members.png"))).single())
        for (path in listOf("/members.mp4", "/members.png")) {
            val asked = web.asked(web.SITE + path)
            assertTrue("$asked", asked.isNotEmpty() && asked.all { it.headers["cookie"] == "member=yes" })
        }
        download(web.file("second.example/other.mp4", Shared.clip))
        assertTrue(web.asked("second.example/other.mp4").none { "cookie" in it.headers })
        val left = Shared.data.walk().filter { it.isFile && it.name == "cookies.txt" }.toList()
        assertEquals(emptyList<java.io.File>(), left)
    }
}
