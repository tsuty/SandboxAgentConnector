package com.tsuty.sandboxagentremote

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which addresses the server may be started on: those a phone on the same LAN can reach. */
class ListenAddressesTest {

    private fun ip(text: String): InetAddress = InetAddress.getByName(text)

    private fun iface(name: String, vararg addresses: String, up: Boolean = true, loopback: Boolean = false, display: String = name) =
        ListenAddresses.Interface(name, display, up, loopback, addresses.map(::ip))

    @Test
    fun `loopback, link-local, down and wildcard addresses are left out`() {
        val addresses = ListenAddresses.of(
            listOf(
                iface("lo", "127.0.0.1", "::1", loopback = true),
                iface("en0", "192.168.1.5", "fe80::1", "169.254.3.4", "2001:db8::5"),
                iface("en1", "10.0.0.2", up = false),
                iface("utun0", "0.0.0.0"),
            ),
        )

        assertEquals(listOf("192.168.1.5", "2001:db8:0:0:0:0:0:5"), addresses.map { it.address.hostAddress })
    }

    @Test
    fun `IPv4 comes first, then by interface`() {
        val addresses = ListenAddresses.of(
            listOf(
                iface("wlan0", "2001:db8::7", "192.168.1.7"),
                iface("eth0", "192.168.1.6"),
            ),
        )

        assertEquals(
            listOf("eth0" to "192.168.1.6", "wlan0" to "192.168.1.7", "wlan0" to "2001:db8:0:0:0:0:0:7"),
            addresses.map { it.interfaceName to it.address.hostAddress },
        )
    }

    @Test
    fun `an IPv6 address goes into a URL in brackets and without its scope`() {
        val scoped = java.net.Inet6Address.getByAddress(null, ip("2001:db8::5").address, 4)
        val address = ListenAddress("en0", "en0", scoped)

        assertEquals("[2001:db8:0:0:0:0:0:5]", address.urlHost)
        assertEquals("192.168.1.5", ListenAddress("en0", "en0", ip("192.168.1.5")).urlHost)
    }

    @Test
    fun `the label names the interface, and its display name when it says more`() {
        assertEquals("192.168.1.5  (en0)", ListenAddress("en0", "en0", ip("192.168.1.5")).label)
        assertEquals(
            "192.168.1.5  (wlan1, Intel Wi-Fi 6)",
            ListenAddress("wlan1", "Intel Wi-Fi 6", ip("192.168.1.5")).label,
        )
    }
}
