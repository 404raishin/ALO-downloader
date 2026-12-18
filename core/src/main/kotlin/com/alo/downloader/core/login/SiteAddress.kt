package com.alo.downloader.core.login

import java.net.URI

/** Web addresses for logging in to any website, not only the built-in platforms. */
object SiteAddress {
    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

    /** Second-level labels under a two-letter country ending, as in example.co.uk or example.com.my. */
    private val SECOND_LEVEL = setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gob", "mil")

    /**
     * Turns what the user typed ("example.com", "https://example.com/login") into an
     * http(s) address, or null when it is not one.
     */
    fun normalize(input: String): String? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val url = if (SCHEME.containsMatchIn(text)) text else "https://$text"
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = uri.host?.lowercase() ?: return null
        if ('.' !in host || host.startsWith('.') || host.endsWith('.')) return null
        return url
    }

    fun hostOf(url: String): String? = runCatching { URI(url).host?.lowercase() }.getOrNull()

    /**
     * The site a host or cookie domain belongs to: "www.news.example.co.uk" and
     * ".example.co.uk" are both "example.co.uk". Used to group and remove cookies per site.
     */
    fun siteOf(hostOrDomain: String): String {
        val labels = hostOrDomain.trim().trimStart('.').lowercase().split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return labels.joinToString(".")
        val (second, top) = labels.takeLast(2)
        val keep = if (second in SECOND_LEVEL && top.length == 2) 3 else 2
        return labels.takeLast(keep).joinToString(".")
    }

    /** True when [host] belongs to the same site as [site] (as returned by [siteOf]). */
    fun sameSite(host: String, site: String): Boolean = siteOf(host) == site
}
