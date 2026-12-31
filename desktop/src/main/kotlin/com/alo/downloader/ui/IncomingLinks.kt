package com.alo.downloader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import com.alo.downloader.R
import com.alo.downloader.core.link.LinkExtractor
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.picker.MediaPickerViewModel
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.ui.configure.ConfigureSheet
import com.alo.downloader.ui.picker.MediaPickerHost
import kotlinx.coroutines.flow.Flow

/** Links dropped on the window or given at start: what "Share → ALO" does on the phone. */
@Composable
fun IncomingLinks(texts: Flow<String>, settings: SettingsRepository, picker: MediaPickerViewModel = hiltViewModel()) {
    val ui = LocalUiPlatform.current
    var sheetText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(texts) {
        texts.collect { text ->
            val links = LinkExtractor.extractAll(text)
            val profile = links.size == 1 && picker.flow.isProfile(links.single())
            when {
                links.isEmpty() -> ui.toast(R.string.no_link_found)
                settings.current().configureBeforeDownload && !profile ->
                    sheetText = (listOfNotNull(sheetText) + links).joinToString("\n")
                else -> picker.flow.submit(links.map { DownloadManager.Request(it, priority = 1) }) { count ->
                    if (count > 0) ui.toast(ui.plural(R.plurals.queued_count, count, count))
                }
            }
        }
    }
    MediaPickerHost(picker.flow)
    sheetText?.let { ConfigureSheet(text = it, onDismiss = { sheetText = null }) }
}
