package com.alo.downloader.engine.instagram

import com.alo.downloader.core.queue.SitePace
import javax.inject.Inject
import javax.inject.Singleton

/** The one pace for everything ALO asks Instagram and Threads: downloads and profile lists. */
@Singleton
class InstagramPace @Inject constructor() {
    private val pace = SitePace()

    fun waitMillis(): Long = pace.waitMillis(System.currentTimeMillis())

    fun finished() = pace.finished(System.currentTimeMillis())
}
