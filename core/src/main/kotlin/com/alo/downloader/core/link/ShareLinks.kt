package com.alo.downloader.core.link

import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import java.net.URI
import java.net.URLDecoder

/** The "/share/CODE" links of Meta's apps, which say nothing about the post until they are followed. */
object ShareLinks {
    private val sites = setOf(Platform.FACEBOOK, Platform.INSTAGRAM, Platform.THREADS)

    fun isShareLink(url: String): Boolean {
        val s = path(url).split('/').filter { it.isNotEmpty() }
        return s.size >= 2 && s[0] == "share" && PlatformResolver.resolve(url) in sites
    }

    /**
     * Where a redirect from [url] to [location] leads. A logged-out visitor is sent to the login
     * page, whose address names the post. Null when that is another site or no post at all.
     */
    fun target(url: String, location: String): String? {
        val next = runCatching { URI(url).resolve(location.trim()) }.getOrNull() ?: return null
        val to = if (next.path.orEmpty().trimEnd('/').endsWith("/login") || next.path.orEmpty().startsWith("/login")) {
            next.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("next=") }
                ?.let { runCatching { URI(url).resolve(URLDecoder.decode(it.removePrefix("next="), "UTF-8")).toString() }.getOrNull() }
                ?: return null
        } else {
            next.toString()
        }
        if (!to.startsWith("https://") || PlatformResolver.resolve(to) != PlatformResolver.resolve(url)) return null
        return to.takeIf { path(it).length > 1 && !path(it).startsWith("/login") }
    }

    private fun path(url: String): String = runCatching { URI(url.trim()).path.orEmpty() }.getOrDefault("")
}
