package com.tsuty.sandboxagent.remote

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.tsuty.sandboxagent.ui.transcript.TranscriptAction
import com.tsuty.sandboxagent.ui.transcript.TranscriptPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The open sessions: who is shown as controlling the chats, and who is told the tabs changed. */
class SandboxAgentRemoteControlImplTest {

    private object NoTarget : RemoteControlTarget {
        override fun projects() = emptyList<RemoteProject>()
        override fun tabs(projectId: String) = emptyList<RemoteTab>()
        override fun subscribe(tab: RemoteTabRef, subscriber: TranscriptPanel.Subscriber): Disposable? = null
        override fun sendPrompt(tab: RemoteTabRef, text: String) = RemoteResult.TAB_GONE
        override fun cancelTurn(tab: RemoteTabRef) = RemoteResult.TAB_GONE
        override fun perform(tab: RemoteTabRef, action: TranscriptAction) = RemoteResult.TAB_GONE
    }

    private class Consumer(override val displayName: String) : RemoteControlConsumer {
        var changes = 0
        override fun onTabsChanged() {
            changes++
        }
    }

    private val scheduled = ArrayDeque<Runnable>()
    private var published = 0

    private val control = SandboxAgentRemoteControlImpl(
        target = NoTarget,
        schedule = { _, task -> scheduled.addLast(task) },
        sequentialExecutor = { { it.run() } },
        pluginOf = { "test.plugin" to "Test Plugin" },
        publish = { published++ },
    )

    private fun runScheduled() {
        while (scheduled.isNotEmpty()) scheduled.removeFirst().run()
    }

    @Test
    fun `an open session is shown until it is closed, or its parent is disposed`() {
        val parent = Disposer.newDisposable()
        val first = control.open(Consumer("Phone"), parent)
        control.open(Consumer("Tablet"), parent)

        assertEquals(listOf("Phone (Test Plugin)", "Tablet (Test Plugin)"), control.activeControllers())
        assertEquals(2, published)

        Disposer.dispose(first)
        assertEquals(listOf("Tablet (Test Plugin)"), control.activeControllers())

        Disposer.dispose(parent)
        assertEquals(emptyList(), control.activeControllers())
        assertEquals(4, published)
    }

    @Test
    fun `a session cannot outlive a parent that is already gone`() {
        val parent = Disposer.newDisposable()
        Disposer.dispose(parent)

        assertFailsWith<IllegalStateException> { control.open(Consumer("Phone"), parent) }
        assertEquals(emptyList(), control.activeControllers())
    }

    @Test
    fun `changes of the tabs are told once per window, and only while someone listens`() {
        control.tabsChanged()
        assertEquals(0, scheduled.size)

        val parent = Disposer.newDisposable()
        val consumer = Consumer("Phone")
        control.open(consumer, parent)
        control.tabsChanged()
        control.tabsChanged()
        runScheduled()
        control.tabsChanged()
        runScheduled()

        assertEquals(2, consumer.changes)
        Disposer.dispose(parent)
    }

    @Test
    fun `the service ends every session when it goes`() {
        val parent = Disposer.newDisposable()
        control.open(Consumer("Phone"), parent)
        Disposer.dispose(control)

        assertEquals(emptyList(), control.activeControllers())
        Disposer.dispose(parent)
    }

    @Test
    fun `the version is the one this build implements`() {
        assertEquals(SandboxAgentRemoteControl.API_VERSION, control.apiVersion)
    }
}
