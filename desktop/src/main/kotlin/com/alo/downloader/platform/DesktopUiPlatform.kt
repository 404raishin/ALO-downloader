package com.alo.downloader.platform

import com.alo.downloader.R
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.host.windows.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import javax.inject.Inject
import javax.inject.Singleton

/** A short message at the bottom of the window, Android's "toast". */
data class Toast(val text: String, val long: Boolean)

@Singleton
class DesktopUiPlatform @Inject constructor(private val strings: DesktopStrings) : UiPlatform, AppStrings by strings {
    val toasts = MutableSharedFlow<Toast>(extraBufferCapacity = 16)

    // Opening a file can take Windows a second or more; the window must not freeze meanwhile.
    private val scope = CoroutineScope(Dispatchers.IO)
    @Volatile private var copiedHere: String? = null

    override fun toast(text: String) {
        toasts.tryEmit(Toast(text, long = false))
    }

    override fun longToast(text: String) {
        toasts.tryEmit(Toast(text, long = true))
    }

    override fun copy(text: String, said: Int) {
        // Windows lets one program at a time use the clipboard.
        val done = runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }.isSuccess
        if (!done) return toast(R.string.copy_failed)
        copiedHere = text
        toast(said)
    }

    override fun clipboardText(ownToo: Boolean): String? {
        val text = runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
        }.getOrNull()?.takeIf { it.isNotBlank() }
        return if (!ownToo && text == copiedHere) null else text
    }

    override fun openLink(url: String) {
        scope.launch { if (!Shell.browse(url)) toast(R.string.open_link_failed) }
    }

    override fun openFile(file: DownloadedFileEntity) = withFile(file, Shell::open)

    override fun shareFile(file: DownloadedFileEntity) = withFile(file, Shell::reveal)

    private fun withFile(file: DownloadedFileEntity, action: (java.io.File) -> Boolean) {
        scope.launch {
            val target = fileAt(file.uri)
            when {
                target == null || !target.exists() -> toast(R.string.file_gone)
                !action(target) -> toast(R.string.no_app_for_file)
            }
        }
    }
}
