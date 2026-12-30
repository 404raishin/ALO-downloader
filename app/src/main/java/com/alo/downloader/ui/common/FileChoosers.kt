package com.alo.downloader.ui.common

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/** Returns what opens the system's folder window; [onPicked] gets the folder's address. */
@Composable
fun rememberFolderChooser(onPicked: (String) -> Unit): (current: String?) -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onPicked(uri.toString())
    }
    return { launcher.launch(null) }
}

/** Returns what opens the system's file window for a text file; reading it gives null or throws when it cannot be read. */
@Composable
fun rememberFileOpener(onPicked: (read: () -> String?) -> Unit): () -> Unit {
    val resolver = LocalContext.current.contentResolver
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPicked { resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }
    }
    return { launcher.launch(arrayOf("text/plain", "text/*", "application/json", "application/octet-stream", "*/*")) }
}
