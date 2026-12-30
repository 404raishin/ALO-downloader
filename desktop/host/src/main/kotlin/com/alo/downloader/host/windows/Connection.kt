package com.alo.downloader.host.windows

import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.ShortByReference
import java.util.concurrent.TimeUnit

data class Connection(val online: Boolean, val metered: Boolean) {
    companion object {
        /** What Windows says about the network now; online and free where it does not say. */
        fun now(): Connection = windows("Network state", Connection(online = true, metered = false)) {
            onComThread("network") {
                // Not "connected to the internet": Windows denies that behind some proxies and VPNs that work.
                val connected = ShortByReference()
                ComObject.create(NETWORK_LIST_MANAGER, IID_NETWORK_LIST_MANAGER).use { it.call("IsConnected", 12, connected) }
                Connection(online = connected.value.toInt() != 0, metered = windows("Network cost", false, ::isMetered))
            }.get(10, TimeUnit.SECONDS)
        }

        private fun isMetered(): Boolean {
            val cost = IntByReference()
            ComObject.create(NETWORK_LIST_MANAGER, IID_NETWORK_COST_MANAGER).use { it.call("GetCost", 3, cost, Pointer.NULL) }
            return isMetered(cost.value)
        }

        internal fun isMetered(cost: Int): Boolean = cost and (FIXED or VARIABLE or OVER_LIMIT or ROAMING) != 0

        private const val FIXED = 0x2
        private const val VARIABLE = 0x4
        private const val OVER_LIMIT = 0x10000
        private const val ROAMING = 0x40000
        private const val NETWORK_LIST_MANAGER = "{DCB00C01-570F-4A9B-8D69-199FDBA5723B}"
        private const val IID_NETWORK_LIST_MANAGER = "{DCB00000-570F-4A9B-8D69-199FDBA5723B}"
        private const val IID_NETWORK_COST_MANAGER = "{DCB00008-570F-4A9B-8D69-199FDBA5723B}"
    }
}
