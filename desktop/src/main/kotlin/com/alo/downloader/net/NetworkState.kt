package com.alo.downloader.net

import com.alo.downloader.host.windows.Connection
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NetworkState @Inject constructor() {
    private var asked = 0L
    private var last = Connection(online = true, metered = false)

    val online: Boolean get() = current().online

    /** The connection costs money by the amount (mobile data, for one). */
    val metered: Boolean get() = current().metered

    @Synchronized
    private fun current(): Connection {
        val now = System.nanoTime()
        if (asked == 0L || now - asked > KEEP_NANOS) {
            last = Connection.now()
            asked = now
        }
        return last
    }

    private companion object {
        const val KEEP_NANOS = 2_000_000_000L
    }
}
