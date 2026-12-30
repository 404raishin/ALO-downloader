package com.alo.downloader.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The language chosen for ALO as a tag like "zh-CN"; empty follows the system. Placeholder: forgotten on exit. */
object AppLanguage {
    var tag: String by mutableStateOf("")
}
