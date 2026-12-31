package com.alo.downloader.core.util

import com.alo.downloader.core.picker.PageMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI

class FileNamesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `names are the same as before outside Windows`() {
        fun phone(name: String, max: Int = 180) = FileNames.sanitize(name, max, windows = false)
        assertEquals("a_b_c.mp4", phone("a/b:c.mp4"))
        assertEquals("con.mp4", phone("con.mp4"))
        assertEquals("abc", phone(" .abc.. "))
        assertEquals("a ", phone("a ."))
        assertEquals("download", phone("..."))
        assertEquals("aaaa.mp4", phone("a".repeat(20) + ".mp4", 8))
        assertEquals("aaa.", phone("aaa." + "b".repeat(20), 4))
    }

    @Test
    fun `Windows refuses device names and drops trailing dots and spaces`() {
        fun win(name: String, max: Int = 180) = FileNames.sanitize(name, max, windows = true)
        assertEquals("a_b_c.mp4", win("a<b>c.mp4"))
        assertEquals("a", win("a ."))
        assertEquals("aaa", win("aaa." + "b".repeat(20), 4))
        listOf("con", "NUL.txt", "Com1.mp4", "lpt9.tar.gz", "aux .jpg").forEach { assertEquals("_$it", win(it)) }
        listOf("console.mp4", "com10.mp4", "null.txt", "a.con").forEach { assertEquals(it, win(it)) }
    }

    @Test
    fun `a typed folder gets usable names on Windows only`() {
        assertEquals("aux/${"a".repeat(79)}.", PageMedia.cleanFolder("aux/" + "a".repeat(79) + ".bc", windows = false))
        assertEquals("_aux/${"a".repeat(79)}", PageMedia.cleanFolder("aux\\" + "a".repeat(79) + ".bc", windows = true))
    }

    @Test
    fun `renameOver replaces a file and leaves folders alone`() {
        val from = tmp.newFile().apply { writeText("new") }
        val to = tmp.newFile().apply { writeText("old") }
        assertTrue(from.renameOver(to))
        assertEquals("new", to.readText())
        assertFalse(from.exists())

        val folder = tmp.newFolder().apply { File(this, "x").writeText("x") }
        assertFalse(to.renameOver(folder))
        assertTrue(to.exists() && File(folder, "x").exists())
        assertFalse(File(tmp.root, "missing").renameOver(to))
        assertEquals("new", to.readText())
    }

    @Test
    fun `file addresses have three slashes and lead back`() {
        val file = File(tmp.root, "a b 中.mpd").apply { writeText("x") }
        val uri = file.toFileUri()
        assertTrue(uri, uri.startsWith("file:///") && uri.endsWith("/a%20b%20%E4%B8%AD.mpd"))
        assertEquals(file, File(URI(uri)))
    }

    // On the phone Telegram's cache and the task folder are on different storage.
    @Test
    fun `a rename to other storage leaves the target alone`() {
        val elsewhere = File("/dev/shm")
        assumeTrue(elsewhere.canWrite())
        val from = File.createTempFile("alo", null, elsewhere).apply { writeText("new") }
        val target = tmp.newFile("reserved.bin")
        try {
            assumeFalse("one storage", from.renameTo(File(tmp.root, "probe")))
            assertFalse(from.renameOver(target))
            assertTrue(target.exists())
        } finally {
            from.delete()
        }
    }
}
