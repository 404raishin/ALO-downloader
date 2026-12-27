package com.alo.downloader.engine.instagram

import com.alo.downloader.core.queue.SitePace
import com.alo.downloader.data.settings.SettingsRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** The one pace for everything ALO asks Instagram and Threads: downloads and profile lists. */
@Singleton
class InstagramPace @Inject constructor(private val settings: SettingsRepository) {
    private val pace = SitePace()

    fun waitMillis(): Long = pace.waitMillis(System.currentTimeMillis())

    /** Also counts for a download that was cancelled. */
    suspend fun finished() = withContext(NonCancellable) {
        pace.finished(System.currentTimeMillis(), settings.current().instagramSpeed)
    }
}
