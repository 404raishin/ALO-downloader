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
)

object AppReleases {
    const val CHECKSUMS = "SHA256SUMS.txt"

    private val json = Json { ignoreUnknownKeys = true }
    private val TAG = Regex("""v\d+\.\d+\.\d+(-beta\.\d+)?""")

    /**
     * The newest release in [text] (GitHub's release list) that is newer than [installed] and has
     * an APK for [abi]; null when there is none. Betas are only offered to a beta. Reads the list
     * because GitHub's "latest" leaves pre-releases out.
     * @throws IllegalArgumentException when [text] is not a release list.
     */
    fun newest(text: String, installed: String, abi: String): AppRelease? {
        val list = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonArray
            ?: throw IllegalArgumentException("not a release list")
        val betas = '-' in installed
        return list.asSequence()
            .filterIsInstance<JsonObject>()
            .filter { it["draft"]?.jsonPrimitive?.booleanOrNull != true }
            .mapNotNull { GitHubRelease.parse(it.toString()) }
            .filter { TAG.matches(it.tag) && (betas || '-' !in it.tag) && Versions.isNewer(it.tag, installed) }
            .mapNotNull { release ->
                val apk = release.asset("ALO-${release.tag}-$abi-release.apk") ?: return@mapNotNull null
                val sums = release.asset(CHECKSUMS) ?: return@mapNotNull null
                AppRelease(release.tag.removePrefix("v"), apk.name, apk.url, sums.url, apk.size)
            }
            .maxWithOrNull { a, b -> Versions.compare(a.version, b.version) }
    }
}
