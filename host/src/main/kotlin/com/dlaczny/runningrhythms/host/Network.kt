package com.dlaczny.runningrhythms.host

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** The server answers the home network only. */
object Network {
    /** True for loopback, private (10.x, 172.16–31.x, 192.168.x), link-local and IPv6 unique-local addresses. */
    fun isHomeAddress(address: String): Boolean = try {
        isHome(InetAddress.getByName(address.substringBefore('%')))
    } catch (e: Exception) {
        false
    }

    private fun isHome(a: InetAddress): Boolean {
        if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
        val b = a.address
        // IPv6 unique local addresses, fc00::/7.
        if (b.size == 16 && (b[0].toInt() and 0xfe) == 0xfc) return true
        // IPv4-mapped IPv6 (::ffff:192.168.1.5) is already unwrapped by InetAddress.
        return false
    }

    /** The phone's address on the home network: the first private IPv4 on an interface that is up. */
    fun homeIpv4(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
    } catch (e: Exception) {
        null
    }
}
