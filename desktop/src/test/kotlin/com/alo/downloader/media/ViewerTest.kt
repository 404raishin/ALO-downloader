package com.alo.downloader.media

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.alo.downloader.core.util.FileNames
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.data.db.DownloadTaskEntity
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.di.DataModule
import com.alo.downloader.host.python.PythonTools
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.AppWindow
import com.alo.downloader.platform.DesktopStrings
import com.alo.downloader.platform.DesktopUiPlatform
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.ui.common.Pictures
import com.alo.downloader.ui.settings.AppLanguage
import com.alo.downloader.ui.theme.AloTheme
import com.alo.downloader.ui.viewer.ViewerScreen
import com.alo.downloader.ui.viewer.ViewerViewModel
import com.sun.management.OperatingSystemMXBean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Base64
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/** The viewer in a real window, used with a real mouse and keyboard. */
class ViewerTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val robot by lazy { Robot() }
    private lateinit var ffmpeg: String
    private lateinit var folder: File
    private lateinit var dirs: AppDirs
    private var window: ComposeWindow? = null

    @Before
    fun prepare() {
        val found = PythonTools.find()?.ffmpeg
        if (System.getenv("ALO_MEDIA_REQUIRED") != null) checkNotNull(found) { "No ffmpeg" }
        assumeTrue(found != null && !GraphicsEnvironment.isHeadless())
        ffmpeg = found!!.path
        folder = temp.newFolder("下载 😀")
        dirs = AppDirs(temp.newFolder("data"), temp.newFolder("cache"))
        Pictures(dirs, { DataModule.okHttp() }, SettingsRepository(DataModule.settings(dirs))).register(scope)
    }

    @After
    fun close() {
        onScreen { window?.dispose() }
        AppWindow.window = null
        AppLanguage.tag = ""
        scope.cancel()
    }

    private fun make(name: String, vararg arguments: String): File {
        val file = File(folder, name)
        val process = ProcessBuilder(listOf(ffmpeg, "-y", "-v", "error") + arguments + file.path).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "$name: $said" }
        return file
    }

    private fun <T> onScreen(work: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(work) }
        return result!!.getOrThrow()
    }

    private fun open(content: @Composable () -> Unit): ComposeWindow = onScreen {
        ComposeWindow().apply {
            setContent {
                CompositionLocalProvider(LocalUiPlatform provides DesktopUiPlatform(DesktopStrings())) { AloTheme { content() } }
            }
            setSize(1000, 700)
            setLocationRelativeTo(null)
            isAlwaysOnTop = true
            isVisible = true
            toFront()
            window = this
            AppWindow.window = this
        }
    }

    private fun picture(): BufferedImage {
        val area = onScreen { window!!.contentPane.run { Rectangle(locationOnScreen, size) } }
        return robot.createScreenCapture(area)
    }

    private fun shot(name: String): BufferedImage = picture().also { image ->
        val small = BufferedImage(image.width * 6 / 10, image.height * 6 / 10, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            drawImage(image, 0, 0, small.width, small.height, null)
            dispose()
        }
        println("SHOT $name " + Base64.getEncoder().encodeToString(ByteArrayOutputStream().also { ImageIO.write(small, "jpg", it) }.toByteArray()))
    }

    /** Part of the middle that looks different, 0 to 1. */
    private fun difference(a: BufferedImage, b: BufferedImage): Double {
        if (a.width != b.width || a.height != b.height) return 1.0
        var changed = 0
        var all = 0
        for (y in a.height / 5 until a.height * 7 / 10 step 3) for (x in a.width / 5 until a.width * 4 / 5 step 3) {
            val (p, q) = a.getRGB(x, y) to b.getRGB(x, y)
            all++
            if (listOf(0, 8, 16).any { abs((p shr it and 255) - (q shr it and 255)) > 24 }) changed++
        }
        return changed.toDouble() / all
    }

    private fun moves(): Boolean = picture().let { Thread.sleep(400); difference(it, picture()) > 0.005 }

    private fun colourful(): Boolean = picture().let { image ->
        val middle = (0 until 40).map { image.getRGB(image.width * (10 + it % 8 * 2) / 40 + 40, image.height * (30 + it) / 100) }
        middle.distinct().size > 5
    }

    private fun key(code: Int) {
        robot.keyPress(code)
        robot.keyRelease(code)
        robot.waitForIdle()
    }

    private fun mouse(x: Double, y: Double) {
        val at = onScreen { window!!.contentPane.run { Point(locationOnScreen.x + (width * x).toInt(), locationOnScreen.y + (height * y).toInt()) } }
        robot.mouseMove(at.x, at.y)
        robot.waitForIdle()
    }

    private fun click(times: Int = 1) = repeat(times) {
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        robot.delay(60)
    }

    private fun until(what: String, seconds: Int = 15, done: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!done()) {
            if (System.nanoTime() > end) {
                shot("failed")
                fail("Not within $seconds s: $what")
            }
            Thread.sleep(50)
        }
    }

    @Test
    fun mouseAndKeysDoWhatTheyShould() {
        val test = "testsrc2=s=1280x720:r=30:d=20"
        val files = listOf(
            make("照片.png", "-f", "lavfi", "-i", "mandelbrot=s=3000x2000", "-frames:v", "1"),
            make("视频.mp4", "-f", "lavfi", "-i", test, "-f", "lavfi", "-i", "sine=d=20", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac"),
            make("a.webm", "-f", "lavfi", "-i", test, "-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8"),
            File(folder, "歌.mp3").also {
                val cover = make("cover.jpg", "-f", "lavfi", "-i", "testsrc2=s=600x600", "-frames:v", "1")
                make(it.name, "-f", "lavfi", "-i", "sine=d=5", "-i", cover.path, "-map", "0:a", "-map", "1:v", "-c:v", "copy", "-disposition:v", "attached_pic")
                cover.delete()
            },
            File(folder, "坏.mp4").apply { writeBytes(ByteArray(100_000) { (it * 31 % 251).toByte() }) },
        )
        val database = DataModule.database(dirs)
        val first = runBlocking {
            database.taskDao().insert(DownloadTaskEntity(id = "a", url = "https://example.com", platform = "generic", optionsJson = "{}"))
            database.fileDao().insertAll(
                files.map { DownloadedFileEntity(taskId = "a", uri = it.toFileUri(), displayName = it.name, mimeType = FileNames.mimeType(it.name), sizeBytes = it.length(), platform = "generic") },
            )
            database.fileDao().forTask("a").minOf { it.id }
        }
        AppLanguage.tag = "zh-CN"
        var there by mutableStateOf(true)
        open { if (there) ViewerScreen(first, onBack = { there = false }, ViewerViewModel(database.fileDao())) }

        until("the picture shows") { colourful() }
        Thread.sleep(500)
        val whole = shot("picture")
        mouse(0.6, 0.4)
        repeat(6) { robot.mouseWheel(-1); robot.delay(40) }
        until("the wheel zooms") { difference(whole, picture()) > 0.1 }
        Thread.sleep(300)
        val near = shot("zoomed")
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        for (step in 1..10) mouse(0.6 - step * 0.02, 0.4)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        until("dragging moves it") { difference(near, picture()) > 0.1 }
        robot.delay(600)
        click(2)
        until("a double click brings it back") { difference(whole, picture()) < 0.02 }

        key(KeyEvent.VK_RIGHT)
        until("the video plays") { colourful() && moves() }
        shot("video")
        key(KeyEvent.VK_SPACE)
        Thread.sleep(400)
        assertTrue(!moves(), "still plays after the space bar")
        val paused = picture()
        key(KeyEvent.VK_RIGHT)
        until("the arrow jumps ahead") { difference(paused, picture()) > 0.005 }
        assertTrue(!moves(), "plays after a jump while paused")
        key(KeyEvent.VK_SPACE)
        until("plays again") { moves() }

        key(KeyEvent.VK_F)
        until("whole screen") { onScreen { window!!.placement } == WindowPlacement.Fullscreen && moves() }
        Thread.sleep(3500)
        shot("fullscreen")
        key(KeyEvent.VK_ESCAPE)
        until("back in the window") { onScreen { window!!.placement } == WindowPlacement.Floating }
        assertTrue(there)

        key(KeyEvent.VK_PAGE_DOWN)
        until("the second video plays") { Thread.sleep(600); colourful() && moves() }
        key(KeyEvent.VK_PAGE_DOWN)
        until("the cover shows") { Thread.sleep(600); colourful() }
        shot("song")
        key(KeyEvent.VK_PAGE_DOWN)
        Thread.sleep(2500)
        shot("broken")

        key(KeyEvent.VK_PAGE_UP)
        key(KeyEvent.VK_PAGE_UP)
        until("a video again") { colourful() && moves() }
        key(KeyEvent.VK_ESCAPE)
        until("closed") { !there }
        for (file in files) until("${file.name} can be deleted", 5) { file.delete() }
        database.close()
    }

    @Test
    fun twentyThumbnailsAtOnce() = runBlocking {
        val kinds = listOf(
            "mp4" to listOf("-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p"),
            "mkv" to listOf("-c:v", "libx265", "-preset", "ultrafast", "-x265-params", "log-level=none"),
            "webm" to listOf("-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8"),
            "mov" to listOf("-c:v", "libsvtav1", "-preset", "12"),
        )
        val files = (0 until 20).map { i ->
            val (ending, codec) = kinds[i % 4]
            make("影片 $i.$ending".replace("mov", "mp4"), "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30:d=2,hue=h=${i * 18}", *codec.toTypedArray())
        }
        val loader = SingletonImageLoader.get(PlatformContext.INSTANCE)
        suspend fun all() = files.map { file ->
            async(Dispatchers.Default) { loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(file.toFileUri()).size(224).build()) }
        }.awaitAll()
        val start = System.nanoTime()
        all().forEach { assertIs<SuccessResult>(it, (it as? ErrorResult)?.throwable.toString()) }
        val made = System.nanoTime()
        loader.memoryCache?.clear()
        all().forEach { assertIs<SuccessResult>(it) }
        println("THUMBNAILS 20 made in ${(made - start) / 1_000_000} ms, from the disk in ${(System.nanoTime() - made) / 1_000_000} ms")

        val broken = File(folder, "坏.mp4").apply { writeBytes(ByteArray(5000)) }
        assertIs<ErrorResult>(loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(broken.toFileUri()).build()))
        val avif = make("图.avif", "-f", "lavfi", "-i", "testsrc2=s=640x360", "-frames:v", "1", "-c:v", "libsvtav1")
        assertIs<SuccessResult>(loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(avif.toFileUri()).build()))
        val gif = make("动.gif", "-f", "lavfi", "-i", "testsrc2=s=320x180:d=1:r=10")
        assertIs<SuccessResult>(loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(gif.toFileUri()).build()))

        open {
            LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize()) {
                items(files) { AsyncImage(it.toFileUri(), null, Modifier.aspectRatio(1f).padding(4.dp), contentScale = ContentScale.Crop) }
            }
        }
        Thread.sleep(2500)
        shot("thumbnails")
        for (file in files) until("${file.name} can be deleted", 5) { file.delete() }
    }

    /** What drawing costs on top of decoding: ALO's own share and the whole computer. */
    @Test
    fun howBusyAFullHdVideoKeepsTheComputer() {
        val file = make(
            "1080p30.mp4", "-f", "lavfi", "-i", "testsrc2=s=1920x1080:r=30:d=12", "-f", "lavfi", "-i", "sine=d=12",
            "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac",
        )
        val database = DataModule.database(dirs)
        val id = runBlocking {
            database.taskDao().insert(DownloadTaskEntity(id = "b", url = "https://example.com", platform = "generic", optionsJson = "{}"))
            database.fileDao().insertAll(listOf(DownloadedFileEntity(taskId = "b", uri = file.toFileUri(), displayName = file.name, mimeType = "video/mp4", sizeBytes = 1, platform = "generic")))
            database.fileDao().forTask("b").single().id
        }
        val window = open { ViewerScreen(id, onBack = {}, ViewerViewModel(database.fileDao())) }
        until("plays") { colourful() }
        Thread.sleep(1000)
        val system = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
        for (full in listOf(false, true)) {
            if (full) key(KeyEvent.VK_F)
            Thread.sleep(1000)
            system.cpuLoad
            system.processCpuLoad
            Thread.sleep(3000)
            println("WINDOW 1080p30 ${if (full) "full screen" else "1000x700"} drawn by ${onScreen { window.renderApi }}: ALO ${(system.processCpuLoad * 100).toInt()} %, whole computer ${(system.cpuLoad * 100).toInt()} % of ${system.availableProcessors} cores")
        }
        key(KeyEvent.VK_F)
        until("back in the window") { onScreen { window.placement } == WindowPlacement.Floating }
        database.close()
    }
}
