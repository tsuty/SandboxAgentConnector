package com.tsuty.sandboxagent.remote

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.tsuty.sandboxagent.acp.ElicitationResult
import com.tsuty.sandboxagent.ui.transcript.ElicitationAction
import com.tsuty.sandboxagent.ui.transcript.PermissionAction
import com.tsuty.sandboxagent.ui.transcript.SubmitChoicesAction
import com.tsuty.sandboxagent.ui.transcript.TranscriptAction
import com.tsuty.sandboxagent.ui.transcript.TranscriptEvent
import com.tsuty.sandboxagent.ui.transcript.TranscriptPanel
import com.tsuty.sandboxagent.ui.transcript.TranscriptProtocol
import java.util.concurrent.ConcurrentHashMap

/**
 * Remote control on behalf of one consumer: checks what comes in as input from outside the IDE,
 * writes every action to the IDE log with the plugin behind it, and hands the rest to [target].
 */
internal class RemoteControlSessionImpl(
    private val target: RemoteControlTarget,
    val consumer: RemoteControlConsumer,
    /** Id of the plugin [consumer] belongs to, for the log and the indicator. */
    val pluginId: String,
    /** Name of that plugin, for the indicator. */
    val pluginName: String,
    private val assets: () -> RemoteTranscriptAssets,
    private val pumpFactory: (RemoteTranscriptListener, onOverflow: () -> Unit) -> RemoteEventPump,
    private val onDisposed: (RemoteControlSessionImpl) -> Unit,
) : RemoteControlSession {

    @Volatile
    private var disposed = false

    private val subscriptions = ConcurrentHashMap.newKeySet<Subscription>()

    val isOpen: Boolean get() = !disposed

    override fun projects(): List<RemoteProject> = if (disposed) emptyList() else target.projects()

    override fun tabs(projectId: String): List<RemoteTab> = if (disposed) emptyList() else target.tabs(projectId)

    override fun subscribe(tab: RemoteTabRef, listener: RemoteTranscriptListener): Disposable? {
        if (disposed) return null
        val subscription = Subscription(listener)
        val source = target.subscribe(tab, subscription) ?: return null
        subscription.source = source
        subscriptions += subscription
        // Disposed meanwhile: the subscription would otherwise outlive the session.
        if (disposed) subscription.dispose()
        return subscription
    }

    override fun sendPrompt(tab: RemoteTabRef, text: String): RemoteResult {
        val result = when {
            disposed -> RemoteResult.NOT_READY
            text.isBlank() -> RemoteResult.EMPTY
            text.length > MAX_PROMPT_CHARS -> RemoteResult.INVALID
            else -> target.sendPrompt(tab, text)
        }
        audit("sent a prompt", tab, result)
        return result
    }

    override fun cancelTurn(tab: RemoteTabRef): RemoteResult {
        val result = if (disposed) RemoteResult.NOT_READY else target.cancelTurn(tab)
        audit("stopped the turn", tab, result)
        return result
    }

    override fun perform(tab: RemoteTabRef, actionJson: String): RemoteResult {
        val action = decode(actionJson)
        val result = when {
            disposed -> RemoteResult.NOT_READY
            action == null -> RemoteResult.INVALID
            action is SubmitChoicesAction && action.markdown.length > MAX_PROMPT_CHARS -> RemoteResult.INVALID
            else -> target.perform(tab, action)
        }
        audit(describe(action), tab, result)
        return result
    }

    override fun transcriptAssets(): RemoteTranscriptAssets = assets()

    override fun dispose() {
        if (disposed) return
        disposed = true
        subscriptions.toList().forEach { it.dispose() }
        LOG.info("Remote control by $pluginId ended (${consumer.displayName})")
        onDisposed(this)
    }

    /**
     * The actions that answer the agent, and nothing else: whatever would open a file, a diff or
     * a link, or touch the clipboard of the IDE, is not for a remote user.
     */
    private fun decode(json: String): TranscriptAction? =
        when (val action = TranscriptProtocol.decodeAction(json)) {
            is PermissionAction, is ElicitationAction, is SubmitChoicesAction -> action
            else -> null
        }

    private fun describe(action: TranscriptAction?): String = when (action) {
        is PermissionAction -> "answered a permission request"
        // The action is input from outside: only the values the protocol knows reach the log.
        is ElicitationAction -> "answered a form (${action.action.takeIf { it in FORM_ACTIONS } ?: "unknown"})"
        is SubmitChoicesAction -> "sent choices"
        else -> "sent an action that is not taken remotely"
    }

    private fun audit(what: String, tab: RemoteTabRef, result: RemoteResult) {
        LOG.info("Remote control by $pluginId $what on tab ${tab.tabId} of project ${tab.projectId}: $result")
    }

    /** One subscription: the events go through a [RemoteEventPump], so the EDT never waits for the listener. */
    private inner class Subscription(listener: RemoteTranscriptListener) : TranscriptPanel.Subscriber, Disposable {

        @Volatile
        var source: Disposable? = null

        private val pump = pumpFactory(listener) { stopSource() }

        override fun onEvents(events: List<TranscriptEvent>) = pump.offer(events)

        /** The tab went away. */
        override fun onClosed() {
            subscriptions -= this
            pump.close(RemoteSubscriptionEnd.TAB_CLOSED)
        }

        /** The consumer, or the session, ended it. */
        override fun dispose() {
            pump.close(null)
            stopSource()
        }

        private fun stopSource() {
            subscriptions -= this
            source?.let {
                source = null
                it.dispose()
            }
        }
    }

    companion object {
        private val LOG = Logger.getInstance(RemoteControlSessionImpl::class.java)

        /** Longest prompt taken remotely; far more than anyone types on a phone. */
        const val MAX_PROMPT_CHARS = 100_000

        private val FORM_ACTIONS = setOf(ElicitationResult.ACCEPT, ElicitationResult.DECLINE, ElicitationResult.CANCEL)
    }
}
