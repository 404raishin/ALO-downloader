package com.alo.downloader.e2e

import com.alo.downloader.R
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.host.windows.Folders
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Where finished files go. */
class SavingTest : EndToEnd() {
    @Test
    fun `without a choice they go to Downloads, ALO`(): Unit = runBlocking {
        set(SettingKeys.customTreeUri, null)
        val done = download(web.file("${web.SITE}/森林 1.mp4", Shared.clip).replace(" ", "%20"))
        val file = files(done.id).single()
        assertEquals(File(Folders.downloads(), "ALO\\Other"), file.file.parentFile)
        assertTrue(file.displayName, file.displayName.startsWith("森林 1"))
        assertTrue(file.file.length() > 1000 && file.sizeBytes == file.file.length())
        assertEquals("video/mp4", file.mimeType)
        val entry = app.taskDao().observeCompleted().first().single()
        assertEquals(done.id, entry.task.id)
        assertEquals(listOf(file.uri), entry.files.map { it.uri })
        assertFalse("work files left", File(Shared.data, "work/${done.id}").exists())
    }

    @Test
    fun `a chosen folder, with and without one per site, on another drive`(): Unit = runBlocking {
        download(web.file("${web.SITE}/a.mp4", Shared.clip))
        set(SettingKeys.perPlatformFolders, false)
        download(web.file("${web.SITE}/b.mp4", Shared.clip))
        val (inside, top) = saved().partition { it.startsWith("Other/a") }
        assertEquals("${saved()}", 1 to 1, inside.size to top.size)
        val other = File("${System.getenv("ALO_TEST_OTHER_DRIVE") ?: return@runBlocking}/ALO 测试 100%")
        try {
            other.mkdirs()
            set(SettingKeys.customTreeUri, other.toFileUri())
            val done = download(web.file("${web.SITE}/c.mp4", Shared.clip))
            assertEquals(other, files(done.id).single().file.parentFile)
            assertTrue(files(done.id).single().file.length() > 1000)
        } finally {
            other.deleteRecursively()
        }
    }

    @Test
    fun `a folder that went away is said, and a retry works once it is back`(): Unit = runBlocking {
        val id = queue(web.file("${web.SITE}/slow.mp4", bigClip(900_000), bytesPerSecond = 300_000)).single()
        until("it runs") { task(id).status == DownloadStatus.RUNNING && web.asked("${web.SITE}/slow.mp4").isNotEmpty() }
        assertTrue(folder.deleteRecursively())
        val failed = finished(id, DownloadStatus.FAILED)
        assertEquals(FailureReason.STORAGE, failed.errorReason)
        assertEquals(app.ui().get(R.string.storage_folder_gone), failed.errorMessage)
        assertFalse(folder.exists())
        folder.mkdirs()
        app.downloadManager().retry(id)
        finished(id)
        assertEquals(1, saved().size)
    }

    @Test
    fun `a folder ALO may not write to is said`(): Unit = runBlocking {
        web.run("icacls", folder.path, "/deny", "*S-1-1-0:(OI)(CI)(W)")
        val id = try {
            val id = queue(web.file("${web.SITE}/a.mp4", Shared.clip)).single()
            assertEquals(FailureReason.STORAGE, finished(id, DownloadStatus.FAILED).errorReason)
            println(task(id).errorMessage)
            id
        } finally {
            web.run("icacls", folder.path, "/remove:d", "*S-1-1-0")
        }
        app.downloadManager().retry(id)
        finished(id)
        assertEquals(1, saved().size)
    }

    @Test
    fun `the same link is downloaded once, and again when asked to`(): Unit = runBlocking {
        val url = web.file("${web.SITE}/once.mp4", Shared.clip)
        val first = download(url)
        assertFalse(first.alreadyDownloaded)
        assertTrue(download(url).alreadyDownloaded)
        assertEquals(1, saved().size)
        app.downloadManager().retry(first.id)
        until("the second copy") { saved().size == 2 && task(first.id).status == DownloadStatus.COMPLETED }
        assertFalse(task(first.id).alreadyDownloaded)
        assertEquals(2, files(first.id).size)
        files(first.id).forEach { assertTrue(it.file.length() > 1000) }
        assertEquals(0, app.downloadManager().delete(first.id, deleteFiles = true))
        assertEquals(emptyList<String>(), saved())
    }

    @Test
    fun `deleting an entry keeps the file unless asked`(): Unit = runBlocking {
        val done = download(web.file("${web.SITE}/keep.mp4", Shared.clip))
        app.downloadManager().delete(done.id, deleteFiles = false)
        assertEquals(1, saved().size)
        assertEquals(emptyList<String>(), app.taskDao().allIds())
    }
}
