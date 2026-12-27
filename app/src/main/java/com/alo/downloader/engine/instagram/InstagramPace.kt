package com.alo.downloader.engine.instagram

import com.alo.downloader.core.queue.SitePace
import com.alo.downloader.data.settings.SettingsRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** The one queue for everything ALO asks Instagram and Threads: downloads and profile lists. */
@Singleton
class InstagramPace @Inject constructor(private val settings: SettingsRepository) {
    private val pace = SitePace()
    private val turn = Mutex()
    private var lastPage: Any? = null

    /**
     * Waits until nothing else asks the site and the pause is over; [finished] must follow.
     * A profile [page] that is still open is scrolled on without a pause when nobody else had a
     * turn since.
     */
    suspend fun start(page: Any? = null, onWait: () -> Unit = {}) {
        if (turn.isLocked) onWait()
        turn.lock()
        try {
            val wait = if (page != null && lastPage === page) 0 else pace.waitMillis(System.currentTimeMillis())
            if (wait > 0) {
                onWait()
                delay(wait)
            }
            lastPage = page
        } catch (e: Throwable) {
            turn.unlock()
            throw e
        }
    }

    /** Also after a cancel. [asked] is false when the site was not contacted after all. */
    suspend fun finished(asked: Boolean = true) = withContext(NonCancellable) {
        try {
            if (asked) pace.finished(System.currentTimeMillis(), settings.current().instagramSpeed)
        } finally {
            turn.unlock()
        }
    }

    /** [page] was closed; going on opens it anew. */
    fun forget(page: Any) {
        if (lastPage === page) lastPage = null
    }
}
