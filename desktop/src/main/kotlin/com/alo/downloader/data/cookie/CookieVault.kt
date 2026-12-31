package com.alo.downloader.data.cookie

import android.util.Log
import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.cookie.NetscapeCookies
import com.alo.downloader.core.model.Platform
import com.alo.downloader.host.windows.SecretCipher
import com.alo.downloader.host.windows.SecretStore
import com.alo.downloader.platform.AppDirs
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The saved logins and other small secrets, sealed by Windows for this user (DPAPI). */
@Singleton
class CookieVault @Inject constructor(dirs: AppDirs) {
    private val store = SecretCipher.ofThisUser()?.let { SecretStore(File(dirs.data, "logins.bin"), it) }

    init {
        // Lent to an engine when ALO was ended or crashed; every new copy is made after this.
        (dirs.cache.walk().maxDepth(2) + File(dirs.data, "work").walk().maxDepth(3)).filter { it.name == "cookies.txt" }.forEach { it.delete() }
    }

    val isAvailable: Boolean get() = store != null

    fun get(platform: Platform): StoredCookies? {
        val s = store ?: return null
        val cookies = NetscapeCookies.parse(s.get(key(platform)) ?: return null)
        if (cookies.isEmpty()) return null
        return StoredCookies(
            platform = platform,
            cookies = cookies,
            savedAt = s.get(key(platform) + SAVED_AT)?.toLongOrNull() ?: 0,
            source = CookieSource.entries.firstOrNull { it.name == s.get(key(platform) + SOURCE) } ?: CookieSource.IMPORT,
            expired = s.get(key(platform) + EXPIRED) != null,
        )
    }

    fun put(platform: Platform, cookies: List<CookieEntry>, source: CookieSource) = edit(
        key(platform) to NetscapeCookies.serialize(cookies),
        key(platform) + SAVED_AT to System.currentTimeMillis().toString(),
        key(platform) + SOURCE to source.name,
        key(platform) + EXPIRED to null,
    )

    fun markExpired(platform: Platform) = edit(key(platform) + EXPIRED to "1")

    fun clear(platform: Platform) =
        edit(key(platform) to null, key(platform) + SAVED_AT to null, key(platform) + SOURCE to null, key(platform) + EXPIRED to null)

    fun getSecret(name: String): String? = store?.get("secret.$name")

    fun putSecret(name: String, value: String?) = edit("secret.$name" to value)

    private fun edit(vararg changes: Pair<String, String?>) {
        try {
            store?.edit(mapOf(*changes))
        } catch (e: IOException) {
            Log.e("CookieVault", "Could not save the logins", e)
        }
    }

    private fun key(platform: Platform) = "cookies.${platform.id}"

    private companion object {
        const val SAVED_AT = ".savedAt"
        const val SOURCE = ".source"
        const val EXPIRED = ".expired"
    }
}
