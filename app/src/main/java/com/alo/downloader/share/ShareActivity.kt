package com.alo.downloader.share

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.alo.downloader.R
import com.alo.downloader.core.link.LinkExtractor
import com.alo.downloader.data.settings.AppSettings
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.picker.MediaPickerViewModel
import com.alo.downloader.platform.AndroidUiPlatform
import com.alo.downloader.platform.LocalUiPlatform
import com.alo.downloader.ui.configure.ConfigureSheet
import com.alo.downloader.ui.picker.MediaPickerHost
import com.alo.downloader.ui.theme.AloTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Invisible activity behind "Share → ALO". By default it queues the link(s) with the
 * default options and closes, so the user stays in the app they shared from. With
 * "Choose format before downloading" on, it shows the format sheet on top instead.
 */
@AndroidEntryPoint
class ShareActivity : AppCompatActivity() {
    @Inject lateinit var settingsRepository: SettingsRepository
    private val picker: MediaPickerViewModel by viewModels()

    private val uiPlatform by lazy { AndroidUiPlatform(this) }

    private var handled = false
    private var overlayShown = false

    /** Shares still reading the settings, not yet in the sheet or the picker flow. */
    private var starting = 0

    /** Links in the format sheet; null while it is closed. */
    private val sheetText = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            // The shared links were handled already; without them this is an invisible screen in the way.
            finish()
            return
        }
        // The clipboard can only be read once the window has focus (Android 10+).
        if (intent?.action != ACTION_CLIPBOARD) {
            handled = true
            handle(SharedText.from(intent))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handled = false
        if (intent.action != ACTION_CLIPBOARD) {
            handled = true
            handle(SharedText.from(intent))
        } else if (hasWindowFocus()) {
            handled = true
            handle(uiPlatform.clipboardText())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !handled && intent?.action == ACTION_CLIPBOARD) {
            handled = true
            handle(uiPlatform.clipboardText())
        }
    }

    private fun handle(text: String?) {
        val links = LinkExtractor.extractAll(text)
        if (links.isEmpty()) {
            uiPlatform.toast(R.string.no_link_found)
            finishIfIdle()
            return
        }
        starting++
        lifecycleScope.launch {
            val profile = links.size == 1 && picker.flow.isProfile(links.single())
            if (settingsRepository.current().configureBeforeDownload && !profile) {
                // A second share while the sheet is open adds its links to the first ones.
                sheetText.value = (listOfNotNull(sheetText.value) + links).joinToString("\n")
                starting--
                showOverlay()
            } else {
                queue(links)
            }
        }
    }

    private suspend fun queue(links: List<String>) {
        val requests = links.map { DownloadManager.Request(it, priority = 1) }
        // Website and Telegram links: show what they hold and let the user pick.
        if (picker.flow.needsListing(requests)) showOverlay()
        starting--
        picker.flow.submit(requests) { count ->
            if (count > 0) uiPlatform.toast(uiPlatform.plural(R.plurals.queued_count, count, count))
            finishIfIdle()
        }
    }

    /** Another share may still be in the picker or the format sheet; closing would drop its links. */
    private fun finishIfIdle() {
        if (starting == 0 && picker.flow.isIdle && sheetText.value == null) finish()
    }

    private fun showOverlay() {
        if (overlayShown) return
        overlayShown = true
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            AloTheme(settings) {
                CompositionLocalProvider(LocalUiPlatform provides uiPlatform) {
                    MediaPickerHost(picker.flow)
                    sheetText.value?.let { text ->
                        ConfigureSheet(
                            text = text,
                            onDismiss = {
                                sheetText.value = null
                                finishIfIdle()
                            },
                        )
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_CLIPBOARD = "com.alo.downloader.action.DOWNLOAD_CLIPBOARD"

        fun clipboardIntent(context: Context): Intent =
            Intent(context, ShareActivity::class.java).setAction(ACTION_CLIPBOARD)
    }
}
