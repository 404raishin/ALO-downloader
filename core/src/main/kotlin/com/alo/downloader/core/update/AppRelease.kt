package com.alo.downloader.core.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** A published ALO version this device can install. */
data class AppRelease(
    val version: String,
    val fileName: String,
    val url: String,
    val checksumsUrl: String,
    val size: Long?,
    val tag: String = "v$version",
)

object AppReleases {
    const val CHECKSUMS = "SHA256SUMS.txt"

    private val json = Json { ignoreUnknownKeys = true }
    private val VERSION = Regex("""\d+\.\d+\.\d+(-beta\.\d+)?""")

    /**
     * The newest phone release in [text] (GitHub's release list) that is newer than [installed] and
     * has an APK for [abi]; null when there is none. Betas are only offered to a beta. Reads the
     * list because GitHub's "latest" leaves pre-releases out.
     * @throws IllegalArgumentException when [text] is not a release list.
     */
    fun newest(text: String, installed: String, abi: String): AppRelease? =
        newest(text, installed, "v") { "ALO-$it-$abi-release.apk" }

    /** The same for Windows, whose releases are in the same list. */
    fun newestWindows(text: String, installed: String, portable: Boolean = false): AppRelease? =
        newest(text, installed, "windows-v") { if (portable) "ALO-$it-x64-portable.zip" else "ALO-$it-x64.msi" }

    private fun newest(text: String, installed: String, prefix: String, fileName: (tag: String) -> String): AppRelease? {
        val list = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonArray
            ?: throw IllegalArgumentException("not a release list")
        val betas = '-' in installed
        return list.asSequence()
            .filterIsInstance<JsonObject>()
            .filter { it["draft"]?.jsonPrimitive?.booleanOrNull != true }
            .mapNotNull { GitHubRelease.parse(it.toString()) }
            .mapNotNull { release ->
                val version = release.tag.removePrefix(prefix)
                if (version == release.tag || !VERSION.matches(version)) return@mapNotNull null
                if (!betas && '-' in version || !Versions.isNewer(version, installed)) return@mapNotNull null
                val file = release.asset(fileName(release.tag)) ?: return@mapNotNull null
                val sums = release.asset(CHECKSUMS) ?: return@mapNotNull null
                AppRelease(version, file.name, file.url, sums.url, file.size, release.tag)
            }
            .maxWithOrNull { a, b -> Versions.compare(a.version, b.version) }
    }
}
