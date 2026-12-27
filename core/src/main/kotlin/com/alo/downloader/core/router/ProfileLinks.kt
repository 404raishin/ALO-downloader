package com.alo.downloader.core.router

import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.Platform
import java.net.URI

/** Links to a whole profile, board or channel, which ALO takes in parts instead of all at once. */
object ProfileLinks {
    fun isProfile(url: String, platform: Platform = PlatformResolver.resolve(url)): Boolean {
        val s = segments(url)
        // A blog has its own host: "name.tumblr.com".
        val first = s.firstOrNull() ?: return platform == Platform.TUMBLR && !url.contains("//www.") && !url.contains("//tumblr.")
        val query = runCatching { URI(url.trim()).rawQuery.orEmpty() }.getOrDefault("")
        return when (platform) {
            Platform.INSTAGRAM -> first !in setOf("p", "reel", "tv", "stories", "share", "s") && !(first == "reels" && s.size > 1) &&
                s.getOrNull(1) !in setOf("p", "reel", "tv")
            Platform.THREADS -> first.startsWith("@") && s.getOrNull(1) != "post"
            Platform.X -> "status" !in s && first !in setOf("i", "home", "search", "explore") && isOwnHost(url, "x.com", "twitter.com")
            Platform.TIKTOK -> first.startsWith("@") && s.getOrNull(1) !in setOf("video", "photo", "live")
            Platform.YOUTUBE -> isChannel(first) || first == "playlist"
            Platform.PINTEREST -> first !in setOf("pin", "search", "ideas") && isOwnHost(url, "pinterest")
            Platform.TUMBLR -> "post" !in s && s.none { part -> part.length > 8 && part.all(Char::isDigit) }
            Platform.PIXIV -> "users" in s || first in setOf("member.php", "member_illust.php")
            Platform.DEVIANTART -> "art" !in s && "status-update" !in s && "journal" !in s
            Platform.FLICKR -> (first == "photos" || first == "people") && s.size > 1 && s.getOrNull(2)?.all(Char::isDigit) != true
            Platform.WEIBO -> first == "u" || first == "n" || s.size == 1
            Platform.REDDIT -> (first == "r" || first == "user" || first == "u") && s.size > 1 && "comments" !in s && "s" !in s.drop(2)
            Platform.FACEBOOK -> s.getOrNull(1) in setOf("photos", "videos", "photos_by", "photos_of", "reels") && s.size == 2 ||
                (s.size == 1 && first == "profile.php" && "id=" in query)
            else -> false
        }
    }

    /** The 1-based items of this go, or null when everything is wanted or [url] is no profile. */
    fun part(url: String, options: DownloadOptions): IntRange? {
        if (options.profileLimit <= 0 || !options.playlistItems.isNullOrBlank() || !isProfile(url)) return null
        return options.profileOffset + 1..options.profileOffset + options.profileLimit
    }

    /**
     * The addresses to go on with after the first part. A bare YouTube channel lists its tabs, not
     * its videos, so item 51 only exists inside a tab.
     */
    fun continueUrls(url: String): List<String> {
        val s = segments(url)
        val bare = PlatformResolver.resolve(url) == Platform.YOUTUBE && s.isNotEmpty() && isChannel(s[0]) &&
            s.size == if (s[0].startsWith("@")) 1 else 2
        if (!bare) return listOf(url)
        val channel = url.substringBefore('?').substringBefore('#').trimEnd('/')
        return listOf("videos", "shorts", "streams").map { "$channel/$it" }
    }

    private fun isChannel(first: String) = first.startsWith("@") || first in setOf("channel", "c", "user")

    private fun isOwnHost(url: String, vararg names: String): Boolean {
        val host = runCatching { URI(url.trim()).host }.getOrNull().orEmpty().lowercase()
        return names.any { it in host }
    }

    private fun segments(url: String): List<String> =
        runCatching { URI(url.trim()).path.orEmpty() }.getOrDefault("").split('/').filter { it.isNotEmpty() }
}
