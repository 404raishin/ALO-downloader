package com.alo.downloader.e2e

import com.alo.downloader.core.model.AudioFormat
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.data.db.CommandTemplateEntity
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.host.python.PythonTools
import com.alo.downloader.ui.templates.TemplatesViewModel
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors

/** The download settings, each proven on the saved file. */
class OptionsTest : EndToEnd() {
    /** A page with a video, a cover and subtitles, whose own address yt-dlp cannot guess. */
    private fun filmPage(): String {
        web.file("${web.SITE}/film.mp4", Shared.clip)
        web.file("${web.SITE}/cover.png", Shared.picture(640, 360))
        web.file("${web.SITE}/en.vtt", "WEBVTT\n\n00:00.000 --> 00:01.000\nHello 你好\n".toByteArray())
        return web.page(
            "${web.SITE}/film.html",
            """<video poster="cover.png"><source src="film.mp4" type="video/mp4"><track kind="subtitles" srclang="en" src="en.vtt"></video>""",
            "<title>骨姑 Film</title>",
        )
    }

    @Test
    fun `audio only makes an mp3 with cover and title`(): Unit = runBlocking {
        set(SettingKeys.audioOnly, true)
        set(SettingKeys.audioFormat, AudioFormat.MP3.name)
        val file = files(download(filmPage()).id).single()
        assertEquals("audio/mpeg", file.mimeType)
        val facts = probe(file.file)
        assertTrue("$facts", "codec_name=mp3" in facts && "width=360" in facts && "height=360" in facts && facts.any { it.startsWith("TAG:title=骨姑 Film") })
    }

    @Test
    fun `a video gets its cover and subtitles`(): Unit = runBlocking {
        set(SettingKeys.subtitles, true)
        val facts = probe(files(download(filmPage()).id).single { it.displayName.endsWith(".mp4") }.file)
        assertTrue("$facts", "codec_name=mov_text" in facts && "codec_name=png" in facts)
    }

    @Test
    fun `an own command template is used`(): Unit = runBlocking {
        val templates = screen<TemplatesViewModel>()
        templates.save(CommandTemplateEntity(name = "模板", engine = EngineType.YT_DLP.id, arguments = """-o "%(title)s from template.%(ext)s"""")).join()
        val saved = templates.templates.first { it.isNotEmpty() }.single()
        templates.select(saved.id).join()
        download(web.file("${web.SITE}/t.mp4", Shared.clip))
        assertEquals(listOf("Other/t from template.mp4"), saved())
        templates.delete(saved.id).join()
    }

    @Test
    fun `a playlist is taken whole only when switched on`(): Unit = runBlocking {
        web.file("${web.SITE}/1.mp4", Shared.clip)
        web.file("${web.SITE}/2.mp4", Shared.clip)
        val page = web.page("${web.SITE}/list.html", """<video src="1.mp4"></video><video src="2.mp4"></video>""", "<title>List</title>")
        set(SettingKeys.downloadPlaylist, true)
        val done = download(page)
        assertEquals("${saved()}", 2, files(done.id).size)
        assertEquals(2, saved().size)
    }

    @Test
    fun `the speed limit holds, also for aria2c`(): Unit = runBlocking {
        set(SettingKeys.rateLimit, "300K")
        for (aria2c in listOf(false, true)) {
            set(SettingKeys.useAria2c, aria2c)
            val begin = System.currentTimeMillis()
            download(web.file("${web.SITE}/limit-$aria2c.mp4", bigClip(1_200_000)))
            val ms = System.currentTimeMillis() - begin
            println("1.2 MB at 300 KB/s, aria2c=$aria2c: $ms ms")
            assertTrue("$ms ms", ms > 3000)
        }
    }

    @Test
    fun `everything goes through the proxy`(): Unit = runBlocking {
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val proxy = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { exchange ->
                asked += exchange.requestURI.toString()
                val picture = exchange.requestURI.path.endsWith("png")
                val bytes = if (picture) Shared.picture(320, 320) else Shared.clip
                exchange.responseHeaders.add("Content-Type", if (picture) "image/png" else "video/mp4")
                exchange.sendResponseHeaders(200, if (exchange.requestMethod == "HEAD") -1 else bytes.size.toLong())
                if (exchange.requestMethod != "HEAD") runCatching { exchange.responseBody.write(bytes) }
                exchange.close()
            }
            start()
        }
        try {
            set(SettingKeys.proxyUrl, "http://127.0.0.1:${proxy.address.port}")
            set(SettingKeys.proxyEnabled, true)
            // Names no computer can find: only the proxy can answer.
            download("http://only-by-proxy.invalid/clip.mp4")
            download("http://only-by-proxy.invalid/picture.png")
            assertTrue("$asked", asked.any { it.endsWith("only-by-proxy.invalid/clip.mp4") } && asked.any { it.endsWith("only-by-proxy.invalid/picture.png") })
        } finally {
            proxy.stop(0)
        }
    }

    @Test
    fun `the bundle is in use and the diagnostics say so`(): Unit = runBlocking {
        val tools = PythonTools.find()!!
        assertTrue("${tools.python}", tools.python.path.contains("windows-x64") || System.getenv("ALO_BUNDLE") != null)
        val report = screen<com.alo.downloader.ui.settings.DiagnosticsViewModel>().report.first { it != null }!!
        println(report)
        assertTrue(report, "NOT STARTED" !in report && "curl_cffi" in report)
    }
}
