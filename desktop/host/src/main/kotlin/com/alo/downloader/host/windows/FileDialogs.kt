package com.alo.downloader.host.windows

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import kotlinx.coroutines.future.await
import java.io.File

/** Explorer's own windows to choose a folder or a file. */
object FileDialogs {
    val available: Boolean get() = onWindows

    /**
     * Null when the user cancelled. [owner] is the handle of the window it belongs to, which stays
     * blocked meanwhile. @throws java.io.IOException when Windows cannot show it.
     */
    suspend fun pickFolder(owner: Long?, title: String, start: File? = null): File? =
        show(owner, title, start, PICK_FOLDERS or PATH_MUST_EXIST, emptyList())

    /** [types]: what the list shows, as label to pattern ("Cookies" to "*.txt;*.json"). */
    suspend fun pickFile(owner: Long?, title: String, types: List<Pair<String, String>> = emptyList(), start: File? = null): File? =
        show(owner, title, start, PATH_MUST_EXIST or FILE_MUST_EXIST, types)

    private suspend fun show(owner: Long?, title: String, start: File?, options: Int, types: List<Pair<String, String>>): File? {
        if (!onWindows) return null
        return onComThread("file-dialog") {
            ComObject.create(FILE_OPEN_DIALOG, IID_FILE_OPEN_DIALOG).use { dialog ->
                dialog.call("SetOptions", 9, options or FORCE_FILE_SYSTEM or NO_CHANGE_DIR)
                dialog.call("SetTitle", 17, WString(title))
                if (types.isNotEmpty()) dialog.call("SetFileTypes", 4, types.size, filterSpecs(types))
                start?.let(::shellItem)?.use { dialog.call("SetFolder", 12, it.pointer) }
                val result = dialog.raw(3, owner?.let { Pointer(it) })
                if (result == CANCELLED) return@use null
                check("Show", result)
                dialog.getObject("GetResult", 20).use { File(path(it)) }
            }
        }.await()
    }

    private fun filterSpecs(types: List<Pair<String, String>>): Pointer {
        val strings = types.flatMap { listOf(it.first, it.second) }
        val chars = strings.map { text ->
            Memory((text.length + 1L) * Native.WCHAR_SIZE).apply { setWideString(0, text) }
        }
        return KeptMemory(chars.size.toLong() * Native.POINTER_SIZE, chars).apply {
            chars.forEachIndexed { i, c -> setPointer(i.toLong() * Native.POINTER_SIZE, c) }
        }
    }

    /** Keeps the texts it points to from being freed first. */
    private class KeptMemory(size: Long, @Suppress("unused") private val kept: List<Pointer>) : Memory(size)

    /** The nearest folder that still exists: the chosen one may be gone or on a drive that is not plugged in. */
    private fun shellItem(folder: File): ComObject? {
        val existing = generateSequence(folder.absoluteFile) { it.parentFile }.firstOrNull { it.isDirectory } ?: return null
        val out = PointerByReference()
        val result = ShellItems.INSTANCE.SHCreateItemFromParsingName(WString(existing.path), null, Guid.IID(IID_SHELL_ITEM), out)
        return if (result < 0) null else ComObject(out.value)
    }

    private fun path(item: ComObject): String {
        val out = PointerByReference()
        item.call("GetDisplayName", 5, FILE_SYSTEM_PATH, out)
        return try {
            out.value.getWideString(0)
        } finally {
            Ole32.INSTANCE.CoTaskMemFree(out.value)
        }
    }

    @Suppress("FunctionName")
    private interface ShellItems : StdCallLibrary {
        fun SHCreateItemFromParsingName(path: WString, bind: Pointer?, iid: Guid.GUID, out: PointerByReference): Int

        companion object {
            val INSTANCE: ShellItems by lazy { Native.load("shell32", ShellItems::class.java) }
        }
    }

    private const val FILE_OPEN_DIALOG = "{DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7}"
    private const val IID_FILE_OPEN_DIALOG = "{D57C7288-D4AD-4768-BE02-9D969532D960}"
    private const val IID_SHELL_ITEM = "{43826D1E-E718-42EE-BC55-A1E261C37BFE}"
    private const val NO_CHANGE_DIR = 0x8
    private const val PICK_FOLDERS = 0x20
    private const val FORCE_FILE_SYSTEM = 0x40
    private const val PATH_MUST_EXIST = 0x800
    private const val FILE_MUST_EXIST = 0x1000
    private const val FILE_SYSTEM_PATH = 0x80058000.toInt()
    private const val CANCELLED = 0x800704C7.toInt()
}
