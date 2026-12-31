package com.alo.downloader.host.windows

import com.sun.jna.platform.win32.Kernel32
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Keeps the computer from falling asleep while downloads run; the screen may still turn off. */
object KeepAwake {
    // Windows ties the wish to the thread that made it, and forgets it when that thread ends.
    private val thread = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue()) { Thread(it, "keep-awake").apply { isDaemon = true } }

    fun set(on: Boolean) {
        if (!onWindows) return
        thread.execute {
            windows("Keep awake", Unit) {
                val previous = Kernel32.INSTANCE.SetThreadExecutionState(CONTINUOUS or if (on) SYSTEM_REQUIRED else 0)
                if (previous == 0) throw IllegalStateException("SetThreadExecutionState refused")
            }
        }
    }

    private const val CONTINUOUS = 0x80000000.toInt()
    private const val SYSTEM_REQUIRED = 0x1
}
