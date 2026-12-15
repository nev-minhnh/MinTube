package com.hhst.youtubelite.player.datasource

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class InterleavedDnsTest {
    private fun v4(last: Int) = InetAddress.getByAddress(byteArrayOf(10, 0, 0, last.toByte()))
    private fun v6(last: Int) = InetAddress.getByAddress(ByteArray(16).also { it[0] = 0x20; it[1] = 0x01; it[15] = last.toByte() })

    @Test fun secondAttemptUsesTheOtherFamily() {
        val a6 = v6(1); val b6 = v6(2); val c6 = v6(3); val a4 = v4(1); val b4 = v4(2)
        assertEquals(listOf(a6, a4, b6, b4, c6), InterleavedDns.interleave(listOf(a6, b6, c6, a4, b4)))
    }

    @Test fun keepsTheResolversPreferredFamilyFirst() {
        val a6 = v6(1); val a4 = v4(1); val b4 = v4(2)
        assertEquals(listOf(a4, a6, b4), InterleavedDns.interleave(listOf(a4, b4, a6)))
    }

    @Test fun singleFamilyAndEmptyListsAreUnchanged() {
        val only4 = listOf(v4(1), v4(2))
        assertSame(only4, InterleavedDns.interleave(only4))
        assertEquals(emptyList<InetAddress>(), InterleavedDns.interleave(emptyList()))
    }

    @Test fun lookupDelegatesThenInterleaves() {
        val a6 = v6(1); val b6 = v6(2); val a4 = v4(1)
        val dns = InterleavedDns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                assertEquals("rr1.googlevideo.com", hostname)
                return listOf(a6, b6, a4)
            }
        })
        assertEquals(listOf(a6, a4, b6), dns.lookup("rr1.googlevideo.com"))
    }

    @Test fun oneAddressAttemptLeavesRoomForASecondInsideTheOpenBudget() {
        // Default media factory: 6 s open budget, 30 s connect timeout.
        val perAddress = InterleavedDns.routeConnectTimeoutMs(6_000, 30_000)
        assertEquals(2_400L, perAddress)
        assertTrue(2 * perAddress < 6_000)
        // Never below the floor, never above the factory's own connect timeout.
        assertEquals(1_500L, InterleavedDns.routeConnectTimeoutMs(1_000, 30_000))
        assertEquals(2_000L, InterleavedDns.routeConnectTimeoutMs(60_000, 2_000))
    }
}
