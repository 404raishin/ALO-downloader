package com.alo.downloader.data.cookie

import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.model.Platform
import javax.inject.Inject
import javax.inject.Singleton

// Placeholder until the Windows version of this class is written.
@Singleton
class CookieVault @Inject constructor() {
    val isAvailable: Boolean get() = false

    fun get(platform: Platform): StoredCookies? = null

    fun put(platform: Platform, cookies: List<CookieEntry>, source: CookieSource) = Unit

    fun markExpired(platform: Platform) = Unit

    fun clear(platform: Platform) = Unit

    fun getSecret(name: String): String? = null

    fun putSecret(name: String, value: String?) = Unit
}
