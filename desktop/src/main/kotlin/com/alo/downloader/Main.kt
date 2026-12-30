package com.alo.downloader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.alo.downloader.host.windows.Folders
import com.alo.downloader.host.windows.SingleInstance
import com.alo.downloader.host.windows.UpdateInstaller
import com.alo.downloader.update.WindowsPackages
import java.io.File
import kotlin.concurrent.thread
import kotlin.system.exitProcess

// Placeholder until the real screens are merged.
fun main(arguments: Array<String>) {
    SingleInstance.claim(Folders.appData(), arguments.toList()) { println("second start: $it") } ?: exitProcess(0)
    // Only for tools/test-installer.py: the update as the Install button starts it.
    val update = arguments.getOrNull(0)?.removePrefix("--test-update=")?.takeIf { it != arguments[0] }
    if (update != null) thread {
        Thread.sleep(8000)
        UpdateInstaller.start(File(update), WindowsPackages.program!!)
        exitProcess(0)
    }
    application {
        Window(onCloseRequest = ::exitApplication, title = "ALO", icon = painterResource(R.drawable.alo_logo)) {
            MaterialTheme { Surface { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("ALO ${BuildConfig.VERSION_NAME}") } } }
        }
    }
}
