package com.alo.downloader.net

import android.content.Context
import android.net.ConnectivityManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NetworkState @Inject constructor(@ApplicationContext private val context: Context) {
    private val manager get() = context.getSystemService(ConnectivityManager::class.java)

    @Suppress("DEPRECATION")
    val online: Boolean get() = manager?.let { it.activeNetworkInfo?.isConnected ?: false } ?: true

    /** The connection costs money by the amount (mobile data, for one). */
    val metered: Boolean get() = manager?.isActiveNetworkMetered ?: false
}
