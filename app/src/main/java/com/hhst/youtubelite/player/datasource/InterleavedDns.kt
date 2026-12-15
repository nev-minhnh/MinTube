package com.hhst.youtubelite.player.datasource

import okhttp3.Dns
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Address order for media hosts. Every media open shares one short budget ([MediaOpenTimeout])
 * for DNS, connect, TLS and headers. OkHttp 4 tries a host's addresses one after another, and the
 * resolver usually lists all IPv6 addresses before all IPv4 ones. With one unreachable address
 * (typically a broken IPv6 route to a googlevideo edge) the first connect used the whole budget,
 * the call was cancelled, and the next address was never tried: playback failed with
 * MEDIA_INIT_TIMEOUT / MEDIA_OPEN_TIMEOUT on a network that otherwise worked.
 *
 * Alternating the families makes the second attempt use the other family, and
 * [routeConnectTimeoutMs] keeps one attempt short enough that a second one fits in the budget.
 * OkHttp's route database then postpones the failed address for later calls.
 */
internal class InterleavedDns(private val delegate: Dns) : Dns {
    override fun lookup(hostname: String): List<InetAddress> = interleave(delegate.lookup(hostname))

    companion object {
        /** Alternates IPv6 and IPv4, starting with the family the resolver put first. */
        fun interleave(addresses: List<InetAddress>): List<InetAddress> {
            val first = addresses.firstOrNull() ?: return addresses
            val firstIsV6 = first is Inet6Address
            val lead = addresses.filter { (it is Inet6Address) == firstIsV6 }
            val other = addresses.filter { (it is Inet6Address) != firstIsV6 }
            if (other.isEmpty()) return addresses
            val result = ArrayList<InetAddress>(addresses.size)
            for (i in 0 until maxOf(lead.size, other.size)) {
                if (i < lead.size) result += lead[i]
                if (i < other.size) result += other[i]
            }
            return result
        }

        /**
         * Connect timeout for one address: at most 40% of the open budget (so a second address still
         * fits), never below [MIN_ROUTE_CONNECT_MS] (a single lost SYN must not fail a working link),
         * and never above the factory's own connect timeout.
         */
        fun routeConnectTimeoutMs(openTimeoutMs: Long, connectTimeoutMs: Long): Long =
            minOf(connectTimeoutMs, (openTimeoutMs * 2 / 5).coerceAtLeast(MIN_ROUTE_CONNECT_MS))

        private const val MIN_ROUTE_CONNECT_MS = 1_500L
    }
}
