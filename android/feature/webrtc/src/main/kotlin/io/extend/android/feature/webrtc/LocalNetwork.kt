package io.extend.android.feature.webrtc

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.extend.android.core.protocol.LanAddressValidator
import java.io.IOException
import java.net.Socket

internal data class LanLink<T>(
    val network: T,
    val address: String,
    val prefix: Int,
    val wifi: Boolean = false,
    val ethernet: Boolean = false,
    val vpn: Boolean = false,
    val cellular: Boolean = false,
    val isDefault: Boolean = false,
)

internal fun <T> selectLan(host: String, links: List<LanLink<T>>): T? {
    fun ipv4(address: String) = LanAddressValidator.parsePrivateIpv4Bytes(address)
        ?.fold(0) { n, b -> (n shl 8) or (b.toInt() and 255) }

    val remote = ipv4(host) ?: return null
    return links.filter { link ->
        if (link.vpn || link.cellular || !(link.wifi || link.ethernet) || link.prefix !in 1..31) {
            return@filter false
        }
        val local = ipv4(link.address) ?: return@filter false
        (remote xor local) ushr (32 - link.prefix) == 0
    }.maxWithOrNull(compareBy({ it.prefix }, { it.isDefault }, { it.wifi }))?.network
}

// Take a fresh snapshot on the socket thread on each retry. A Wi-Fi AP without
// Internet validation is still usable. Never change process-wide routing.
@Suppress("DEPRECATION")
internal fun ConnectivityManager.openLanSocket(host: String): Socket {
    val default = activeNetwork
    val links = allNetworks.flatMap { network ->
        val caps = getNetworkCapabilities(network) ?: return@flatMap emptyList()
        getLinkProperties(network)?.linkAddresses.orEmpty().map { link ->
            LanLink(
                network, link.address.hostAddress.orEmpty(), link.prefixLength,
                wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN),
                cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                isDefault = network == default,
            )
        }
    }
    val network = selectLan(host, links) ?: throw IOException("Нет локальной сети для подключения к ПК")
    return network.socketFactory.createSocket()
}
