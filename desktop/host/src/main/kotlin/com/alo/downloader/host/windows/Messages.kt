package com.alo.downloader.host.windows

import java.awt.EventQueue
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon

/**
 * ALO's icon next to the clock and the messages Windows shows for it. [open] gets the key of the
 * message that was clicked, or null for a double click on the icon.
 */
class Messages private constructor(private val icon: TrayIcon, private val open: (String?) -> Unit) : AutoCloseable {
    private var last: Pair<String, Long>? = null

    fun show(key: String, title: String, text: String, isError: Boolean = false) = EventQueue.invokeLater {
        last = key to System.currentTimeMillis()
        icon.displayMessage(title, text, if (isError) TrayIcon.MessageType.WARNING else TrayIcon.MessageType.NONE)
    }

    /** Windows reports a click on a message and a double click on the icon the same way. */
    private fun clicked() {
        val message = last?.takeIf { System.currentTimeMillis() - it.second < MESSAGE_MS }
        last = null
        open(message?.first)
    }

    override fun close() = EventQueue.invokeLater { SystemTray.getSystemTray().remove(icon) }

    companion object {
        private const val MESSAGE_MS = 60_000

        /** Null where there is no such place. [menu]: label and what it does. */
        fun create(image: Image, tooltip: String, menu: List<Pair<String, () -> Unit>>, open: (String?) -> Unit): Messages? =
            windows("Tray icon", null) {
                if (!SystemTray.isSupported()) return null
                val popup = PopupMenu()
                for ((label, action) in menu) popup.add(MenuItem(label).apply { addActionListener { action() } })
                val icon = TrayIcon(image, tooltip, popup).apply { isImageAutoSize = true }
                val messages = Messages(icon, open)
                icon.addActionListener { messages.clicked() }
                SystemTray.getSystemTray().add(icon)
                messages
            }
    }
}
