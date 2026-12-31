package com.alo.downloader.ui

import androidx.compose.ui.awt.ComposeWindow
import androidx.lifecycle.viewModelScope
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.ui.accounts.AccountsViewModel
import com.alo.downloader.ui.configure.ConfigureViewModel
import com.alo.downloader.ui.home.HomeViewModel
import com.alo.downloader.ui.navigation.Routes
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import java.awt.Component
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent

/** The keys and the mouse button that work anywhere, in a real window as Main makes it. */
class WindowKeysTest {
    private lateinit var test: AppUnderTest
    private lateinit var window: ComposeWindow

    @Before
    fun open() {
        assumeFalse("needs a desktop", GraphicsEnvironment.isHeadless())
        test = AppUnderTest(createTempDir("alo keys"))
        EventQueue.invokeAndWait {
            window = ComposeWindow().apply {
                setSize(900, 700)
                setContent { AloContent(test.app, test.links, test.route, { test.route = null }) }
                isVisible = true
                toFront()
            }
        }
        until("the window has the keyboard") { focusOwner() != null }
        println("focus is on ${focusOwner()?.javaClass}")
        until("home") { test.viewModels().any { it is HomeViewModel } }
    }

    @After
    fun close() {
        if (::window.isInitialized) EventQueue.invokeAndWait(window::dispose)
    }

    @Test
    fun escAltLeftAndTheBackButtonLeaveAScreen() {
        for ((name, press) in waysBack) {
            test.route = Routes.ACCOUNTS
            until("the accounts are open for $name") { test.viewModels().filterIsInstance<AccountsViewModel>().lastOrNull()?.viewModelScope?.isActive == true && test.route == null }
            Thread.sleep(1000)
            press()
            until("$name went back") { !test.viewModel<AccountsViewModel>().viewModelScope.isActive }
            println("PRESSED $name leaves a screen")
        }
    }

    @Test
    fun escAltLeftAndTheBackButtonCloseASheet() {
        runBlocking { test.app.settings().set(SettingKeys.configureBeforeDownload, true) }
        fun links() = test.viewModels().filterIsInstance<ConfigureViewModel>().any { it.state.value.urls.isNotEmpty() }
        for ((name, press) in waysBack) {
            test.links.tryEmit("https://www.instagram.com/p/abc/")
            until("the format sheet is open for $name", ::links)
            Thread.sleep(1000)
            press()
            until("$name closed the sheet") { !links() }
            Thread.sleep(500)
            println("PRESSED $name closes a sheet")
        }
    }

    @Test
    fun ctrlVFillsTheLinkBox() {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection("https://example.com/video"), null)
        key(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK)
        until("pasted") { test.viewModel<HomeViewModel>().input.value == "https://example.com/video" }
        println("PRESSED Ctrl+V")

        clickLinkBox()
        type('a')
        key(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK)
        Thread.sleep(500)
        type('b')
        until("a new line: ${test.viewModel<HomeViewModel>().input.value}") { test.viewModel<HomeViewModel>().input.value.let { it.lines().size == 2 && "a" in it && "b" in it } }
        println("PRESSED Shift+Enter")

        // On other screens there is nothing to paste into.
        test.viewModel<HomeViewModel>().setInput("")
        test.route = Routes.ACCOUNTS
        until("accounts") { test.viewModels().any { it is AccountsViewModel } }
        Thread.sleep(1500)
        key(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK)
        Thread.sleep(500)
        assertEquals("", test.viewModel<HomeViewModel>().input.value)
    }

    private val waysBack = mapOf(
        "Esc" to { key(KeyEvent.VK_ESCAPE, 0) },
        "Alt+Left" to { key(KeyEvent.VK_LEFT, InputEvent.ALT_DOWN_MASK) },
        "the mouse's back button" to { EventQueue.invokeAndWait { for (id in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) send { MouseEvent(it, id, System.currentTimeMillis(), 0, 400, 300, 1, false, 4) } } },
    )

    private fun type(char: Char) = EventQueue.invokeAndWait { send { KeyEvent(it, KeyEvent.KEY_TYPED, System.currentTimeMillis(), 0, KeyEvent.VK_UNDEFINED, char) } }

    /** At its place in a window of this size. */
    private fun clickLinkBox() = EventQueue.invokeAndWait {
        val scale = window.graphicsConfiguration.defaultTransform.scaleX
        println("window ${window.size} at $scale")
        for (id in listOf(MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
            send { MouseEvent(it, id, System.currentTimeMillis(), if (id == MouseEvent.MOUSE_PRESSED) InputEvent.BUTTON1_DOWN_MASK else 0, 450, 205, 1, false, if (id == MouseEvent.MOUSE_MOVED) 0 else 1) }
        }
    }

    private fun key(code: Int, modifiers: Int) = EventQueue.invokeAndWait {
        for (id in listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) send { KeyEvent(it, id, System.currentTimeMillis(), modifiers, code, KeyEvent.CHAR_UNDEFINED) }
    }

    private fun send(event: (Component) -> java.awt.AWTEvent) = focusOwner()!!.let { it.dispatchEvent(event(it)) }

    private fun focusOwner(): Component? = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "Not within 20 s: $what" }
            Thread.sleep(50)
        }
    }
}
