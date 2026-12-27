package net.jejer.hipda.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import java.net.Inet4Address

internal fun networkPause(context: Context): DohPause? = try {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val network = cm?.activeNetwork
    val caps = network?.let(cm::getNetworkCapabilities)
    val link = network?.let(cm::getLinkProperties)
    when {
        cm == null -> DohPause.UNKNOWN
        network == null -> DohPause.OFFLINE
        caps == null || link == null -> DohPause.UNKNOWN
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || cm.defaultProxy != null || link.httpProxy != null ||
            listOf("http.proxyHost", "https.proxyHost", "socksProxyHost").any { !System.getProperty(it).isNullOrBlank() } ->
            DohPause.PROXY
        Build.VERSION.SDK_INT >= 28 && (link.isPrivateDnsActive || link.privateDnsServerName != null) -> DohPause.PRIVATE_DNS
        link.routes.none { it.isDefaultRoute } -> DohPause.UNKNOWN
        link.routes.none { it.isDefaultRoute && it.destination.address is Inet4Address } -> DohPause.IPV6_ONLY
        else -> null
    }
} catch (_: RuntimeException) {
    DohPause.UNKNOWN
}

private fun LinkProperties.routeKey() = listOf(
    dnsServers.toSet(), httpProxy, routes.filter { it.isDefaultRoute }.toSet(),
    if (Build.VERSION.SDK_INT >= 28) isPrivateDnsActive to privateDnsServerName else null,
)

/** Single process-lifetime callback, installed with the primary singleton client. */
internal fun observeNetworkChanges(context: Context, invalidate: () -> Unit) {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
    val callback = object : ConnectivityManager.NetworkCallback() {
        private var current: Network? = runCatching { manager.activeNetwork }.getOrNull()
        private var transports: List<Boolean>? = null
        private var links: List<Any?>? = runCatching { current?.let(manager::getLinkProperties)?.routeKey() }.getOrNull()

        override fun onAvailable(network: Network) {
            if (current == network) return
            current = network
            transports = null
            links = null
            invalidate()
        }

        override fun onLost(network: Network) {
            if (current != network) return
            current = null
            transports = null
            links = null
            invalidate()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            if (current != network) return
            val next = linkProperties.routeKey()
            if (links != next) invalidate()
            links = next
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
