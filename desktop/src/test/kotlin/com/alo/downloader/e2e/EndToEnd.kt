package com.alo.downloader.e2e

import androidx.datastore.preferences.core.Preferences
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.data.db.DownloadTaskEntity
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.di.DaggerDesktopComponent
import com.alo.downloader.di.DesktopComponent
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.host.python.PythonTools
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.fileAt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TestName
import org.junit.rules.Timeout
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/**
 * The whole app without its window: the real component, Python, ffmpeg and Edge. One ALO serves all
 * these tests, as on a PC. Only where ALO_E2E is set (desktop.yml), because [TestInternet] changes
 * the computer it runs on.
 */
abstract class EndToEnd {
    @get:Rule val name = TestName()
    @get:Rule val noHang: Timeout = Timeout.seconds(240)
    protected val web = TestInternet
    val app: DesktopComponent get() = Shared.app
    protected val folder: File get() = File(Shared.root, "下载 & ${name.methodName.take(30).trim()}")

    @Before
    fun clean() {
        assumeTrue(System.getenv("ALO_E2E") == "1")
        println("== ${javaClass.simpleName}: ${name.methodName}")
        runBlocking {
            Shared.app
            web.clear()
            resetSettings()
            // What an earlier test downloaded is new again.
            File(Shared.data, "archive").deleteRecursively()
            app.taskDao().allIds().forEach { app.downloadManager().delete(it, deleteFiles = true) }
            folder.mkdirs()
            set(SettingKeys.customTreeUri, folder.toFileUri())
        }
    }

    @After
    fun leaveNothing() {
        if (System.getenv("ALO_E2E") == "1") folder.deleteRecursively()
    }

    protected suspend fun <T> set(key: Preferences.Key<T>, value: T?) = app.settings().set(key, value)

    private suspend fun resetSettings() {
        SettingKeys::class.java.declaredMethods.filter { it.parameterCount == 0 && it.returnType == Preferences.Key::class.java }.forEach {
            @Suppress("UNCHECKED_CAST")
            set(it.invoke(SettingKeys) as Preferences.Key<Any>, null)
        }
        // Tests of it switch it on: otherwise every wanted failure would ask for new engines.
        set(SettingKeys.autoUpdateEngines, false)
        set(SettingKeys.requestSleepSeconds, 0.0)
    }

    protected suspend fun queue(vararg urls: String): List<String> = app.downloadManager().enqueue(urls.map { DownloadManager.Request(it) })

    protected suspend fun task(id: String): DownloadTaskEntity = checkNotNull(app.taskDao().get(id)) { "no task $id" }

    protected suspend fun files(id: String): List<DownloadedFileEntity> = app.fileDao().forTask(id)

    protected val DownloadedFileEntity.file: File get() = checkNotNull(fileAt(uri)) { uri }

    /** Waits for the end of [id], which must be [wanted]. */
    protected suspend fun finished(id: String, wanted: DownloadStatus = DownloadStatus.COMPLETED, seconds: Int = 90): DownloadTaskEntity {
        withTimeoutOrNull(seconds * 1000L) { while (!task(id).status.isFinished) delay(100) }
        return task(id).also { assertTrue("wanted $wanted, got ${it.describe()}", it.status == wanted) }
    }

    protected suspend fun download(url: String): DownloadTaskEntity = finished(queue(url).single())

    protected suspend fun until(what: String, seconds: Int = 30, condition: suspend () -> Boolean) {
        withTimeoutOrNull(seconds * 1000L) { while (!condition()) delay(50); true }
            ?: throw AssertionError("never happened: $what; tasks: ${app.taskDao().observeAllWithFiles().first().map { it.task.describe() }}")
    }

    protected fun DownloadTaskEntity.describe() = "$status $url $errorReason $errorMessage [$attempts]\n$errorLog"

    /** Everything saved below the chosen folder. */
    protected fun saved(): List<String> =
        folder.walk().filter { it.isFile }.map { it.relativeTo(folder).invariantSeparatorsPath }.sorted().toList()

    inline fun <reified T : Any> screen(): T = app.viewModels().getValue(T::class.java).get() as T

    /** `codec_name=…`, `width=…`, `TAG:title=…` of a finished file. */
    protected fun probe(file: File): List<String> {
        val copy = file.copyTo(File(Shared.media, "probe." + file.extension), overwrite = true)
        return web.run(Shared.tool("ffprobe"), "-v", "error", "-show_streams", "-show_format", copy.path).lines()
    }

    object Shared {
        /** The folder of a Windows user called 陈, which an English Windows cannot spell in its old code page. */
        val root: File = File(System.getProperty("java.io.tmpdir"), "alo-e2e/陈 😀").apply { deleteRecursively(); mkdirs() }
        val media = File(root.parentFile, "media").apply { mkdirs() }
        val data = File(root, "AppData/ALO")
        private val tools = checkNotNull(PythonTools.find()) { "no bundle" }

        fun tool(name: String): String = File(checkNotNull(tools.ffmpeg).parentFile, "$name.exe").path

        val app: DesktopComponent by lazy {
            TestInternet.start(File(root.parentFile, "certificates"))
            DaggerDesktopComponent.factory().create(AppDirs(data, File(data, "cache")))
        }

        val clip: ByteArray by lazy {
            val file = File(media, "clip.mp4")
            TestInternet.run(
                tool("ffmpeg"), "-y", "-f", "lavfi", "-i", "testsrc=size=640x360:duration=2", "-f", "lavfi", "-i", "sine=duration=2",
                "-c:v", "mpeg4", "-c:a", "aac", file.path,
            )
            file.readBytes()
        }

        fun picture(width: Int, height: Int, name: String = "png"): ByteArray {
            val file = File(media, "picture-${width}x$height.$name")
            if (!file.exists()) TestInternet.run(tool("ffmpeg"), "-y", "-f", "lavfi", "-i", "testsrc=size=${width}x$height", "-frames:v", "1", "-update", "1", file.path)
            return file.readBytes()
        }
    }

    /** A video of [size] bytes that plays: the rest is an empty MP4 box. */
    protected fun bigClip(size: Int): ByteArray {
        val rest = size - Shared.clip.size
        val out = ByteArrayOutputStream(size)
        out.write(Shared.clip)
        DataOutputStream(out).apply { writeInt(rest); writeBytes("free"); write(ByteArray(rest - 8)) }
        return out.toByteArray()
    }
}
