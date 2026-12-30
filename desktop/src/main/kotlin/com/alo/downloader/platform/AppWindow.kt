package com.alo.downloader.platform

import com.alo.downloader.host.windows.Messages
import com.alo.downloader.host.windows.bringToFront
import com.alo.downloader.host.windows.windowHandle
import kotlinx.coroutines.flow.MutableSharedFlow
import java.awt.EventQueue
import java.awt.Image
import java.awt.Window
import kotlin.system.exitProcess

/** ALO's one window and its icon next to the clock, for code that is not on a screen. */
object AppWindow {
    /** Set by the app while the window is there. */
    @Volatile var window: Window? = null

    /** Set by the app: makes the window visible again when closing only hid it. */
    @Volatile var reopen: () -> Unit = {}

    /** Set by the app: ends ALO in good order. */
    @Volatile var quit: () -> Unit = { exitProcess(0) }

    /** Keys of the messages the user clicked: a task's id or [APP_UPDATE]. */
    val clicked = MutableSharedFlow<String>(extraBufferCapacity = 8)

    @Volatile private var messages: Messages? = null

    val handle: Long? get() = window?.let(::windowHandle)

    val inFront: Boolean get() = window?.isActive == true

    fun show() = EventQueue.invokeLater {
        reopen()
        // After Compose has put the window back.
        EventQueue.invokeLater { handle?.let(::bringToFront) }
    }

    fun openTray(image: Image, menu: List<Pair<String, () -> Unit>>) {
        messages?.close()
        messages = Messages.create(image, "ALO", menu) { key ->
            show()
            key?.let(clicked::tryEmit)
        }
    }

    fun message(key: String, title: String, text: String, isError: Boolean = false) {
        messages?.show(key, title, text, isError)
    }

    const val APP_UPDATE = "app-update"
}
