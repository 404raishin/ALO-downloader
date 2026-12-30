package com.alo.downloader.ui.common

import androidx.compose.runtime.Composable
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import javax.swing.JFileChooser

/** Returns what opens the system's folder window; [onPicked] gets the folder's address. */
@Composable
fun rememberFolderChooser(onPicked: (String) -> Unit): (current: String?) -> Unit = { current ->
    val start = current?.let { runCatching { File(URI(it)) }.getOrNull() }
    val window = JFileChooser(start).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
    if (window.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) onPicked(window.selectedFile.toURI().toString())
}

/** Returns what opens the system's file window for a text file; reading it gives null or throws when it cannot be read. */
@Composable
fun rememberFileOpener(onPicked: (read: () -> String?) -> Unit): () -> Unit = {
    val window = FileDialog(null as Frame?, "", FileDialog.LOAD).apply { isVisible = true }
    window.files.firstOrNull()?.let { file -> onPicked { file.readText() } }
}
