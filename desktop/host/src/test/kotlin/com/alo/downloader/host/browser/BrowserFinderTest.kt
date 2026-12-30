package com.alo.downloader.host.browser

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrowserFinderTest {
    @get:Rule val folder = TemporaryFolder()

    private fun put(path: String) = File(folder.root, path).apply { parentFile.mkdirs(); writeText("") }

    @Test
    fun edgeComesBeforeChromeAndTheRegisteredPathFirst() {
        val env = mapOf("ProgramFiles" to folder.root.path, "LocalAppData" to File(folder.root, "local").path)
        val chrome = put("local/${"""Google\Chrome\Application"""}/chrome.exe")
        assertEquals(chrome, BrowserFinder.find(env::get) { null })
        val edge = put("${"""Microsoft\Edge\Application"""}/msedge.exe")
        assertEquals(edge, BrowserFinder.find(env::get) { null })
        val moved = put("elsewhere/msedge.exe")
        assertEquals(moved, BrowserFinder.find(env::get) { moved.path.takeIf { _ -> it == "msedge.exe" } })
    }

    @Test
    fun theOverrideIsUsedAloneAndMustExist() {
        val own = put("own/chrome")
        assertEquals(own, BrowserFinder.find({ own.path }) { null })
        assertNull(BrowserFinder.find({ "/nowhere/chrome" }) { own.path })
    }

    @Test
    fun nothingInstalled() = assertNull(BrowserFinder.find({ null }) { null })
}
