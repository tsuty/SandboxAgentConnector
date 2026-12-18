package com.tsuty.sandboxagentremote

import com.intellij.openapi.Disposable
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Decides when the server stops on its own (docs/development/REMOTE_COMPANION.md §8): when the
 * network changes, after the computer slept, and after an hour without the user doing anything on
 * the phone. Screen lock does not count.
 *
 * [tick] is what the timer runs every [INTERVAL_MS]; the first one records the network the server
 * started on. [onStop] is called once, with the reason, on the timer's thread.
 */
class AutoStop(
    private val readNetwork: () -> NetworkSnapshot,
    private val onStop: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : Disposable {

    private var baseline: NetworkSnapshot? = null
    private var lastTick = clock()

    @Volatile
    private var lastActivity = clock()

    @Volatile
    private var stopped = false

    private var timer: ScheduledExecutorService? = null

    /** Starts the timer; the first tick right away, so the network of the start is recorded. */
    fun start() {
        val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "Sandbox Agent Remote auto stop").apply { isDaemon = true }
        }
        timer = executor
        executor.scheduleWithFixedDelay({ runCatching { tick() } }, 0, INTERVAL_MS, TimeUnit.MILLISECONDS)
    }

    /** The user did something on the phone (see [RemoteServer]'s `onActivity`). */
    fun activity() {
        lastActivity = clock()
    }

    @Synchronized
    fun tick() {
        if (stopped) return
        val now = clock()
        val slept = now - lastTick > SLEEP_GAP_MS
        lastTick = now
        when {
            slept -> stop("The computer was asleep. It may be on another network now.")
            now - lastActivity > IDLE_MS -> stop("The phone was not used for an hour.")
            else -> networkChange()?.let(::stop)
        }
    }

    private fun networkChange(): String? {
        val current = readNetwork()
        val start = baseline
        if (start == null) {
            baseline = current
            return null
        }
        return when {
            !current.addressPresent -> "The network changed: the address it listened on is gone."
            start.gateway != null && current.gateway != start.gateway ->
                "The network changed: the default gateway is ${current.gateway ?: "gone"}."
            // An entry missing from the neighbor cache is not a change; another address is.
            start.gatewayMac != null && current.gatewayMac != null && current.gatewayMac != start.gatewayMac ->
                "The network changed: the default gateway is another device."
            else -> null
        }
    }

    private fun stop(reason: String) {
        stopped = true
        timer?.shutdown()
        onStop(reason)
    }

    override fun dispose() {
        stopped = true
        timer?.shutdownNow()
    }

    companion object {
        const val INTERVAL_MS = 5_000L
        const val SLEEP_GAP_MS = 30_000L
        const val IDLE_MS = 60 * 60 * 1000L
    }
}
