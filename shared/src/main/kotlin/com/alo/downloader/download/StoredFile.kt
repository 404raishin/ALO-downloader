package com.alo.downloader.download

data class StoredFile(
    /** As in [com.alo.downloader.data.db.DownloadedFileEntity.uri]. */
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    /** Human readable location, e.g. "Download/ALO/Instagram". */
    val location: String,
)
