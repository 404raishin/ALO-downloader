package com.alo.downloader.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

val dynamicColorAvailable: Boolean get() = false

/** The colours of the user's system, or null when it has none. */
@Composable
fun dynamicColorScheme(dark: Boolean): ColorScheme? = null
