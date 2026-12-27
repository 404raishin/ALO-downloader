package com.alo.downloader.core.instagram

import java.net.URI

object InstagramLinks {
    private val postTypes = setOf("p", "reel", "reels", "tv")

    /** The post's code in `/p/CODE/`, `/reel/CODE/` or `/user/p/CODE/`; null for anything else. */
    fun shortcode(url: String): String? {
        val s = segments(url)
        val i = s.indexOfFirst { it in postTypes }
        // "/reels/audio/123/" is a sound's page, "/share/p/x" holds a token instead of a code.
        if (i !in 0..1 || s.first() == "share") return null
        return s.getOrNull(i + 1)?.takeIf { it != "audio" && CODE.matches(it) }
    }

    /** A single post or reel, also as a share link, which only shows its code after a redirect. */
    fun isPost(url: String): Boolean = shortcode(url) != null || isShareLink(url)

    private fun isShareLink(url: String): Boolean {
        val s = segments(url)
        return s.size >= 2 && s[0] == "share"
    }

    private fun segments(url: String): List<String> =
        runCatching { URI(url.trim()).path.orEmpty() }.getOrDefault("").split('/').filter { it.isNotEmpty() }

    private val CODE = Regex("""[A-Za-z0-9_-]{5,}""")
}
