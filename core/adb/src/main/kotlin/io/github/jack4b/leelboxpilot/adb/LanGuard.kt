package io.github.jack4b.leelboxpilot.adb

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** Przepuszcza wyłącznie adresy lokalne. Każde gniazdo w aplikacji musi przejść przez [resolve]. */
object LanGuard {

    fun isLocal(address: InetAddress): Boolean = when {
        address.isAnyLocalAddress || address.isMulticastAddress -> false
        address.isLoopbackAddress || address.isLinkLocalAddress -> true
        address is Inet4Address -> address.isSiteLocalAddress
        // fc00::/7. Dawne fec0::/10 (isSiteLocalAddress) jest wycofane, więc go nie przyjmujemy.
        address is Inet6Address -> address.address[0].toInt() and 0xfe == 0xfc
        else -> false
    }

    /**
     * Zwraca konkretny adres, z którym należy się połączyć. Łączenie po nazwie po sprawdzeniu
     * byłoby podatne na podmianę odpowiedzi DNS.
     */
    fun resolve(host: String): InetAddress {
        val addresses = InetAddress.getAllByName(host.trim())
        if (addresses.any { !isLocal(it) }) throw PublicAddressException(host)
        return addresses.first()
    }
}
