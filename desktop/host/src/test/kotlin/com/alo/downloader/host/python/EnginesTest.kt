package com.alo.downloader.host.python

import com.alo.downloader.core.engine.GalleryDlArgs
import com.alo.downloader.core.engine.GalleryDlGeneric
import com.alo.downloader.core.engine.Impersonation
import com.alo.downloader.core.engine.OutputScanner
import com.alo.downloader.core.engine.YtDlpArgs
import com.alo.downloader.core.model.AudioFormat
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.VideoContainer
import com.alo.downloader.core.picker.MediaListings
import com.sun.jna.Platform
import com.sun.jna.platform.win32.User32
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.system.measureTimeMillis

/** The real engines against a website on this computer. Skipped where Python has no yt-dlp. */
class EnginesTest {
    @get:Rule val name = TestName()

    private class Recorder : PythonEvents {
        val lines: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile var percent = -1.0

        override fun onLine(stream: String, line: String) {
            lines += line
        }

        override fun onProgress(percent: Double, etaSeconds: Long, speed: Double) {
            this.percent = percent
        }
    }

    private val site = TestSite(testdata)
    private lateinit var work: File
    /** gallery-dl's reader of any page forgets the port, so it gets a name and [site] as its proxy. */
    private val forGalleryDl get() = plain.copy(proxy = site.url(""))
    private val plain = DownloadOptions(embedThumbnail = false, embedMetadata = false, useArchive = false)

    @Before
    fun setUp() {
        work = File(root, "downloads/" + name.methodName.replace(' ', '-').take(40)).apply { mkdirs() }
    }

    @After
    fun tearDown() {
        site.close()
        updates.deleteRecursively()
        wheels.deleteRecursively()
    }

    private fun download(url: String, options: DownloadOptions = plain, events: Recorder = Recorder(), into: File = work, vararg more: String): YtDlpPython.Response =
        runBlocking { ytDlp.run(YtDlpArgs.build(options, into, archiveFile = File(root, "archive.txt"), aria2cBinary = aria2c) + more + url, events) }
            .also { assertEquals(it.err + events.lines.joinToString("\n"), 0, it.exitCode) }

    private fun onlyFile(folder: File = work): File = OutputScanner.scan(folder).let { files ->
        assertEquals(files.toString(), 1, files.size)
        files.single()
    }

    /** `codec_name=…`, `width=…`, `TAG:title=…` of a finished file. */
    private fun probe(file: File): List<String> {
        val ffprobe = tools.ffmpeg!!.resolveSibling(tools.ffmpeg!!.name.replace("ffmpeg", "ffprobe"))
        // By way of a plain name, so a failure is the file's and not that of the test's command line.
        val copy = file.copyTo(File(plainTemp, "probe." + file.extension), overwrite = true)
        return ffmpeg(ffprobe, "-v", "error", "-show_streams", "-show_format", copy.path).lines()
    }

    @Test
    fun `plain mp4 with a Chinese and emoji title and folder`() {
        val clip = File(testdata, "alo-test-clip.mp4").readBytes()
        val folder = File(work, "下载 📥 folder")
        val info = File(work, "info.tsv")
        download(site.add("森林的骨姑 😀🎵.mp4", clip), into = folder, more = arrayOf("--print-to-file", "video:%(title)s", info.path))
        val file = onlyFile(folder)
        assertTrue(file.name, file.name.startsWith("森林的骨姑 😀🎵 ["))
        assertArrayEquals(clip, file.readBytes())
        assertEquals("森林的骨姑 😀🎵", info.readText().trim())
    }

    @Test
    fun `HLS with separate sound is merged`() {
        val hls = File(plainTemp, "hls").apply { mkdirs() }
        ffmpeg(
            tools.ffmpeg!!, "-y", "-f", "lavfi", "-i", "testsrc=size=320x180:rate=10:duration=6", "-f", "lavfi", "-i", "sine=duration=6",
            "-map", "0:v", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod", File(hls, "v.m3u8").path,
            "-map", "1:a", "-c:a", "aac", "-f", "hls", "-hls_time", "2", "-hls_playlist_type", "vod", File(hls, "a.m3u8").path,
        )
        hls.listFiles()!!.forEach { site.add("hls/${it.name}", it.readBytes()) }
        val master = site.add(
            "hls/master.m3u8",
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Main",DEFAULT=YES,URI="a.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=320x180,CODECS="avc1.42E01E,mp4a.40.2",AUDIO="a"
            v.m3u8
            """.trimIndent().toByteArray(),
        )
        val events = Recorder()
        download(master, plain.copy(container = VideoContainer.MP4, concurrentFragments = 3), events)
        assertTrue(events.lines.joinToString("\n"), events.lines.any { it.startsWith("[Merger]") })
        val streams = probe(onlyFile())
        assertTrue(streams.toString(), "codec_type=video" in streams && "codec_type=audio" in streams)
    }

    @Test
    fun `mp3 gets a square cover and tags`() {
        val clip = clipWithSound()
        site.add("song.mp4", clip)
        val page = site.html(
            "song.html",
            """<meta property="og:title" content="骨姑"><meta property="og:image" content="${site.url("cover.png")}">
               <meta property="og:video" content="${site.url("song.mp4")}">""",
        )
        site.add("cover.png", picture(640, 360))
        download(page, DownloadOptions(audioOnly = true, audioFormat = AudioFormat.MP3, useArchive = false))
        val streams = probe(onlyFile())
        assertTrue(streams.toString(), "codec_name=mp3" in streams && "TAG:title=骨姑" in streams)
        assertTrue(streams.toString(), "width=360" in streams && "height=360" in streams)
    }

    @Test
    fun `video gets cover, tags and subtitles`() {
        site.add("film.mp4", clipWithSound())
        site.add("cover.png", picture(640, 360))
        site.add("en.vtt", "WEBVTT\n\n00:00.000 --> 00:01.000\nHello 你好\n".toByteArray())
        val page = site.html(
            "film.html",
            "<title>Film 影片</title>",
            """<video poster="cover.png"><source src="film.mp4" type="video/mp4"><track kind="subtitles" srclang="en" src="en.vtt"></video>""",
        )
        download(page, DownloadOptions(container = VideoContainer.MP4, subtitles = true, useArchive = false))
        val streams = probe(OutputScanner.scan(work).single { it.extension == "mp4" })
        assertTrue(streams.toString(), "codec_name=mov_text" in streams && "codec_name=png" in streams)
        assertTrue(streams.toString(), "TAG:title=Film 影片 (1)" in streams)
    }

    @Test
    fun `aria2c downloads in several parts`() {
        assumeTrue(required || tools.aria2c != null)
        val bytes = Random(1).nextBytes(3_000_000)
        download(site.add("森林/big 大.mp4", bytes), plain.copy(useAria2c = true))
        assertArrayEquals(bytes, onlyFile().readBytes())
        assertTrue(site.requests.toString(), site.requests.count { it.range != null } > 1)
    }

    @Test
    fun `an archived video is not downloaded again`() {
        val url = site.url("alo-test-clip.mp4")
        val options = plain.copy(useArchive = true)
        download(url, options)
        onlyFile().delete()
        val events = Recorder()
        download(url, options, events)
        assertTrue(events.lines.joinToString("\n"), events.lines.any { "has already been recorded in the archive" in it })
        assertEquals(emptyList<File>(), OutputScanner.scan(work))
    }

    @Test
    fun `a cancelled download stops at once and goes on where it was`() = resume(plain)

    @Test
    fun `aria2c stops with its download and goes on where it was`() {
        assumeTrue(required || tools.aria2c != null)
        resume(plain.copy(useAria2c = true))
    }

    private fun resume(options: DownloadOptions) = runBlocking {
        val bytes = Random(2).nextBytes(4_000_000)
        val url = site.add("slow.mp4", bytes, bytesPerSecond = 400_000)
        val args = YtDlpArgs.build(options, work, aria2cBinary = aria2c) + url
        val run = launch(Dispatchers.Default) { ytDlp.run(args) }
        waitFor("a part file") { work.walk().any { ".part" in it.name && it.length() > 600_000 } }
        val tool = descendants().filter { "aria2c" in it.info().command().orElse("") }
        assertEquals(if (options.useAria2c) 1 else 0, tool.size)
        val stopping = measureTimeMillis { run.cancelAndJoin() }
        println("${name.methodName}: stopped after $stopping ms")
        assertTrue("$stopping ms", stopping < 4_000)
        waitFor("aria2c to end", 4_000) { tool.none { it.isAlive } }

        site.add("slow.mp4", bytes)
        site.requests.clear()
        assertEquals(0, ytDlp.run(args).exitCode)
        assertArrayEquals(bytes, onlyFile().readBytes())
        val starts = site.requests.mapNotNull { it.range?.substringAfter('=')?.substringBefore('-')?.toInt() }
        assertTrue(site.requests.toString(), starts.isNotEmpty() && starts.min() >= 500_000)
    }

    /** What Windows does for ALO when it is ended in the Task Manager. */
    @Test
    fun `nothing goes on after ALO was killed`() {
        assumeTrue(required || tools.aria2c != null)
        val url = site.add("slow.mp4", Random(6).nextBytes(8_000_000), bytesPerSecond = 200_000)
        // javaw has no console, like the installed ALO.
        val java = File(System.getProperty("java.home"), if (Platform.isWindows()) "bin/javaw" else "bin/java").path
        val classes = File(plainTemp, "classpath").apply { writeText("-cp \"" + System.getProperty("java.class.path").replace("\\", "\\\\") + "\"") }
        val alo = ProcessBuilder(java, "-Dfile.encoding=UTF-8", "@$classes", DownloadMain::class.java.name, plainTemp.path, url).inheritIO().start()
        var started = emptyList<ProcessHandle>()
        waitFor("aria2c") {
            assertTrue(alo.isAlive)
            started = alo.descendants().toList()
            started.any { "aria2c" in it.info().command().orElse("") }
        }
        if (Platform.isWindows()) {
            println("processes: " + started.map { it.info().command().orElse("?").substringAfterLast('\\') })
            assertEquals("windows on the screen", emptyList<String>(), windowsOf(started.map { it.pid().toInt() }.toSet()))
        }
        alo.destroyForcibly()
        waitFor("${started.size} processes to end", 5_000) { started.none { it.isAlive } }
    }

    private fun windowsOf(processes: Set<Int>): List<String> {
        val found = mutableListOf<String>()
        User32.INSTANCE.EnumWindows({ window, _ ->
            val owner = IntByReference().also { User32.INSTANCE.GetWindowThreadProcessId(window, it) }.value
            if (owner in processes && User32.INSTANCE.IsWindowVisible(window)) found += "$owner " + CharArray(200).also { User32.INSTANCE.GetClassName(window, it, 200) }.concatToString()
            true
        }, null)
        return found
    }

    /** That [windowsOf] would see a console: the same check on a program that is meant to have one. */
    @Test
    fun `a console window would be noticed`() {
        assumeTrue(Platform.isWindows())
        val cmd = ProcessBuilder("cmd", "/c", "start", "/wait", "cmd", "/k", "title alo").start()
        try {
            waitFor("its window") { windowsOf(cmd.descendants().map { it.pid().toInt() }.toList().toSet()).isNotEmpty() }
        } finally {
            cmd.descendants().forEach { it.destroyForcibly() }
        }
    }

    private fun descendants(): List<ProcessHandle> = ProcessHandle.current().descendants().toList()

    @Test
    fun `cancelling before Python is ready does not start the download`() = runBlocking {
        val handle = PythonHost.Call().apply { cancel() }
        val response = ytDlp.run(listOf(site.url("alo-test-clip.mp4")), handle = handle)
        assertTrue(response.canceled)
        assertEquals(0, site.requests.size)
    }

    @Test
    fun `the speed limit is kept`() {
        val bytes = Random(3).nextBytes(1_500_000)
        val url = site.add("limited.mp4", bytes)
        val ms = measureTimeMillis { download(url, plain.copy(rateLimit = "500K")) }
        assertTrue("$ms ms", ms > 2_000)
    }

    @Test
    fun `the proxy is used`() {
        val clip = File(testdata, "alo-test-clip.mp4").readBytes()
        TestProxy(clip).use { proxy ->
            download("http://alo.invalid/clip.mp4", plain.copy(proxy = proxy.url))
            assertTrue(proxy.addresses.toString(), "http://alo.invalid/clip.mp4" in proxy.addresses)
        }
        assertArrayEquals(clip, onlyFile().readBytes())
    }

    @Test
    fun `paths longer than 260 characters work`() {
        val deep = File(work, (1..4).joinToString("/") { "长文件夹 long folder ".repeat(4) + it })
        assertTrue(deep.path.length > 300)
        site.add("film.mp4", clipWithSound())
        site.add("cover.png", picture(640, 360))
        val page = site.html("long.html", "<title>${"Long title 长标题 ".repeat(12)}</title>", """<video src="film.mp4" poster="cover.png"></video>""")
        download(page, DownloadOptions(container = VideoContainer.MP4, useArchive = false), into = deep)
        assertTrue(probe(onlyFile(deep)).any { it == "codec_name=png" })
    }

    /** YtDlpEngine then goes on without aria2c, which it recognises by the name in the message. */
    @Test
    fun `aria2c says so when a path is too long for it`(): Unit = runBlocking {
        assumeTrue(Platform.isWindows())
        val deep = File(work, "long folder ".repeat(8) + "/" + "long folder ".repeat(8))
        val url = site.add("long.mp4", Random(5).nextBytes(100_000))
        val response = ytDlp.run(YtDlpArgs.build(plain.copy(useAria2c = true), deep, aria2cBinary = aria2c) + url)
        assertTrue(response.err, response.exitCode != 0 && "aria2c exited" in response.err)
        download(url, into = deep)
    }

    @Test
    fun `several downloads run at the same time`() = runBlocking(Dispatchers.Default) {
        val urls = (1..3).map { site.add("p$it.mp4", Random(it).nextBytes(600_000), bytesPerSecond = 300_000) }
        val ms = measureTimeMillis {
            val codes = urls.mapIndexed { i, url -> async { ytDlp.run(YtDlpArgs.build(plain, File(work, "$i")) + url).exitCode } }.awaitAll()
            assertEquals(listOf(0, 0, 0), codes)
        }
        println("three 2 s downloads at once: $ms ms")
        for (i in 0..2) assertEquals(600_000L, onlyFile(File(work, "$i")).length())
    }

    @Test
    fun `gallery-dl takes the pictures of a page, two runs at once`() = runBlocking(Dispatchers.IO) {
        site.add("图片 1.png", picture(64, 64))
        val page = site.html("gallery.html", body = """<img src="/%E5%9B%BE%E7%89%87%201.png"><img src="/alo-test-image.png">""").host()
        val folders = listOf("一", "二").map { File(work, it) }
        folders.map { folder ->
            async {
                val events = Recorder()
                val code = galleryDl.run(GalleryDlArgs.build(GalleryDlGeneric.url(page), forGalleryDl, folder), events)
                assertEquals(events.lines.joinToString("\n"), 0, code)
            }
        }.awaitAll()
        for (folder in folders) assertEquals(2, OutputScanner.scan(folder).size)
    }

    @Test
    fun `gallery-dl lists a page without downloading`() = runBlocking {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        val events = object : PythonEvents {
            override fun onLine(stream: String, line: String) {
                if (stream == "out") lines += line
            }
        }
        val code = galleryDl.list(GalleryDlArgs.listArgs(GalleryDlGeneric.url(site.url("alo-test-page.html").host()), forGalleryDl), events)
        assertEquals(0, code)
        assertEquals(lines.toString(), 3, MediaListings.fromGalleryDl(lines).listing.items.size)
    }

    @Test
    fun `gallery-dl can be cancelled`() = runBlocking {
        site.add("slow.png", Random(4).nextBytes(4_000_000), bytesPerSecond = 200_000)
        val page = site.html("s.html", body = """<img src="/slow.png">""").host()
        val handle = PythonHost.Call()
        val run = async(Dispatchers.IO) { galleryDl.run(GalleryDlArgs.build(GalleryDlGeneric.url(page), forGalleryDl, work), handle = handle) }
        waitFor("the picture's request") { site.requests.any { it.path == "slow.png" } }
        handle.cancel()
        val ms = measureTimeMillis { assertEquals(GalleryDlPython.CANCELED, run.await()) }
        assertTrue("$ms ms", ms < 4_000)
    }

    @Test
    fun `yt-dlp can pose as a browser`() = runBlocking {
        assertTrue(ytDlp.curlCffiVersion().orEmpty().isNotEmpty())
        val targets = Impersonation.parseTargets(ytDlp.run(listOf("--list-impersonate-targets"), collectOut = true).out)
        assertTrue(targets.toString(), Impersonation.canImpersonate(targets))
        download(site.url("alo-test-clip.mp4"), more = arrayOf("--impersonate", Impersonation.TARGET))
        assertTrue(site.requests.toString(), site.requests.any { "Chrome/" in it.agent.orEmpty() })
    }

    @Test
    fun `YouTube's challenges can be solved`() {
        assumeTrue(required || tools.jsRuntime != null)
        assertNull(ytDlp.selfCheck())
    }

    @Test
    fun `an update replaces the bundled yt-dlp until it is removed or broken`() {
        val bundled = ytDlp.version()
        assertEquals("bundled", bundled.from)
        val update = File(updates, "yt-dlp-2099.01.01.zip")
        zipPackage(
            "yt_dlp", update,
            """
            __version__ = _pkg_version = '2099.01.01'
            RELEASE_GIT_HEAD = VARIANT = UPDATE_HINT = None
            CHANNEL = 'stable'
            ORIGIN = 'yt-dlp/yt-dlp'
            """.trimIndent(),
        )
        assertEquals(YtDlpPython.Version("2099.01.01", update.path), ytDlp.version())
        download(site.url("alo-test-clip.mp4"))
        PythonHost(tools, File(root, "second")).use { assertEquals("2099.01.01", YtDlpPython(it, updates, File(root, "yt-dlp")).version().version) }

        assertTrue(update.delete())
        assertEquals(bundled, ytDlp.version())
        update.writeText("not a zipapp")
        assertEquals(bundled, ytDlp.version())
        assertFalse(update.exists())
    }

    @Test
    fun `gallery-dl falls back to the bundled copy`() {
        val bundled = galleryDl.version()!!
        val wheel = File(wheels, "gallery_dl-99.0-py3-none-any.whl")
        zipPackage("gallery_dl", wheel, "__version__ = '99.0'\n__variant__ = None\n")
        assertEquals("99.0", galleryDl.version())
        assertTrue(wheel.delete())
        assertEquals(bundled, galleryDl.version())
    }

    /** The engine in use as an update with another version number. */
    private fun zipPackage(name: String, target: File, version: String) {
        target.parentFile.mkdirs()
        val folder = File(python("import $name, os; print(os.path.dirname($name.__file__))"))
        ZipOutputStream(target.outputStream()).use { zip ->
            folder.walk().filter { it.isFile && "__pycache__" !in it.path && it.nameWithoutExtension != "version" }.forEach {
                zip.putNextEntry(ZipEntry("$name/" + it.relativeTo(folder).invariantSeparatorsPath))
                it.inputStream().use { input -> input.copyTo(zip) }
            }
            zip.putNextEntry(ZipEntry("$name/version.py"))
            zip.write(version.toByteArray())
        }
    }

    private fun String.host() = replaceFirst(Regex("""127\.0\.0\.1:\d+"""), "alo.invalid")

    private fun waitFor(what: String, ms: Long = 30_000, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
        while (!condition()) {
            assertTrue("Still waiting for $what", System.nanoTime() < end)
            Thread.sleep(50)
        }
    }

    companion object {
        /** Set where the bundle is tested: a missing engine is then a failure and not a skipped test. */
        private val required = System.getenv("ALO_ENGINES_REQUIRED") == "1"
        private val testdata = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "testdata") }.first { it.isDirectory }
        private lateinit var tools: PythonTools
        private val aria2c get() = tools.aria2c?.path ?: "aria2c"
        private lateinit var host: PythonHost
        private lateinit var ytDlp: YtDlpPython
        private lateinit var galleryDl: GalleryDlPython
        private val plainTemp: File = createTempDir("alo-plain")

        /** Like the folder of a Windows user called 陈, which no Western code page can spell. */
        private val root = File(plainTemp, "Users/陈 😀/ALO")
        private val updates = File(root, "yt-dlp-updates")
        private val wheels = File(root, "gallery-dl-updates")

        @BeforeClass
        @JvmStatic
        fun start() {
            val found = PythonTools.find()
            val usable = found != null && found.ffmpeg != null && runCatching {
                tools = found
                python("import yt_dlp, gallery_dl")
            }.isSuccess
            if (required) assertTrue("$found", usable) else assumeTrue(usable)
            host = PythonHost(tools, File(root, "cache"))
            ytDlp = YtDlpPython(host, updates, File(root, "yt-dlp"))
            galleryDl = GalleryDlPython(host, wheels, File(root, "gallery-dl"))
            println("first start: " + measureTimeMillis { println(ytDlp.version()) } + " ms, then " + measureTimeMillis { ytDlp.version() } + " ms")
        }

        @AfterClass
        @JvmStatic
        fun stop() {
            if (::host.isInitialized) host.close()
            plainTemp.deleteRecursively()
        }

        private fun python(code: String) = ffmpeg(tools.python, "-I", "-c", code).trim()

        private fun ffmpeg(vararg command: Any): String {
            val process = ProcessBuilder(command.map { it.toString() }).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals(output, 0, process.waitFor())
            return output
        }

        private fun picture(width: Int, height: Int): ByteArray = File(plainTemp, "picture.png").also {
            ffmpeg(tools.ffmpeg!!, "-y", "-f", "lavfi", "-i", "testsrc=size=${width}x$height", "-frames:v", "1", "-update", "1", it.path)
        }.readBytes()

        private fun clipWithSound(): ByteArray = File(plainTemp, "clip.mp4").also {
            ffmpeg(tools.ffmpeg!!, "-y", "-f", "lavfi", "-i", "testsrc=size=320x180:duration=2", "-f", "lavfi", "-i", "sine=duration=2", "-c:v", "mpeg4", it.path)
        }.readBytes()
    }
}
