package com.alo.downloader.data.cookie

import com.alo.downloader.core.cookie.CookieEntry
import javax.inject.Inject
import javax.inject.Singleton

// Placeholder until the Windows version of this class is written.
@Singleton
class DesktopLoginBrowser @Inject constructor() : LoginBrowser {
    override suspend fun sync() = Unit

    override fun cookies(hosts: Collection<String>): List<CookieEntry> = emptyList()

    override fun cookieHeader(url: String): String? = null

    override suspend fun forget(hosts: Collection<String>) = Unit

    override fun userAgent(): String =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
}
