package com.alo.downloader.core.model

/**
 * The full error output of a failed download, kept so the user can expand it on the task card
 * and copy it (for example to paste it into a bug report or a chat).
 */
object ErrorLog {
    /** Enough for several engines' output without bloating the task table. */
    const val MAX_CHARS = 16_000

    /** Keeps the end of [text], where engines print the error. */
    fun cap(text: String, max: Int = MAX_CHARS): String {
        val trimmed = text.trim()
        return if (trimmed.length <= max) trimmed else "…" + trimmed.takeLast(max - 1)
    }

    /** Joins each engine's log under a header naming the engine. */
    fun combine(errors: List<DownloadError>): String = cap(
        errors.filter { it.log.isNotBlank() || it.message.isNotBlank() }.joinToString("\n\n") { e ->
            "=== ${e.engine?.displayName ?: "ALO"}: ${e.reason.name} ===\n" + e.log.ifBlank { e.message }
        },
    )

    /** The text the Copy button puts on the clipboard. */
    fun report(url: String, reason: FailureReason?, attempts: String?, message: String?, log: String?, appVersion: String): String =
        buildString {
            appendLine("ALO Downloader $appVersion")
            appendLine("URL: $url")
            if (reason != null) appendLine("Reason: ${reason.name}")
            if (!attempts.isNullOrBlank()) appendLine("Attempts: $attempts")
            appendLine()
            append(log?.takeIf { it.isNotBlank() } ?: message.orEmpty())
        }.trim()
}
