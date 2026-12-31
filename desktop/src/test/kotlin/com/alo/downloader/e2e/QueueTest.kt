package com.alo.downloader.e2e

import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.host.windows.Connection
import com.alo.downloader.net.NetworkState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QueueTest : EndToEnd() {
    private fun slow(name: String, seconds: Int = 3) = web.file("${web.SITE}/$name.mp4", bigClip(300_000 * seconds), bytesPerSecond = 300_000)

    @Test
    fun `several links run at once, but not more than allowed`(): Unit = runBlocking {
        val text = "看这些 " + (1..5).joinToString(" and\n") { slow("v$it", seconds = 2) }
        val ids = app.downloadManager().enqueueText(text)
        assertEquals(5, ids.size)
        ids.forEach { finished(it) }
        assertEquals(2, web.most.get())
        assertEquals(5, saved().size)
        web.most.set(0)
        set(SettingKeys.maxConcurrent, 4)
        queue(*(1..4).map { slow("w$it", seconds = 3) }.toTypedArray()).forEach { finished(it) }
        assertEquals(4, web.most.get())
    }

    @Test
    fun `pause keeps what is there and resume goes on from it`(): Unit = runBlocking {
        val id = queue(slow("pause", seconds = 5)).single()
        until("some of it is here") { partial(id) > 200_000 && task(id).progress > 0 }
        app.downloadManager().pause(id)
        assertEquals(DownloadStatus.PAUSED, task(id).status)
        delay(1500)
        val kept = partial(id)
        delay(1500)
        assertEquals("still downloading", kept, partial(id))
        app.downloadManager().resume(id)
        finished(id)
        val ranges = web.asked("${web.SITE}/pause.mp4").mapNotNull { it.headers["range"] }
        assertTrue("$ranges", ranges.any { it != "bytes=0-" })
        assertEquals(1, saved().size)
    }

    private fun partial(id: String) = File(Shared.data, "work/$id").walk().filter { it.isFile && ".mp4" in it.name }.sumOf { it.length() }

    @Test
    fun `cancel drops it, retry starts over`(): Unit = runBlocking {
        val id = queue(slow("cancel")).single()
        until("some of it is here") { partial(id) > 100_000 }
        app.downloadManager().cancel(id)
        assertEquals(DownloadStatus.CANCELED, task(id).status)
        assertFalse(File(Shared.data, "work/$id").exists())
        delay(1000)
        assertEquals(DownloadStatus.CANCELED, task(id).status)
        app.downloadManager().retry(id)
        finished(id)
        assertEquals(1, saved().size)
    }

    @Test
    fun `deleting a running download stops it`(): Unit = runBlocking {
        val id = queue(slow("gone", seconds = 6)).single()
        until("some of it is here") { partial(id) > 100_000 }
        app.downloadManager().delete(id, deleteFiles = true)
        assertFalse(File(Shared.data, "work/$id").exists())
        delay(1500)
        assertFalse(File(Shared.data, "work/$id").exists())
        assertEquals(emptyList<String>(), saved())
    }

    @Test
    fun `a start time is kept`(): Unit = runBlocking {
        val url = web.file("${web.SITE}/later.mp4", Shared.clip)
        val at = System.currentTimeMillis() + 5_000
        val id = app.downloadManager().enqueue(listOf(DownloadManager.Request(url, scheduledAt = at))).single()
        assertEquals(DownloadStatus.SCHEDULED, task(id).status)
        delay(3000)
        assertEquals(DownloadStatus.SCHEDULED, task(id).status)
        assertTrue(web.asked("${web.SITE}/later.mp4").isEmpty())
        val done = finished(id)
        assertTrue("started ${done.startedAt!! - at} ms after its time", done.startedAt!! - at in 0..3000)
    }

    @Test
    fun `with Wi-Fi only nothing starts on a connection that costs money`(): Unit = runBlocking {
        set(SettingKeys.wifiOnly, true)
        sayMetered(true)
        try {
            val id = queue(web.file("${web.SITE}/paid.mp4", Shared.clip)).single()
            delay(4000)
            assertEquals(DownloadStatus.QUEUED, task(id).status)
            assertTrue(web.asked("${web.SITE}/paid.mp4").isEmpty())
            sayMetered(null)
            // Looked at every 20 s; the switch in the settings must not need it.
            finished(id, seconds = 40)
        } finally {
            sayMetered(null)
        }
    }

    /** What Windows said last, for good; null asks Windows again. */
    private fun sayMetered(metered: Boolean?) {
        val executor = field(app.downloadManager(), "executor")
        val network = field(executor, "network") as NetworkState
        val clazz = NetworkState::class.java
        clazz.getDeclaredField("last").apply { isAccessible = true }.set(network, Connection(online = true, metered = metered == true))
        clazz.getDeclaredField("asked").apply { isAccessible = true }
            .setLong(network, if (metered == null) 0 else System.nanoTime() + 3_600_000_000_000)
    }

    private fun field(of: Any, name: String): Any = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of)
}
