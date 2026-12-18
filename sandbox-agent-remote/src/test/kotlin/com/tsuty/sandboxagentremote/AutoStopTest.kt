package com.tsuty.sandboxagentremote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutoStopTest {

    private var now = 1_000_000L
    private var network = NetworkSnapshot(addressPresent = true, gateway = "192.168.1.1", gatewayMac = "a4:2b:b0:05:06:07")
    private val reasons = mutableListOf<String>()
    private val autoStop = AutoStop(readNetwork = { network }, onStop = { reasons.add(it) }, clock = { now })

    /** Runs the timer for [ms], one tick every interval. */
    private fun advance(ms: Long) {
        val until = now + ms
        while (now < until) {
            now += AutoStop.INTERVAL_MS
            autoStop.tick()
        }
    }

    @Test
    fun `an unchanged network keeps it running`() {
        autoStop.tick()
        advance(10 * 60 * 1000L)
        assertTrue(reasons.isEmpty())
    }

    @Test
    fun `the address leaving its interface stops it`() {
        autoStop.tick()
        network = network.copy(addressPresent = false)
        advance(AutoStop.INTERVAL_MS)
        assertEquals(listOf("The network changed: the address it listened on is gone."), reasons)
    }

    @Test
    fun `another gateway stops it, a gateway that is gone too`() {
        autoStop.tick()
        network = network.copy(gateway = null)
        advance(AutoStop.INTERVAL_MS)
        assertEquals(listOf("The network changed: the default gateway is gone."), reasons)
    }

    @Test
    fun `the same addresses on another router stop it`() {
        autoStop.tick()
        network = network.copy(gatewayMac = "00:11:22:33:44:55")
        advance(AutoStop.INTERVAL_MS)
        assertEquals(listOf("The network changed: the default gateway is another device."), reasons)
    }

    @Test
    fun `an unreadable gateway is not checked`() {
        network = NetworkSnapshot(addressPresent = true, gateway = null, gatewayMac = null)
        autoStop.tick()
        network = NetworkSnapshot(addressPresent = true, gateway = "10.0.0.1", gatewayMac = "00:11:22:33:44:55")
        advance(AutoStop.INTERVAL_MS * 3)
        assertTrue(reasons.isEmpty())
    }

    @Test
    fun `a MAC missing from the cache is not a change`() {
        autoStop.tick()
        network = network.copy(gatewayMac = null)
        advance(AutoStop.INTERVAL_MS * 3)
        assertTrue(reasons.isEmpty())
    }

    @Test
    fun `a jump of the clock is taken as sleep`() {
        autoStop.tick()
        now += AutoStop.SLEEP_GAP_MS + AutoStop.INTERVAL_MS
        autoStop.tick()
        assertEquals(listOf("The computer was asleep. It may be on another network now."), reasons)
    }

    @Test
    fun `an hour without activity stops it, activity keeps it running`() {
        autoStop.tick()
        advance(AutoStop.IDLE_MS - 10 * 60 * 1000L)
        autoStop.activity()
        advance(AutoStop.IDLE_MS - 10 * 60 * 1000L)
        assertTrue(reasons.isEmpty())
        advance(20 * 60 * 1000L)
        assertEquals(listOf("The phone was not used for an hour."), reasons)
    }

    @Test
    fun `it stops once`() {
        autoStop.tick()
        network = network.copy(addressPresent = false)
        advance(AutoStop.INTERVAL_MS * 5)
        assertEquals(1, reasons.size)
    }
}
