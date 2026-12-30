package com.alo.downloader.host.windows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class FilePlacerTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var root: File
    private val journal get() = File(folder.root, "journal")
    private val placer by lazy { FilePlacer(journal) }

    private val count = AtomicInteger()

    @Before fun make() { root = folder.newFolder("chosen 视频") }

    private fun work(name: String, text: String = name) = File(File(folder.root, "work/${count.incrementAndGet()}").apply { mkdirs() }, name).apply { writeText(text) }

    @Test
    fun `makes sub folders and numbers names that are taken`() {
        val names = List(3) { placer.place(work("clip.mp4", "$it"), root, listOf("Instagram", "a:b")) }
        assertEquals(listOf("clip.mp4", "clip (1).mp4", "clip (2).mp4"), names.map { it.name })
        assertEquals(File(root, "Instagram/a_b"), names[0].parentFile)
        assertEquals("2", names[2].readText())
        assertEquals("noext (1)", placer.place(work("noext"), root, emptyList()).let { placer.place(work("noext"), root, emptyList()).name })
    }

    @Test
    fun `many at once keep every file`() {
        (1..8).map { t -> thread { repeat(10) { placer.place(work("same.jpg", "$t-$it"), root, listOf("x")) } } }.forEach { it.join() }
        assertEquals(80, File(root, "x").listFiles()!!.map { it.readText() }.toSet().size)
    }

    @Test
    fun `names Windows forbids`() {
        assertEquals("_CON", FilePlacer.safeName("CON", 80))
        assertEquals("_nul.mp4", FilePlacer.safeName("nul.mp4", 80))
        assertEquals("_com1.tar.gz", FilePlacer.safeName("com1.tar.gz", 80))
        assertEquals("console.mp4", FilePlacer.safeName("console.mp4", 80))
        assertEquals("a", FilePlacer.safeName("a. . .", 80))
        assertEquals("12345", FilePlacer.safeName("12345 789", 6))
        assertEquals("a🎬b.mp4", FilePlacer.safeName("a🎬b.mp4", 80))
        assertEquals("abc", FilePlacer.safeName("abc🎬", 4))
        val placed = placer.place(work("x".repeat(170) + ".mp4"), root, listOf("nul", "aux.d "))
        assertTrue(placed.isFile)
        assertEquals("_aux.d", placed.parentFile.name)
        assertTrue(placed.path, placed.absolutePath.length <= 259 && placed.name.endsWith(".mp4"))
    }

    @Test
    fun `very deep folders still work`() {
        val deep = placer.place(work("clip.mp4"), root, List(5) { "$it" + "d".repeat(70) })
        assertTrue(deep.isFile && deep.absolutePath.length > 300)
    }

    @Test
    fun `a folder that is gone is not made again`() {
        root.delete()
        val file = work("clip.mp4")
        assertThrows(FilePlacer.FolderGone::class.java) { placer.place(file, root, listOf("Instagram")) }
        assertFalse(root.exists())
        assertTrue(file.exists())
    }

    @Test
    fun `a file in place of the sub folder`() {
        File(root, "Instagram").writeText("mine")
        assertEquals("Instagram", assertThrows(FilePlacer.CannotCreate::class.java) { placer.place(work("a.mp4"), root, listOf("Instagram")) }.segment)
        assertEquals("mine", File(root, "Instagram").readText())
    }

    @Test
    fun `tidies up a copy that a crash cut short, and nothing else`() {
        val half = File(root, "123.alo-part").apply { writeText("half") }
        val users = File(root, "mine.mp4").apply { writeText("whole") }
        journal.mkdirs()
        File(journal, "1").writeText(half.path)
        File(journal, "2").writeText(users.path)
        placer.place(work("clip.mp4"), root, emptyList())
        assertEquals(setOf("clip.mp4", "mine.mp4"), root.list()!!.toSet())
    }

    /** Set in CI, where there is a second drive. */
    @Test
    fun `onto another drive`() {
        val other = System.getenv("ALO_TEST_OTHER_DRIVE")?.let(::File)
        assumeTrue(other != null)
        val target = Files.createTempDirectory(other!!.toPath(), "alo").toFile()
        val file = work("clip.mp4", "x".repeat(3_000_000))
        val placed = placer.place(file, target, listOf("X"))
        assertFalse(file.exists())
        assertEquals(3_000_000, placed.length())
        assertEquals(listOf("clip.mp4"), File(target, "X").list()!!.toList())
        assertEquals(0, journal.list()!!.size)
        target.deleteRecursively()
    }

    @Test
    fun `a read-only folder says so and keeps the download`() {
        // Administrators of the Windows build machine write everywhere, as root does.
        root.setWritable(false)
        assumeTrue(!onWindows && runCatching { File(root, "x").createNewFile() }.isFailure)
        try {
            val file = work("clip.mp4")
            assertThrows(FilePlacer.CannotSave::class.java) { placer.place(file, root, emptyList()) }
            assertThrows(FilePlacer.CannotCreate::class.java) { placer.place(file, root, listOf("X")) }
            assertTrue(file.exists())
        } finally {
            root.setWritable(true)
        }
    }
}
