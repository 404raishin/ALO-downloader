package com.alo.downloader.engine

import com.alo.downloader.core.engine.EngineJob
import com.alo.downloader.core.engine.EngineProgress
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.engine.gallerydl.GalleryDlEngine
import com.alo.downloader.engine.gallerydl.GalleryDlLister
import com.alo.downloader.engine.gallerydl.GalleryDlRuntime
import com.alo.downloader.engine.python.PythonProcesses
import com.alo.downloader.engine.ytdlp.YtDlpEngine
import com.alo.downloader.engine.ytdlp.YtDlpRuntime
import com.alo.downloader.platform.AppDirs
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors

/** The shared engines with the bundled Python and tools, so only where the bundle is (desktop.yml, engines-windows). */
class DownloadEnginesTest {
    private val testdata = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "testdata") }.first { it.isDirectory }
    private val root = createTempDir("陈 😀 engines")
    private val processes = PythonProcesses(AppDirs(File(root, "data"), File(root, "cache")))
    private val ytDlpRuntime = YtDlpRuntime(AppDirs(File(root, "data"), File(root, "cache")), processes)
    private val galleryDlRuntime = GalleryDlRuntime(AppDirs(File(root, "data"), File(root, "cache")), processes)

    /** Answers for any host name, as a proxy, because gallery-dl's reader of any page forgets the port. */
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { exchange ->
            val file = File(testdata, exchange.requestURI.path.removePrefix("/").removePrefix("slow/"))
            exchange.responseHeaders.add("Content-Type", mapOf("mp4" to "video/mp4", "html" to "text/html", "png" to "image/png")[file.extension] ?: "text/plain")
            if (file.isFile) {
                exchange.sendResponseHeaders(200, if (exchange.requestMethod == "HEAD") -1 else file.length())
                if ("/slow/" in exchange.requestURI.path) Thread.sleep(20_000)
                if (exchange.requestMethod != "HEAD") runCatching { exchange.responseBody.write(file.readBytes()) }
            } else {
                exchange.sendResponseHeaders(404, -1)
            }
            exchange.close()
        }
    }
    private val options by lazy { DownloadOptions(proxy = "http://127.0.0.1:${server.address.port}", useArchive = false, embedThumbnail = false) }
    private val seen: MutableList<EngineProgress> = Collections.synchronizedList(mutableListOf())

    @Before
    fun setUp() {
        assumeTrue(System.getenv("ALO_ENGINES_REQUIRED") == "1")
        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
        if (System.getenv("ALO_ENGINES_REQUIRED") == "1") processes.host.close()
        root.deleteRecursively()
    }

    private fun job(path: String, options: DownloadOptions = this.options, folder: String = "work") =
        EngineJob("task", "http://alo.invalid/$path", Platform.GENERIC, File(root, folder), options)

    @Test
    fun `yt-dlp downloads, and reports its version and abilities`() = runBlocking {
        val engine = YtDlpEngine(ytDlpRuntime)
        assertTrue(ytDlpRuntime.initError, engine.isAvailable())
        val result = engine.download(job("alo-test-clip.mp4")) { seen += it }
        assertTrue("$result", result is EngineResult.Success)
        assertEquals("alo-test-clip", (result as EngineResult.Success).title)
        assertTrue(seen.toString(), seen.any { it.percent == 100f })
        assertEquals("bundled", ytDlpRuntime.loadedFrom())
        assertTrue(ytDlpRuntime.canImpersonate())
        assertNull(ytDlpRuntime.selfCheck())
    }

    @Test
    fun `a path too long for aria2c is downloaded without it`() = runBlocking {
        val folder = "long folder ".repeat(9) + "1/" + "long folder ".repeat(9) + "2"
        val result = YtDlpEngine(ytDlpRuntime).download(job("alo-test-clip.mp4", options.copy(useAria2c = true), folder)) { seen += it }
        assertTrue("$result", result is EngineResult.Success)
        assertTrue(seen.toString(), seen.any { it.line == YtDlpEngine.RETRY_WITHOUT_ARIA2C })
    }

    @Test
    fun `cancelling by task ends the download as cancelled`() = runBlocking {
        for (engine in listOf(YtDlpEngine(ytDlpRuntime), GalleryDlEngine(galleryDlRuntime))) {
            val run = async(Dispatchers.Default) { engine.download(job("slow/alo-test-page.html", folder = engine.type.name)) {} }
            delay(3_000)
            engine.cancel("task")
            val result = run.await()
            assertEquals(FailureReason.CANCELED, (result as? EngineResult.Failure)?.error?.reason)
        }
    }

    @Test
    fun `gallery-dl lists a page and takes its pictures`() = runBlocking {
        val engine = GalleryDlEngine(galleryDlRuntime)
        assertTrue(galleryDlRuntime.initError, engine.isAvailable())
        val listed = GalleryDlLister(galleryDlRuntime).list("generic:http://alo.invalid/alo-test-page.html", options, null)
        assertEquals("$listed", 3, (listed as? GalleryDlLister.Result.Listed)?.listing?.listing?.items?.size)
        val result = engine.download(job("alo-test-page.html", options.copy(downloadPlaylist = true, playlistItems = "1-3"))) { seen += it }
        assertTrue("$result", result is EngineResult.Success && result.files.isNotEmpty())
        assertTrue(seen.toString(), seen.any { it.filesDone > 0 && it.title?.startsWith("alo-test") == true })
    }
}
