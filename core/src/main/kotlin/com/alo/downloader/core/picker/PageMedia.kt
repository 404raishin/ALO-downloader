package com.alo.downloader.core.picker

import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.util.FileNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URI
import java.net.URLDecoder

/** A file the user picked from what the background browser found on a page. */
data class PageMediaRef(
    val url: String,
    val kind: MediaKind,
    /** Name to save the file under when the URL does not give a good one. */
    val title: String? = null,
)

/**
 * One thing the background browser found on a page.
 *
 * [source] says where: `img`, `video`, `audio`, `meta` (og:image, og:video, twitter:image),
 * `link` (an `<a href>` that points straight at a media file) or `net` (a request the page made
 * while it played, such as an HLS/DASH manifest).
 */
data class PageFind(
    val url: String,
    val source: String,
    val width: Int? = null,
    val height: Int? = null,
    /** A video's poster picture, shown as its thumbnail in the picker. */
    val poster: String? = null,
    /** What the page says the item is (`video`, `image`), when the URL alone cannot tell. */
    val kindHint: String? = null,
)

/** What the background browser saw on a page. */
data class PageScan(
    val pageUrl: String,
    val title: String?,
    val finds: List<PageFind>,
)

/**
 * The last fallback for websites that yt-dlp and gallery-dl do not support: ALO opens the page in
 * its background browser (with the user's ALO logins), collects every image and video the page
 * shows or loads, and lets the user tick the ones to download.
 *
 * This object holds the pure parts: when to offer it, how the browser's raw findings become a
 * picker listing, and the script result format. The browser itself lives in the app module.
 */
object PageMedia {
    /** At most this many items are shown; pages with endless galleries are cut here. */
    const val MAX_ITEMS = 300

    /** At most this many video files seen only in the page's network requests. */
    const val MAX_NETWORK_FILES = 5

    /**
     * Failures that mean "neither engine found anything on this page", or that the user switched
     * both engines off (then the page scan is the only method left).
     */
    private val nothingFound = setOf(FailureReason.UNSUPPORTED_URL, FailureReason.NO_MEDIA, FailureReason.METHODS_OFF)

    /**
     * Whether to offer "find media in the page" for a failed task: only for general websites, and
     * only when the engines did not find anything there (not when the site refused, needs a login
     * or the network failed: the browser would not help with those).
     */
    fun offerAfterFailure(platform: Platform, reason: FailureReason?): Boolean =
        platform == Platform.GENERIC && reason in nothingFound

    /** Whether the picker may look in the page with the browser when no engine could list it. */
    fun scansFor(platform: Platform): Boolean = platform == Platform.GENERIC

    private val VIDEO_FILE = Regex("""\.(mp4|m4v|mov|webm|mkv)$""", RegexOption.IGNORE_CASE)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Parses what the page script returns: `{"title": "...", "items": [{"u": url, "s": source,
     * "w": width, "h": height, "p": poster, "k": kind}, ...]}`. Broken input gives no items.
     */
    fun parseScript(pageUrl: String, text: String?, network: List<String> = emptyList()): PageScan {
        val raw = text?.trim().orEmpty()
        // evaluateJavascript hands back a JSON string literal when the script returns a string.
        val unquoted = if (raw.startsWith("\"")) {
            runCatching { (json.parseToJsonElement(raw) as? JsonPrimitive)?.contentOrNull }.getOrNull().orEmpty()
        } else {
            raw
        }
        val obj = runCatching { json.parseToJsonElement(unquoted) as? JsonObject }.getOrNull()
        val finds = mutableListOf<PageFind>()
        (obj?.get("items") as? JsonArray)?.forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            val url = item.str("u") ?: return@forEach
            finds += PageFind(
                url = url,
                source = item.str("s") ?: "img",
                width = item.int("w"),
                height = item.int("h"),
                poster = item.str("p"),
                kindHint = item.str("k"),
            )
        }
        network.forEach { finds += PageFind(it, "net") }
        return PageScan(pageUrl, obj?.str("title"), finds)
    }

    /**
     * Turns the browser's findings into a picker listing: relative links resolved, `data:` and
     * `blob:` addresses dropped, duplicates merged, videos first, then pictures in page order.
     */
    fun listing(scan: PageScan): MediaListing {
        val merged = LinkedHashMap<String, Found>()
        var networkFiles = 0
        val manifests = PlayCapture.candidates(
            scan.finds.filter { it.source == "net" }.mapNotNull { resolve(scan.pageUrl, it.url) },
        ).toSet()
        for (find in scan.finds) {
            val url = resolve(scan.pageUrl, find.url) ?: continue
            val kind = kindOf(url, find) ?: continue
            if (find.source == "net") {
                // Only master manifests and a few whole video files; segments and variants are noise.
                val keep = when {
                    PlayCapture.isManifestUrl(url) -> url in manifests
                    VIDEO_FILE.containsMatchIn(pathOf(url)) && networkFiles < MAX_NETWORK_FILES -> { networkFiles++; true }
                    else -> false
                }
                if (!keep) continue
            }
            val key = url.substringBefore('#')
            val poster = find.poster?.let { resolve(scan.pageUrl, it) }
            val old = merged[key]
            merged[key] = if (old == null) {
                Found(key, kind, find.width, find.height, poster)
            } else {
                old.copy(
                    width = maxOf(old.width ?: 0, find.width ?: 0).takeIf { it > 0 },
                    height = maxOf(old.height ?: 0, find.height ?: 0).takeIf { it > 0 },
                    poster = old.poster ?: poster,
                )
            }
        }
        val ordered = merged.values.sortedBy { if (it.kind == MediaKind.VIDEO) 0 else 1 }.take(MAX_ITEMS)
        var videos = 0
        val items = ordered.mapIndexed { i, f ->
            // A manifest's file name ("master.m3u8") says nothing; name it after the page.
            val name = if (PlayCapture.isManifestUrl(f.url)) scan.title?.takeIf { it.isNotBlank() } else fileName(f.url)
            MediaItem(
                index = i + 1,
                kind = f.kind,
                title = name ?: if (f.kind == MediaKind.VIDEO) "video-${++videos}" else null,
                url = f.url,
                thumbnailUrl = when (f.kind) {
                    MediaKind.IMAGE, MediaKind.GIF -> f.url
                    else -> f.poster
                },
                width = f.width,
                height = f.height,
            )
        }
        return MediaListing(EngineType.BROWSER, items, scan.title?.takeIf { it.isNotBlank() })
    }

    /** The picked items as references a task can store and download later. */
    fun refs(listing: MediaListing, selected: Collection<Int>): List<PageMediaRef> {
        val picked = selected.toSet()
        return listing.items.filter { it.index in picked && it.url != null }.map { PageMediaRef(it.url!!, it.kind, it.title) }
    }

    /**
     * Where a page-scan batch is saved, below the download folder: `<domain>/<title date>`, for
     * example `example.com/Summer photos 2026-12-19 1245`. Everything from one site stays together
     * and each grab gets its own folder. A long title is cut; an unusable one leaves the date alone.
     */
    fun batchFolder(pageUrl: String, title: String?, atMillis: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        val host = runCatching { URI(pageUrl).host }.getOrNull()?.lowercase()?.removePrefix("www.")
        val domain = host?.let(::cleanSegment)?.takeIf { it.isNotEmpty() } ?: "website"
        val date = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm")
            .format(java.time.Instant.ofEpochMilli(atMillis).atZone(zone))
        val name = title?.let(::cleanSegment)?.take(MAX_TITLE_CHARS)?.trim()
            ?.takeIf { t -> t.count(Char::isLetterOrDigit) >= 2 && !t.startsWith("http", ignoreCase = true) }
        return "$domain/" + (if (name != null) "$name $date" else date)
    }

    /**
     * A folder path the user typed for a batch, made safe: split at `/`, each part cleaned like
     * [batchFolder]'s names and cut to 80 characters, `.` and `..` dropped, at most 4 levels.
     * Null when nothing usable is left.
     */
    fun cleanFolder(text: String?, windows: Boolean = FileNames.onWindows): String? = text?.split('/', '\\')
        ?.map { cleanSegment(it).take(80).trim() }
        ?.filter { it.isNotEmpty() && it != "." && it != ".." }
        ?.map { if (windows) FileNames.forWindows(it) else it }
        ?.take(4)
        ?.joinToString("/")
        ?.takeIf { it.isNotEmpty() }

    /**
     * The batch folder a task will use: the one chosen in the picker, none when the setting was
     * off (empty), or the automatic name when the task has no choice stored.
     */
    fun folderFor(pageUrl: String, pageTitle: String?, pageFolder: String?, atMillis: Long): String? = when {
        pageFolder == null -> batchFolder(pageUrl, pageTitle, atMillis)
        pageFolder.isEmpty() -> null
        else -> cleanFolder(pageFolder) ?: batchFolder(pageUrl, pageTitle, atMillis)
    }

    /** Longest part of a page title used in a folder name. */
    const val MAX_TITLE_CHARS = 60

    private val UNSAFE = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")

    /** One folder name: no path or reserved characters, spaces collapsed, no leading or trailing dots. */
    private fun cleanSegment(text: String): String =
        text.replace(UNSAFE, " ").replace(Regex("""\s+"""), " ").trim().trim('.').trim()

    private data class Found(val url: String, val kind: MediaKind, val width: Int?, val height: Int?, val poster: String?)

    private fun kindOf(url: String, find: PageFind): MediaKind? {
        val byUrl = MediaKind.fromUrl(url)
        if (PlayCapture.isManifestUrl(url)) return MediaKind.VIDEO
        return when (find.source) {
            "video" -> MediaKind.VIDEO
            "audio" -> MediaKind.AUDIO
            "img" -> if (byUrl == MediaKind.GIF) MediaKind.GIF else MediaKind.IMAGE
            "meta" -> when (find.kindHint) {
                "video" -> MediaKind.VIDEO
                else -> byUrl?.takeIf { it == MediaKind.GIF } ?: MediaKind.IMAGE
            }
            // Links and requests only count when the address itself says it is a media file.
            "link", "net" -> byUrl?.takeIf { it == MediaKind.IMAGE || it == MediaKind.GIF || it == MediaKind.VIDEO }
            else -> byUrl?.takeIf { it != MediaKind.OTHER }
        }
    }

    /** [raw] resolved against [base]; null unless the result is an http(s) address. */
    fun resolve(base: String, raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.startsWith("data:", true) || text.startsWith("blob:", true)) return null
        val uri = runCatching { URI(base).resolve(text.replace(" ", "%20")) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
        return uri.toString().substringBefore('#')
    }

    private fun pathOf(url: String): String = runCatching { URI(url).rawPath }.getOrNull().orEmpty()

    /** The last path segment, decoded, when it looks like a file name. */
    fun fileName(url: String): String? {
        val last = pathOf(url).substringAfterLast('/')
        if (last.isBlank()) return null
        return runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last).takeIf { it.isNotBlank() }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull?.toInt()?.takeIf { it > 0 }
}
