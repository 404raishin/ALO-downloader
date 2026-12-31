package com.alo.downloader.ui.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/** The language chosen for ALO as a tag like "zh-CN"; empty follows the system. */
object AppLanguage {
    var tag: String
        get() = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        set(value) = AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(value))
}
