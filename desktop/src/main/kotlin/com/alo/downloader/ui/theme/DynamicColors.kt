package com.alo.downloader.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.alo.downloader.host.windows.Look

val dynamicColorAvailable: Boolean by lazy { Look.now().accent != null }

/** Material 3 colours from Windows' accent colour, or null when it has none. */
@Composable
fun dynamicColorScheme(dark: Boolean): ColorScheme? {
    val changes = remember { Look.changes() }
    val look by changes.collectAsState(remember { Look.now() })
    val accent = look.accent ?: return null
    return remember(accent, dark) {
        com.materialkolor.dynamicColorScheme(seedColor = Color(0xFF000000 or accent.toLong()), isDark = dark, isAmoled = false)
    }
}
