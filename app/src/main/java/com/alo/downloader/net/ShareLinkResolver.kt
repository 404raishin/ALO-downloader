package com.alo.downloader.net

import android.util.Log
import com.alo.downloader.core.link.ShareLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Finds the post behind a share link, which yt-dlp and gallery-dl do not know. Sends no login. */
@Singleton
class ShareLinkResolver @Inject constructor(private val http: OkHttpClient) {
    /** The post's address, or [url] itself when the site does not tell. */
    suspend fun resolve(url: String, proxy: String?): String {
        if (!ShareLinks.isShareLink(url)) return url
        val client = http.withProxy(proxy).newBuilder().followRedirects(false).callTimeout(10, TimeUnit.SECONDS).build()
        var at = url
        try {
            repeat(MAX_HOPS) {
                val location = runInterruptible(Dispatchers.IO) {
                    client.newCall(Request.Builder().url(at).header("User-Agent", USER_AGENT).build()).execute()
                        .use { r -> if (r.isRedirect) r.header("Location") else null }
                } ?: return at
                at = ShareLinks.target(at, location) ?: return at
                if (!ShareLinks.isShareLink(at)) return at
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "share link not resolved: $e")
        }
        return at
    }

    private companion object {
        const val TAG = "ShareLinkResolver"
        const val MAX_HOPS = 4
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
