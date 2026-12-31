package com.alo.downloader.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import com.alo.downloader.R
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.host.windows.FileDialogs
import com.alo.downloader.host.windows.Folders
import com.alo.downloader.platform.AppWindow
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.platform.fileAt
import kotlinx.coroutines.launch
import java.io.IOException

/** Returns what opens Explorer's folder window; [onPicked] gets the folder's address. */
@Composable
fun rememberFolderChooser(onPicked: (String) -> Unit): (current: String?) -> Unit {
    val scope = rememberCoroutineScope()
    val platform = LocalUiPlatform.current
    val title = stringResource(R.string.choose_save_folder)
    return { current ->
        scope.launch {
            try {
                FileDialogs.pickFolder(AppWindow.handle, title, current?.let(::fileAt) ?: Folders.downloads())?.let { onPicked(it.toFileUri()) }
            } catch (e: IOException) {
                platform.toast(platform.get(R.string.file_window_failed, e.message.orEmpty()))
            }
        }
    }
}

/** Returns what opens Explorer's file window for a text file; reading it gives null or throws when it cannot be read. */
@Composable
fun rememberFileOpener(onPicked: (read: () -> String?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val platform = LocalUiPlatform.current
    val title = stringResource(R.string.choose_cookie_file)
    val types = listOf("cookies.txt, JSON" to "*.txt;*.json", stringResource(R.string.all_files) to "*.*")
    return {
        scope.launch {
            try {
                FileDialogs.pickFile(AppWindow.handle, title, types)?.let { file -> onPicked { file.readText() } }
            } catch (e: IOException) {
                platform.toast(platform.get(R.string.file_window_failed, e.message.orEmpty()))
            }
        }
    }
}
