package com.tsuty.sandboxagent.remote

import com.intellij.openapi.diagnostic.Logger
import com.tsuty.sandboxagent.ui.transcript.ToastEvent
import com.tsuty.sandboxagent.ui.transcript.TranscriptEvent
import com.tsuty.sandboxagent.ui.transcript.TranscriptProtocol

/**
 * Carries the events of one subscription from the EDT, where the transcript posts them, to the
 * listener of a consumer, which may be slow (it writes to a network).
 *
 * The events of a short while are delivered as one batch ([schedule] decides how long), in order
 * and one batch at a time ([deliver] runs one task at a time). The queue is bounded: a listener
 * that does not keep up is dropped with [RemoteSubscriptionEnd.FELL_BEHIND] rather than letting
 * the IDE buffer a whole session for it — subscribing again starts from the whole transcript,
 * which is how it catches up. The batch that arrives while nothing waits is always taken, so the
 * whole transcript a subscription starts with is never refused for its size.
 */
internal class RemoteEventPump(
    private val listener: RemoteTranscriptListener,
    /** Runs one task at a time, in the order given; never the EDT. */
    private val deliver: (Runnable) -> Unit,
    /** Runs the task after the coalescing window. */
    private val schedule: (Runnable) -> Unit,
    /** Called once when the listener fell behind, to stop the events at their source. */
    private val onOverflow: () -> Unit,
    private val maxPending: Int = MAX_PENDING_EVENTS,
    private val encode: (List<TranscriptEvent>) -> String = TranscriptProtocol::encode,
) {

    private val lock = Any()
    private val pending = ArrayList<TranscriptEvent>()
    private var scheduled = false
    private var closed = false

    /** Queues [events] for the listener; may be called on any thread. */
    fun offer(events: List<TranscriptEvent>) {
        val kept = events.filter { it !is ToastEvent }
        if (kept.isEmpty()) return
        var overflow = false
        synchronized(lock) {
            if (closed) return
            if (pending.isNotEmpty() && pending.size + kept.size > maxPending) {
                closed = true
                pending.clear()
                overflow = true
            } else {
                pending += kept
                if (!scheduled) {
                    scheduled = true
                    schedule(Runnable { deliver(Runnable { drain() }) })
                }
            }
        }
        if (overflow) {
            onOverflow()
            deliver(Runnable { notifyClosed(RemoteSubscriptionEnd.FELL_BEHIND) })
        }
    }

    /**
     * Ends the subscription: nothing queued is delivered any more. The listener is told [reason]
     * when there is one — not when the consumer ended the subscription itself.
     */
    fun close(reason: RemoteSubscriptionEnd?) {
        synchronized(lock) {
            if (closed) return
            closed = true
            pending.clear()
        }
        if (reason != null) deliver(Runnable { notifyClosed(reason) })
    }

    private fun drain() {
        val batch = synchronized(lock) {
            scheduled = false
            if (closed || pending.isEmpty()) return
            pending.toList().also { pending.clear() }
        }
        try {
            listener.onEvents(encode(batch))
        } catch (e: Exception) {
            LOG.warn("A remote control listener failed on a batch of events", e)
        }
    }

    private fun notifyClosed(reason: RemoteSubscriptionEnd) {
        try {
            listener.onClosed(reason)
        } catch (e: Exception) {
            LOG.warn("A remote control listener failed when its subscription ended", e)
        }
    }

    companion object {
        private val LOG = Logger.getInstance(RemoteEventPump::class.java)

        /** Events a listener may lag behind by before it is dropped (a streamed answer is one per chunk). */
        const val MAX_PENDING_EVENTS = 20_000

        /** Window the events of a subscription are collected in before they are delivered as one batch. */
        const val COALESCE_MS = 50L
    }
}
