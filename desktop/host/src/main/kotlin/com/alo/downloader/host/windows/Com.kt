package com.alo.downloader.host.windows

import com.alo.downloader.host.AppLog
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.PointerByReference
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

internal val onWindows: Boolean = Platform.isWindows()

/** What a Windows call gives back, or [fallback] on other systems and when the call fails. */
internal inline fun <T> windows(what: String, fallback: T, call: () -> T): T {
    if (!onWindows) return fallback
    return try {
        call()
    } catch (e: Exception) {
        report(what, e)
        fallback
    } catch (e: LinkageError) {
        report(what, e)
        fallback
    }
}

private val reported = ConcurrentHashMap.newKeySet<String>()

/** Once each: Windows Server, for one, has no network costs however often ALO asks. */
internal fun report(what: String, error: Throwable) {
    if (reported.add(what)) AppLog.write('W', "Windows", "$what failed", error)
}

internal fun check(what: String, result: Int) {
    if (result < 0) throw IOException("$what: 0x%08x".format(result))
}

/** Windows' own dialogs and Explorer calls need a thread set up for them, never the one that draws ALO. */
internal fun <T> onComThread(name: String, work: () -> T): CompletableFuture<T> {
    val result = CompletableFuture<T>()
    thread(name = name, isDaemon = true) {
        val ready = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_APARTMENTTHREADED)
        try {
            check("CoInitializeEx", ready.toInt())
            result.complete(work())
        } catch (e: Throwable) {
            result.completeExceptionally(e)
        } finally {
            if (ready.toInt() >= 0) Ole32.INSTANCE.CoUninitialize()
        }
    }
    return result
}

/** A COM object whose methods are called by their place in its table. */
internal open class ComObject(pointer: Pointer) : Unknown(pointer), AutoCloseable {
    fun call(what: String, index: Int, vararg args: Any?) = check(what, raw(index, *args))

    fun raw(index: Int, vararg args: Any?): Int = _invokeNativeInt(index, arrayOf(pointer, *args))

    fun getObject(what: String, index: Int): ComObject {
        val out = PointerByReference()
        call(what, index, out)
        return ComObject(out.value)
    }

    override fun close() {
        Release()
    }

    companion object {
        fun create(clsid: String, iid: String): ComObject {
            val out = PointerByReference()
            val result: WinNT.HRESULT = Ole32.INSTANCE.CoCreateInstance(
                Guid.CLSID(clsid), null, WTypes.CLSCTX_ALL, Guid.IID(iid), out,
            )
            check("CoCreateInstance", result.toInt())
            return ComObject(out.value)
        }
    }
}
