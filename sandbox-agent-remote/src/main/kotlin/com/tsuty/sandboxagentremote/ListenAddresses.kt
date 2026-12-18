package com.tsuty.sandboxagentremote

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

/** An address the server may listen on: one address of one network interface. */
data class ListenAddress(
    /** The name of the interface (`en0`, `wlan0`, …), which is how its address is found again. */
    val interfaceName: String,
    /** What the OS calls the interface; on Windows a readable name the short one does not give. */
    val interfaceDisplayName: String,
    val address: InetAddress,
) {
    /** The address as it goes into a URL: an IPv6 address in brackets and without its scope. */
    val urlHost: String
        get() = when (address) {
            is Inet6Address -> "[${address.hostAddress.substringBefore('%')}]"
            else -> address.hostAddress
        }

    /** How the address is offered in the dialog. */
    val label: String
        get() {
            val name = interfaceDisplayName.takeIf { it.isNotBlank() && it != interfaceName }
                ?.let { "$interfaceName, $it" } ?: interfaceName
            return "${address.hostAddress.substringBefore('%')}  ($name)"
        }
}

/**
 * The addresses the user may pick to listen on (docs/development/REMOTE_COMPANION.md §2): every
 * address of an interface that is up, without the loopback, link-local, wildcard and multicast
 * ones — the server is for a phone on the same LAN, and never listens on every network at once.
 */
object ListenAddresses {

    /** What is read of a network interface, so the choice can be tested without the machine's own. */
    data class Interface(
        val name: String,
        val displayName: String,
        val up: Boolean,
        val loopback: Boolean,
        val addresses: List<InetAddress>,
    )

    /** IPv4 first (what a phone on a home network reaches), then by interface and address. */
    fun of(interfaces: List<Interface>): List<ListenAddress> = interfaces
        .filter { it.up && !it.loopback }
        .flatMap { networkInterface ->
            networkInterface.addresses
                .filter { usable(it) }
                .map { ListenAddress(networkInterface.name, networkInterface.displayName, it) }
        }
        .sortedWith(
            compareBy<ListenAddress> { if (it.address is Inet4Address) 0 else 1 }
                .thenBy { it.interfaceName }
                .thenBy { it.address.hostAddress },
        )

    /** The addresses of this machine now; empty when the interfaces cannot be read. */
    fun current(): List<ListenAddress> = of(readInterfaces())

    fun readInterfaces(): List<Interface> = runCatching {
        NetworkInterface.networkInterfaces().toList().map { networkInterface ->
            Interface(
                name = networkInterface.name,
                displayName = networkInterface.displayName.orEmpty(),
                up = runCatching { networkInterface.isUp }.getOrDefault(false),
                loopback = runCatching { networkInterface.isLoopback }.getOrDefault(false),
                addresses = networkInterface.inetAddresses.toList(),
            )
        }
    }.getOrDefault(emptyList())

    private fun usable(address: InetAddress): Boolean =
        !address.isLoopbackAddress &&
            !address.isLinkLocalAddress &&
            !address.isAnyLocalAddress &&
            !address.isMulticastAddress
}
