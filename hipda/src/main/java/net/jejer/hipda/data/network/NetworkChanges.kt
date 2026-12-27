package net.jejer.hipda.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/** Single process-lifetime callback, installed with the primary singleton client. */
internal fun observeNetworkChanges(context: Context, invalidate: () -> Unit) {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
    val callback = object : ConnectivityManager.NetworkCallback() {
        private var current: Network? = null
        private var transports: List<Boolean>? = null

        override fun onAvailable(network: Network) {
            if (current == network) return
            current = network
            transports = null
            invalidate()
        }

        override fun onLost(network: Network) {
            if (current != network) return
            current = null
            transports = null
            invalidate()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (current != network) return
            val next = listOf(
                NetworkCapabilities.TRANSPORT_WIFI,
                NetworkCapabilities.TRANSPORT_CELLULAR,
                NetworkCapabilities.TRANSPORT_VPN,
            ).map(networkCapabilities::hasTransport)
            // Bandwidth and signal changes alone must not tear down a healthy connection pool.
            if (transports != null && transports != next) invalidate()
            transports = next
        }
    }
    try {
        manager.registerDefaultNetworkCallback(callback)
    } catch (_: RuntimeException) {
        // Some ROMs deny network observation. DNS expiry and normal connection fallback still apply.
    }
}
