package com.tsuty.sandboxagent.remote

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.tsuty.sandboxagent.ui.transcript.ElicitationAction
import com.tsuty.sandboxagent.ui.transcript.PermissionAction
import com.tsuty.sandboxagent.ui.transcript.ResetEvent
import com.tsuty.sandboxagent.ui.transcript.StreamEvent
import com.tsuty.sandboxagent.ui.transcript.SubmitChoicesAction
import com.tsuty.sandboxagent.ui.transcript.TranscriptAction
import com.tsuty.sandboxagent.ui.transcript.TranscriptPanel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a remote control session lets through to the chats, and what it keeps out. */
class RemoteControlSessionImplTest {

    private val tab = RemoteTabRef("project", 1)

    /** The chats, faked: records what reached them. */
    private class FakeTarget : RemoteControlTarget {
        val prompts = mutableListOf<String>()
        val actions = mutableListOf<TranscriptAction>()
        val subscribers = mutableListOf<TranscriptPanel.Subscriber>()
        var unsubscribed = 0
        var cancels = 0

        override fun projects() = listOf(RemoteProject("project", "Project", hasConnectedTab = true))
        override fun tabs(projectId: String) = emptyList<RemoteTab>()

        override fun subscribe(tab: RemoteTabRef, subscriber: TranscriptPanel.Subscriber): Disposable? {
            if (tab.tabId != 1) return null
            subscribers += subscriber
            subscriber.onEvents(listOf(ResetEvent()))
            return Disposable {
                subscribers -= subscriber
                unsubscribed++
            }
        }

        override fun sendPrompt(tab: RemoteTabRef, text: String): RemoteResult {
            prompts += text
            return RemoteResult.DONE
        }

        override fun cancelTurn(tab: RemoteTabRef): RemoteResult {
            cancels++
            return RemoteResult.DONE
        }

        override fun perform(tab: RemoteTabRef, action: TranscriptAction): RemoteResult {
            actions += action
            return RemoteResult.DONE
        }
    }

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

    private val consumer = object : RemoteControlConsumer {
        override val displayName = "Phone"
        override fun onTabsChanged() = Unit
    }

    private val target = FakeTarget()
    private var closed = 0
    private val immediate: (Runnable) -> Unit = { it.run() }

    private val session = RemoteControlSessionImpl(
        target = target,
        consumer = consumer,
        pluginId = "test.plugin",
        pluginName = "Test Plugin",
        assets = { RemoteTranscriptAssets(1, "", "", "") },
        pumpFactory = { listener, onOverflow ->
            RemoteEventPump(listener, deliver = immediate, schedule = immediate, onOverflow = onOverflow)
        },
        onDisposed = { closed++ },
    )

    @AfterTest
    fun tearDown() {
        Disposer.dispose(session)
    }

    @Test
    fun `a prompt is sent as typed, but not when it is empty or too long`() {
        assertEquals(RemoteResult.DONE, session.sendPrompt(tab, "Run the tests"))
        assertEquals(RemoteResult.EMPTY, session.sendPrompt(tab, "  \n "))
        assertEquals(
            RemoteResult.INVALID,
            session.sendPrompt(tab, "x".repeat(RemoteControlSessionImpl.MAX_PROMPT_CHARS + 1)),
        )

        assertEquals(listOf("Run the tests"), target.prompts)
    }

    @Test
    fun `only the actions that answer the agent are taken`() {
        val taken = listOf(
            """{"type":"permission","id":"p","optionId":"allow"}""",
            """{"type":"elicitation","id":"f","action":"decline"}""",
            """{"type":"submitChoices","id":"agent-1","markdown":"- [x] A"}""",
        )
        val refused = listOf(
            """{"type":"openFile","path":"/etc/passwd"}""",
            """{"type":"openUrl","url":"https://example.com"}""",
            """{"type":"copyText","text":"secret"}""",
            """{"type":"copyBlock","id":"agent-1"}""",
            """{"type":"openDiff","toolCallId":"t","diffIndex":0}""",
            """{"type":"openAttachment","key":"k"}""",
            """{"type":"ready"}""",
            """{"type":"unknown"}""",
            "not json",
        )

        taken.forEach { assertEquals(RemoteResult.DONE, session.perform(tab, it), it) }
        refused.forEach { assertEquals(RemoteResult.INVALID, session.perform(tab, it), it) }

        assertEquals(
            listOf(
                PermissionAction("p", "allow"),
                ElicitationAction("f", "decline"),
                SubmitChoicesAction("agent-1", "- [x] A"),
            ),
            target.actions,
        )
    }

    @Test
    fun `a subscription gets the transcript until it is disposed`() {
        val listener = Recorder()
        val subscription = session.subscribe(tab, listener)!!
        target.subscribers.single().onEvents(listOf(StreamEvent("a", "hi")))
        Disposer.dispose(subscription)

        assertEquals(2, listener.batches.size)
        assertTrue(listener.batches[0].contains("\"reset\""))
        assertEquals(1, target.unsubscribed)
        // Ended by the consumer itself: nothing to tell it.
        assertTrue(listener.ends.isEmpty())
    }

    @Test
    fun `a closed tab ends its subscription`() {
        val listener = Recorder()
        session.subscribe(tab, listener)
        target.subscribers.single().onClosed()

        assertEquals(listOf(RemoteSubscriptionEnd.TAB_CLOSED), listener.ends)
    }

    @Test
    fun `there is no subscription to a tab that does not exist`() {
        assertNull(session.subscribe(RemoteTabRef("project", 2), Recorder()))
    }

    @Test
    fun `a disposed session ends its subscriptions and acts on nothing`() {
        session.subscribe(tab, Recorder())
        Disposer.dispose(session)

        assertEquals(1, target.unsubscribed)
        assertEquals(1, closed)
        assertEquals(emptyList(), session.projects())
        assertEquals(RemoteResult.NOT_READY, session.sendPrompt(tab, "hi"))
        assertEquals(RemoteResult.NOT_READY, session.cancelTurn(tab))
        assertEquals(RemoteResult.NOT_READY, session.perform(tab, """{"type":"permission","id":"p","optionId":"a"}"""))
        assertNull(session.subscribe(tab, Recorder()))
        assertEquals(emptyList(), target.prompts)
        assertEquals(0, target.cancels)
    }
}
