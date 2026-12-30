package com.alo.downloader.e2e

import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.di.DaggerDesktopComponent
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.platform.AppDirs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** An ALO in a process of its own that queues links and is then killed. ALO_KILL has a line for the data folder, the save folder, the delay until the start or -, and each link. */
object AloToKill {
    @JvmStatic
    fun main(none: Array<String>): Unit = runBlocking {
        // Not as arguments: java.exe cannot take 陈.
        val args = System.getenv("ALO_KILL").lines()
        val app = DaggerDesktopComponent.factory().create(AppDirs(File(args[0]), File(args[0], "cache")))
        app.settings().set(SettingKeys.customTreeUri, File(args[1]).toFileUri())
        app.settings().set(SettingKeys.autoUpdateEngines, false)
        val at = args[2].toLongOrNull()?.let { System.currentTimeMillis() + it }
        val ids = app.downloadManager().enqueue(args.drop(3).map { DownloadManager.Request(it, scheduledAt = at) })
        println("queued $ids")
        while (true) {
            println("status " + app.taskDao().observeAllWithFiles().first().map { it.task.status })
            delay(200)
        }
    }
}

class RestartTest : EndToEnd() {
    private val own get() = File(folder, "data")

    private fun startAlo(vararg args: String): Process =
        ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), AloToKill::class.java.name)
            .apply { environment()["ALO_KILL"] = (listOf(own.path, folder.path) + args).joinToString("\n") }
            .redirectErrorStream(true).redirectOutput(File(Shared.media, "killed.log")).start()

    private fun log() = File(Shared.media, "killed.log").readText()

    /** What Windows does when ALO crashes: nothing of it is asked first. */
    private fun kill(alo: Process): List<ProcessHandle> {
        val children = alo.descendants().toList()
        alo.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
        val end = System.currentTimeMillis() + 10_000
        while (children.any { it.isAlive } && System.currentTimeMillis() < end) Thread.sleep(100)
        return children.filter { it.isAlive }
    }

    @Test
    fun `after a crash the history is there and the download goes on`(): Unit = runBlocking {
        val done = web.file("${web.SITE}/done.mp4", Shared.clip)
        val slow = web.file("${web.SITE}/slow.mp4", bigClip(3_000_000), bytesPerSecond = 300_000)
        val alo = startAlo("-", done, slow)
        until("one is done and one runs, ${log()}", seconds = 60) { "COMPLETED" in log() && web.asked("${web.SITE}/slow.mp4").isNotEmpty() }
        delay(3000)
        assertEquals("processes left", emptyList<ProcessHandle>(), kill(alo))

        val again = DaggerDesktopComponent.factory().create(AppDirs(own, File(own, "cache")))
        val before = again.taskDao().observeAllWithFiles().first()
        assertEquals(2, before.size)
        assertEquals(1, before.single { it.task.status == DownloadStatus.COMPLETED }.files.size)
        again.downloadManager().recoverOnStart()
        until("it is finished", seconds = 60) { again.taskDao().observeCompleted().first().size == 2 }
        assertTrue(web.asked("${web.SITE}/slow.mp4").any { it.headers["range"]?.startsWith("bytes=0-") == false })
        assertEquals(2, folder.walk().filter { it.parentFile.name == "Other" }.count())
    }

    @Test
    fun `a start time that is still to come after a restart`() = scheduled(startIn = 12_000, closedUntilThen = false)

    @Test
    fun `a start time that passed while ALO was closed`() = scheduled(startIn = 5_000, closedUntilThen = true)

    private fun scheduled(startIn: Long, closedUntilThen: Boolean): Unit = runBlocking {
        val url = web.file("${web.SITE}/scheduled.mp4", Shared.clip)
        val alo = startAlo("$startIn", url)
        until("it waits", seconds = 60) { "SCHEDULED" in log() }
        assertEquals(emptyList<ProcessHandle>(), kill(alo))
        assertTrue(web.asked("${web.SITE}/scheduled.mp4").isEmpty())
        val again = DaggerDesktopComponent.factory().create(AppDirs(own, File(own, "cache")))
        val at = again.taskDao().observeAllWithFiles().first().single().task.scheduledAt!!
        if (closedUntilThen) delay((at - System.currentTimeMillis()).coerceAtLeast(0) + 1000)
        val opened = System.currentTimeMillis()
        assertEquals(closedUntilThen, opened > at)
        again.downloadManager().recoverOnStart()
        until("it is done", seconds = 60) { again.taskDao().observeCompleted().first().isNotEmpty() }
        val started = again.taskDao().observeCompleted().first().single().task.startedAt!!
        assertTrue("${started - at}", started - maxOf(at, opened) in 0..4000)
    }
}
