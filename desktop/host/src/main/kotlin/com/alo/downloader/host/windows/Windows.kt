package com.alo.downloader.host.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Taskbar
import java.awt.Window
import java.util.Locale

/** The language of Windows' own menus; dates and numbers may use another one. */
fun displayLanguage(): Locale = Locale.getDefault(Locale.Category.DISPLAY)

/** The first web address among the start [arguments]: a link dropped on ALO's icon, or given by another program. */
fun startLink(arguments: List<String>): String? = arguments.firstNotNullOfOrNull(Shell::webAddress)

/** Windows' number for [window], which its own dialogs want; null before it is on the screen. */
fun windowHandle(window: Window): Long? =
    if (onWindows && window.isDisplayable) Pointer.nativeValue(Native.getWindowPointer(window)) else null

/** The window with this handle, restored when it is minimised, in front of all others. */
fun bringToFront(window: Long) {
    windows("Bring to front", Unit) {
        val handle = WinDef.HWND(Pointer(window))
        if (WindowState.INSTANCE.IsIconic(handle)) User32.INSTANCE.ShowWindow(handle, WinUser.SW_RESTORE)
        User32.INSTANCE.SetForegroundWindow(handle)
    }
}

/** The windows on the screen that the program with this process number shows. */
fun windowsOf(process: Long): List<Long> = windows("Windows of a program", emptyList()) {
    val found = mutableListOf<Long>()
    User32.INSTANCE.EnumWindows({ window, _ ->
        val owner = IntByReference()
        User32.INSTANCE.GetWindowThreadProcessId(window, owner)
        if (owner.value.toLong() == process && User32.INSTANCE.IsWindowVisible(window)) found += Pointer.nativeValue(window.pointer)
        true
    }, null)
    found
}

/** What the X of the window does. */
fun askToClose(window: Long) {
    windows("Close a window", Unit) { User32.INSTANCE.PostMessage(WinDef.HWND(Pointer(window)), WinUser.WM_CLOSE, null, null) }
}

/** Progress on ALO's button in the taskbar: 0 to 100, null for none. */
fun taskbarProgress(window: Window, percent: Int?) {
    windows("Taskbar progress", Unit) {
        val taskbar = Taskbar.getTaskbar()
        if (!taskbar.isSupported(Taskbar.Feature.PROGRESS_VALUE_WINDOW)) return
        if (percent == null) taskbar.setWindowProgressState(window, Taskbar.State.OFF)
        else {
            taskbar.setWindowProgressState(window, Taskbar.State.NORMAL)
            taskbar.setWindowProgressValue(window, percent)
        }
    }
}

@Suppress("FunctionName")
private interface WindowState : StdCallLibrary {
    fun IsIconic(window: WinDef.HWND): Boolean

    companion object {
        val INSTANCE: WindowState by lazy { Native.load("user32", WindowState::class.java) }
    }
}
