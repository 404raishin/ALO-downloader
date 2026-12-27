package com.alo.downloader.core.model

enum class EngineType(val id: String, val displayName: String) {
    YT_DLP("yt-dlp", "yt-dlp"),
    GALLERY_DL("gallery-dl", "gallery-dl"),
    TELEGRAM("telegram", "Telegram"),

    /**
     * The last resort for websites neither yt-dlp nor gallery-dl support: files the background
     * browser found on the page and the user picked (see `core.picker.PageMedia`). Never chosen
     * by the router; a task only runs on it when the picker bound its items to it.
     */
    BROWSER("browser", "Browser"),

    /**
     * Instagram and Threads read in ALO's own browser, the one the user logged in with. Instagram
     * is only routed here when its login is saved; public Threads posts need none.
     */
    INSTAGRAM("instagram", "ALO browser");

    companion object {
        fun fromId(id: String?): EngineType? = entries.firstOrNull { it.id == id }
    }
}
