package com.tsuty.sandboxagent.remote

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import org.jetbrains.annotations.ApiStatus

/**
 * API for **remote-controlling the chats of this plugin from another plugin**.
 *
 * A plugin that reaches users outside the IDE (the first one lets a phone on the same LAN operate
 * the chats) opens a [RemoteControlSession] here and, through it, reads the open chats, sends
 * prompts, stops turns and answers permission and question cards. Nothing else is offered: what
 * the API has no method for cannot be done remotely (no history, no new session, no Mode / Model,
 * no files).
 *
 * The API knows nothing about how the remote user is reached. Who may operate the chats, from
 * where and for how long is decided by the calling plugin; whoever it lets in has the same power
 * as the user at the IDE — answering a permission card lets the agent write to the workspace.
 *
 * It is not a security boundary (plugins share the JVM), and it does not pretend to be one: while
 * a session is open, the tool window says so and names the calling plugin, and every action taken
 * through it is written to the IDE log. See `docs/development/REMOTE_CONTROL_API.md`.
 */
@ApiStatus.Experimental
interface SandboxAgentRemoteControl {

    /** Raised whenever the API changes incompatibly; a consumer refuses to run on another. */
    val apiVersion: Int

    /**
     * Starts remote control on behalf of the plugin [consumer] belongs to. Until the session is
     * closed (or [parent] is disposed) the tool window shows that the chats can be operated
     * remotely.
     *
     * @throws IllegalStateException when [parent] is already disposed.
     */
    fun open(consumer: RemoteControlConsumer, parent: Disposable): RemoteControlSession

    companion object {
        /** The version this build of the plugin implements (see [apiVersion]). */
        const val API_VERSION: Int = 1

        fun getInstance(): SandboxAgentRemoteControl =
            ApplicationManager.getApplication().getService(SandboxAgentRemoteControl::class.java)
    }
}

/** The plugin on whose behalf a [RemoteControlSession] runs. */
@ApiStatus.Experimental
interface RemoteControlConsumer {

    /** Shown in the tool window while the session is open, e.g. "Smartphone on the same LAN". */
    val displayName: String

    /**
     * Projects or tabs were opened, closed, renamed or changed state (connection, turn, a card
     * waiting): ask for [RemoteControlSession.tabs] again. Called on a background thread, at most
     * a few times a second.
     */
    fun onTabsChanged()
}

/**
 * Remote control on behalf of one consumer. Every method may be called from any thread, the EDT
 * included, as long as it holds no read or write action: the work is done on the EDT, and a
 * background caller waits for it. Disposing the session ends every subscription made through it.
 */
@ApiStatus.Experimental
interface RemoteControlSession : Disposable {

    /** The open projects. */
    fun projects(): List<RemoteProject>

    /** The connected chat tabs of a project, in tool window order; Read Only tabs are left out. */
    fun tabs(projectId: String): List<RemoteTab>

    /**
     * Follows the transcript of [tab]: [listener] gets the whole transcript first, then every
     * change, until the returned [Disposable] (or this session) is disposed or the subscription
     * ends on its own ([RemoteTranscriptListener.onClosed]). `null` when there is no such tab.
     */
    fun subscribe(tab: RemoteTabRef, listener: RemoteTranscriptListener): Disposable?

    /** Sends [text] to [tab] as a prompt: text only, refused while a turn runs. */
    fun sendPrompt(tab: RemoteTabRef, text: String): RemoteResult

    /** Stops the running turn of [tab], as `Stop` does. */
    fun cancelTurn(tab: RemoteTabRef): RemoteResult

    /**
     * Performs an action of the transcript document on [tab] — only those that answer the agent:
     * a permission card, a question card (form) or the `Send` of a choice list. Every other action
     * of the document (opening files, copying, …) is [RemoteResult.INVALID].
     */
    fun perform(tab: RemoteTabRef, actionJson: String): RemoteResult

    /** The bundled transcript document, to draw the events exactly as the tool window does. */
    fun transcriptAssets(): RemoteTranscriptAssets
}

/** An open project. [id] stays the same while the project is open. */
@ApiStatus.Experimental
data class RemoteProject(val id: String, val name: String, val hasConnectedTab: Boolean)

/** A chat tab, by the project it belongs to and the stable id the tab has while it is open. */
@ApiStatus.Experimental
data class RemoteTabRef(val projectId: String, val tabId: Int)

@ApiStatus.Experimental
data class RemoteTab(
    val ref: RemoteTabRef,
    val title: String,
    val agentName: String,
    val state: RemoteTabState,
    val turnRunning: Boolean,
    /** A permission card or a form waits for an answer. */
    val awaitingAnswer: Boolean,
)

@ApiStatus.Experimental
enum class RemoteTabState { DISCONNECTED, CONNECTING, READY, ERROR }

/** Receives the transcript of a tab (see [RemoteControlSession.subscribe]). */
@ApiStatus.Experimental
fun interface RemoteTranscriptListener {

    /**
     * A batch of events, as the JSON array the transcript document takes
     * (`window.transcript.apply`). The first batch starts with a reset and holds the whole
     * transcript. Called on a background thread, one batch at a time, in order.
     */
    fun onEvents(json: String)

    /** The subscription ended on its own; subscribing again starts with the whole transcript. */
    fun onClosed(reason: RemoteSubscriptionEnd) {}
}

@ApiStatus.Experimental
enum class RemoteSubscriptionEnd {
    /** The tab was closed (or its project). */
    TAB_CLOSED,

    /** The listener did not keep up with the events; subscribe again to catch up. */
    FELL_BEHIND,
}

/** Outcome of an action taken through a [RemoteControlSession]. */
@ApiStatus.Experimental
enum class RemoteResult {
    DONE,

    /** A turn runs (or another prompt was just accepted): the prompt was not sent. */
    TURN_RUNNING,

    /** There is no turn to stop. */
    NO_TURN,

    /** The tab is not connected (or is read only). */
    NOT_READY,

    /** The prompt is empty. */
    EMPTY,

    /** There is no such tab (any more). */
    TAB_GONE,

    /** The card is not waiting any more: it was answered in the IDE, withdrawn, or never shown. */
    ALREADY_ANSWERED,

    /** The request does not fit: an unknown action or option, values the form refuses, a prompt too long. */
    INVALID,
}

/**
 * The transcript document of this plugin, for a consumer that draws the events elsewhere: it
 * serves these with a page and a bridge script of its own (wiring `window.transcript.apply` and
 * `window.transcriptHost` to its transport), under a Content Security Policy of its own.
 */
@ApiStatus.Experimental
data class RemoteTranscriptAssets(
    /** Raised whenever the events or the actions of the document change incompatibly. */
    val protocolVersion: Int,
    val css: String,
    val js: String,
    /** The `<svg>` with every icon the script refers to; it belongs at the start of `<body>`. */
    val iconSprite: String,
)
