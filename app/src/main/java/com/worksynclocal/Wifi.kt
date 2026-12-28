package com.worksynclocal

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress

object Wifi {
    data class Link(val network: Network, val address: Inet4Address)
    fun link(context: Context): Link? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        for (network in cm.allNetworks) {
            if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) continue
            val address = cm.getLinkProperties(network)?.linkAddresses?.map { it.address }
                ?.filterIsInstance<Inet4Address>()?.firstOrNull { it.isSiteLocalAddress } ?: continue
            return Link(network, address)
        }
        return null
    }
    fun parseHost(text: String): Inet4Address {
        val parts = text.split(".")
        require(parts.size == 4 && parts.all { it.matches(Regex("[0-9]{1,3}")) && it.toInt() in 0..255 }) {
            "Enter a local IPv4 address"
        }
        val address = InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray()) as Inet4Address
        require(address.isSiteLocalAddress) { "Only private Wi-Fi IP addresses are allowed" }
        return address
    }
}
