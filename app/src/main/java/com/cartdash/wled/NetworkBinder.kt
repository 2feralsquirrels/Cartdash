package com.cartdash.wled

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.cartdash.core.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EthernetStatus(
    val network: Network? = null,
    val addresses: List<String> = emptyList(),
    val interfaceName: String? = null,
)

/**
 * Tracks the Ethernet network. Android sends app traffic over the *default* network
 * (usually Wi-Fi when it is up), and the direct cable to WLED has no internet, so Android
 * never makes it the default. Binding WLED sockets to the Ethernet [Network] makes the
 * controller reachable even while Wi-Fi or cellular is connected.
 */
class NetworkBinder(context: Context) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _ethernet = MutableStateFlow(EthernetStatus())
    val ethernet: StateFlow<EthernetStatus> = _ethernet.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            AppLog.i("Net", "Ethernet network available")
            _ethernet.value = EthernetStatus(network, emptyList(), null)
        }

        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
            val addrs = lp.linkAddresses.map { it.address.hostAddress ?: "?" }.filter { !it.contains(':') }
            _ethernet.value = EthernetStatus(network, addrs, lp.interfaceName)
        }

        override fun onLost(network: Network) {
            if (_ethernet.value.network == network) {
                AppLog.w("Net", "Ethernet network lost (cable unplugged or adapter removed)")
                _ethernet.value = EthernetStatus()
            }
        }
    }

    fun start() {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            // A direct cable to WLED has no internet; don't require it.
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try {
            cm.registerNetworkCallback(request, callback)
        } catch (e: Exception) {
            AppLog.e("Net", "Could not watch Ethernet network", e)
        }
    }
}
