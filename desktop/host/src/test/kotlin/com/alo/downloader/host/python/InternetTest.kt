package com.alo.downloader.host.python

import com.alo.downloader.core.engine.GalleryDlArgs
import com.alo.downloader.core.engine.OutputScanner
import com.alo.downloader.core.engine.YtDlpArgs
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.update.GitHubRelease
import com.alo.downloader.core.update.YtDlpReleases
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import kotlin.system.measureTimeMillis

/** Needs the internet, so only runs with ALO_LIVE=1. Folder names as for a Windows user called 陈. */
class InternetTest {
    private val clip = "https://raw.githubusercontent.com/404raishin/ALO-downloader/HEAD/testdata/alo-test-clip.mp4"
    private val plain = DownloadOptions(embedThumbnail = false, embedMetadata = false, useArchive = false)

    private fun download(url: String, folder: String, options: DownloadOptions = plain, vararg more: String) = runBlocking {
        val lines = StringBuffer()
        val events = object : PythonEvents {
            override fun onLine(stream: String, line: String) {
                lines.append(line).append('\n')
            }
        }
        val into = File(root, folder)
        val response = withTimeoutOrNull(120_000) { ytDlp.run(YtDlpArgs.build(options, into, aria2cBinary = tools.aria2c?.path ?: "aria2c") + more + url, events) }
        Triple(response, OutputScanner.scan(into), lines)
    }

    /** Each program brings its own certificates or asks Windows for them. */
    @Test
    fun `https works in yt-dlp, as a browser and in aria2c`() {
        val runs = listOf(
            download(clip, "plain"),
            download(clip, "browser", plain, "--impersonate", "chrome"),
            download(clip, "aria2c", plain.copy(useAria2c = true)),
        )
        for ((response, files, lines) in runs) {
            assertEquals("${response?.err}\n$lines", 0, response?.exitCode)
            assertEquals(14_147L, files.single().length())
        }
    }

    @Test
    fun `the newest nightly yt-dlp replaces the bundled one and goes away again`() {
        val http = OkHttpClient()
        fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { it.body!!.bytes() }
        val bundled = ytDlp.version()
        val release = GitHubRelease.parse(get(YtDlpReleases.NIGHTLY).decodeToString())!!
        val update = File(updates.apply { mkdirs() }, "yt-dlp-${release.tag}.zip")
        update.writeBytes(get(release.asset(YtDlpReleases.ZIPAPP)!!.url))
        val first = measureTimeMillis { assertEquals(YtDlpPython.Version(release.tag, update.path), ytDlp.version()) }
        assertEquals(0, download(clip, "nightly").first?.exitCode)
        assertEquals(null, ytDlp.selfCheck())
        host.closeIdle()
        println("nightly ${release.tag}: switched in $first ms, start of a new process ${measureTimeMillis { ytDlp.version() }} ms")
        assertTrue(update.delete())
        assertEquals(bundled, ytDlp.version())
    }

    /** Sites may refuse a data centre's address, so this only tells. */
    @Test
    fun `public links`() {
        val links = listOf(
            "https://www.youtube.com/watch?v=jNQXAC9IVRw",
            "https://vimeo.com/76979871",
            "https://www.tiktok.com/@leenabhushan/video/6748451240264420610",
            "https://www.reddit.com/r/videos/comments/6rrwyj/that_small_heart_attack/",
            "https://upload.wikimedia.org/wikipedia/commons/c/c0/Big_Buck_Bunny_4K.webm",
        )
        links.forEachIndexed { i, link ->
            val limited = plain.copy(customArgs = listOf("--max-filesize", "30M", "-S", "+size"))
            val ms = measureTimeMillis {
                val (response, files, _) = download(link, "link$i", limited)
                println("LIVE $link: exit ${response?.exitCode}, ${files.map { "${it.name} ${it.length()}" }} ${response?.err?.lines()?.lastOrNull().orEmpty().take(300)}")
            }
            println("     $ms ms")
        }
        val into = File(root, "gallery")
        val code = galleryDl.run(GalleryDlArgs.build("https://commons.wikimedia.org/wiki/File:Example.jpg", plain, into))
        println("LIVE gallery-dl wikimedia: exit $code, ${OutputScanner.scan(into).map { "${it.name} ${it.length()}" }}")
    }

    companion object {
        private val root: File = createTempDir("陈 😀 alo")
        private val updates = File(root, "updates")
        private lateinit var tools: PythonTools
        private lateinit var host: PythonHost
        private lateinit var ytDlp: YtDlpPython
        private lateinit var galleryDl: GalleryDlPython

        @BeforeClass
        @JvmStatic
        fun start() {
            assumeTrue(System.getenv("ALO_LIVE") == "1")
            tools = PythonTools.find()!!
            host = PythonHost(tools, File(root, "cache"))
            ytDlp = YtDlpPython(host, updates, File(root, "yt-dlp"))
            galleryDl = GalleryDlPython(host, File(root, "wheels"), File(root, "gallery-dl"))
        }

        @AfterClass
        @JvmStatic
        fun stop() {
            if (::host.isInitialized) host.close()
            root.deleteRecursively()
        }
    }
}
