package com.alo.downloader.net

import javax.inject.Inject
import javax.inject.Singleton

// Placeholder until the Windows version of this class is written.
@Singleton
class NetworkState @Inject constructor() {
    val online: Boolean get() = true

    /** The connection costs money by the amount (mobile data, for one). */
    val metered: Boolean get() = false
}
