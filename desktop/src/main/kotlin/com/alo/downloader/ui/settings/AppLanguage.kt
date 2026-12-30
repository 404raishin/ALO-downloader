package com.alo.downloader.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alo.downloader.host.AppLog
import java.io.File
import java.io.IOException
import java.util.Locale

/** The language chosen for ALO as a tag like "zh-CN"; empty follows Windows. */
object AppLanguage {
    private val windows: Locale = Locale.getDefault()
    private var file: File? = null
    private var chosen: String by mutableStateOf("")

    var tag: String
        get() = chosen
        set(value) {
            chosen = value
            // Material's own words (date picker, search) and dates follow Java's language.
            Locale.setDefault(if (value.isEmpty()) windows else Locale.forLanguageTag(value))
            try {
                file?.writeText(value)
            } catch (e: IOException) {
                AppLog.write('W', "AppLanguage", "Could not keep the language", e)
            }
        }

    /** Before the first window: the choice of the last session. */
    fun open(folder: File) {
        val saved = File(folder, "language.txt")
        if (saved.isFile) tag = runCatching { saved.readText().trim() }.getOrDefault("")
        file = saved
    }
}
