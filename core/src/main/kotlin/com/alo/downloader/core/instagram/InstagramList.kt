package com.alo.downloader.core.instagram

import com.alo.downloader.core.media.PlaylistItems
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.MediaItem
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.MediaListing
import com.alo.downloader.core.picker.PageMediaRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** A picture or video of a listed post. [url] is null when the page did not give the file's address. */
data class ListedFile(val url: String?, val thumbnail: String?, val isVideo: Boolean, val width: Int, val height: Int)

data class ListedPost(
    val key: String,
    /** Empty for a story, which has no page of its own. */
    val code: String,
    val user: String,
    val caption: String,
    /** False when the post may hold more files than the page showed. */
    val complete: Boolean,
    val files: List<ListedFile>,
)

/** One answer of `profile-list.js`. */
data class ListPart(
    val href: String?,
    val posts: List<ListedPost>,
    /** Posts the page holds beyond the number asked for. */
    val left: Int,
    /** Whether the site says there is more; null when it did not say. */
    val hasNext: Boolean?,
    /** Every post the page has shown, also those that were left out. */
    val seen: Int,
    val atBottom: Boolean,
    val status: Int,
    val message: String,
)

/** How one round of reading a profile ended. [reason] is null when nothing went wrong. */
data class ListEnd(val more: Boolean, val reason: FailureReason? = null, val message: String? = null)

/** What to queue for one post: [url] with [options]. */
data class ListPick(val url: String, val title: String, val thumbnail: String?, val options: DownloadOptions)

object InstagramList {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String?): ListPart? {
        val o = runCatching {
            val element = json.parseToJsonElement(text.orEmpty())
            (if (element is JsonPrimitive) json.parseToJsonElement(element.content) else element) as? JsonObject
        }.getOrNull() ?: return null
        return ListPart(
            href = o.str("href"),
            posts = (o["posts"] as? JsonArray).orEmpty().mapNotNull { post(it as? JsonObject) },
            left = o.int("left"),
            hasNext = o.bool("next"),
            seen = o.int("seen"),
            atBottom = o.bool("bottom") ?: false,
            status = o.int("status"),
            message = o.str("message").orEmpty(),
        )
    }

    private fun post(o: JsonObject?): ListedPost? {
        o ?: return null
        val files = (o["files"] as? JsonArray).orEmpty().mapNotNull { element ->
            val f = element as? JsonObject ?: return@mapNotNull null
            ListedFile(f.str("u"), f.str("t"), f.bool("vid") ?: false, f.int("w"), f.int("h"))
        }
        if (files.isEmpty()) return null
        return ListedPost(
            key = o.str("k") ?: return null,
            code = if (o.str("src") == "story") "" else o.str("code").orEmpty(),
            user = o.str("user").orEmpty(),
            caption = o.str("cap").orEmpty(),
            complete = o.bool("full") ?: true,
            files = files,
        )
    }

    /** The request `profile-list.js` takes. */
    fun ask(page: InstagramLinks.Page, max: Int, skip: Collection<String>, links: Boolean, story: Boolean): String = buildJsonObject {
        put("kind", page.kind.name)
        put("user", page.user)
        page.item?.let { put("item", it) }
        put("max", max)
        put("links", links)
        put("story", story)
        if (skip.isNotEmpty()) put("skip", JsonArray(skip.map { JsonPrimitive(it) }))
    }.toString()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int = (this[key] as? JsonPrimitive)?.intOrNull ?: 0

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}

/** The posts read so far from [url]; grows at the end only, so item numbers stay valid. */
data class ListedProfile(val url: String, val page: InstagramLinks.Page, val posts: List<ListedPost> = emptyList()) {
    operator fun plus(more: List<ListedPost>): ListedProfile {
        val known = posts.map { it.key }.toSet()
        return copy(posts = posts + more.distinctBy { it.key }.filter { it.key !in known })
    }

    private val isStory get() = page.kind == InstagramLinks.Kind.STORY || page.kind == InstagramLinks.Kind.HIGHLIGHT
    private val isThreads get() = page.kind == InstagramLinks.Kind.THREADS

    val title: String get() = posts.firstOrNull { it.user.isNotEmpty() && page.user.isEmpty() }?.user ?: page.user.ifEmpty { "Instagram" }

    /** Every file as a picker item. */
    fun listing(): MediaListing {
        var n = 0
        return MediaListing(
            engine = EngineType.INSTAGRAM,
            title = title,
            items = posts.flatMap { post ->
                post.files.mapIndexed { i, f ->
                    MediaItem(
                        index = ++n,
                        kind = if (f.isVideo) MediaKind.VIDEO else MediaKind.IMAGE,
                        title = name(post, i),
                        url = f.url,
                        thumbnailUrl = f.thumbnail ?: f.url.takeIf { !f.isVideo },
                        width = f.width.takeIf { it > 0 },
                        height = f.height.takeIf { it > 0 },
                    )
                }
            },
        )
    }

    /** One download per post with a ticked file, so a stop half way keeps the finished posts. Stories share one. */
    fun picks(selected: Set<Int>, base: DownloadOptions): List<ListPick> {
        var n = 0
        val byPost = posts.map { post -> post to post.files.indices.filter { ++n in selected } }.filter { it.second.isNotEmpty() }
        if (isStory) {
            val refs = byPost.flatMap { (post, files) -> refs(post, files) }
            if (refs.isEmpty()) return emptyList()
            // A story's files have no page to open again; their addresses are all there is.
            val options = base.copy(itemsEngine = EngineType.INSTAGRAM, pageMedia = refs, useArchive = false)
            return listOf(ListPick(url, title, byPost.first().first.files.first().thumbnail, options))
        }
        return byPost.map { (post, files) ->
            val all = files.size == post.files.size
            // The post's page may offer a better video than the one listed; Threads has no better one.
            val direct = post.complete && files.all { post.files[it].url != null && (isThreads || !post.files[it].isVideo) }
            var options = base.copy(
                pageMedia = if (direct) refs(post, files) else emptyList(),
                pageTitle = if (direct) title(post) else null,
            )
            if (!all) {
                // Not in the archive: the rest of the post was not downloaded.
                options = options.copy(
                    itemsEngine = EngineType.INSTAGRAM,
                    downloadPlaylist = true,
                    playlistItems = PlaylistItems.compress(files.map { it + 1 }),
                    useArchive = false,
                )
            }
            ListPick(address(post), title(post), post.files[files.first()].thumbnail, options)
        }
    }

    private fun refs(post: ListedPost, files: List<Int>) = files.mapNotNull { i ->
        val f = post.files[i]
        f.url?.let { PageMediaRef(it, if (f.isVideo) MediaKind.VIDEO else MediaKind.IMAGE, name(post, i)) }
    }

    private fun address(post: ListedPost) =
        if (isThreads) "https://www.threads.com/@${post.user.ifEmpty { page.user }}/post/${post.code}" else "https://www.instagram.com/p/${post.code}/"

    private fun name(post: ListedPost, index: Int) = InstagramPost.fileTitle(post.user.ifEmpty { page.user }, post.code.ifEmpty { post.key.drop(1) }, index, post.files.size)

    private fun title(post: ListedPost) = InstagramPost.title(post.user.ifEmpty { page.user }, post.caption, post.code)
}
