package com.alo.downloader.data.cookie

import com.alo.downloader.core.cookie.CookieEntry

/** The browser the user logs in with: ALO's own WebView on the phone, a browser window on Windows. */
interface LoginBrowser {
    /** Brings [cookies] and [cookieHeader] up to date with what its pages have set. */
    suspend fun sync()

    /** Its cookies for [hosts]; the same one may come once per host. Must not block. */
    fun cookies(hosts: Collection<String>): List<CookieEntry>

    /** The Cookie header it sends to [url], or null. Must not block. */
    fun cookieHeader(url: String): String?

    /** Logs it out of [hosts] by dropping all their cookies. */
    suspend fun forget(hosts: Collection<String>)

    /** The user agent its pages see. */
    fun userAgent(): String
}
