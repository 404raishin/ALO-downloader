package com.alo.downloader

import com.alo.downloader.core.model.Platform
import com.alo.downloader.data.cookie.CookieRepository
import com.alo.downloader.data.cookie.CookieSource
import com.alo.downloader.data.cookie.CookieVault
import com.alo.downloader.data.cookie.DesktopLoginBrowser
import com.alo.downloader.host.browser.BrowserTestRule.Companion.cookie
import com.alo.downloader.platform.AppDirs
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WindowsLoginsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a readable copy of a login does not outlive ALO`() = runBlocking {
        val dirs = AppDirs(File(folder.root, "data"), File(folder.root, "data/cache"))
        val vault = CookieVault(dirs)
        assumeTrue(vault.isAvailable)
        vault.put(Platform.INSTAGRAM, listOf(cookie(".instagram.com", "sessionid", "made-up")), CookieSource.IMPORT)
        val browser = DesktopLoginBrowser(File(folder.root, "login"), File(folder.root, "hidden"), executable = { null }, proxy = { null })
        // Where a listing and a download have theirs.
        val copies = listOf(File(dirs.cache, "list-1"), File(dirs.data, "work/task/.meta")).map { CookieRepository(vault, browser).writeCookieFile(Platform.INSTAGRAM, it)!! }
        assertTrue(copies.all { it.isFile })
        val part = File(dirs.data, "work/task/clip.mp4.part").apply { writeText("half") }

        val restarted = CookieVault(dirs)
        assertEquals(emptyList(), copies.filter { it.exists() })
        assertTrue(part.exists())
        assertEquals("made-up", restarted.get(Platform.INSTAGRAM)!!.cookies.single().value)
    }
}
