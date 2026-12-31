package com.alo.downloader.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.alo.downloader.core.engine.EngineStage
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.DownloadOptionsCodec
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.util.FileNames
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.data.cookie.DesktopLoginBrowser
import com.alo.downloader.data.db.CommandTemplateEntity
import com.alo.downloader.data.db.DownloadTaskEntity
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.data.db.TemplateDao
import com.alo.downloader.data.settings.AppSettings
import com.alo.downloader.di.DaggerDesktopComponent
import com.alo.downloader.di.DesktopComponent
import com.alo.downloader.download.LiveStatus
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.ui.accounts.LoginWindowViewModel
import com.alo.downloader.ui.settings.AppLanguage
import com.alo.downloader.update.AppUpdater
import java.awt.Color
import java.awt.EventQueue
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentLinkedQueue
import javax.imageio.ImageIO
import javax.inject.Provider
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** The real app on an empty folder, without its window. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class AppUnderTest(val folder: File) {
    private val real = DaggerDesktopComponent.factory().create(AppDirs(File(folder, "data"), File(folder, "cache")))
    private val made: MutableList<ViewModel> = Collections.synchronizedList(mutableListOf())

    val app: DesktopComponent = object : DesktopComponent by real {
        override fun viewModels(): Map<Class<*>, Provider<ViewModel>> = real.viewModels().mapValues { (type, maker) ->
            Provider {
                // The real one would open the browser of the computer the test runs on.
                val model = if (type == LoginWindowViewModel::class.java) LoginWindowViewModel(noBrowser) else maker.get()
                model.also(made::add)
            }
        }
    }
    private val noBrowser = DesktopLoginBrowser(File(folder, "login"), File(folder, "hidden"), executable = { null }, proxy = { null })

    val links = MutableSharedFlow<String>(replay = 1)
    var route: String? by mutableStateOf(null)

    val settings: AppSettings get() = runBlocking { app.settings().current() }

    init {
        AppLanguage.open(File(folder, "data").apply { mkdirs() })
    }

    fun text(id: Int, vararg args: Any): String = app.ui().get(id, *args)

    /** The newest view model of this kind that a screen asked for. */
    inline fun <reified T : ViewModel> viewModel(): T = viewModels().filterIsInstance<T>().last()

    fun viewModels(): List<ViewModel> = made.toList()

    /** Something only the Dagger component holds. */
    inline fun <reified T : Any> single(): T = parts().firstNotNullOf { it as? T }

    fun parts(): Sequence<Any> = generateSequence(listOf<Any>(real)) { holders ->
        holders.flatMap { holder -> holder.javaClass.declaredFields.filter { it.type.name.startsWith("com.alo.downloader.di.Dagger") }.map { it.isAccessible = true; it.get(holder) } }
            .filterNot { it in holders }.ifEmpty { null }
    }.take(3).flatten().distinct().flatMap { holder ->
        holder.javaClass.declaredFields.asSequence().filter { Provider::class.java.isAssignableFrom(it.type) }.mapNotNull {
            it.isAccessible = true
            (it.get(holder) as? Provider<*>)?.get()
        }
    }

    fun run(width: Int = 1080, height: Int = 800, scale: Float = 1f, start: String? = null, block: SkikoComposeUiTest.() -> Unit) {
        route = null
        made.clear()
        val window = Window()
        Dispatchers.setMain(uiThread)
        runSkikoComposeUiTest(Size(width * scale, height * scale), Density(scale)) {
            setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides window, LocalViewModelStoreOwner provides window) {
                    AloContent(app, links, route, { route = null })
                }
            }
            settle(1)
            route = start
            settle()
            block()
        }
        window.viewModelStore.clear()
        Dispatchers.resetMain()
    }

    private class Window : LifecycleOwner, ViewModelStoreOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val viewModelStore = ViewModelStore()
    }

    fun fillLibrary() = runBlocking {
        val now = 1_767_000_000_000
        val saved = File(folder, "Downloads/ALO").apply { mkdirs() }
        fun task(id: String, title: String?, url: String, platform: Platform, status: DownloadStatus, at: Int) = DownloadTaskEntity(
            id = id, title = title, url = url, platform = platform.id, status = status, optionsJson = DownloadOptionsCodec.encode(DownloadOptions()),
            createdAt = now - at * 60_000L, finishedAt = if (status.isFinished) now - at * 60_000L else null,
        )
        app.taskDao().insertAll(
            listOf(
                task("queued", null, "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf", Platform.YOUTUBE, DownloadStatus.QUEUED, 1),
                task("scheduled", "深夜食堂 第三季 全集", "https://www.youtube.com/watch?v=1", Platform.YOUTUBE, DownloadStatus.SCHEDULED, 2).copy(scheduledAt = now + 86_400_000),
                task("preparing", "Threads 上的一条帖子", "https://www.threads.net/@a/post/1", Platform.THREADS, DownloadStatus.PREPARING, 3).copy(engine = "gallery-dl"),
                task("running", "【4K】吉隆坡夜景航拍：双子塔、茨厂街与独立广场，一段很长很长的标题用来检查两行之后会不会被切断，以及卡片的高度是不是合适", "https://www.youtube.com/watch?v=2", Platform.YOUTUBE, DownloadStatus.RUNNING, 4)
                    .copy(engine = "yt-dlp", progress = 42f, speed = "8.4 MB/s", etaSeconds = 73, filesDone = 3),
                task("paused", "Weekend photos", "https://www.instagram.com/p/abc/", Platform.INSTAGRAM, DownloadStatus.PAUSED, 5).copy(errorReason = FailureReason.RATE_LIMITED),
                task("paused2", "Second paused download", "https://x.com/a/status/1", Platform.X, DownloadStatus.PAUSED, 6),
                task("login", "Private story", "https://www.instagram.com/stories/abc/1", Platform.INSTAGRAM, DownloadStatus.FAILED, 7).copy(
                    engine = "gallery-dl", errorReason = FailureReason.LOGIN_REQUIRED, attempts = "gallery-dl ✗ → yt-dlp ✗",
                    errorMessage = "HTTP redirect to login page (https://www.instagram.com/accounts/login/)",
                    errorLog = (1..40).joinToString("\n") { "[gallery-dl][debug] line $it of the log, long enough to be wider than a small window" },
                ),
                task("nothing", null, "https://example.com/some/article", Platform.GENERIC, DownloadStatus.FAILED, 8)
                    .copy(errorReason = FailureReason.NO_MEDIA, errorMessage = "Unsupported URL: https://example.com/some/article"),
                task("canceled", "Canceled one", "https://www.tiktok.com/@a/video/1", Platform.TIKTOK, DownloadStatus.CANCELED, 9),
            ),
        )
        val done = listOf(
            Triple("森林的骨姑 MV", Platform.YOUTUBE, listOf("森林的骨姑.mp4")),
            Triple("Weekend in Penang", Platform.INSTAGRAM, List(8) { "penang-${it + 1}.jpg" }),
            Triple("五月天 演唱会现场录音", Platform.BILIBILI, listOf("五月天.mp3")),
            Triple("A photo from X", Platform.X, listOf("photo.png")),
            Triple("Facebook reel", Platform.FACEBOOK, listOf("reel.mp4")),
            Triple("小红书 · 咖啡店合集", Platform.fromId("xiaohongshu"), List(3) { "咖啡店 ${it + 1}.jpg" }),
        )
        done.forEachIndexed { index, (title, platform, names) ->
            val id = "done$index"
            app.taskDao().insert(task(id, title, "https://${platform.domains.firstOrNull() ?: "example.com"}/$index", platform, DownloadStatus.COMPLETED, 20 + index))
            app.fileDao().insertAll(
                names.mapIndexed { n, name ->
                    val file = File(saved, name)
                    val mime = FileNames.mimeType(name)
                    if (mime.startsWith("image/")) picture(file, index * 60 + n * 25) else file.writeBytes(ByteArray(2048))
                    DownloadedFileEntity(taskId = id, uri = file.toFileUri(), displayName = name, mimeType = mime, sizeBytes = file.length(), platform = platform.id, location = "C:\\Users\\陈伟\\Downloads\\ALO\\${platform.folderName}")
                },
            )
        }
        single<LiveStatus>().set("preparing", LiveStatus.Entry(EngineStage.SOLVING_CHALLENGES, "[youtube] dQw4w9WgXcQ: Downloading player 1234abcd-main and solving its challenge"))
        single<TemplateDao>().upsert(CommandTemplateEntity(name = "720p + 章节", engine = "yt-dlp", arguments = "-f \"bv*[height<=720]+ba\" --embed-chapters --sub-langs zh.*,en.* --convert-subs srt"))
        single<TemplateDao>().upsert(CommandTemplateEntity(name = "Originals only", engine = "gallery-dl", arguments = "-o original=true"))
    }

    val updater: AppUpdater get() = single()

    companion object {
        /** Puts [value] into the private flow behind a screen, for states that need a website or an account. */
        @Suppress("UNCHECKED_CAST")
        fun put(owner: Any, field: String, value: Any) {
            val flow = owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(owner) as MutableStateFlow<Any>
            flow.value = value
        }

        fun picture(file: File, hue: Int) {
            val image = BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply {
                paint = GradientPaint(0f, 0f, Color.getHSBColor(hue / 360f, 0.6f, 0.9f), 640f, 480f, Color.getHSBColor((hue + 60) / 360f, 0.7f, 0.5f))
                fillRect(0, 0, 640, 480)
                color = Color(255, 255, 255, 160)
                fillOval(380, 60, 140, 140)
                dispose()
            }
            ImageIO.write(image, file.extension, file)
        }
    }
}

/** What comes from other threads waits for [settle]: as in the real app, only one thread changes what a screen shows. */
private val uiThread = object : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()
    private val test = Thread.currentThread()

    override fun isDispatchNeeded(context: CoroutineContext) = Thread.currentThread() !== test && !EventQueue.isDispatchThread()
    override fun dispatch(context: CoroutineContext, block: Runnable) { waiting += block }
    fun runWaiting() { while (true) (waiting.poll() ?: return).run() }
}

/** Gives the database, the settings file and the picture loader time to answer. */
@OptIn(ExperimentalTestApi::class)
fun SkikoComposeUiTest.settle(rounds: Int = 6) = repeat(rounds) {
    runOnUiThread { uiThread.runWaiting() }
    waitForIdle()
    Thread.sleep(40)
    mainClock.advanceTimeBy(200)
}
