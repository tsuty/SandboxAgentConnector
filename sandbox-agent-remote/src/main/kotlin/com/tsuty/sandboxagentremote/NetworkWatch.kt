package com.tsuty.sandboxagentremote

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
import java.util.concurrent.TimeUnit

/**
 * What tells one network from another (docs/development/REMOTE_COMPANION.md §8): whether the
 * address the server listens on is still on its interface, the default gateway and the gateway's
 * MAC address. Home routers often hand out the same addresses, so the MAC is what tells them apart.
 */
data class NetworkSnapshot(val addressPresent: Boolean, val gateway: String?, val gatewayMac: String?)

/**
 * Reads [NetworkSnapshot]s with the commands of each OS, run directly (never through a shell) and
 * read without relying on their words, which are translated on Windows.
 */
object NetworkWatch {

    private val LOG = logger<NetworkWatch>()
    private const val COMMAND_TIMEOUT_MS = 3000L

    fun read(address: ListenAddress): NetworkSnapshot {
        val present = ListenAddresses.readInterfaces().any { networkInterface ->
            networkInterface.up && networkInterface.name == address.interfaceName &&
                networkInterface.addresses.any { it == address.address }
        }
        val gateway = readGateway(address)
        val mac = gateway?.let { readMac(it) }
        return NetworkSnapshot(present, gateway, mac)
    }

    private fun readGateway(address: ListenAddress): String? = when {
        SystemInfo.isMac -> run("route", "-n", "get", "default")?.let(::macGateway)
        SystemInfo.isWindows -> run("route", "print", "-4", "0.0.0.0")?.let { windowsGateway(it, address.address.hostAddress) }
        else -> run("ip", "route", "show", "default")?.let { linuxGateway(it, address.interfaceName) }
    }

    private fun readMac(gateway: String): String? = when {
        SystemInfo.isMac -> run("arp", "-n", gateway)
        SystemInfo.isWindows -> run("arp", "-a", gateway)
        else -> run("ip", "neigh", "show", gateway)
    }?.let(::macAddress)

    // ---- parsing, kept apart from the commands so it can be tested ----

    private val IPV4 = Regex("""\b(\d{1,3}(?:\.\d{1,3}){3})\b""")
    private val MAC = Regex("""\b([0-9A-Fa-f]{1,2}(?:[:-][0-9A-Fa-f]{1,2}){5})\b""")

    /** `route -n get default` of macOS: the line `gateway: 192.168.1.1`. */
    fun macGateway(output: String): String? = output.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("gateway:") }
        ?.let { IPV4.find(it)?.value }

    /**
     * `ip route show default` of Linux: `default via 192.168.1.1 dev wlan0 …`, the route of the
     * interface listened on first when there are several.
     */
    fun linuxGateway(output: String, interfaceName: String): String? {
        val routes = output.lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .filter { it.firstOrNull() == "default" && "via" in it }
            .toList()
        val route = routes.firstOrNull { words -> words.indexOf("dev").let { it >= 0 && words.getOrNull(it + 1) == interfaceName } }
            ?: routes.firstOrNull()
        return route?.let { words -> words.getOrNull(words.indexOf("via") + 1) }
    }

    /**
     * `route print -4 0.0.0.0` of Windows: the rows `0.0.0.0  0.0.0.0  <gateway>  <interface>  <metric>`
     * of the active routes (the headers are translated, the rows are not); the row of [listenAddress]
     * first when there are several.
     */
    fun windowsGateway(output: String, listenAddress: String): String? {
        val rows = output.lineSequence()
            .map { it.trim().split(Regex("\\s+")) }
            .filter { it.size >= 4 && it[0] == "0.0.0.0" && it[1] == "0.0.0.0" && IPV4.matches(it[2]) }
            .toList()
        val row = rows.firstOrNull { it[3] == listenAddress } ?: rows.firstOrNull()
        return row?.get(2)
    }

    /**
     * The MAC address in the output of `arp` / `ip neigh`, as `aa:bb:cc:dd:ee:ff`: macOS leaves out
     * leading zeros (`a4:2b:0:5:6:7`) and Windows writes dashes. `null` while the entry is incomplete.
     */
    fun macAddress(output: String): String? {
        val found = MAC.find(output)?.value ?: return null
        val octets = found.split(':', '-').map { it.lowercase().padStart(2, '0') }
        if (octets.all { it == "00" } || octets.all { it == "ff" }) return null
        return octets.joinToString(":")
    }

    private fun run(vararg command: String): String? = try {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        process.outputStream.close()
        // The outputs are a few lines, well within the pipe's buffer: waiting first cannot block
        // the command, and a command that hangs is given up on instead of blocking the reader.
        if (!process.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            process.destroyForcibly()
            null
        } else {
            process.inputStream.bufferedReader().readText()
        }
    } catch (e: Exception) {
        LOG.debug("Cannot run ${command.first()}: ${e.message}")
        null
    }
}
