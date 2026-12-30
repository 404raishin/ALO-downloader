package com.alo.downloader.engine.ytdlp

import javax.inject.Inject
import javax.inject.Singleton

/** What the hidden browser saw while the page played. */
data class SniffResult(
    /** HLS/DASH manifest URLs the page requested, in request order. */
    val manifests: List<String>,
    /** The page's document title, if it had one. */
    val pageTitle: String?,
)

// Placeholder until the Windows version of this class is written.
@Singleton
class ManifestSniffer @Inject constructor() {
    suspend fun sniff(
        pageUrl: String,
        html: String? = null,
        timeoutMs: Long = 25_000,
        settleMs: Long = 4_000,
    ): SniffResult = SniffResult(emptyList(), null)
}
