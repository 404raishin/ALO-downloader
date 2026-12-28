package com.alo.downloader.core.instagram

import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URI

/** One picture or video of a post. [dashManifest] may offer a better quality than [url]. */
data class InstagramFile(val url: String, val isVideo: Boolean, val height: Int, val dashManifest: String?) {
    /** The best height in [dashManifest], 0 without one. */
    val dashHeight: Int
        get() = dashManifest?.let { m -> HEIGHT.findAll(m).maxOfOrNull { it.groupValues[1].toInt() } } ?: 0

    private companion object {
        // Not maxHeight="…", which some manifests set above what they offer.
        val HEIGHT = Regex("""\sheight="(\d{2,5})"""")
    }
}

data class InstagramPost(val code: String, val username: String, val caption: String, val files: List<InstagramFile>) {
    /** Name of file [index] (0-based), without extension. */
    fun fileTitle(index: Int): String = fileTitle(username, code, index, files.size)

    val title: String get() = title(username, caption, code)

    companion object {
        fun fileTitle(username: String, code: String, index: Int, count: Int): String =
            listOfNotNull(username.ifEmpty { "Instagram" }, code, (index + 1).toString().takeIf { count > 1 }).joinToString(" ")

        fun title(username: String, caption: String, code: String): String {
            val firstLine = caption.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80)
            return listOfNotNull(username.ifEmpty { null }, firstLine).joinToString(": ").ifEmpty { code }
        }
    }
}

/** What ALO's browser saw after opening a post. */
data class InstagramPageRaw(
    /** The page script's answer (see `InstagramPageScript`), as `evaluateJavascript` returned it. */
    val script: String?,
    /** HTTP status of the page itself when it was an error, else 0. */
    val pageStatus: Int,
    /** Whether the browser still held a session cookie at the end. */
    val sessionAlive: Boolean,
    /** Where the browser ended up; may have moved on after [script] ran. */
    val finalUrl: String? = null,
    /** False when no login was saved for the site (Threads shows public posts without one). */
    val hadLogin: Boolean = true,
)

sealed interface InstagramPageResult {
    data class Found(val post: InstagramPost) : InstagramPageResult

    /** [final]: waiting longer cannot help. */
    data class Failed(val reason: FailureReason, val message: String, val final: Boolean = false) : InstagramPageResult
}

object InstagramPage {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Why ALO's browser must stop at [href], or null for an ordinary page. ALO never fills in or
     * clicks through Instagram's own checks; the user does that.
     */
    fun stopReason(href: String?): FailureReason? {
        val uri = runCatching { URI(href.orEmpty()) }.getOrNull() ?: return null
        val path = uri.path ?: return null
        return when {
            uri.host != null && PlatformResolver.fromHost(uri.host) == Platform.THREADS -> when {
                CHECK_PATHS.any { path.startsWith(it) } -> FailureReason.ACCOUNT_CHECK
                path.startsWith("/login") -> FailureReason.COOKIE_EXPIRED
                else -> null
            }
            CHECK_PATHS.any { path.startsWith(it) } -> FailureReason.ACCOUNT_CHECK
            // A login Instagram no longer accepts lands on the login page or the home page.
            path.startsWith("/accounts/login") || path == "/" -> FailureReason.COOKIE_EXPIRED
            else -> null
        }
    }

    fun read(raw: InstagramPageRaw): InstagramPageResult {
        val answer = parse(raw.script)
        val item = answer?.get("item") as? JsonObject
        post(item)?.let { return InstagramPageResult.Found(it) }
        if (item != null) return InstagramPageResult.Failed(FailureReason.NO_MEDIA, "This post has no photo or video", final = true)
        return failure(
            raw,
            (answer?.get("status") as? JsonPrimitive)?.intOrNull ?: 0,
            answer?.str("message").orEmpty(),
            answer?.str("href"),
        )
    }

    /** Why a round of listing stopped, or null when the site did not refuse anything. */
    fun refusal(raw: InstagramPageRaw, part: ListPart?): InstagramPageResult.Failed? =
        failure(raw, part?.status ?: 0, part?.message.orEmpty(), part?.href).takeIf { it.reason != FailureReason.NO_MEDIA }

    private fun failure(raw: InstagramPageRaw, status: Int, message: String, href: String?): InstagramPageResult.Failed {
        val reason = stopReason(raw.finalUrl) ?: stopReason(href)
            ?: when {
                "checkpoint_required" in message || "challenge_required" in message -> FailureReason.ACCOUNT_CHECK
                raw.pageStatus == 429 || status == 429 || "wait a few minutes" in message ||
                    "feedback_required" in message -> FailureReason.RATE_LIMITED
                !raw.sessionAlive || "login_required" in message ||
                    raw.pageStatus == 401 || status == 401 -> FailureReason.COOKIE_EXPIRED
                // Refused without a reason: stop as well, rather than let another engine ask.
                raw.pageStatus == 403 || status == 403 -> FailureReason.RATE_LIMITED
                raw.pageStatus == 404 || status == 404 -> FailureReason.NOT_FOUND
                else -> FailureReason.NO_MEDIA
            }
        val detail = listOfNotNull(
            "page HTTP ${raw.pageStatus}".takeIf { raw.pageStatus != 0 },
            "data HTTP $status".takeIf { status != 0 },
            message.take(200).ifEmpty { null },
            "session cookie gone".takeIf { !raw.sessionAlive },
            // Where a share link led is the first thing to know when it fails.
            runCatching { URI(raw.finalUrl.orEmpty()).path }.getOrNull()?.takeIf { reason == FailureReason.NO_MEDIA && it.length > 1 }?.let { "at $it" },
        ).joinToString(", ")
        val shown = if (reason == FailureReason.COOKIE_EXPIRED && !raw.hadLogin) FailureReason.LOGIN_REQUIRED else reason
        return InstagramPageResult.Failed(shown, SUMMARY.getValue(shown) + if (detail.isEmpty()) "" else " ($detail)")
    }

    private fun post(item: JsonObject?): InstagramPost? {
        item ?: return null
        val files = (item["files"] as? JsonArray).orEmpty().mapNotNull { element ->
            val f = element as? JsonObject ?: return@mapNotNull null
            val video = f.str("v")
            if (video != null) {
                InstagramFile(video, isVideo = true, height = f.int("vh"), dashManifest = f.str("d"))
            } else {
                f.str("i")?.let { InstagramFile(it, isVideo = false, height = f.int("ih"), dashManifest = null) }
            }
        }
        if (files.isEmpty()) return null
        return InstagramPost(item.str("code").orEmpty(), item.str("user").orEmpty(), item.str("caption").orEmpty(), files)
    }

    private fun parse(script: String?): JsonObject? = runCatching {
        val element = json.parseToJsonElement(script.orEmpty())
        // evaluateJavascript wraps a returned string in a JSON string literal.
        val inner = if (element is JsonPrimitive) json.parseToJsonElement(element.content) else element
        inner as? JsonObject
    }.getOrNull()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int = (this[key] as? JsonPrimitive)?.intOrNull ?: 0

    private val CHECK_PATHS = listOf("/challenge", "/checkpoint", "/auth_platform", "/accounts/suspended", "/accounts/disabled")

    private val SUMMARY = mapOf(
        FailureReason.ACCOUNT_CHECK to "Instagram wants to check the account (checkpoint_required)",
        FailureReason.RATE_LIMITED to "Instagram refuses more requests for now",
        FailureReason.COOKIE_EXPIRED to "Instagram did not accept the saved login",
        FailureReason.LOGIN_REQUIRED to "The site shows this only after a login",
        FailureReason.NOT_FOUND to "Instagram says this page does not exist",
        FailureReason.NO_MEDIA to "No media found on the page",
    )
}
