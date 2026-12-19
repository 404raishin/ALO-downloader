package com.alo.downloader.core.cookie

/**
 * Turns saved cookies back into what a browser's cookie store accepts, so they can be handed to
 * a WebView that runs in another process (ALO's background browser). Android's
 * `CookieManager.setCookie(url, value)` takes one `Set-Cookie` header value per call, together
 * with an address the cookie belongs to.
 */
object CookieHandoff {

    /** One cookie ready for `CookieManager.setCookie(url, header)`. */
    data class SetCookie(val url: String, val header: String)

    /**
     * Builds the `Set-Cookie` value and its address for [cookie], or null when it cannot be
     * handed over: expired, no domain, or a name or value that would break the header.
     */
    fun toSetCookie(cookie: CookieEntry, nowSeconds: Long): SetCookie? {
        if (cookie.isExpired(nowSeconds)) return null
        val host = cookie.domain.trim().trimStart('.').lowercase()
        if (host.isEmpty() || host.any { it.isWhitespace() || it == '/' }) return null
        val name = cookie.name.trim()
        if (name.isEmpty() || name.any { it in BAD_NAME_CHARS || it.isWhitespace() }) return null
        if (cookie.value.any { it == ';' || it == '\r' || it == '\n' }) return null

        val hostOnlyPrefix = name.startsWith("__Host-")
        val path = if (hostOnlyPrefix) "/" else cookie.path.ifBlank { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        val secure = cookie.secure || hostOnlyPrefix || name.startsWith("__Secure-")
        val header = buildString {
            append(name).append('=').append(cookie.value)
            // "__Host-" cookies must not carry a Domain; other cookies saved for ".site" (or with
            // the subdomain flag) are meant for every subdomain, as the site set them.
            if (!hostOnlyPrefix && (cookie.includeSubdomains || cookie.domain.trim().startsWith("."))) {
                append("; Domain=.").append(host)
            }
            append("; Path=").append(path)
            if (cookie.expiresAt > 0) append("; Max-Age=").append(cookie.expiresAt - nowSeconds)
            if (secure) append("; Secure")
            if (cookie.httpOnly) append("; HttpOnly")
        }
        return SetCookie(url = "https://$host$path", header = header)
    }

    /** [toSetCookie] for every cookie; later entries for the same domain, path and name win. */
    fun toSetCookies(cookies: List<CookieEntry>, nowSeconds: Long): List<SetCookie> =
        NetscapeCookies.merge(emptyList(), cookies).mapNotNull { toSetCookie(it, nowSeconds) }

    private const val BAD_NAME_CHARS = "=;,\"()<>@:\\/[]?{}"
}
