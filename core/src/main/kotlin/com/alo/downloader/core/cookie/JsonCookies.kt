package com.alo.downloader.core.cookie

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Reads cookies exported as JSON by browser extensions and tools:
 * - Cookie-Editor, EditThisCookie, Get cookies.txt LOCALLY (JSON mode): an array of
 *   `{domain, name, value, path, expirationDate, hostOnly, httpOnly, secure, session}`
 * - Chrome DevTools, Puppeteer, Playwright, Selenium: `expires` or `expiry` instead of
 *   `expirationDate`, -1 for session cookies
 * - Wrapped lists: `{"cookies": [...]}` (Playwright storage state, J2TEAM Cookies)
 * - Cookie Quick Manager (Firefox): `"Host raw"`, `"Name raw"`, `"Content raw"`, ...
 */
object JsonCookies {
    private val json = Json { isLenient = true }

    /** Throws [IllegalArgumentException] when [text] is not JSON or holds no cookie list. */
    fun parse(text: String): List<CookieEntry> {
        val root = runCatching { json.parseToJsonElement(text.trim().removePrefix("\uFEFF")) }
            .getOrElse { throw IllegalArgumentException("Not a valid JSON file") }
        val list = cookieList(root) ?: throw IllegalArgumentException("No cookie list in this JSON file")
        return list.mapNotNull { (it as? JsonObject)?.let(::entry) }
    }

    private fun cookieList(root: JsonElement): JsonArray? = when (root) {
        is JsonArray -> root
        is JsonObject -> (root["cookies"] as? JsonArray)
            ?: root.values.firstNotNullOfOrNull { (it as? JsonObject)?.get("cookies") as? JsonArray }
        else -> null
    }

    private fun entry(o: JsonObject): CookieEntry? {
        val name = o.string("name", "Name raw") ?: return null
        val rawDomain = o.string("domain", "host", "Host raw")
            ?: o.string("url")?.let(::hostOf)
            ?: return null
        val host = rawDomain.removePrefix("http://").removePrefix("https://").substringBefore('/').trim()
        if (host.isEmpty() || name.isEmpty()) return null
        val hostOnly = o.bool("hostOnly")
            ?: o.bool("This domain only raw")
            ?: !host.startsWith(".")
        // cookies.txt marks "include subdomains" with a leading dot; yt-dlp checks that the two agree.
        val domain = if (hostOnly) host.trimStart('.') else "." + host.trimStart('.')
        val session = o.bool("session") == true
        val expires = if (session) 0L else expiry(o.number("expirationDate", "expires", "expiry", "Expires raw"))
        return CookieEntry(
            domain = domain,
            includeSubdomains = !hostOnly,
            path = o.string("path", "Path raw")?.ifEmpty { "/" } ?: "/",
            secure = o.bool("secure") ?: (o.string("Send for raw")?.contains("secure", ignoreCase = true) ?: false),
            expiresAt = expires,
            name = name,
            value = o.string("value", "Content raw").orEmpty(),
            httpOnly = o.bool("httpOnly", "HTTP only raw") ?: false,
        )
    }

    /** Seconds since 1970; some exporters write milliseconds. Session and invalid values give 0. */
    private fun expiry(value: Double?): Long = when {
        value == null || value <= 0 -> 0L
        value > MILLIS_THRESHOLD -> (value / 1000).toLong()
        else -> value.toLong()
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/').substringBefore(':')

    private fun JsonObject.primitive(vararg keys: String): JsonPrimitive? =
        keys.firstNotNullOfOrNull { this[it] as? JsonPrimitive }

    private fun JsonObject.string(vararg keys: String): String? = primitive(*keys)?.contentOrNull

    private fun JsonObject.number(vararg keys: String): Double? =
        primitive(*keys)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

    private fun JsonObject.bool(vararg keys: String): Boolean? =
        primitive(*keys)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }

    /** Expiry values above this are milliseconds (seconds would be past the year 5000). */
    private const val MILLIS_THRESHOLD = 1e11
}

/** Picks the reader by content: JSON when the file starts with `[` or `{`, else cookies.txt. */
object CookieFiles {
    fun parse(text: String): List<CookieEntry> {
        val start = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').firstOrNull()
        return if (start == '[' || start == '{') JsonCookies.parse(text) else NetscapeCookies.parse(text)
    }
}
