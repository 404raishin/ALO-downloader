package com.alo.downloader.host.browser

import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.cookie.CookieHandoff
import com.alo.downloader.core.cookie.NetscapeCookies
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/** All cookies the browser holds, with what a site's own scripts cannot see. */
suspend fun BrowserInstance.cookies(): List<CookieEntry> =
    (cdp.send("Storage.getCookies")["cookies"] as? JsonArray).orEmpty().mapNotNull { element ->
        val c = element as JsonObject
        // Cookies of a frame inside another site; cookies.txt cannot say so.
        if (c["partitionKey"] != null) return@mapNotNull null
        val domain = c.text("domain") ?: return@mapNotNull null
        CookieEntry(
            domain = domain,
            includeSubdomains = domain.startsWith("."),
            path = c.text("path") ?: "/",
            secure = c.flag("secure"),
            expiresAt = (c["expires"] as? JsonPrimitive)?.doubleOrNull?.toLong()?.coerceAtLeast(0) ?: 0,
            name = c.text("name").orEmpty(),
            value = c.text("value").orEmpty(),
            httpOnly = c.flag("httpOnly"),
        )
    }

suspend fun BrowserInstance.clearCookies() {
    cdp.send("Storage.clearCookies")
}

/** Adds [cookies]; the ones a browser would refuse are left out. */
suspend fun BrowserInstance.addCookies(cookies: List<CookieEntry>) {
    val now = System.currentTimeMillis() / 1000
    val params = NetscapeCookies.merge(emptyList(), cookies).mapNotNull { cookieParams(it, now) }.flatMap { cookie ->
        // Chromium sends a cookie only to the scheme it was set from.
        if (cookie.flag("secure")) listOf(cookie) else listOf(cookie, cookie.fromHttp())
    }
    if (params.isEmpty()) return
    val all = runCatching { setCookies(params) }
    // One bad cookie makes the browser refuse the whole list.
    if (all.exceptionOrNull() is BrowserException) params.forEach { runCatching { setCookies(listOf(it)) } }
}

private suspend fun BrowserInstance.setCookies(params: List<JsonObject>) {
    cdp.send("Storage.setCookies", buildJsonObject { put("cookies", JsonArray(params)) })
}

private fun JsonObject.fromHttp() = JsonObject(this + ("url" to JsonPrimitive(text("url").orEmpty().replaceFirst("https:", "http:"))))

private fun cookieParams(cookie: CookieEntry, now: Long): JsonObject? {
    val set = CookieHandoff.toSetCookie(cookie, now) ?: return null
    val attributes = set.header.split("; ").drop(1).associate { it.substringBefore('=') to it.substringAfter('=') }
    return buildJsonObject {
        put("url", set.url)
        put("name", cookie.name.trim())
        put("value", cookie.value)
        // Without a domain the cookie is for this one host only.
        attributes["Domain"]?.let { put("domain", it) }
        put("path", attributes.getValue("Path"))
        put("secure", "Secure" in attributes)
        put("httpOnly", cookie.httpOnly)
        if (cookie.expiresAt > 0) put("expires", cookie.expiresAt)
    }
}

/** Removes every cookie [matches] says yes to and returns how many there were. */
suspend fun BrowserInstance.removeCookies(matches: (CookieEntry) -> Boolean): Int {
    val found = (cdp.send("Storage.getCookies")["cookies"] as? JsonArray).orEmpty().map { it as JsonObject }
        .filter { c -> matches(CookieEntry(c.text("domain").orEmpty(), true, "/", true, 0, c.text("name").orEmpty(), "")) }
    if (found.isEmpty()) return 0
    val page = pages.value.values.firstOrNull() ?: throw BrowserException("no page")
    val session = cdp.send("Target.attachToTarget", buildJsonObject { put("targetId", page.targetId); put("flatten", true) }).text("sessionId")
    for (c in found) {
        cdp.send(
            "Network.deleteCookies",
            buildJsonObject {
                put("name", c.text("name"))
                put("domain", c.text("domain"))
                put("path", c.text("path"))
                c["partitionKey"]?.let { put("partitionKey", it) }
            },
            session,
        )
    }
    cdp.send("Target.detachFromTarget", buildJsonObject { put("sessionId", session) })
    return found.size
}

private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
