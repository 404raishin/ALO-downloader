package com.alo.downloader.data.cookie

import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.model.Platform

enum class CookieSource { WEB_LOGIN, IMPORT }

data class StoredCookies(
    val platform: Platform,
    val cookies: List<CookieEntry>,
    val savedAt: Long,
    val source: CookieSource,
    /** The site refused these cookies; stays set until new ones are saved. */
    val expired: Boolean = false,
)
