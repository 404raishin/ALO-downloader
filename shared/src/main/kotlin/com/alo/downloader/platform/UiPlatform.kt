package com.alo.downloader.platform

import androidx.annotation.StringRes
import androidx.compose.runtime.staticCompositionLocalOf
import com.alo.downloader.R
import com.alo.downloader.data.db.DownloadedFileEntity

/** What the screens ask of the device around them. */
interface UiPlatform : AppStrings {
    fun toast(text: String)

    fun toast(@StringRes id: Int) = toast(get(id))

    /** For a sentence that takes longer to read. */
    fun longToast(text: String) = toast(text)

    /** Copies and says so with [said]. */
    fun copy(text: String, @StringRes said: Int = R.string.copied)

    /** Text in the clipboard, or null when it is empty or ALO put it there itself and [ownToo] is false. */
    fun clipboardText(ownToo: Boolean = true): String?

    fun openLink(url: String)

    /** Opens a downloaded file in the app the user has for it. */
    fun openFile(file: DownloadedFileEntity)

    /** Hands a downloaded file to another app; on Windows, shows it in its folder. */
    fun shareFile(file: DownloadedFileEntity)
}

val LocalUiPlatform = staticCompositionLocalOf<UiPlatform> { error("no UiPlatform") }
