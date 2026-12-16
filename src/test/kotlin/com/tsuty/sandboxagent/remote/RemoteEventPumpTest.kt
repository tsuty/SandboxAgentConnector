package com.tsuty.sandboxagent.remote

import com.tsuty.sandboxagent.ui.transcript.ResetEvent
import com.tsuty.sandboxagent.ui.transcript.StreamEvent
import com.tsuty.sandboxagent.ui.transcript.ToastEvent
import com.tsuty.sandboxagent.ui.transcript.TranscriptEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How the events of a subscription reach a listener that may be slow. */
class RemoteEventPumpTest {

    private class Recorder : RemoteTranscriptListener {
        val batches = mutableListOf<String>()
        val ends = mutableListOf<RemoteSubscriptionEnd>()
        override fun onEvents(json: String) {
            batches += json
        }

        override fun onClosed(reason: RemoteSubscriptionEnd) {
            ends += reason
        }
    }

    /** Tasks are held until [run] is called, standing in for the coalescing window and the delivery thread. */
    private class Manual {
        val tasks = ArrayDeque<Runnable>()
        val executor: (Runnable) -> Unit = { tasks.addLast(it) }
        fun run() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    private fun encode(events: List<TranscriptEvent>): String = events.joinToString(",") {
        when (it) {
            is StreamEvent -> it.text
            is ResetEvent -> "reset"
            else -> it.javaClass.simpleName
        }
    }

    private fun pump(listener: Recorder, manual: Manual, maxPending: Int = 100, onOverflow: () -> Unit = {}) =
        RemoteEventPump(
            listener = listener,
            deliver = manual.executor,
            schedule = manual.executor,
            onOverflow = onOverflow,
            maxPending = maxPending,
            encode = ::encode,
        )

    @Test
    fun `the events of a window arrive as one batch, in order`() {
        val listener = Recorder()
        val manual = Manual()
        val pump = pump(listener, manual)

        pump.offer(listOf(ResetEvent()))
        pump.offer(listOf(StreamEvent("a", "1")))
        pump.offer(listOf(StreamEvent("a", "2")))
        manual.run()
        pump.offer(listOf(StreamEvent("a", "3")))
        manual.run()

        assertEquals(listOf("reset,1,2", "3"), listener.batches)
    }

    @Test
    fun `a toast is never delivered`() {
        val listener = Recorder()
        val manual = Manual()
        val pump = pump(listener, manual)

        pump.offer(listOf(ToastEvent("Copied to clipboard")))
        manual.run()

        assertEquals(emptyList(), listener.batches)
    }

    @Test
    fun `a listener that falls behind is dropped and told so`() {
        val listener = Recorder()
        val manual = Manual()
        var overflows = 0
        val pump = pump(listener, manual, maxPending = 3) { overflows++ }

        // The first batch is taken whatever its size: it is the whole transcript.
        pump.offer(List(5) { StreamEvent("a", "$it") })
        pump.offer(listOf(StreamEvent("a", "late")))
        pump.offer(listOf(StreamEvent("a", "later")))
        manual.run()

        assertEquals(1, overflows)
        assertEquals(emptyList(), listener.batches)
        assertEquals(listOf(RemoteSubscriptionEnd.FELL_BEHIND), listener.ends)
    }

    @Test
    fun `closing drops what is queued and only reports a reason when there is one`() {
        val byConsumer = Recorder()
        val manual = Manual()
        val pump = pump(byConsumer, manual)
        pump.offer(listOf(StreamEvent("a", "1")))
        pump.close(null)
        manual.run()
        pump.offer(listOf(StreamEvent("a", "2")))
        manual.run()

        assertTrue(byConsumer.batches.isEmpty())
        assertTrue(byConsumer.ends.isEmpty())

        val byTab = Recorder()
        val other = pump(byTab, manual)
        other.close(RemoteSubscriptionEnd.TAB_CLOSED)
        other.close(RemoteSubscriptionEnd.TAB_CLOSED)
        manual.run()

        assertEquals(listOf(RemoteSubscriptionEnd.TAB_CLOSED), byTab.ends)
    }
}
