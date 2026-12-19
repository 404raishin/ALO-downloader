package com.alo.downloader

import android.graphics.Bitmap
import android.os.Environment
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alo.downloader.di.AppEntryPoint
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.picker.MediaPickerFlow
import com.alo.downloader.ui.picker.MediaPickerHost
import com.alo.downloader.ui.theme.AloTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Throwaway: a screenshot of the page-scan picker with its "Save in folder" field (not merged). */
@RunWith(AndroidJUnit4::class)
class ScreenshotCapture {
    @get:Rule val compose = createComposeRule()

    @Test
    fun pageScanPicker() {
        val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)
        val flow = MediaPickerFlow(MainScope(), graph.mediaLister(), graph.downloadManager())
        compose.setContent { AloTheme { MediaPickerHost(flow) } }
        compose.runOnIdle {
            flow.findInPage(DownloadManager.Request("https://en.wikipedia.org/wiki/Cat")) { _, _ -> }
        }
        val start = System.currentTimeMillis()
        while (flow.state.value !is MediaPickerFlow.State.Picking && System.currentTimeMillis() - start < 120_000) {
            Thread.sleep(1_000)
            if (flow.state.value is MediaPickerFlow.State.Analysing && System.currentTimeMillis() - start in 8_000..9_500) shot("scanning")
        }
        compose.waitForIdle()
        Thread.sleep(6_000) // thumbnails
        shot("picker")
    }

    private fun shot(name: String) {
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ALO-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        runBlocking { }
    }
}
