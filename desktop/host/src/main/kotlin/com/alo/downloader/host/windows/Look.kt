package com.alo.downloader.host.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** How the user set up Windows: [accent] is 0xRRGGBB, null when unknown. */
data class Look(val dark: Boolean, val accent: Int?) {
    companion object {
        fun now(): Look = Look(
            dark = number("Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "AppsUseLightTheme") == 0,
            accent = number("Software\\Microsoft\\Windows\\DWM", "AccentColor")?.let(::rgb),
        )

        /** Follows changes in Windows' settings while ALO is open. */
        fun changes(): Flow<Look> = flow {
            while (true) {
                emit(now())
                delay(2000)
            }
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

        /** Windows draws the title bar; it stays white unless it is told that ALO is dark. */
        fun darkTitleBar(window: Long, dark: Boolean) {
            windows("Title bar colour", Unit) {
                check("DwmSetWindowAttribute", Dwm.INSTANCE.DwmSetWindowAttribute(Pointer(window), USE_DARK_TITLE_BAR, IntByReference(if (dark) 1 else 0), Int.SIZE_BYTES))
                // Without this the old colour stays until the user clicks another window.
                val handle = WinDef.HWND(Pointer(window))
                val active = User32.INSTANCE.GetForegroundWindow() == handle
                for (state in listOf(!active, active)) {
                    User32.INSTANCE.SendMessage(handle, WM_NCACTIVATE, WinDef.WPARAM(if (state) 1 else 0), WinDef.LPARAM(0))
                }
            }
        }

        /** The registry has blue first. */
        internal fun rgb(abgr: Int): Int = (abgr and 0xff shl 16) or (abgr and 0xff00) or (abgr shr 16 and 0xff)

        private fun number(key: String, name: String): Int? = windows<Int?>("Registry", null) {
            if (Advapi32Util.registryValueExists(HKEY_CURRENT_USER, key, name)) Advapi32Util.registryGetIntValue(HKEY_CURRENT_USER, key, name) else null
        }

        private const val USE_DARK_TITLE_BAR = 20
        private const val WM_NCACTIVATE = 0x86
    }

    @Suppress("FunctionName")
    private interface Dwm : StdCallLibrary {
        fun DwmSetWindowAttribute(window: Pointer, attribute: Int, value: IntByReference, size: Int): Int

        companion object {
            val INSTANCE: Dwm by lazy { Native.load("dwmapi", Dwm::class.java) }
        }
    }
}
