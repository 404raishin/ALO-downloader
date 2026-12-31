package com.alo.downloader.platform

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/** The app's texts in the user's language, for code outside Compose. */
interface AppStrings {
    fun get(@StringRes id: Int, vararg args: Any): String
    fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String
}
