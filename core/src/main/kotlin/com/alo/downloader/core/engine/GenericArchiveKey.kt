package com.alo.downloader.core.engine

import java.security.MessageDigest

/**
 * yt-dlp remembers downloads in the archive as "<extractor> <video id>". For general websites the
 * generic extractor takes the id from the file name in the URL, so every video of a site whose
 * links or quality lists share a name ("master.m3u8", "index.m3u8", "view.php?id=…") gets the
 * same key, and every video after the first is skipped as "already recorded in the archive".
 *
 * These arguments make the key unique per page: the generic extractor's name gets a short hash of
 * the page URL ("generic-alo3f2a9c0d1e2b master"). The video id itself, and so the file name,
 * stays as it was. Named extractors (YouTube, Instagram, …) already have real ids and are left
 * alone: the pattern only matches when yt-dlp used the generic extractor.
 */
object GenericArchiveKey {
    fun hash(pageUrl: String): String =
        MessageDigest.getInstance("SHA-1").digest(pageUrl.trim().toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(12)

    fun args(pageUrl: String): List<String> = listOf(
        "--parse-metadata",
        "pre_process:%(extractor_key)s-alo${hash(pageUrl)}:^(?P<extractor_key>Generic-alo[0-9a-f]+)$",
    )
}
