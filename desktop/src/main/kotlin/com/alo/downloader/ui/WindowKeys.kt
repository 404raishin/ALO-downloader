package com.alo.downloader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.awt.AWTEvent
import java.awt.Component
import java.awt.EventQueue
import java.awt.KeyEventDispatcher
import java.awt.KeyEventPostProcessor
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent

/**
 * Keys that work wherever the focus is. Compose sends keys to the focused element only, and
 * already makes Esc close a sheet, a dialog, a menu or a screen, so the other ways back become Esc.
 */
object WindowKeys {
    /** What Ctrl+V does outside a text field; the last one is on the screen in front. */
    internal val onPaste = mutableListOf<() -> Unit>()

    private val altLeft = KeyEventDispatcher { event ->
        val back = event.keyCode == KeyEvent.VK_LEFT && event.isAltDown
        if (back && event.id == KeyEvent.KEY_PRESSED) goBack(event.component)
        back
    }
    private val paste = KeyEventPostProcessor { event ->
        val unused = event.id == KeyEvent.KEY_PRESSED && !event.isConsumed
        if (unused && event.keyCode == KeyEvent.VK_V && event.isControlDown && !event.isAltDown) onPaste.lastOrNull()?.invoke()
        false
    }
    private val backButton = AWTEventListener { event ->
        if (event.id == MouseEvent.MOUSE_PRESSED && (event as MouseEvent).button == BACK_BUTTON) goBack(event.component)
    }

    @Composable
    fun Listen() = DisposableEffect(Unit) {
        val keyboard = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        keyboard.addKeyEventDispatcher(altLeft)
        keyboard.addKeyEventPostProcessor(paste)
        Toolkit.getDefaultToolkit().addAWTEventListener(backButton, AWTEvent.MOUSE_EVENT_MASK)
        onDispose {
            keyboard.removeKeyEventDispatcher(altLeft)
            keyboard.removeKeyEventPostProcessor(paste)
            Toolkit.getDefaultToolkit().removeAWTEventListener(backButton)
        }
    }

    /** True while [breakLine] presses Enter. */
    internal var breakingLine = false
        private set

    /** Shift+Enter: Compose's text fields know only Enter alone as a new line. */
    internal fun breakLine() = EventQueue.invokeLater {
        breakingLine = true
        KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner?.let { press(it, KeyEvent.VK_ENTER, '\n') }
        breakingLine = false
    }

    private fun goBack(component: Component) = press(component, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)

    private fun press(component: Component, key: Int, char: Char) {
        for (id in listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) component.dispatchEvent(KeyEvent(component, id, System.currentTimeMillis(), 0, key, char))
    }

    /** The side button nearest to the user; browsers go back with it too. */
    private const val BACK_BUTTON = 4
}
