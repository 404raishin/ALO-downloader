package com.alo.downloader.core.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class ReleaseAsset(val name: String, val url: String, val size: Long?)

data class GitHubRelease(val tag: String, val assets: List<ReleaseAsset>) {
    fun asset(name: String): ReleaseAsset? = assets.firstOrNull { it.name == name }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Reads `https://api.github.com/repos/<owner>/<repo>/releases/latest`. */
        fun parse(text: String): GitHubRelease? {
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            val assets = (root["assets"] as? JsonArray).orEmpty().mapNotNull { element ->
                val asset = element as? JsonObject ?: return@mapNotNull null
                ReleaseAsset(
                    name = asset["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    size = asset["size"]?.jsonPrimitive?.longOrNull,
                )
            }
            return GitHubRelease(tag, assets)
        }
    }
}

/** A `SHA2-256SUMS` file: one "<hex digest>  <file name>" per line. */
object Sha256Sums {
    private val LINE = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""")

    fun find(text: String, fileName: String): String? = text.lineSequence()
        .mapNotNull { LINE.find(it.trim()) }
        .firstOrNull { it.groupValues[2].trim() == fileName }
        ?.groupValues?.get(1)?.lowercase()
}

/** Where yt-dlp publishes its builds; the asset "yt-dlp" is the zipapp that runs on any Python. */
object YtDlpReleases {
    const val STABLE = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"
    const val NIGHTLY = "https://api.github.com/repos/yt-dlp/yt-dlp-nightly-builds/releases/latest"
    const val ZIPAPP = "yt-dlp"
    const val CHECKSUMS = "SHA2-256SUMS"

    /** A zip archive with a shebang line in front, as yt-dlp builds its zipapp. */
    fun looksLikeZipapp(head: ByteArray): Boolean {
        val start = if (head.size >= 2 && head[0] == '#'.code.toByte() && head[1] == '!'.code.toByte()) {
            head.indexOf('\n'.code.toByte()) + 1
        } else 0
        return head.size >= start + 4 &&
            head[start] == 'P'.code.toByte() && head[start + 1] == 'K'.code.toByte() &&
            head[start + 2] == 3.toByte() && head[start + 3] == 4.toByte()
    }
}
