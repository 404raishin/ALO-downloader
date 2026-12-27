package com.alo.downloader.core.instagram

import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import java.net.URI

/** What an Instagram or Threads link points at. Both sites hold their posts in the same shape. */
object InstagramLinks {
    /** A page of many posts. [user] is lower case and empty where the link does not name one. */
    data class Page(val kind: Kind, val user: String, /** Only this story of [user]. */ val item: String? = null)

    /** The names are shared with `profile-list.js`. */
    enum class Kind { PROFILE, REELS, TAGGED, STORY, HIGHLIGHT, THREADS }

    private val postTypes = setOf("p", "reel", "reels", "tv")

    /** First path parts that are Instagram's own pages, so never a user name. */
    private val ownPages = postTypes + setOf(
        "about", "accounts", "api", "archive", "challenge", "developer", "direct", "explore", "graphql",
        "legal", "press", "s", "share", "stories", "web", "your_activity",
    )

    /** The post's code in `/p/CODE/`, `/user/p/CODE/` or Threads' `/@user/post/CODE`; null for anything else. */
    fun shortcode(url: String): String? {
        val s = segments(url)
        if (isThreads(url)) {
            val code = when {
                s.getOrNull(1) == "post" && s[0].startsWith("@") -> s.getOrNull(2)
                s.firstOrNull() == "t" -> s.getOrNull(1)
                else -> null
            }
            return code?.takeIf(CODE::matches)
        }
        val i = s.indexOfFirst { it in postTypes }
        // "/reels/audio/123/" is a sound's page, "/share/p/x" holds a token instead of a code.
        if (i !in 0..1 || s.first() == "share") return null
        return s.getOrNull(i + 1)?.takeIf { it != "audio" && CODE.matches(it) }
    }

    /** A single post or reel, also as a share link, which only shows its code after a redirect. */
    fun isPost(url: String): Boolean = shortcode(url) != null || (!isThreads(url) && isShareLink(url))

    /** The profile, story or highlight behind [url], or null. */
    fun page(url: String): Page? {
        val s = segments(url)
        val first = s.firstOrNull() ?: return null
        return when (PlatformResolver.resolve(url)) {
            Platform.THREADS ->
                if (first.startsWith("@") && NAME.matches(first.drop(1)) && s.getOrNull(1) != "post") Page(Kind.THREADS, first.drop(1).lowercase()) else null
            Platform.INSTAGRAM -> when {
                first == "stories" && s.size >= 3 && s[1] == "highlights" -> Page(Kind.HIGHLIGHT, "")
                first == "stories" && s.size >= 2 && s[1] != "highlights" && NAME.matches(s[1]) ->
                    Page(Kind.STORY, s[1].lowercase(), s.getOrNull(2)?.takeIf { id -> id.all(Char::isDigit) })
                // A shared highlight; the page it opens has the usual address.
                first == "s" && s.size == 2 -> Page(Kind.HIGHLIGHT, "")
                first in ownPages || !NAME.matches(first) -> null
                s.size == 1 -> Page(Kind.PROFILE, first.lowercase())
                s.size == 2 && s[1] == "reels" -> Page(Kind.REELS, first.lowercase())
                s.size == 2 && s[1] == "tagged" -> Page(Kind.TAGGED, first.lowercase())
                else -> null
            }
            else -> null
        }
    }

    private fun isThreads(url: String) = PlatformResolver.resolve(url) == Platform.THREADS

    private fun isShareLink(url: String): Boolean {
        val s = segments(url)
        return s.size >= 2 && s[0] == "share"
    }

    private fun segments(url: String): List<String> =
        runCatching { URI(url.trim()).path.orEmpty() }.getOrDefault("").split('/').filter { it.isNotEmpty() }

    private val CODE = Regex("""[A-Za-z0-9_-]{5,}""")
    private val NAME = Regex("""[A-Za-z0-9._]{1,30}""")
}
