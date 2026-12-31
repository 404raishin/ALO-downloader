package com.alo.downloader.e2e

import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.host.browser.PageOptions
import com.alo.downloader.picker.MediaPickerFlow
import com.alo.downloader.ui.home.HomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ordinary websites: gallery-dl, the picker, and Edge behind the scenes. */
class PagesTest : EndToEnd() {
    /** The picker as Home uses it, up to where the user would tick. */
    private suspend fun pick(url: String): Pair<MediaPickerFlow, MediaPickerFlow.State.Picking> {
        val home = screen<HomeViewModel>()
        withContext(Dispatchers.Main) {
            home.setInput("看 $url")
            home.downloadInput {}
        }
        val picking = home.picker.state.first { it is MediaPickerFlow.State.Picking } as MediaPickerFlow.State.Picking
        return home.picker to picking
    }

    private suspend fun onlyTask(): String {
        until("it is queued") { app.taskDao().allIds().size == 1 }
        return app.taskDao().allIds().single()
    }

    /** Noise, so the file is as big as a photo. */
    private fun photo(seed: Int): ByteArray {
        val file = java.io.File(Shared.media, "photo-$seed.png")
        if (!file.exists()) web.run(Shared.tool("ffmpeg"), "-y", "-f", "lavfi", "-i", "nullsrc=size=320x240,geq=random($seed)*255:128:128", "-frames:v", "1", "-update", "1", file.path)
        return file.readBytes()
    }

    private fun gallery(): String {
        web.file("${web.SITE}/图片 1.png", photo(1))
        web.file("${web.SITE}/two.png", photo(2))
        web.file("${web.SITE}/icon.png", Shared.picture(16, 16))
        return web.page(
            "${web.SITE}/gallery.html",
            """<img src="/%E5%9B%BE%E7%89%87%201.png"><img src="/two.png"><img src="/icon.png">""",
            "<title>我的 相册</title>",
        )
    }

    @Test
    fun `gallery-dl takes a page's pictures but not its icons`(): Unit = runBlocking {
        val done = download(gallery())
        assertEquals(EngineType.GALLERY_DL.id, done.engine)
        assertEquals("${saved()}", 2, files(done.id).size)
        assertTrue("${saved()}", saved().any { "图片 1" in it })
    }

    @Test
    fun `picked pictures go into the folder named in the picker`(): Unit = runBlocking {
        val (picker, shown) = pick(gallery())
        assertEquals(3, shown.listing.items.size)
        assertTrue(shown.folderName, shown.folderName!!.startsWith("${web.SITE}/"))
        val two = shown.listing.items.single { it.url!!.endsWith("two.png") }
        withContext(Dispatchers.Main) {
            picker.selectAll(false)
            picker.toggle(two.index)
            picker.setFolderName("旅行/第 1 天")
            picker.confirm()
        }
        finished(onlyTask())
        assertEquals("${saved()}", 1, saved().size)
        assertTrue("${saved()}", saved().single().startsWith("旅行/第 1 天/") && "two" in saved().single())
    }

    @Test
    fun `what only scripts show is found by the browser, with the login for that site`(): Unit = runBlocking {
        app.cookies().importCookies("# Netscape HTTP Cookie File\n${web.SITE}\tFALSE\t/\tFALSE\t0\tmember\tyes\n")
        val (picker, shown) = pick("http://${web.SITE}/alo-test-scan-page.html")
        assertTrue(shown.fromBrowser)
        assertEquals("ALO page scan test", shown.listing.title)
        assertEquals(setOf(MediaKind.VIDEO, MediaKind.IMAGE), shown.listing.items.map { it.kind }.toSet())
        val byBrowser = web.asked("${web.SITE}/alo-test-scan-page.html").filter { "Edg/" in it.headers["user-agent"].orEmpty() || "sec-ch-ua" in it.headers }
        assertTrue("${byBrowser.map { it.headers }}", byBrowser.isNotEmpty() && byBrowser.all { "member=yes" in it.headers["cookie"].orEmpty() })
        withContext(Dispatchers.Main) {
            picker.selectAll(true)
            picker.confirm()
        }
        val done = finished(onlyTask())
        assertEquals(2, files(done.id).size)
        assertTrue("${saved()}", saved().all { it.startsWith("${web.SITE}/ALO page scan test ") })
        app.cookies().clearSite(web.SITE)
    }

    @Test
    fun `a saved cookie that is not for https alone goes to both`(): Unit = runBlocking {
        app.cookies().importCookies("# Netscape HTTP Cookie File\n${web.SITE}\tFALSE\t/\tFALSE\t0\tmember\tyes\n.${web.SITE}\tTRUE\t/\tFALSE\t0\tevery\t1\n")
        app.hiddenBrowser().use(cookiePageUrl = null, timeoutMs = 30_000) { use ->
            for (scheme in listOf("http", "https")) {
                web.page("${web.SITE}/$scheme.html", scheme)
                val page = use.browser.newPage(PageOptions(width = 800, height = 600))
                page.open("$scheme://${web.SITE}/$scheme.html")
                until("$scheme page") { web.asked("${web.SITE}/$scheme.html").isNotEmpty() }
                val sent = web.asked("${web.SITE}/$scheme.html").first().headers["cookie"].orEmpty()
                assertEquals(scheme, setOf("member=yes", "every=1"), sent.split("; ").toSet())
                page.close()
            }
        }
        app.cookies().clearSite(web.SITE)
    }

    @Test
    fun `a failed page is looked through afterwards`(): Unit = runBlocking {
        set(SettingKeys.pickMediaItems, false)
        val failed = finished(queue("http://${web.SITE}/alo-test-scan-page.html").single(), DownloadStatus.FAILED)
        assertTrue("${failed.errorReason}", failed.errorReason in setOf(FailureReason.NO_MEDIA, FailureReason.UNSUPPORTED_URL))
        val home = screen<HomeViewModel>()
        withContext(Dispatchers.Main) { home.findInPage(failed.id) {} }
        home.picker.state.first { it is MediaPickerFlow.State.Picking }
        withContext(Dispatchers.Main) { home.picker.confirm() }
        until("the new download replaced the failed one") { app.taskDao().allIds().let { it.size == 1 && it.single() != failed.id } }
        finished(onlyTask())
        assertNull(app.taskDao().get(failed.id))
        assertTrue(saved().isNotEmpty())
    }

    @Test
    fun `a better quality that only playing shows is taken`(): Unit = runBlocking {
        val hls = java.io.File(Shared.media, "hls").apply { mkdirs() }
        web.run(
            Shared.tool("ffmpeg"), "-y", "-f", "lavfi", "-i", "testsrc=size=1920x1080:rate=5:duration=2", "-c:v", "libx264", "-pix_fmt", "yuv420p",
            "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod", java.io.File(hls, "big.m3u8").path,
        )
        hls.listFiles()!!.forEach { web.file("${web.SITE}/play/${it.name}", it.readBytes()) }
        web.file("${web.SITE}/play/master.m3u8", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=8000000,RESOLUTION=1920x1080\nbig.m3u8\n".toByteArray())
        web.file("${web.SITE}/play/small.mp4", Shared.clip)
        val page = web.page(
            "${web.SITE}/play/watch.html",
            """<video id="v" src="small.mp4" height="360" muted controls></video>
               <script>v.addEventListener('play', function () { if (!v.dataset.on) { v.dataset.on = 1; fetch('master.m3u8'); } });</script>""",
            """<title>Play me</title><meta property="og:video" content="http://${web.SITE}/play/small.mp4"><meta property="og:video:height" content="360">""",
        )
        set(SettingKeys.pickMediaItems, false)
        val done = download(page)
        val facts = probe(files(done.id).single().file)
        assertTrue("$facts", "height=1080" in facts)
        assertTrue(files(done.id).single().displayName, "Play me" in files(done.id).single().displayName)
    }

    @Test
    fun `skipping a link queues nothing`(): Unit = runBlocking {
        val (picker, _) = pick(gallery())
        withContext(Dispatchers.Main) { picker.skip() }
        assertTrue(picker.isIdle)
        assertEquals(emptyList<String>(), app.taskDao().allIds())
    }

    @Test
    fun `the browser leaves no process behind`(): Unit = runBlocking {
        val id = queue("http://${web.SITE}/alo-test-play-page.html").single()
        until("Edge played the page") { web.asked("${web.SITE}/alo-test-hls/master.m3u8").isNotEmpty() }
        app.downloadManager().cancel(id)
        app.hiddenBrowser().stop()
        until("all of Edge is gone", seconds = 10) {
            ProcessHandle.current().descendants().toList().none { "msedge" in it.info().command().orElse("") }
        }
    }
}
