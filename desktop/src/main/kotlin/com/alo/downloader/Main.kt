package com.alo.downloader

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.di.DaggerDesktopComponent
import com.alo.downloader.di.DesktopComponent
import com.alo.downloader.host.AppLog
import com.alo.downloader.host.windows.Folders
import com.alo.downloader.host.windows.Look
import com.alo.downloader.host.windows.SingleInstance
import com.alo.downloader.host.windows.UpdateInstaller
import com.alo.downloader.host.windows.startLink
import com.alo.downloader.host.windows.windowHandle
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.AppWindow
import com.alo.downloader.ui.AloContent
import com.alo.downloader.ui.navigation.Routes
import com.alo.downloader.ui.settings.AppLanguage
import com.alo.downloader.update.WindowsPackages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Dimension
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.system.exitProcess

fun main(arguments: Array<String>) {
    // Java ignores Windows' proxy settings unless told.
    System.setProperty("java.net.useSystemProxies", "true")
    val data = Folders.appData()
    val dirs = AppDirs(data, File(data, "cache"))
    // Replayed, because the first link comes before the window.
    val links = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 16)
    val log = File(data, "logs/alo.log")
    val instance = try {
        SingleInstance.claim(data, arguments.toList()) { later ->
            AppWindow.show()
            startLink(later)?.let(links::tryEmit)
        } ?: exitProcess(0)
    } catch (e: IOException) {
        AppLog.open(log)
        AppLog.write('E', "Main", "Could not start", e)
        exitProcess(1)
    }
    AppLog.open(log)
    clearUnpackedLibraries()
    Thread.setDefaultUncaughtExceptionHandler { t, e -> AppLog.write('E', "Main", "Uncaught in ${t.name}", e) }
    AppLanguage.open(data)
    startLink(arguments.toList())?.let(links::tryEmit)
    installUpdateForTest(arguments)

    val app = DaggerDesktopComponent.factory().create(dirs)
    startWork(app)
    AppWindow.quit = { quit(app, instance) }
    runWindow(app, links)
}

/** SQLite and TDLib unpack their Windows library at each start and cannot delete it at the end, up to 35 MB. The ones in use stay. */
private fun clearUnpackedLibraries() {
    val left = Regex("""androidx_sqliteJni\d+\.tmp|windows-x64\d+""")
    File(System.getProperty("java.io.tmpdir")).listFiles { file -> left.matches(file.name) }?.forEach { it.deleteRecursively() }
}

private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** What the phone's AloApp does at start. */
private fun startWork(app: DesktopComponent) {
    app.pictures().register(background)
    background.launch { app.downloadManager().recoverOnStart() }
    // Starts Python early, so the first download does not wait for it.
    background.launch { app.ytDlp().ensureReady() }
    app.telegram().warmUp()
    background.launch {
        val settings = app.settings().current()
        app.updates().checkApp(settings.checkAppUpdates)
        app.updates().checkEngines(settings.autoUpdateEngines)
    }
}

/** Returns at once: the caller may be the thread that a login just being read needs to finish. */
private fun quit(app: DesktopComponent, instance: SingleInstance) {
    instance.stopAnswering()
    background.launch {
        // Shorter than a new start waits for this one to be gone.
        withTimeoutOrNull(8_000) {
            app.hiddenBrowser().stop()
            app.loginWindow().close()
        }
        exitProcess(0)
    }
}

private fun runWindow(app: DesktopComponent, links: MutableSharedFlow<String>) {
    var visible by mutableStateOf(true)
    var route by mutableStateOf<String?>(null)
    AppWindow.reopen = { visible = true }
    application(exitProcessOnExit = true) {
        val state = rememberWindowState(size = DpSize(1080.dp, 800.dp), position = WindowPosition(Alignment.Center))
        LaunchedEffect(AppLanguage.tag) {
            val ui = app.ui()
            val image = checkNotNull(DesktopComponent::class.java.getResource("/alo/drawable/alo_logo.png")).let(ImageIO::read)
            AppWindow.openTray(image, listOf(ui.get(R.string.tray_open) to AppWindow::show, ui.get(R.string.tray_quit) to { AppWindow.quit() }))
        }
        LaunchedEffect(Unit) {
            AppWindow.clicked.collect { key -> route = if (key == AppWindow.APP_UPDATE) Routes.ABOUT else Routes.HOME }
        }
        Window(
            onCloseRequest = {
                background.launch {
                    if (app.loginWindow().isOpen) return@launch app.loginWindow().bringToFront()
                    // Closing the window must not stop a download the user is waiting for, now or at its start time.
                    val waiting = app.taskDao().withStatus(listOf(DownloadStatus.SCHEDULED))
                    if (waiting.isEmpty() && app.taskDao().pendingCount() == 0) AppWindow.quit()
                    visible = false
                    AppWindow.message("still-running", app.ui().get(R.string.still_running_title), app.ui().get(R.string.still_running))
                }
            },
            state = state,
            visible = visible,
            title = "ALO",
            icon = painterResource(R.drawable.alo_logo),
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(400, 560)
                AppWindow.window = window
            }
            AloContent(app, links, route, { route = null }) { dark -> windowHandle(window)?.let { Look.darkTitleBar(it, dark) } }
        }
    }
}

/** Only for tools/test-installer.py: the update as the Install button starts it. */
private fun installUpdateForTest(arguments: Array<String>) {
    val update = arguments.firstOrNull { it.startsWith("--test-update=") }?.substringAfter('=') ?: return
    thread {
        Thread.sleep(8000)
        UpdateInstaller.start(File(update), WindowsPackages.program!!)
        exitProcess(0)
    }
}
