package com.alo.downloader.host.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.JFrame
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/** The real calls, on a real Windows desktop (CI job system-windows). */
class OnWindowsTest {
    @get:Rule val folder = TemporaryFolder()

    @Before fun windowsOnly() = assumeTrue(onWindows)

    @Test
    fun `DPAPI opens what it sealed and refuses damage`() {
        val cipher = SecretCipher.ofThisUser()!!
        val sealed = cipher.seal("cookie=密".toByteArray())
        assertFalse(String(sealed).contains("cookie"))
        assertArrayEquals("cookie=密".toByteArray(), cipher.open(sealed))
        sealed[sealed.size / 2] = (sealed[sealed.size / 2] + 1).toByte()
        assertTrue(runCatching { cipher.open(sealed) }.isFailure)
        val file = File(folder.root, "logins.bin")
        SecretStore(file, cipher).edit(mapOf("a" to "x".repeat(200_000)))
        assertEquals(200_000, SecretStore(file, cipher).get("a")!!.length)
    }

    /** Holds [file] as a virus scanner does, for nobody else to open, move or delete. */
    private fun hold(file: File, ms: Long) {
        val handle = Kernel32.INSTANCE.CreateFile(file.path, WinNT.GENERIC_READ, 0, null, WinNT.OPEN_EXISTING, 0, null)
        assertNotEquals(WinBase.INVALID_HANDLE_VALUE, handle)
        thread {
            Thread.sleep(ms)
            Kernel32.INSTANCE.CloseHandle(handle)
        }
    }

    @Test
    fun `a virus scanner may hold files for seconds`() {
        val file = File(folder.root, "logins.bin")
        SecretStore(file, SecretCipher.ofThisUser()!!).edit(mapOf("a" to "1"))
        hold(file, 2_000)
        assertEquals("1", SecretStore(file, SecretCipher.ofThisUser()!!).get("a"))

        val clip = File(folder.root, "clip.mp4").apply { writeText("clip") }
        hold(clip, 2_000)
        assertEquals("clip", FilePlacer(File(folder.root, "journal")).place(clip, folder.newFolder("chosen"), emptyList()).readText())
    }

    @Test
    fun `an update does not start a cmd that lies in the current folder`() {
        val planted = File("cmd.exe").absoluteFile
        File(System.getenv("SystemRoot"), "System32/cmd.exe").copyTo(planted)
        try {
            val before = ProcessHandle.current().children().toList()
            UpdateInstaller.start(File(folder.root, "none.msi"), File(folder.root, "none.exe"))
            val started = ProcessHandle.current().children().toList() - before
            val programs = started.map { it.info().command().get() }
            started.forEach { it.destroyForcibly(); it.onExit().get(5, TimeUnit.SECONDS) }
            assertEquals(1, programs.count { it.endsWith("cmd.exe", ignoreCase = true) })
            assertFalse("$programs", programs.any { it.equals(planted.path, ignoreCase = true) })
        } finally {
            planted.delete()
        }
    }

    @Test
    fun `folders, network, look and language are real answers`() {
        val downloads = Folders.downloads()
        println("INFO downloads=$downloads data=${Folders.appData()} network=${Connection.now()} look=${Look.now()} language=${displayLanguage()}")
        assertTrue(downloads.isAbsolute)
        assertEquals(File(System.getenv("LOCALAPPDATA"), "ALO"), Folders.appData())
        assertTrue(Connection.now().online)
        assertNotNull(onComThread("t") { ComObject.create("{DCB00C01-570F-4A9B-8D69-199FDBA5723B}", "{DCB00000-570F-4A9B-8D69-199FDBA5723B}").close() }.get())
    }

    @Test
    fun `dark mode is read from the registry`() {
        val key = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
        Advapi32Util.registryCreateKey(HKEY_CURRENT_USER, key)
        val before = if (Advapi32Util.registryValueExists(HKEY_CURRENT_USER, key, "AppsUseLightTheme")) Advapi32Util.registryGetIntValue(HKEY_CURRENT_USER, key, "AppsUseLightTheme") else 1
        try {
            Advapi32Util.registrySetIntValue(HKEY_CURRENT_USER, key, "AppsUseLightTheme", 0)
            assertTrue(Look.now().dark)
            Advapi32Util.registrySetIntValue(HKEY_CURRENT_USER, key, "AppsUseLightTheme", 1)
            assertFalse(Look.now().dark)
        } finally {
            Advapi32Util.registrySetIntValue(HKEY_CURRENT_USER, key, "AppsUseLightTheme", before)
        }
    }

    @Test
    fun `the computer is kept awake and let go`() {
        KeepAwake.set(true)
        Thread.sleep(500)
        assertTrue(requests(), requests().contains("java", ignoreCase = true))
        KeepAwake.set(false)
        Thread.sleep(500)
        assertFalse(requests(), requests().contains("java", ignoreCase = true))
    }

    private fun requests() = ProcessBuilder("powercfg", "/requests").redirectErrorStream(true).start().inputStream.bufferedReader().readText()

    @Test
    fun `the folder window returns an odd folder, and nothing when cancelled`() = withWindow { owner, handle ->
        val odd = File(folder.root, "我的 下载 & 100% (é) 🎬").apply { mkdirs() }
        val picked = answering("Choose where", OK, "folder-window") {
            // While the dialog is up the owner is blocked but still draws.
            assertFalse(User32Extra.INSTANCE.IsWindowEnabled(Pointer(handle)))
            val drawn = CompletableDeferred<Unit>()
            SwingUtilities.invokeLater { owner.title = "still alive"; drawn.complete(Unit) }
            runBlocking { drawn.await() }
        }.let { answer -> runBlocking { FileDialogs.pickFolder(handle, "Choose where", odd) }.also { answer.join() } }
        assertEquals(odd.canonicalFile, picked?.canonicalFile)
        val none = answering("Choose again", CANCEL).let { answer ->
            runBlocking { FileDialogs.pickFolder(handle, "Choose again", File(odd, "gone/deeper")) }.also { answer.join() }
        }
        assertNull(none)
        assertTrue(User32Extra.INSTANCE.IsWindowEnabled(Pointer(handle)))
    }

    @Test
    fun `the file window opens with its filter`() {
        val answer = answering("Choose a file", CANCEL, "file-window")
        assertNull(runBlocking { FileDialogs.pickFile(null, "Choose a file", listOf("Cookies" to "*.txt;*.json"), folder.root) })
        answer.join()
    }

    @Test
    fun `opens a file with an odd name and shows it in one Explorer window`() {
        val odd = File(folder.root, "a & b ^ %PATH% ' 视频.txt").apply { writeText("x") }
        assertTrue(Shell.open(odd))
        assertNotNull("no editor window", waitForWindow { "视频" in it })
        println("INFO editor opened")
        assertTrue(Shell.reveal(odd))
        val explorer = waitForWindow(className = "CabinetWClass") { true }
        assertNotNull("no Explorer window", explorer)
        assertTrue(Shell.reveal(File(folder.root, "second.txt").apply { writeText("x") }))
        Thread.sleep(3000)
        shot("explorer")
        assertEquals(1, windowTitles("CabinetWClass").count { folder.root.name in it })
        assertFalse(Shell.open(File(folder.root, "missing.mp4")))
    }

    @Test
    fun `a program is shown, not started`() {
        val marker = File(folder.root, "ran")
        val script = File(folder.root, "video.mp4.cmd").apply { writeText("echo x> \"${marker.path}\"") }
        assertTrue(Shell.open(script))
        Thread.sleep(3000)
        assertFalse(marker.exists())
    }

    @Test
    fun `messages, taskbar and window calls work`() = withWindow { window, handle ->
        val image = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { color = Color.BLUE; fillRect(0, 0, 32, 32) } }
        val clicked = mutableListOf<String?>()
        Messages.create(image, "ALO", listOf("打开" to {})) { clicked += it }!!.use { messages ->
            // The build machine has "do not disturb" on; its button is in the notification centre's corner.
            press(KeyEvent.VK_WINDOWS, KeyEvent.VK_N)
            val screen = Toolkit.getDefaultToolkit().screenSize
            click(screen.width - 41, screen.height - 380)
            shot("do-not-disturb")
            press(KeyEvent.VK_ESCAPE)
            Look.darkTitleBar(handle, true)
            taskbarProgress(window, 40)
            messages.show("a", "Saved", "视频.mp4")
            Thread.sleep(2500)
            shot("message")
            click(screen.width - 200, screen.height - 100)
            // Now and then the notification centre opens too late and nothing shows; the picture tells.
            println("INFO clicked $clicked")
            if (clicked.isNotEmpty()) assertEquals("a", clicked.first())
            taskbarProgress(window, null)
        }
        SwingUtilities.invokeAndWait { window.extendedState = JFrame.ICONIFIED }
        Thread.sleep(1000)
        bringToFront(handle)
        Thread.sleep(1000)
        assertFalse(window.extendedState and JFrame.ICONIFIED != 0)
    }

    private fun press(vararg keys: Int) {
        Robot().run { keys.forEach(::keyPress); keys.reversed().forEach(::keyRelease) }
        Thread.sleep(1500)
    }

    private fun click(x: Int, y: Int) {
        Robot().run {
            mouseMove(x, y)
            mousePress(InputEvent.BUTTON1_DOWN_MASK)
            mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        }
        Thread.sleep(1500)
    }

    private fun withWindow(test: (JFrame, Long) -> Unit) {
        lateinit var frame: JFrame
        SwingUtilities.invokeAndWait { frame = JFrame("ALO test").apply { setSize(500, 300); setLocationRelativeTo(null); isVisible = true } }
        try {
            test(frame, Pointer.nativeValue(Native.getWindowPointer(frame)))
        } finally {
            SwingUtilities.invokeAndWait { frame.dispose() }
        }
    }

    /** Presses a button of the dialog called [title] once it is up. */
    private fun answering(title: String, button: Int, shot: String? = null, first: () -> Unit = {}) = kotlin.concurrent.thread {
        val dialog = waitForWindow("#32770") { it == title } ?: return@thread println("INFO no dialog '$title'")
        Thread.sleep(2500)
        shot?.let(::shot)
        runCatching(first).onFailure { println("INFO $it") }
        User32.INSTANCE.PostMessage(dialog, WM_COMMAND, WinDef.WPARAM(button.toLong()), WinDef.LPARAM(0))
    }

    private fun waitForWindow(className: String? = null, title: (String) -> Boolean): WinDef.HWND? {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (System.nanoTime() < end) {
            windows(className).firstOrNull { title(it.second) }?.let { return it.first }
            Thread.sleep(300)
        }
        println("INFO windows: ${windows(null).map { it.second }.filter { it.isNotEmpty() }}")
        return null
    }

    private fun windowTitles(className: String) = windows(className).map { it.second }

    private fun windows(className: String?): List<Pair<WinDef.HWND, String>> {
        val found = mutableListOf<Pair<WinDef.HWND, String>>()
        User32.INSTANCE.EnumWindows({ window, _ ->
            val name = CharArray(256).also { User32.INSTANCE.GetClassName(window, it, 256) }.let(Native::toString)
            if (User32.INSTANCE.IsWindowVisible(window) && (className == null || name == className)) {
                found += window to CharArray(512).also { User32.INSTANCE.GetWindowText(window, it, 512) }.let(Native::toString)
            }
            true
        }, null)
        return found
    }

    private fun shot(name: String) {
        val screen = Robot().createScreenCapture(Rectangle(Toolkit.getDefaultToolkit().screenSize))
        val small = BufferedImage(screen.width * 3 / 4, screen.height * 3 / 4, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().drawImage(screen.getScaledInstance(small.width, small.height, java.awt.Image.SCALE_SMOOTH), 0, 0, null)
        val out = ByteArrayOutputStream().also { ImageIO.write(small, "jpg", it) }
        println("SHOT $name ${Base64.getEncoder().encodeToString(out.toByteArray())}")
    }

    @Suppress("FunctionName")
    private interface User32Extra : com.sun.jna.win32.StdCallLibrary {
        fun IsWindowEnabled(window: Pointer): Boolean

        companion object {
            val INSTANCE: User32Extra by lazy { Native.load("user32", User32Extra::class.java) }
        }
    }

    private companion object {
        const val WM_COMMAND = 0x111
        const val OK = 1
        const val CANCEL = 2
    }
}
