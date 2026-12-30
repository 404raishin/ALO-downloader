package com.alo.downloader

import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.data.cookie.CookieSource
import com.alo.downloader.data.cookie.CookieVault
import com.alo.downloader.download.OutputStorage
import com.alo.downloader.download.StoredFile
import com.alo.downloader.platform.AppDirs
import com.alo.downloader.platform.AppStrings
import com.alo.downloader.platform.SaveFolders
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class WindowsStorageTest {
    @get:Rule val folder = TemporaryFolder()
    private val dirs by lazy { AppDirs(File(folder.root, "data"), File(folder.root, "cache")) }
    private val names = object : AppStrings {
        override fun get(id: Int, vararg args: Any) = (listOf(RNames.strings.getValue(id)) + args).joinToString(" ")
        override fun plural(id: Int, count: Int, vararg args: Any) = "$count"
    }
    private val storage by lazy { OutputStorage(dirs, SaveFolders(), names) }

    private fun publish(folder: File, vararg paths: String, onStored: suspend (StoredFile) -> Unit = {}) = runBlocking {
        val work = storage.workDir("task")
        val files = paths.map { File(work, it).apply { parentFile.mkdirs(); writeText(it) } }
        storage.publish(files, Platform.INSTAGRAM, perPlatform = true, treeUri = folder.toFileUri(), workDir = work, onStored = onStored)
    }

    @Test
    fun `saves into the chosen folder and finds the files again`() {
        val chosen = folder.newFolder("我的 视频 & 100%")
        val (first, second) = publish(chosen, "clip.mp4", "Album 1/图.jpg")
        assertEquals(File(chosen, "Instagram").path, first.location)
        assertEquals("video/mp4", first.mimeType)
        assertTrue(File(chosen, "Instagram/Album 1/图.jpg").isFile)
        assertEquals("clip (1).mp4", publish(chosen, "clip.mp4").single().displayName)
        assertTrue(storage.exists(second.uri))
        assertTrue(storage.delete(second.uri))
        assertFalse(storage.exists(second.uri))
        assertFalse(storage.exists("content://media/1"))
    }

    @Test
    fun `says that the chosen folder is gone`() {
        val gone = File(folder.root, "usb")
        assertEquals("storage_folder_gone", assertThrows(IOException::class.java) { publish(gone, "clip.mp4") }.message)
        val blocked = folder.newFolder("blocked").also { File(it, "Instagram").writeText("a file") }
        assertEquals("storage_cannot_create_folder Instagram", assertThrows(IOException::class.java) { publish(blocked, "clip.mp4") }.message)
    }

    @Test
    fun `keeps logins over a restart, sealed by Windows`() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val cookie = CookieEntry(".instagram.com", true, "/", true, 0, "sessionid", "very-secret")
        CookieVault(dirs).apply {
            put(Platform.INSTAGRAM, listOf(cookie), CookieSource.WEB_LOGIN)
            markExpired(Platform.INSTAGRAM)
            putSecret("telegram", "hash")
        }
        val vault = CookieVault(dirs)
        val stored = vault.get(Platform.INSTAGRAM)!!
        assertEquals("very-secret", stored.cookies.single().value)
        assertTrue(stored.expired && stored.source == CookieSource.WEB_LOGIN && stored.savedAt > 0)
        assertEquals("hash", vault.getSecret("telegram"))
        vault.clear(Platform.INSTAGRAM)
        assertNull(CookieVault(dirs).get(Platform.INSTAGRAM))
        assertTrue(dirs.data.walk().filter { it.isFile }.none { "secret" in it.readText(Charsets.ISO_8859_1) })
    }
}
