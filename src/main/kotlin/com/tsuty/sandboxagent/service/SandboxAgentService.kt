package com.tsuty.sandboxagent.service

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.jcef.JBCefApp
import com.tsuty.sandboxagent.acp.AcpClient
import com.tsuty.sandboxagent.acp.AcpContextItem
import com.tsuty.sandboxagent.acp.AcpJson
import com.tsuty.sandboxagent.acp.AcpMethods
import com.tsuty.sandboxagent.acp.AcpTimeoutException
import com.tsuty.sandboxagent.acp.AcpTrafficLogger
import com.tsuty.sandboxagent.acp.AgentCapabilities
import com.tsuty.sandboxagent.acp.AgentMessageChunkUpdate
import com.tsuty.sandboxagent.acp.AgentOutputTail
import com.tsuty.sandboxagent.acp.AuthState
import com.tsuty.sandboxagent.acp.AvailableCommand
import com.tsuty.sandboxagent.acp.AvailableCommandsUpdate
import com.tsuty.sandboxagent.acp.ClientCapabilities
import com.tsuty.sandboxagent.acp.ClientSessionCapabilities
import com.tsuty.sandboxagent.acp.CompactionStatus
import com.tsuty.sandboxagent.acp.CompactionSummaryChunk
import com.tsuty.sandboxagent.acp.CompactionUpdate
import com.tsuty.sandboxagent.acp.ConfigOptionUpdate
import com.tsuty.sandboxagent.acp.ContentBlock
import com.tsuty.sandboxagent.acp.CurrentModeUpdate
import com.tsuty.sandboxagent.acp.CurrentModelUpdate
import com.tsuty.sandboxagent.acp.ImageContentBlock
import com.tsuty.sandboxagent.acp.InitializeParams
import com.tsuty.sandboxagent.acp.ElicitationCapabilities
import com.tsuty.sandboxagent.acp.ElicitationForm
import com.tsuty.sandboxagent.acp.ElicitationResult
import com.tsuty.sandboxagent.acp.InitializeResult
import com.tsuty.sandboxagent.acp.JsonRpcError
import com.tsuty.sandboxagent.acp.JsonRpcId
import com.tsuty.sandboxagent.acp.JsonRpcNotification
import com.tsuty.sandboxagent.acp.JsonRpcRequest
import com.tsuty.sandboxagent.acp.NoticeSeverity
import com.tsuty.sandboxagent.acp.NoticeUpdate
import com.tsuty.sandboxagent.acp.PermissionOption
import com.tsuty.sandboxagent.acp.PermissionOutcome
import com.tsuty.sandboxagent.acp.PlanEntry
import com.tsuty.sandboxagent.acp.PlanUpdate
import com.tsuty.sandboxagent.acp.PromptAttachment
import com.tsuty.sandboxagent.acp.RequestPermissionParams
import com.tsuty.sandboxagent.acp.SandboxConfig
import com.tsuty.sandboxagent.acp.SandboxProcessListener
import com.tsuty.sandboxagent.acp.SandboxPaths
import com.tsuty.sandboxagent.acp.SandboxProcessManager
import com.tsuty.sandboxagent.acp.SandboxStartupException
import com.tsuty.sandboxagent.acp.SandboxVariables
import com.tsuty.sandboxagent.acp.SessionConfigOption
import com.tsuty.sandboxagent.acp.SessionDeleteParams
import com.tsuty.sandboxagent.acp.SessionInfoUpdate
import com.tsuty.sandboxagent.acp.SessionListEntry
import com.tsuty.sandboxagent.acp.SessionListParams
import com.tsuty.sandboxagent.acp.SessionLoadParams
import com.tsuty.sandboxagent.acp.SessionModeState
import com.tsuty.sandboxagent.acp.SessionModelState
import com.tsuty.sandboxagent.acp.SessionNewParams
import com.tsuty.sandboxagent.acp.SessionNotification
import com.tsuty.sandboxagent.acp.SessionPromptParams
import com.tsuty.sandboxagent.acp.SessionResumeParams
import com.tsuty.sandboxagent.acp.SessionUpdate
import com.tsuty.sandboxagent.acp.StartupDiagnosis
import com.tsuty.sandboxagent.acp.StopReason
import com.tsuty.sandboxagent.acp.SystemPrompt
import com.tsuty.sandboxagent.acp.TextContentBlock
import com.tsuty.sandboxagent.acp.ThoughtChunkUpdate
import com.tsuty.sandboxagent.acp.ToolCall
import com.tsuty.sandboxagent.acp.ToolCallStatus
import com.tsuty.sandboxagent.acp.ToolCallProgressUpdate
import com.tsuty.sandboxagent.acp.ToolCallUpdateEvent
import com.tsuty.sandboxagent.acp.ToolKind
import com.tsuty.sandboxagent.acp.UsageCost
import com.tsuty.sandboxagent.acp.UsageUpdate
import com.tsuty.sandboxagent.acp.UserMessageChunkUpdate
import com.tsuty.sandboxagent.acp.cancelledRequestId
import com.tsuty.sandboxagent.acp.isAuthRequired
import com.tsuty.sandboxagent.acp.key
import com.tsuty.sandboxagent.acp.plainText
import com.tsuty.sandboxagent.acp.promptAttachments
import com.tsuty.sandboxagent.acp.userPromptText
import com.tsuty.sandboxagent.session.HandoffSource
import com.tsuty.sandboxagent.session.LastSelectorsStore
import com.tsuty.sandboxagent.session.LocalSessionFile
import com.tsuty.sandboxagent.session.LocalSessionIndex
import com.tsuty.sandboxagent.session.PluginDataDirectories
import com.tsuty.sandboxagent.session.SaveResult
import com.tsuty.sandboxagent.session.SessionLockRegistry
import com.tsuty.sandboxagent.session.SessionMetadataStore
import com.tsuty.sandboxagent.session.SessionOrigin
import com.tsuty.sandboxagent.session.SessionSnapshot
import com.tsuty.sandboxagent.session.SessionSnapshotStore
import com.tsuty.sandboxagent.session.SessionTranscriptRecorder
import com.tsuty.sandboxagent.session.SnapshotAgent
import com.tsuty.sandboxagent.session.TranscriptEntry
import com.tsuty.sandboxagent.settings.AgentCache
import com.tsuty.sandboxagent.settings.AgentEntry
import com.tsuty.sandboxagent.settings.SandboxAgentSettingsState
import com.tsuty.sandboxagent.vfs.AgentWorkspaceGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class SessionState { DISCONNECTED, CONNECTING, READY, ERROR }

/** A request of the agent that waits for the user: what a tab marks on its chip until it is answered. */
interface PendingAnswer {
    val isResolved: Boolean

    /**
     * Runs [action] once this request is answered, whichever way: the user answered it, the
     * auto-allow settings did before the UI ever saw it, or it lapsed with the turn (see
     * [SandboxAgentService.cancelPendingRequests]).
     *
     * There is no event for any of that, and none is worth adding: a request that goes away is not
     * news for the transcript, only for whoever put up an affordance for it. A tab marks the
     * request on its chip (`SandboxAgentTabsPanel`) and has to take that mark down again even when
     * nobody ever clicked it.
     *
     * [action] runs on whichever thread completed the request, so a listener touching Swing has to
     * hop to the EDT itself.
     */
    fun onResolved(action: () -> Unit)
}

/**
 * A pending `session/request_permission`. The transport thread never blocks: it publishes this
 * object and a coroutine awaits [outcome], which the UI (or the auto-allow settings) completes.
 */
class PermissionRequest(
    val requestId: JsonRpcId,
    val params: RequestPermissionParams,
) : PendingAnswer {
    val outcome: CompletableDeferred<PermissionOutcome> = CompletableDeferred()

    val toolCall: ToolCall get() = params.toolCall
    val options: List<PermissionOption> get() = params.options

    override val isResolved: Boolean get() = outcome.isCompleted

    /** Answers the request; the first call wins, later ones are ignored. */
    fun resolve(outcome: PermissionOutcome): Boolean = this.outcome.complete(outcome)

    fun resolve(option: PermissionOption): Boolean = resolve(PermissionOutcome.selected(option))

    fun cancel(): Boolean = resolve(PermissionOutcome.cancelled())

    override fun onResolved(action: () -> Unit) {
        outcome.invokeOnCompletion { action() }
    }
}

/**
 * A pending form `elicitation/create`, handled the way a [PermissionRequest] is: the transport
 * thread publishes it and a coroutine awaits [outcome], which the UI completes.
 */
class ElicitationRequest(
    val requestId: JsonRpcId,
    val form: ElicitationForm,
) : PendingAnswer {
    val outcome: CompletableDeferred<ElicitationResult> = CompletableDeferred()

    override val isResolved: Boolean get() = outcome.isCompleted

    /** Answers the request; the first call wins, later ones are ignored. */
    fun resolve(result: ElicitationResult): Boolean = outcome.complete(result)

    fun cancel(): Boolean = resolve(ElicitationResult.cancel())

    override fun onResolved(action: () -> Unit) {
        outcome.invokeOnCompletion { action() }
    }
}

/** UI facing events emitted by the service. */
sealed interface SandboxAgentEvent {
    data class StateChanged(val state: SessionState, val message: String? = null) : SandboxAgentEvent

    /** Emitted right after `session/new` (or a successful `session/load`). */
    data class SessionEstablished(
        val sessionId: String,
        val models: SessionModelState?,
        val modes: SessionModeState?,
        val configOptions: List<SessionConfigOption>,
        val restored: Boolean,
        val agentCapabilities: AgentCapabilities,
    ) : SandboxAgentEvent

    /** A prompt the user sent, with the files / selections attached to it (see [PromptAttachment]). */
    data class UserPrompt(
        val text: String,
        val attachments: List<PromptAttachment> = emptyList(),
    ) : SandboxAgentEvent

    /**
     * Attachments of the prompt that is already on screen. A replay sends the typed text and each
     * attachment as separate `user_message_chunk`s, so the chips of a restored prompt only become
     * known after its [UserPrompt] was published.
     */
    data class UserPromptAttachments(val attachments: List<PromptAttachment>) : SandboxAgentEvent

    data object TurnStarted : SandboxAgentEvent
    data class TurnFinished(val stopReason: String?) : SandboxAgentEvent

    /**
     * The agent stopped streaming updates it sent after its turn had ended (a background task it
     * waited for finished, and it went on working): see [SandboxAgentService.noteWorkUpdate]. The
     * thought of that work is filed away like at the end of a turn; the answer stays open, so a
     * continuation of the same message still lands in the same block.
     */
    data object AfterTurnWorkPaused : SandboxAgentEvent
    data class UsageUpdated(
        val usedTokens: Long?,
        val contextSize: Long?,
        val cost: UsageCost?,
    ) : SandboxAgentEvent
    data class AgentMessageChunk(val text: String, val messageId: String? = null) : SandboxAgentEvent

    /**
     * An image of the agent answer. Drawn live only: the stored transcript keeps the placeholder
     * text it always had (see [SessionTranscriptRecorder]).
     */
    data class AgentImage(val image: ImageContentBlock, val messageId: String? = null) : SandboxAgentEvent
    data class AgentThoughtChunk(val text: String) : SandboxAgentEvent
    data class ToolCallStarted(val toolCall: ToolCall) : SandboxAgentEvent
    data class ToolCallUpdated(val toolCall: ToolCall) : SandboxAgentEvent
    data class PlanUpdated(val entries: List<PlanEntry>) : SandboxAgentEvent
    data class ModeChanged(val modeId: String) : SandboxAgentEvent
    data class ModelChanged(val modelId: String) : SandboxAgentEvent

    /** Generic session selectors (model, mode, ...) reported through `configOptions`. */
    data class ConfigOptionsChanged(val configOptions: List<SessionConfigOption>) : SandboxAgentEvent

    /**
     * Model / mode state of the current session, as reported by `session/load` or
     * `session/resume`. Entering an existing session does not establish a new one, so the
     * selectors are published separately from [SessionEstablished].
     */
    data class SessionSelectorsUpdated(
        val models: SessionModelState?,
        val modes: SessionModeState?,
        val configOptions: List<SessionConfigOption>,
    ) : SandboxAgentEvent

    data class CommandsAvailable(val commands: List<AvailableCommand>) : SandboxAgentEvent

    /** Result of `session/list`; empty on agents that do not support it. */
    data class SessionsListed(val sessions: List<SessionListEntry>) : SandboxAgentEvent

    /** The `loading-sessions` state: a listing or a session switch is in flight. */
    data class SessionListLoading(val loading: Boolean) : SandboxAgentEvent

    /**
     * A session was selected in the history dropdown or in the management screen.
     *
     * [snapshot] is the local transcript to draw right away (`null` when the history is replayed
     * live through `session/load` instead), and [contextRestored] tells whether the agent side
     * context was reconnected — it is `false` for a snapshot-only, visual restore.
     */
    data class SessionRestored(
        val sessionId: String,
        val title: String?,
        val snapshot: SessionSnapshot?,
        val contextRestored: Boolean,
    ) : SandboxAgentEvent

    /**
     * The `session/load` replay of a restore is about to start. The history is streamed as regular
     * live events, so without this marker the UI cannot tell a past turn from one running right
     * now and would time the replayed tool calls as if the agent were working through them (see
     * `TranscriptPanel` tool call groups).
     */
    data object ReplayStarted : SandboxAgentEvent

    /**
     * The `session/load` replay of a restore is over. A replay carries no turn boundary of its own,
     * so this event closes the streamed chain of thought exactly like [TurnFinished] does for a
     * live turn — without it the `Thinking` strip would keep the replayed thought forever.
     */
    data object ReplayFinished : SandboxAgentEvent

    /** The session cannot be restored at all, so the current session is left untouched. */
    data class SessionRestoreRejected(val sessionId: String, val message: String) : SandboxAgentEvent

    /**
     * The agent could not reconnect to the session whose local record was just drawn
     * ([SessionRestored]): the transcript stays, but the agent has no context of it.
     */
    data class SessionReconnectFailed(val sessionId: String, val message: String) : SandboxAgentEvent

    /** The panel must go back to "no current session": the transcript is cleared. */
    data object SessionCleared : SandboxAgentEvent

    /** Session title to show in the toolbar, either reported by the agent or renamed locally. */
    data class SessionTitleChanged(val sessionId: String, val title: String?) : SandboxAgentEvent

    /** The agent asks for permission. */
    data class PermissionRequested(
        val request: PermissionRequest,
    ) : SandboxAgentEvent

    /** The agent asks the user to fill in a form (`elicitation/create`, form mode). */
    data class ElicitationRequested(
        val request: ElicitationRequest,
    ) : SandboxAgentEvent

    /**
     * A compaction of the context was created or changed (`compaction_update`). The first event
     * of a `compactionId` fixes its place in the transcript; later ones patch it there.
     */
    data class CompactionUpdated(val update: CompactionUpdate) : SandboxAgentEvent

    /** Text appended to the summary of a compaction, which it opens when it is new. */
    data class CompactionSummaryAppended(val compactionId: String, val text: String) : SandboxAgentEvent

    /** A `notice` session update: [severity] is `info`, `warning`, `error` or anything else. */
    data class NoticeReceived(val severity: String?, val title: String, val description: String?) : SandboxAgentEvent

    /**
     * [agentStartFailed] is set when the agent itself was started but did not come up with a
     * session: its start, `initialize` or the first `session/new` failed. The sandbox was reached
     * then, so a broken download of the agent or its version are worth suspecting.
     */
    data class Error(
        val message: String,
        val throwable: Throwable? = null,
        val agentStartFailed: Boolean = false,
    ) : SandboxAgentEvent
}

fun interface SandboxAgentEventListener {
    fun onEvent(event: SandboxAgentEvent)
}

/** Model / mode state of a session, as reported by `session/new` / `session/load` / `session/resume`. */
data class SessionSelectors(
    val models: SessionModelState?,
    val modes: SessionModeState?,
    val configOptions: List<SessionConfigOption>,
) {
    val isEmpty: Boolean get() = models == null && modes == null && configOptions.isEmpty()

    /**
     * Applies a reported `configOptions` state. The two sources of such a state differ in how
     * complete they are, which is what [replace] tells apart:
     *
     * - [replace] `= true` for `session/new` / `session/load` / `session/resume` and the
     *   `config_option_update` notification: these carry the **whole** state, so an option that is
     *   not part of it does not exist for this session (the `fast` option only appears on the
     *   models that support it) and its selector has to go away.
     * - [replace] `= false` for the answer of `session/set_config_option`, which is **partial**:
     *   it reports `mode` and `model` but never `effort` / `fast`, so an option missing from
     *   [reported] keeps the state it had instead of vanishing from the action bar.
     */
    fun withConfigOptions(reported: List<SessionConfigOption>, replace: Boolean): SessionSelectors {
        if (reported.isEmpty()) return this
        if (replace) return copy(configOptions = reported)
        val byId = reported.associateBy { it.id }
        val merged = configOptions.map { byId[it.id] ?: it } +
            reported.filter { option -> configOptions.none { it.id == option.id } }
        return copy(configOptions = merged)
    }

    fun withModels(reported: SessionModelState?): SessionSelectors =
        if (reported == null) this else copy(models = reported)

    fun withModes(reported: SessionModeState?): SessionSelectors =
        if (reported == null) this else copy(modes = reported)

    /** Records the model that took effect without touching the list of available ones. */
    fun withCurrentModel(modelId: String): SessionSelectors =
        if (models == null) this else copy(models = models.copy(currentModelId = modelId))

    fun withCurrentMode(modeId: String): SessionSelectors =
        if (modes == null) this else copy(modes = modes.copy(currentModeId = modeId))

    /**
     * The state after `session/set_mode` for [requested] was answered. The answer is the state
     * that took effect when it reports one; otherwise the requested mode is assumed — unless a
     * `current_mode_update` arrived while waiting (the current mode is no longer
     * [modeBeforeRequest]): it names the mode the agent actually switched to, which may differ
     * from the requested one, so it is kept.
     */
    fun withRequestedMode(requested: String, reported: SessionModeState?, modeBeforeRequest: String?): SessionSelectors =
        when {
            reported != null -> withModes(reported)
            modes?.currentModeId != modeBeforeRequest -> this
            else -> withCurrentMode(requested)
        }

    /** `id=value` of every selector, so the `idea.log` trail shows what actually took effect. */
    fun presentableState(): String = (
        listOfNotNull(
            models?.currentModelId?.let { "model=$it" },
            modes?.currentModeId?.let { "mode=$it" },
        ) + configOptions.map { "${it.id}=${it.currentValue}" }
        ).joinToString(", ")

    fun toEvent(): SandboxAgentEvent.SessionSelectorsUpdated =
        SandboxAgentEvent.SessionSelectorsUpdated(models, modes, configOptions)

    companion object {
        val EMPTY: SessionSelectors = SessionSelectors(null, null, emptyList())
    }
}

/**
 * A local snapshot file shown in a Read Only tab: a backup or a deleted session (see
 * [SandboxAgentService.readOnlySource]). [title] is resolved once, when the tab is opened.
 */
data class ReadOnlySource(val file: LocalSessionFile, val snapshot: SessionSnapshot, val title: String)

/**
 * Project level service owning the `sbx` sandbox lifecycle and the ACP v1 session.
 *
 * Connection flow: health check → agent start → `initialize` → `session/list` → `session/new`.
 * The session is created eagerly, because the model and the mode of a session are only reported by
 * `session/new` / `session/load` / `session/resume` — without a session the selectors of the prompt
 * action bar would have nothing to show until the first prompt was already sent.
 *
 * A session that was created but never ran a prompt is a *pristine* session (see
 * [pristineSessionRef]): it is reused instead of creating another one, kept out of the local history
 * and out of the history dropdown, and deleted on the agent side when it is left behind.
 */
class SandboxAgentService(
    private val project: Project,
    /**
     * Registry id of the agent this tab runs, fixed for the life of the tab; `null` runs the
     * default agent of the settings. Ignored for a Read Only tab, whose agent is the owner of
     * its snapshot.
     */
    agentId: String?,
    /**
     * Set for the service of a Read Only tab: such a service never connects, never takes a lock
     * and only redraws [ReadOnlySource.snapshot] (see [openReadOnly]).
     */
    val readOnlySource: ReadOnlySource?,
    /** The record the first session of this tab is started from (see [handoffFrom]). */
    startFrom: HandoffSource? = null,
) : Disposable {
    constructor(project: Project) : this(project, null, null)

    private val log = Logger.getInstance(SandboxAgentService::class.java)

    /**
     * The agent of this tab as it was when the tab opened. It is what the tab keeps running when
     * the agent is taken out of the settings meanwhile (see [agent]); `null` without settings
     * (light tests).
     */
    private val pinnedAgent: AgentEntry? = runCatching {
        val settings = SandboxAgentSettingsState.getInstance(project)
        if (readOnlySource != null) {
            val owner = readOnlySource.snapshot.ownerAgentId(settings.legacyAgentIdOrDefault())
            settings.agentById(owner)?.copy()
                ?: AgentEntry(id = owner, name = readOnlySource.snapshot.agentName.orEmpty())
        } else {
            (agentId?.let { settings.agentById(it) } ?: settings.defaultAgent()).copy()
        }
    }.getOrNull()

    /** Registry id of the agent of this tab; `null` without settings (light tests). */
    val agentId: String?
        get() = pinnedAgent?.id

    /**
     * The agent of this tab: its current entry of the settings, which follows a newer version or
     * a drawing downloaded later, or the entry it was opened with once it is no longer enabled.
     */
    fun agent(): AgentEntry? {
        val pinned = pinnedAgent ?: return null
        return settingsOrNull()?.agentById(pinned.id) ?: pinned
    }

    /** Name shown for the agent of this tab. */
    fun agentName(): String = agent()?.nameOrDefault() ?: AgentEntry.DEFAULT_AGENT_NAME

    /** `true` while the agent of this tab is enabled in the settings. */
    val isAgentEnabled: Boolean
        get() {
            val id = agentId ?: return true
            return settingsOrNull()?.isEnabled(id) ?: true
        }

    /** Owns every background operation of the session; cancelled together with the service. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("SandboxAgentService"))

    private val listeners = CopyOnWriteArrayList<SandboxAgentEventListener>()
    private val stateRef = AtomicReference(SessionState.DISCONNECTED)

    @Volatile
    private var processManager: SandboxProcessManager? = null

    @Volatile
    private var client: AcpClient? = null

    @Volatile
    private var trafficLogger: AcpTrafficLogger? = null

    @Volatile
    private var initializeResult: InitializeResult? = null

    private val sessionIdRef = AtomicReference<String?>(null)

    /**
     * `sessionId` of a session that was created but never ran a prompt. Such a session is
     * indistinguishable from a brand new one, so it is reused rather than replaced, and it is not
     * worth keeping anywhere: see [pristineSessionId], [startNewSessionSuspending] and
     * [discardPristineSession].
     */
    private val pristineSessionRef = AtomicReference<String?>(null)

    /**
     * Selector state (model / mode) of the current session, remembered so a reused pristine
     * session can hand it to the UI again after the transcript was cleared.
     */
    private val selectorsRef = AtomicReference<SessionSelectors?>(null)

    private val authStatus = AuthStatusWatch()

    private val promptJobRef = AtomicReference<Job?>(null)

    /**
     * `true` between [SandboxAgentEvent.TurnStarted] and [SandboxAgentEvent.TurnFinished].
     *
     * The liveness of [promptJobRef] cannot answer this: the job outlives the turn boundary it
     * publishes (it still saves the snapshot and refreshes `session/list` afterwards), so a UI
     * asking the job would see a turn that is already over as still running.
     */
    private val turnRunningRef = AtomicBoolean(false)

    /**
     * The prompt [trySendPrompt] accepted and that has not started its turn yet: a token, so the
     * claim of a prompt that ended is never mistaken for the claim of the next one.
     *
     * [turnRunningRef] is only set once the coroutine sending the prompt runs, so without this two
     * senders — the tool window and a remote one — could both find no turn running and send.
     */
    private val promptClaimRef = AtomicReference<Any?>(null)

    /** `true` while `session/load` replays a history live (see [replayHistory]): not work of the agent. */
    private val replayingRef = AtomicBoolean(false)

    /**
     * Pending check for a pause of the work the agent does after its turn ended (see
     * [noteWorkUpdate]); `null` while the agent sends nothing outside a turn.
     */
    private val afterTurnPauseRef = AtomicReference<Job?>(null)

    /**
     * The system prompt the current session was created with, `null` when none was sent: it is
     * recorded in the snapshot and sent again on `session/load` / `session/resume`.
     */
    private val sessionSystemPromptRef = AtomicReference<String?>(null)

    /** The [SessionSnapshot.origin] of the current session, recorded in its snapshot. */
    private val sessionOriginRef = AtomicReference<String?>(null)

    /** The record the current session was started from, recorded in its snapshot. */
    private val handoffFromRef = AtomicReference<HandoffSource?>(null)

    /**
     * What the next `session/new` is started from. It outlives a failed start and a reconnect,
     * until the handed over prompt had its chance: a session was used, another one was entered, or
     * the user asked for a new one.
     */
    private val pendingHandoffRef = AtomicReference(startFrom)

    /**
     * The record this session was started from, or the next one will be; `null` for any other
     * session. Only the UI needs it: the agent is told nothing but what the prompt says.
     */
    val handoffFrom: HandoffSource?
        get() = readOnlySource?.snapshot?.handoffFrom ?: handoffFromRef.get() ?: pendingHandoffRef.get()

    /**
     * Entries of the transcript as they were last saved or restored, so leaving a session only
     * writes what changed since (see [saveTranscriptLeftBehind]).
     */
    private val savedEntriesRef = AtomicReference<List<TranscriptEntry>?>(null)
    private val permissions = ConcurrentHashMap<String, PermissionRequest>()
    private val elicitations = ConcurrentHashMap<String, ElicitationRequest>()

    /** Tool calls of the running turn that have not ended, marked cancelled by [cancelPrompt]. */
    /** Compactions reported `in_progress` and not ended yet (see [cancelOpenCompactions]). */
    private val openCompactions: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val unfinishedToolCalls = UnfinishedToolCalls()

    /**
     * Identifies this tab for the 1st tier of the lock ([SessionLockRegistry]): unique per
     * instance, so a sibling tab of the same project (a different [SandboxAgentService] instance)
     * is still told apart from this one even though [lockRegistry] is shared project wide.
     */
    private val tabId: String = UUID.randomUUID().toString()

    /**
     * Fallback lock owner id used only when [lockRegistry] is unavailable (light tests without a
     * project service container): the 1st tier is then effectively disabled, exactly as before it
     * moved to the shared [SessionLockRegistry].
     */
    private val fallbackOwnerId: String by lazy { UUID.randomUUID().toString() }

    /**
     * Owner id used with the 2nd tier ([SessionMetadataStore]): the project wide id of
     * [lockRegistry] when available, so every tab of the project is recognised as the same owner
     * (Ph2 SS3.3) — duplicate opens between tabs of this very same window are already caught by
     * the 1st tier before the 2nd tier is even consulted.
     */
    private fun lockOwnerId(): String = lockRegistry()?.ownerId ?: fallbackOwnerId

    /**
     * `sessionId`s currently locked by this instance, tracked locally because [lockRegistry] is
     * now shared by every tab of the project: releasing "every lock this instance holds" must not
     * touch a lock a sibling tab is holding for a different session.
     */
    private val heldSessionIds = ConcurrentHashMap.newKeySet<String>()

    /** Heartbeat job of the lock currently held for [sessionIdRef]; refreshes both tiers. */
    private val lockHeartbeatRef = AtomicReference<Job?>(null)

    /**
     * Latest `available_commands_update` of the session. Agents advertise the slash commands once,
     * right after the session is created, so the list is remembered here for UI opened later.
     */
    private val commandsRef = AtomicReference<List<AvailableCommand>>(emptyList())

    /** Latest `session/list` result; empty while disconnected or on agents without `session/list`. */
    private val sessionsRef = AtomicReference<List<SessionListEntry>>(emptyList())

    /**
     * Sessions of the last `session/list` whose local snapshot belongs to another agent: the
     * session list shows them as kept nowhere, and entering one is refused (see [conflictingOwner]).
     */
    private val foreignSessionsRef = AtomicReference<Set<String>>(emptySet())

    /** Sessions of the last `session/list` this plugin did not create (see [externalAmong]). */
    private val externalSessionsRef = AtomicReference<Set<String>>(emptySet())

    /** Title shown for the current session (agent reported, or the local rename override). */
    private val sessionTitleRef = AtomicReference<String?>(null)

    /**
     * Sessions whose `session/update` notifications must not reach the UI: a `session/load` is
     * running in the background to reconnect the agent context, and its replay would duplicate
     * the snapshot that is already on screen. The replay is recorded aside instead, into the
     * recorder of the session, so it can be compared with the local record once the load is done
     * (see [SessionSnapshotStore.replaceIfChanged]).
     */
    private val suppressedReplays = ConcurrentHashMap<String, SessionTranscriptRecorder>()

    /** Display state of the current session, written to [snapshotStore] at every turn boundary. */
    private val recorder = SessionTranscriptRecorder()

    /** Created lazily: the directory resolves IDE paths, which light tests do not have. */
    private val snapshotStore: SessionSnapshotStore by lazy {
        SessionSnapshotStore.forProject(project)
    }


    /**
     * Sandbox configuration used for the next session; overridable for tests.
     * Kept in sync with the persisted settings by [com.tsuty.sandboxagent.settings.SandboxAgentSettingsBridge].
     */
    @Volatile
    var config: SandboxConfig = persistedConfig() ?: SandboxConfig()

    val state: SessionState
        get() = stateRef.get()

    /** `sessionId` returned by `session/new` / `session/load`; `null` while disconnected. */
    val sessionId: String?
        get() = sessionIdRef.get()

    val agentCapabilities: AgentCapabilities
        get() = initializeResult?.agentCapabilities ?: AgentCapabilities()

    val isTurnRunning: Boolean
        get() = turnRunningRef.get()

    /** Slash commands advertised by the agent for the current session; empty while disconnected. */
    val availableCommands: List<AvailableCommand>
        get() = commandsRef.get()

    /** Sessions reported by the last `session/list`, with the local renames applied. */
    val sessions: List<SessionListEntry>
        get() = sessionsRef.get()

    /** Listed sessions whose local files belong to another agent (see [foreignSessionsRef]). */
    val foreignSessionIds: Set<String>
        get() = foreignSessionsRef.get()

    /** Listed sessions created outside this plugin (see [externalSessionsRef]). */
    val externalSessionIds: Set<String>
        get() = externalSessionsRef.get()

    val sessionTitle: String?
        get() = sessionTitleRef.get()

    /**
     * Text to show in place of the session title, chosen by [state] rather than by whether
     * [sessionTitle] happens to be set yet. Opening a tab auto-connects (Ph2 §2), so once that
     * succeeds ([SessionState.READY]) a session already exists even though the agent may not
     * have named it yet — this reads "New session" then, never the disconnected placeholder.
     * [SessionState.ERROR] still reads "No session": the failure itself is surfaced elsewhere
     * (e.g. `chatLog.appendError`), not through this label.
     */
    fun presentableSessionTitle(): String = readOnlySource?.title ?: when (state) {
        SessionState.DISCONNECTED, SessionState.ERROR -> "No session"
        SessionState.CONNECTING -> "Connecting…"
        SessionState.READY -> sessionTitle?.takeIf { it.isNotBlank() } ?: "New session"
    }

    /** `true` when the agent can put the IDE back into an existing session. */
    val canRestoreSessions: Boolean
        get() = agentCapabilities.loadSession || agentCapabilities.sessionCapabilities?.resume == true

    val canListSessions: Boolean
        get() = agentCapabilities.sessionCapabilities?.list == true

    val canDeleteSessions: Boolean
        get() = agentCapabilities.sessionCapabilities?.delete == true

    /** `true` when a rename reaches the agent as well (`session/set_title`). */
    val canSetSessionTitles: Boolean
        get() = agentCapabilities.sessionCapabilities?.title == true

    val canCloseSessions: Boolean
        get() = agentCapabilities.sessionCapabilities?.close == true

    fun addListener(listener: SandboxAgentEventListener) {
        listeners += listener
    }

    fun removeListener(listener: SandboxAgentEventListener) {
        listeners -= listener
    }

    /**
     * Attaches to an already running sandbox and starts the ACP session in the background;
     * returns immediately. The sandbox lifecycle itself is not managed by the plugin.
     */
    fun connect(agentCommand: String? = null): Job =
        scope.launch { connectSuspending(agentCommand) }

    /** `true` for the service of a Read Only tab (see [readOnlySource]). */
    val isReadOnly: Boolean
        get() = readOnlySource != null

    /**
     * Draws the snapshot of a Read Only tab. The session is deliberately not adopted: no
     * `sessionId` is set, so no lock is taken or released, and nothing is ever saved back.
     */
    fun openReadOnly() {
        val source = readOnlySource ?: return
        recorder.restore(source.snapshot)
        publish(
            SandboxAgentEvent.SessionRestored(
                source.snapshot.sessionId,
                source.title,
                source.snapshot,
                contextRestored = false,
            ),
        )
    }

    /**
     * Attach flow, made of five steps:
     * 1. Sandbox command — the CLI of the sandbox type is on the `PATH`.
     * 2. Health check — `echo` run through the attach command proves the sandbox name is valid.
     * 3. Agent start — launches the ACP agent inside the sandbox.
     * 4. `initialize` — negotiates the protocol version and the capabilities.
     * 5. `session/list` — publishes the sessions the user may enter; nothing is restored yet.
     *
     * Every check relies only on what all sandbox CLIs and all agents share; when one fails, the
     * message names the step and quotes what the CLI or the agent printed (see [StartupDiagnosis]).
     */
    suspend fun connectSuspending(agentCommand: String? = null) {
        if (isReadOnly) return
        if (state == SessionState.CONNECTING || state == SessionState.READY) return
        // Read before the command is: an update or a revert accepted since the tab opened is what
        // a reconnect is meant to start.
        persistedConfig()?.let { config = it }
        setState(SessionState.CONNECTING, "Checking sandbox...")
        val manager = SandboxProcessManager(config, variables(agentCommand ?: config.agentCommand))
        val logger = AcpTrafficLogger(PluginDataDirectories.logs(project))
        val acpClient = AcpClient(writeLine = { manager.writeLine(it) }, trafficLogger = logger)
        authStatus.reset()
        acpClient.onNotification = ::handleNotification
        acpClient.onServerRequest = ::handleServerRequest
        processManager = manager
        client = acpClient
        trafficLogger = logger
        // Kept outside the `try`: the last lines the agent wrote, and how it ended, are what makes a
        // failed start readable (see [startupFailureMessage]).
        val agentOutput = AgentOutputTail()
        val agentExitCode = AtomicReference<Int?>(null)
        var agentStarted = false
        acpClient.onStdoutNoise = { agentOutput.append(it + "\n") }
        try {
            if (!withContext(Dispatchers.IO) { manager.sandboxCommandExists() }) {
                throw SandboxStartupException(StartupDiagnosis.sandboxCommandMissing(config.sandboxCommand))
            }
            val health = withContext(Dispatchers.IO) { manager.healthCheck() }
            if (!health.succeeded) {
                throw SandboxStartupException(
                    StartupDiagnosis.sandboxUnreachable(
                        config.sandboxCommand,
                        manager.sandboxName,
                        health,
                        SandboxProcessManager.HEALTH_CHECK_TIMEOUT_SECONDS,
                    ),
                )
            }
            setState(SessionState.CONNECTING, "Starting agent...")
            agentStarted = true
            manager.startAgent(object : SandboxProcessListener {
                override fun onStdout(chunk: String) = acpClient.handleStdoutChunk(chunk)

                override fun onStderr(chunk: String) {
                    // `npx` reports the download of the agent here, and on a first run that is the
                    // only sign of life there is: it feeds both the progress message and the idle
                    // timeout of `initialize`.
                    acpClient.noteActivity()
                    agentOutput.append(chunk)
                    log.debug("stderr: ${chunk.trimEnd()}")
                }

                override fun onTerminated(exitCode: Int) {
                    // Recorded before the pending requests fail, so a failed start sees it.
                    agentOutput.flush()
                    agentExitCode.set(exitCode)
                    acpClient.failPending(IllegalStateException("Sandbox process terminated with exit code $exitCode"))
                    // A process stopped after its tab moved on (see [shutDownAgent]) must not
                    // touch the connection that replaced it.
                    if (client.let { it != null && it !== acpClient }) return
                    cancelPendingRequests()
                    setState(SessionState.DISCONNECTED, "Sandbox process terminated (exit code $exitCode)")
                }
            })
            val initialize = withStartupProgress(agentOutput) {
                acpClient.initialize(
                    clientInitializeParams(),
                    idleTimeoutSeconds = config.initializeIdleTimeoutSeconds.toLong(),
                )
            }
            initializeResult = initialize
            requireSupportedProtocol(initialize)
            if (initialize.authMethods.isNotEmpty()) {
                // Authentication is out of scope: the sandbox is expected to be pre-authenticated.
                log.info("Agent advertises auth methods ${initialize.authMethods.map { it.id }}; skipping authenticate")
            }
            setState(SessionState.CONNECTING, "Loading sessions...")
            refreshSessionsSuspending()
            // `READY` first: the panel clears the transcript when the connection comes up, which
            // would otherwise wipe the notice of the session created right below.
            setState(SessionState.READY)
            // Eager `session/new`: the model / mode choices of a session are only known once it
            // exists, so the first prompt would otherwise be the only one without the selectors.
            createSessionReporting(acpClient)
            authStatus.settle()
            checkAuthStatus(acpClient)
        } catch (e: Exception) {
            log.warn("Failed to start the sandbox agent session", e)
            val message = startupFailureMessage(e, manager, agentOutput, agentExitCode.get())
            setState(SessionState.ERROR, message)
            publish(SandboxAgentEvent.Error(message, e, agentStartFailed = agentStarted && e !is CancellationException))
            closeSession()
        }
    }

    /**
     * Stops the agent of this tab and starts it again, with the agent entry the settings hold now
     * — after a revert, the version gone back to. The session is left as [disconnect] leaves it.
     */
    fun reconnect(): Job = scope.launch {
        restart(beforeStart = null)
    }

    /**
     * Stops the agent of this tab, removes its download from the sandbox (see [AgentCache]) and
     * starts it again, which installs it anew. A clean that fails ends in [SessionState.ERROR]
     * with what the sandbox printed, and the agent is not started.
     */
    fun clearCacheAndReconnect(): Job = scope.launch {
        restart(beforeStart = ::clearAgentCache)
    }

    /** [beforeStart] answers `false` when the agent is not to be started. */
    private suspend fun restart(beforeStart: (suspend () -> Boolean)?) {
        if (isReadOnly) return
        val deleted = discardPristineSession()
        closeSession(closeOnAgent = deleted == null)
        if (beforeStart != null && !beforeStart()) return
        // An earlier failure is what this restart answers: it must not keep the next start out.
        if (state == SessionState.ERROR) setState(SessionState.DISCONNECTED)
        connectSuspending()
    }

    private suspend fun clearAgentCache(): Boolean {
        val agent = agent()?.agent() ?: return true
        val command = AgentCache.arguments(agent) ?: return true
        persistedConfig()?.let { config = it }
        val manager = SandboxProcessManager(config, variables(config.agentCommand))
        setState(SessionState.CONNECTING, "Clearing the cached download of ${agent.name}...")
        val result = withContext(Dispatchers.IO) { manager.run(command, AgentCache.TIMEOUT_SECONDS) }
        val message = AgentCache.resultMessage(agent.name, manager.sandboxName, result)
        if (!result.succeeded) {
            log.warn(message)
            setState(SessionState.ERROR, message)
            publish(SandboxAgentEvent.Error(message))
            return false
        }
        log.info(message)
        setState(SessionState.DISCONNECTED)
        return true
    }

    /**
     * Runs [block] while a ticker publishes the elapsed time and the newest `stderr` line as the
     * connection message. Without it the panel shows "Negotiating ACP..." and nothing else for as
     * long as `npx` needs to download the agent, which reads as a freeze.
     */
    private suspend fun <T> withStartupProgress(agentOutput: AgentOutputTail, block: suspend () -> T): T {
        val startedAt = System.currentTimeMillis()
        setState(SessionState.CONNECTING, startupMessage(startedAt, agentOutput))
        val ticker = scope.launch {
            while (true) {
                delay(STARTUP_TICK_MILLIS)
                setState(SessionState.CONNECTING, startupMessage(startedAt, agentOutput))
            }
        }
        return try {
            block()
        } finally {
            ticker.cancel()
        }
    }

    /** `Negotiating ACP… 42s · <last stderr line>`; the elapsed time alone proves progress. */
    private fun startupMessage(startedAt: Long, agentOutput: AgentOutputTail): String {
        val seconds = (System.currentTimeMillis() - startedAt) / 1000
        val detail = agentOutput.lastLine
            ?.let { " · " + it.take(STARTUP_DETAIL_LIMIT) }
            .orEmpty()
        return "Negotiating ACP… ${seconds}s$detail"
    }

    /**
     * Turns a failed attach into something actionable. A bare "initialize timed out" or "exit code
     * 1" says nothing about the `npx` download that never finished or the npm error that ended the
     * agent, while the last lines the agent wrote usually do. An agent that exited with an error
     * is followed by a `<launcher> --help` probe, which tells a launcher missing from the sandbox
     * apart from an agent that failed on its own.
     */
    private suspend fun startupFailureMessage(
        error: Throwable,
        manager: SandboxProcessManager,
        agentOutput: AgentOutputTail,
        agentExitCode: Int?,
    ): String {
        val reason = error.message ?: "Failed to start the sandbox agent session"
        val output = agentOutput.tail(StartupDiagnosis.QUOTED_LINES)
        return when {
            error is CancellationException -> reason
            agentExitCode != null -> {
                val launcherProbe = if (agentExitCode == 0 || manager.launcher.isEmpty()) {
                    null
                } else {
                    // `CONNECTING` keeps a reconnect from starting while the probe still runs.
                    setState(SessionState.CONNECTING, "Agent exited (code $agentExitCode), checking `${manager.launcher}`...")
                    withContext(Dispatchers.IO) { runCatching { manager.probeLauncher() }.getOrNull() }
                }
                StartupDiagnosis.agentExited(manager.sandboxName, manager.launcher, agentExitCode, launcherProbe, output)
            }
            error is AcpTimeoutException -> StartupDiagnosis.agentSilent(reason, output)
            else -> reason
        }
    }

    /**
     * Creates the session the next prompt will run in; it stays pristine until that prompt. The
     * session state is left untouched: `session/new` runs while the connection is already up.
     */
    private suspend fun createSession(acpClient: AcpClient): String {
        val wanted = settingsOrNull()?.systemPromptOrNull()
        val sent = wanted?.takeIf { canSendSystemPrompt }
        // `mcpServers` stays empty on purpose: MCP is configured by the agent inside the sandbox.
        val created = acpClient.newSession(
            SessionNewParams(cwd = resolvedCwd(), mcpServers = emptyList(), systemPrompt = SystemPrompt.append(sent)),
        )
        conflictingOwner(created.sessionId)?.let { throw SessionIdConflictException(created.sessionId, it) }
        val startedFrom = pendingHandoffRef.get()
        adoptSession(created.sessionId, title = startedFrom?.title, pristine = true, systemPrompt = sent, handoffFrom = startedFrom)
        if (wanted != null && sent == null) publishSystemPromptUnsupported()
        // A session freshly created by `session/new` never has a lock owner yet, so this only
        // fails if another owner raced us with a `session/load` of the very same id in between.
        tryAcquireLock(created.sessionId)
        selectorsRef.set(SessionSelectors(created.models, created.modes, created.configOptions))
        val selectors = applyLastSelectors(acpClient, created.sessionId)
            ?: SessionSelectors(created.models, created.modes, created.configOptions)
        publish(
            SandboxAgentEvent.SessionEstablished(
                sessionId = created.sessionId,
                models = selectors.models,
                modes = selectors.modes,
                configOptions = selectors.configOptions,
                restored = false,
                agentCapabilities = agentCapabilities,
            ),
        )
        return created.sessionId
    }

    /**
     * Creates the session and reports a failure to the UI. A failed `session/new` leaves the
     * connection up — the session is created with the next prompt instead — but reporting it only
     * to the log reads as "Ready without a session": the transcript stays empty and the model /
     * mode selectors of the prompt action bar have nothing to show, with no hint of why.
     */
    private suspend fun createSessionReporting(acpClient: AcpClient) {
        try {
            createSession(acpClient)
        } catch (e: SessionIdConflictException) {
            failWithConflict(e)
        } catch (e: Exception) {
            log.info("session/new failed; the session is created with the next prompt instead", e)
            // A sign-in the agent asks for is no broken install: neither a clean nor a revert helps.
            publish(SandboxAgentEvent.Error(sessionCreationFailureMessage(e), e, agentStartFailed = authRequiredMessage(e) == null))
        }
    }

    /**
     * Names the `cwd` that was sent along: a working directory the agent cannot see inside the
     * sandbox is what rejects a `session/new`, and it is the one thing the agent's own message
     * cannot point at (see [resolvedCwd]).
     */
    private fun sessionCreationFailureMessage(error: Throwable): String = authRequiredMessage(error) ?: buildString {
        append("session/new failed, so no session was created: the model and the mode selectors stay ")
        append("empty until the next prompt opens one. Make sure the ACP cwd \"")
        append(resolvedCwd())
        append("\" exists inside the sandbox, or set \"Sandbox workspace path (CWD)\" in ")
        append("Settings | Tools | Sandbox Agent Connector.")
        error.message?.takeIf { it.isNotBlank() }?.let {
            append("\nThe agent reported: ")
            append(it)
        }
    }

    /**
     * Makes [sessionId] the current session: the recorded transcript, the title and the traffic log
     * all follow it.
     */
    private fun adoptSession(
        sessionId: String,
        title: String?,
        pristine: Boolean = false,
        systemPrompt: String? = null,
        origin: String? = null,
        handoffFrom: HandoffSource? = null,
    ) {
        sessionIdRef.set(sessionId)
        handoffFromRef.set(handoffFrom)
        sessionSystemPromptRef.set(systemPrompt)
        sessionOriginRef.set(origin)
        cancelAfterTurnPause()
        recorder.clear()
        savedEntriesRef.set(null)
        openCompactions.clear()
        sessionTitleRef.set(metadataStore()?.renameOverride(sessionId) ?: title)
        if (pristine) {
            // An unused session is not part of the history yet: it is only recorded there once it
            // actually ran a prompt (see [markSessionUsed]).
            pristineSessionRef.set(sessionId)
        } else {
            pristineSessionRef.set(null)
            pendingHandoffRef.set(null)
        }
        trafficLogger?.onSessionEstablished(sessionId)
    }

    /**
     * Claims the duplicate-open lock of [sessionId] for this instance (Ph2 SS3.3). Fails only when
     * another live owner holds it in either tier; on success a heartbeat keeps both tiers fresh so
     * the TTL of SS3.4 never expires a lock that is actually still in use.
     */
    private fun tryAcquireLock(sessionId: String): Boolean {
        val now = System.currentTimeMillis()
        val registry = lockRegistry()
        val local = registry?.tryAcquire(sessionId, tabId, LOCK_TTL_MILLIS, now)
        if (registry != null && local == null) return false
        val store = metadataStore()
        if (store != null && !store.tryLock(sessionId, lockOwnerId(), LOCK_TTL_MILLIS, now)) {
            local?.let { registry.rollback(sessionId, it) }
            return false
        }
        heldSessionIds += sessionId
        startLockHeartbeat(sessionId)
        return true
    }

    /** Releases both tiers of the lock of [sessionId] (Ph2 SS4.5); safe to call when unlocked. */
    private fun releaseLock(sessionId: String) {
        heldSessionIds -= sessionId
        lockRegistry()?.release(sessionId, tabId)
        metadataStore()?.unlock(sessionId, lockOwnerId())
        lockHeartbeatRef.getAndSet(null)?.cancel()
    }

    /** Releases every lock still held by this instance, e.g. on [dispose]. */
    private fun releaseAllLocks() {
        lockHeartbeatRef.getAndSet(null)?.cancel()
        heldSessionIds.toList().forEach { sessionId ->
            heldSessionIds -= sessionId
            lockRegistry()?.release(sessionId, tabId)
            metadataStore()?.unlock(sessionId, lockOwnerId())
        }
    }

    /**
     * Ph2 SS3.3 order for a switch between sessions: the session left behind is unlocked first,
     * then the destination is locked, so re-entering the very same session never fights itself.
     */
    private fun acquireSessionLock(sessionId: String): Boolean {
        sessionIdRef.get()?.let { releaseLock(it) }
        return tryAcquireLock(sessionId)
    }

    /** Keeps [sessionId]'s lock alive in both tiers while it is the current session. */
    private fun startLockHeartbeat(sessionId: String) {
        lockHeartbeatRef.getAndSet(null)?.cancel()
        val job = scope.launch {
            while (true) {
                delay(LOCK_HEARTBEAT_MILLIS)
                val now = System.currentTimeMillis()
                lockRegistry()?.heartbeat(sessionId, tabId, now)
                metadataStore()?.heartbeat(sessionId, lockOwnerId(), now)
            }
        }
        lockHeartbeatRef.set(job)
    }

    /** `sessionId` of the current session while it has not run a prompt yet. */
    private fun pristineSessionId(): String? = pristineSessionRef.get()?.takeIf { it == sessionIdRef.get() }

    /**
     * The session ran a prompt, so it stops being pristine: from now on it is a real session that
     * belongs to the history and is never deleted behind the user's back.
     */
    private fun markSessionUsed(sessionId: String) {
        pristineSessionRef.compareAndSet(sessionId, null)
        pendingHandoffRef.set(null)
    }

    /**
     * Deletes a pristine session that is about to be left behind (another session is entered, or
     * the connection goes away). Best effort: agents without `session/delete` simply keep it.
     */
    private suspend fun discardPristineSession(keep: String? = null): String? {
        val pristine = pristineSessionRef.get() ?: return null
        if (pristine == keep) return null
        pristineSessionRef.set(null)
        val acpClient = client ?: return null
        if (!canDeleteSessions) return null
        return runCatching { acpClient.deleteSession(SessionDeleteParams(pristine)) }
            .onFailure { log.info("session/delete of the unused session $pristine failed", it) }
            .map { pristine }
            .getOrNull()
    }

    /**
     * Tells the agent that [sessionId] is left (`session/close`), so it stops what still runs in
     * it and frees what it holds. Best effort and bounded: agents without the capability, or
     * failing to answer in time, simply keep the session as they did before.
     */
    private suspend fun closeAgentSession(acpClient: AcpClient, sessionId: String) {
        if (!canCloseSessions) return
        runCatching { acpClient.closeSession(sessionId, SESSION_CLOSE_TIMEOUT_MILLIS) }
            .onFailure { log.info("session/close of $sessionId failed", it) }
    }

    /** Starts a fresh session in the background, which is what the new session button does. */
    fun startNewSession(): Job = scope.launch { startNewSessionSuspending() }

    /**
     * Rewinds the panel to a fresh session. A pristine session is already exactly that, so it is
     * reused instead of leaving an unused session behind on the agent side; otherwise the current
     * session is dropped and a new one is created right away, so the selectors of the prompt
     * action bar are populated before the first prompt.
     */
    suspend fun startNewSessionSuspending() {
        // What the agent streamed after the last turn is only saved at the next turn boundary.
        saveTranscriptLeftBehind()
        cancelAfterTurnPause()
        recorder.clear()
        savedEntriesRef.set(null)
        sessionTitleRef.set(null)
        // Starting over is a conversation of its own, whatever the one before was started from.
        handoffFromRef.set(null)
        pendingHandoffRef.set(null)
        val pristine = pristineSessionId()
        if (pristine != null) {
            publish(SandboxAgentEvent.SessionCleared)
            // The session survived the clearing, so its selectors are handed to the UI again.
            selectorsRef.get()?.let { publish(it.toEvent()) }
            client?.let { checkAuthStatus(it) }
            return
        }
        val left = sessionIdRef.getAndSet(null)?.also { releaseLock(it) }
        commandsRef.set(emptyList())
        selectorsRef.set(null)
        publish(SandboxAgentEvent.SessionCleared)
        val acpClient = client ?: return
        if (state != SessionState.READY) return
        left?.let { closeAgentSession(acpClient, it) }
        createSessionReporting(acpClient)
        checkAuthStatus(acpClient)
    }

    /**
     * Asks an agent that can tell (`auth.status`) whether it is signed in, in the background: a
     * signed out agent may well create a session, and only the first prompt would fail. It is a
     * warning and no more, since the agent may be wrong about credentials it gets from elsewhere.
     */
    private fun checkAuthStatus(acpClient: AcpClient) {
        if (agentCapabilities.auth?.status != true) return
        scope.launch {
            val reported = try {
                acpClient.authStatus(AUTH_STATUS_TIMEOUT_MILLIS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.info("auth/status failed (${e.javaClass.simpleName})")
                return@launch
            }
            // The tab moved on to another connection in the meantime.
            if (client !== acpClient) return@launch
            authStatus.report(reported)
            warnIfSignedOut()
        }
    }

    /** Left to the end of a running turn, which usually fails with an error that says the same. */
    private fun warnIfSignedOut() {
        if (turnRunningRef.get() || !authStatus.takeWarning()) return
        publish(
            SandboxAgentEvent.NoticeReceived(
                severity = NoticeSeverity.WARNING,
                title = "${agentName()} is not signed in, so prompts are likely to fail.",
                description = "Log in inside the sandbox (Open Sandbox Terminal in the options menu of the tool window).",
            ),
        )
    }

    /** Refreshes `session/list` in the background; returns immediately. */
    fun refreshSessions(): Job = scope.launch { refreshSessionsSuspending() }

    /**
     * Calls `session/list` and publishes the result. Agents without the capability (or with a
     * failing implementation) simply end up with an empty list instead of a broken connection.
     */
    suspend fun refreshSessionsSuspending(): List<SessionListEntry> {
        val acpClient = client ?: return emptyList()
        if (!canListSessions) {
            log.debug("Agent does not advertise session/list; the history dropdown stays empty")
            publish(SandboxAgentEvent.SessionsListed(emptyList()))
            return emptyList()
        }
        publish(SandboxAgentEvent.SessionListLoading(true))
        // The pristine session has nothing in it yet, so it is not offered as a session to enter.
        val pristine = pristineSessionId()
        val sessions = try {
            val listed = acpClient.listAllSessions(SessionListParams(cwd = resolvedCwd()))
            // Deleted in the IDE, but still known to an agent that could not delete it.
            val local = runCatching { snapshotStore.index() }
                .onFailure { log.warn("Failed to list the local sessions", it) }
                .getOrDefault(LocalSessionIndex.EMPTY)
            val shown = listed
                .filterNot { it.sessionId == pristine || local.isDeleted(it.sessionId) }
                .map(::applyLocalTitle)
            foreignSessionsRef.set(foreignAmong(shown.map { it.sessionId }.filter { local.of(it)?.current != null }))
            externalSessionsRef.set(externalAmong(shown.map { it.sessionId }, local))
            shown
        } catch (e: Exception) {
            log.info("session/list failed", e)
            emptyList()
        } finally {
            publish(SandboxAgentEvent.SessionListLoading(false))
        }
        sessionsRef.set(sessions)
        publish(SandboxAgentEvent.SessionsListed(sessions))
        return sessions
    }

    /** The [sessionIds] whose current snapshot belongs to an agent other than the one of this tab. */
    private fun foreignAmong(sessionIds: List<String>): Set<String> {
        val agent = snapshotAgent() ?: return emptySet()
        return sessionIds.filterTo(HashSet()) { id ->
            val owner = runCatching { snapshotStore.ownerOf(id, agent.legacyId) }.getOrNull()
            owner != null && owner != agent.id
        }
    }

    /** The [sessionIds] this plugin did not create (see [SessionSnapshotStore.isExternal]). */
    private fun externalAmong(sessionIds: List<String>, local: LocalSessionIndex): Set<String> {
        val current = sessionIdRef.get()
        return sessionIds.filterTo(HashSet()) { id ->
            // The open session knows its origin before (and even without) a snapshot of it.
            if (id == current) return@filterTo sessionOriginRef.get() == SessionOrigin.EXTERNAL
            runCatching { snapshotStore.isExternal(id, local.of(id), isOpen = lockRegistry()?.isHeld(id) == true) }
                .onFailure { log.warn("Failed to read the origin of $id", it) }
                .getOrDefault(false)
        }
    }

    /** A session the user renamed locally is listed under that title, never under the agent's. */
    private fun applyLocalTitle(entry: SessionListEntry): SessionListEntry {
        val override = metadataStore()?.renameOverride(entry.sessionId) ?: return entry
        return entry.copy(title = override)
    }

    /**
     * Enters an existing session, choosing between the five restore paths of the design:
     *
     * | agent | local snapshot | behaviour |
     * |---|---|---|
     * | `load` | present | draw the snapshot, reconnect through a *suppressed* `session/load` whose replay is compared with it |
     * | `resume` only | present | draw the snapshot, reconnect through `session/resume` |
     * | `load` / `resume` | missing or empty | replay `session/load` live, then save a new snapshot |
     * | none | present | draw the snapshot only (visual restore, no agent context) |
     * | none | missing | reject the selection and keep the current session |
     */
    fun selectSession(entry: SessionListEntry): Job = scope.launch {
        selectSessionSuspending(entry)
        // Entering a session changes what the agent reports about it (its last update at least).
        refreshSessionsSuspending()
    }

    suspend fun selectSessionSuspending(entry: SessionListEntry) {
        val acpClient = client
        if (acpClient == null) {
            publish(SandboxAgentEvent.SessionRestoreRejected(entry.sessionId, "The sandbox agent session is not connected"))
            return
        }
        val sessionId = entry.sessionId
        conflictingOwner(sessionId)?.let { owner ->
            publish(SandboxAgentEvent.SessionRestoreRejected(sessionId, conflictMessage(sessionId, owner)))
            return
        }
        // Ph2 SS3.3/SS3.4: the previous session's lock is released before the new one is claimed,
        // so re-entering the very same session never has to fight its own lock.
        if (sessionId != sessionIdRef.get() && !acquireSessionLock(sessionId)) {
            publish(
                SandboxAgentEvent.SessionRestoreRejected(
                    sessionId,
                    "This session is already open in another window; close it there first.",
                ),
            )
            return
        }
        // What the agent streamed after the last turn of the current session is only saved at the
        // next turn boundary, which that session does not see once it is left (or entered anew).
        // Saved before the snapshot is read, which may be the one of this very session.
        saveTranscriptLeftBehind()
        val left = sessionIdRef.get()?.takeIf { it != sessionId }
        val snapshot = runCatching { snapshotStore.load(sessionId) }.getOrNull()
        if (!canRestoreSessions && snapshot == null) {
            publish(
                SandboxAgentEvent.SessionRestoreRejected(
                    sessionId,
                    "This session cannot be restored: the agent supports neither session/load nor session/resume, " +
                        "and no local history is available.",
                ),
            )
            return
        }
        val origin = originOnEntering(sessionId, snapshot)
        // Without a snapshot only a session entered anew is known to this tab.
        val startedFrom = if (snapshot != null) snapshot.handoffFrom else handoffFromRef.get()?.takeIf { sessionId == sessionIdRef.get() }
        publish(SandboxAgentEvent.SessionListLoading(true))
        try {
            // The session that is left behind was never used: it must not pile up on the agent.
            val deleted = discardPristineSession(keep = sessionId)
            left?.takeIf { it != deleted }?.let { closeAgentSession(acpClient, it) }
            val title = titleOf(entry, snapshot)
            if (!canRestoreSessions) {
                // Visual restore only: the agent keeps no context for this session.
                adoptSession(sessionId, title, systemPrompt = snapshot?.systemPrompt, origin = origin, handoffFrom = startedFrom)
                snapshot?.let { restoreRecorder(it) }
                publish(SandboxAgentEvent.SessionRestored(sessionId, title, snapshot, contextRestored = false))
                return
            }
            // The local record is drawn whenever there is one: the agent's last update time moves
            // on a mere load / resume, so it cannot tell whether the conversation changed. The
            // entries themselves are compared instead, once the background load has replayed them.
            if (snapshot != null && snapshot.isRestorable) {
                adoptSession(sessionId, title, systemPrompt = snapshot.systemPrompt, origin = origin, handoffFrom = startedFrom)
                restoreRecorder(snapshot)
                // Draw first, reconnect after: the transcript is already known locally.
                publish(SandboxAgentEvent.SessionRestored(sessionId, title, snapshot, contextRestored = true))
                val replayed = reconnectSilently(acpClient, sessionId) ?: return
                adoptReplayIfChanged(sessionId, snapshot, replayed, title)
                return
            }
            // No local history: the replay is the only source, so there is nothing to back up.
            adoptSession(sessionId, title, origin = origin, handoffFrom = startedFrom)
            publish(SandboxAgentEvent.SessionRestored(sessionId, title, snapshot = null, contextRestored = true))
            replayHistory(acpClient, entry, title)
        } catch (e: Exception) {
            log.warn("Failed to restore session ${entry.sessionId}", e)
            publish(
                SandboxAgentEvent.SessionRestoreRejected(
                    entry.sessionId,
                    authRequiredMessage(e) ?: e.message ?: "Failed to restore the session",
                ),
            )
        } finally {
            publish(SandboxAgentEvent.SessionListLoading(false))
            checkAuthStatus(acpClient)
        }
    }

    /**
     * Reconnects the agent context of a session whose transcript is already on screen, and
     * returns what the agent replayed on the way, or `null` when there is nothing to compare.
     *
     * `session/load` is preferred even when `session/resume` is available: its replay is the only
     * way to learn whether the agent's history still matches the local record. It is muted for the
     * duration of the call and recorded aside (see [suppressedReplays]). An agent without
     * `session/load` reconnects through `session/resume`, which replays nothing.
     */
    private suspend fun reconnectSilently(acpClient: AcpClient, sessionId: String): List<TranscriptEntry>? {
        val cwd = resolvedCwd()
        val systemPrompt = reconnectSystemPrompt()
        if (!agentCapabilities.loadSession) {
            runCatching { acpClient.resumeSession(SessionResumeParams(sessionId = sessionId, cwd = cwd, systemPrompt = systemPrompt)) }
                .onSuccess { publishSelectors(it.models, it.modes, it.configOptions) }
                .onFailure {
                    log.info("session/resume failed for $sessionId", it)
                    publishReconnectFailure(sessionId, it)
                }
            return null
        }
        val capture = SessionTranscriptRecorder()
        suppressedReplays[sessionId] = capture
        try {
            val loaded = acpClient.loadSession(SessionLoadParams(sessionId = sessionId, cwd = cwd, systemPrompt = systemPrompt))
            publishSelectors(loaded.models, loaded.modes, loaded.configOptions)
        } catch (e: Exception) {
            log.info("session/load failed for $sessionId", e)
            publishReconnectFailure(sessionId, e)
            return null
        } finally {
            suppressedReplays.remove(sessionId, capture)
        }
        capture.record(SandboxAgentEvent.ReplayFinished)
        return capture.entries()
    }

    /**
     * Says that the agent could not reopen [sessionId], whose local record is on screen: without
     * it the session would look continued although the agent knows nothing of it, e.g. because its
     * sandbox was made anew. Not recorded, so the local record stays as it is.
     */
    private fun publishReconnectFailure(sessionId: String, error: Throwable) {
        if (error is CancellationException || sessionIdRef.get() != sessionId) return
        val reason = authRequiredMessage(error) ?: buildString {
            append("The agent could not reopen this session, so it has no context of it: ")
            append("the transcript above is the local record only.")
            error.message?.takeIf { it.isNotBlank() }?.let {
                append("\nThe agent reported: ")
                append(it)
            }
        }
        publish(SandboxAgentEvent.SessionReconnectFailed(sessionId, reason))
    }

    /**
     * Compares the history the agent [replayed] in the background with the local [snapshot] on
     * screen. When the conversation changed on the agent side, the local record is backed up and
     * the replayed history becomes the current snapshot and is redrawn; otherwise the local record
     * stays as it is (see [SessionSnapshotStore.replaceIfChanged]).
     *
     * Nothing is replaced once the tab moved on: another session was entered, or a new turn was
     * recorded on top of the snapshot in the meantime.
     */
    private fun adoptReplayIfChanged(
        sessionId: String,
        snapshot: SessionSnapshot,
        replayed: List<TranscriptEntry>,
        title: String?,
    ) {
        if (sessionIdRef.get() != sessionId || recorder.entries() != snapshot.entries) return
        val replaced = runCatching { snapshotStore.replaceIfChanged(sessionId, replayed, title) }
            .onFailure { log.warn("Failed to compare the local record of $sessionId with the agent's", it) }
            .getOrNull() ?: return
        log.info("The agent side history of $sessionId changed; the local record was backed up")
        restoreRecorder(replaced)
        publish(SandboxAgentEvent.SessionRestored(sessionId, title, replaced, contextRestored = true))
    }

    /**
     * Hands the model / mode state of a restored session to the UI. The state is part of the
     * `session/load` and `session/resume` responses, so it would be lost otherwise and the
     * selectors of the prompt action bar would stay empty (and therefore hidden).
     */
    private fun publishSelectors(
        models: SessionModelState?,
        modes: SessionModeState?,
        configOptions: List<SessionConfigOption>,
    ) {
        val selectors = SessionSelectors(models, modes, configOptions)
        if (selectors.isEmpty) return
        selectorsRef.set(selectors)
        publish(selectors.toEvent())
    }

    /** Replays the whole history as regular live streaming, then stores it as the new snapshot. */
    private suspend fun replayHistory(acpClient: AcpClient, entry: SessionListEntry, title: String?) {
        val sessionId = entry.sessionId
        replayingRef.set(true)
        publish(SandboxAgentEvent.ReplayStarted)
        try {
            val loaded = acpClient.loadSession(SessionLoadParams(sessionId = sessionId, cwd = resolvedCwd()))
            publishSelectors(loaded.models, loaded.modes, loaded.configOptions)
        } finally {
            replayingRef.set(false)
            // The replay never reports a turn boundary: close the thought strip here instead.
            publish(SandboxAgentEvent.ReplayFinished)
        }
        saveSnapshot(sessionId, title)
    }

    /** The origin of a session about to be entered: what is recorded of it stays as it is. */
    private fun originOnEntering(sessionId: String, snapshot: SessionSnapshot?): String? = when {
        snapshot != null -> snapshot.origin
        // Entered anew before it was ever recorded: this tab still knows where it came from.
        sessionId == sessionIdRef.get() -> sessionOriginRef.get()
        else -> runCatching { snapshotStore.originOnEntering(sessionId) }
            .onFailure { log.warn("Failed to look up the origin of $sessionId", it) }
            .getOrNull()
    }

    private fun titleOf(entry: SessionListEntry, snapshot: SessionSnapshot?): String? =
        metadataStore()?.renameOverride(entry.sessionId) ?: entry.title ?: snapshot?.title

    /** Persists the transcript of [sessionId]. */
    private fun saveSnapshot(sessionId: String, title: String? = sessionTitleRef.get()) {
        val entries = recorder.entries()
        if (entries.isEmpty()) return
        val agent = snapshotAgent()
        val result = runCatching {
            snapshotStore.save(
                sessionId = sessionId,
                entries = entries,
                title = title,
                agent = agent,
                systemPrompt = sessionSystemPromptRef.get(),
                origin = sessionOriginRef.get(),
                handoffFrom = handoffFromRef.get(),
            )
        }.onFailure { log.warn("Failed to save the snapshot of $sessionId", it) }.getOrNull()
        if (result == SaveResult.SAVED && sessionIdRef.get() == sessionId) savedEntriesRef.set(entries)
        // Only reachable when the files appeared after the session was entered: both the creation
        // and the entering of a session already refuse an id another agent owns.
        if (result == SaveResult.CONFLICT && agent != null) {
            val owner = runCatching { snapshotStore.conflictingOwner(sessionId, agent) }.getOrNull() ?: return
            failWithConflict(SessionIdConflictException(sessionId, owner))
        }
    }

    /** Puts [snapshot] into the recorder, which is then what was last saved. */
    private fun restoreRecorder(snapshot: SessionSnapshot) {
        recorder.restore(snapshot)
        savedEntriesRef.set(snapshot.entries)
    }

    /**
     * Saves the transcript of the session this tab is about to leave (another session is entered,
     * a new one is started, or the tab closes) when it changed since it was last saved: what the
     * agent streamed after its turn ended, or the part of a turn that is still running. Snapshots
     * are otherwise only written at turn boundaries, which a session left behind does not see.
     *
     * Nothing is written for a pristine session, a Read Only tab, or a session whose files belong
     * to another agent ([SessionSnapshotStore.save] leaves them alone). With [async] the write runs
     * off the caller's thread — a closing tab is disposed on the EDT — unless the IDE is exiting.
     */
    private fun saveTranscriptLeftBehind(async: Boolean = false) {
        if (isReadOnly) return
        val sessionId = sessionIdRef.get() ?: return
        if (pristineSessionId() == sessionId) return
        val entries = recorder.entries()
        if (entries.isEmpty() || entries == savedEntriesRef.get()) return
        val title = sessionTitleRef.get()
        val agent = snapshotAgent()
        val systemPrompt = sessionSystemPromptRef.get()
        val origin = sessionOriginRef.get()
        val startedFrom = handoffFromRef.get()
        savedEntriesRef.set(entries)
        val write = {
            runCatching { snapshotStore.save(sessionId, entries, title, agent, systemPrompt, origin, startedFrom) }
                .onFailure { log.warn("Failed to save the snapshot of $sessionId", it) }
            Unit
        }
        if (async && !isExiting()) TEARDOWN_SCOPE.launch { write() } else write()
    }

    /** The agent the snapshots of this tab are written for; `null` without settings (light tests). */
    private fun snapshotAgent(): SnapshotAgent? {
        val agent = agent() ?: return null
        val settings = settingsOrNull() ?: return null
        return SnapshotAgent(agent.id, agent.nameOrDefault(), settings.legacyAgentIdOrDefault())
    }

    /**
     * The agent owning the local files of [sessionId] when that is not the agent of this tab (see
     * [SessionSnapshotStore.conflictingOwner]); `null` when there is none, or nothing to check.
     */
    private fun conflictingOwner(sessionId: String): String? {
        val agent = snapshotAgent() ?: return null
        return runCatching { snapshotStore.conflictingOwner(sessionId, agent) }
            .onFailure { log.warn("Failed to check the owner of the local files of $sessionId", it) }
            .getOrNull()
    }

    private fun conflictMessage(sessionId: String, owner: String): String =
        "The session id \"$sessionId\" is already used by a local session of the agent \"$owner\". " +
            "Its local history is left untouched, and this session cannot be used in the IDE."

    /**
     * Puts the tab into the error state for a session id that another agent owns locally. Using
     * the session would overwrite that agent's history, and the id is the agent's choice, so
     * there is nothing to retry: the connection is closed, like a failed start.
     */
    private fun failWithConflict(conflict: SessionIdConflictException) {
        log.warn(conflict.message)
        val message = conflictMessage(conflict.sessionId, conflict.owner)
        setState(SessionState.ERROR, message)
        publish(SandboxAgentEvent.Error(message, conflict))
        closeSession()
    }

    /**
     * Renames a session. The local title override applies at once and stays whatever the agent
     * does; an agent that takes titles (`session/set_title`) is told as well. Blank input only
     * clears the override, since a title cannot be cleared on the agent side.
     */
    fun renameSession(sessionId: String, title: String?) {
        metadataStore()?.rename(sessionId, title)
        publishRename(sessionId)
        val requested = metadataStore()?.renameOverride(sessionId) ?: return
        val acpClient = client ?: return
        if (!canSetSessionTitles) return
        scope.launch {
            try {
                val stored = acpClient.setSessionTitle(sessionId, requested)
                if (stored != requested && metadataStore()?.confirmRename(sessionId, requested, stored) == true) {
                    publishRename(sessionId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.info("session/set_title failed for $sessionId", e)
                publish(
                    SandboxAgentEvent.NoticeReceived(
                        "warning",
                        "The session was renamed in the IDE only",
                        "The agent did not take the title \"$requested\": ${e.message ?: "session/set_title failed"}",
                    ),
                )
            }
        }
    }

    /** Applies the title override of [sessionId], if any, to what is shown. */
    private fun publishRename(sessionId: String) {
        val override = metadataStore()?.renameOverride(sessionId)
        sessionsRef.set(sessionsRef.get().map { if (it.sessionId == sessionId) it.copy(title = override ?: it.title) else it })
        if (sessionIdRef.get() == sessionId) {
            sessionTitleRef.set(override ?: sessionTitleRef.get())
        }
        publish(SandboxAgentEvent.SessionTitleChanged(sessionId, override))
        publish(SandboxAgentEvent.SessionsListed(sessionsRef.get()))
    }

    /**
     * Deletes a session. The agent side deletion is best effort — the local metadata and snapshot
     * are dropped either way, so the session consistently disappears from the IDE.
     */
    fun deleteSession(entry: SessionListEntry): Job = scope.launch {
        val sessionId = entry.sessionId
        val acpClient = client
        if (acpClient != null && canDeleteSessions) {
            runCatching { acpClient.deleteSession(SessionDeleteParams(sessionId)) }
                .onFailure { log.info("session/delete failed for $sessionId", it) }
        }
        // The snapshot is moved aside, not erased: a deleted session stays searchable locally.
        runCatching { snapshotStore.moveToDeleted(sessionId) }
            .onFailure { log.warn("Failed to delete the snapshot of $sessionId", it) }
        metadataStore()?.delete(sessionId)
        if (sessionIdRef.get() == sessionId) {
            pristineSessionRef.compareAndSet(sessionId, null)
            startNewSessionSuspending()
        }
        sessionsRef.set(sessionsRef.get().filterNot { it.sessionId == sessionId })
        publish(SandboxAgentEvent.SessionsListed(sessionsRef.get()))
        refreshSessionsSuspending()
    }

    private fun requireSupportedProtocol(initialize: InitializeResult) {
        if (initialize.protocolVersion < 1) {
            throw IllegalStateException("Agent reported unsupported ACP protocol version ${initialize.protocolVersion}")
        }
    }

    /**
     * The sandbox side working directory: the configured sandbox path, or the local project root
     * as a fallback so a sandbox that mirrors the project layout still works out of the box.
     */
    fun resolvedCwd(): String {
        val configured = config.sandboxWorkspacePath.trim()
        if (configured.isNotEmpty()) return configured
        val basePath = project.basePath.orEmpty()
        return if (SystemInfo.isWindows) windowsPathToPosix(basePath) else basePath
    }

    /**
     * The project root on the host is the `cwd` in the sandbox (see [resolvedCwd]): the URI of an
     * attachment names the file where the agent sees it, and a replayed one is read back.
     */
    private fun sandboxPaths(): SandboxPaths =
        project.basePath?.let { SandboxPaths(it, resolvedCwd()) } ?: SandboxPaths.IDENTITY

    /** The chips a replayed prompt carries, with the paths of the host again. */
    private fun hostAttachments(content: ContentBlock): List<PromptAttachment> {
        val paths = sandboxPaths()
        return content.promptAttachments.map { it.copy(path = paths.toHost(it.path)) }
    }

    /** Sends a prompt in the background; returns immediately. */
    fun sendPrompt(prompt: String, context: List<AcpContextItem> = emptyList()): Job {
        val job = scope.launch { sendPromptSuspending(prompt, context) }
        promptJobRef.set(job)
        return job
    }

    /**
     * Sends a prompt in the background unless a turn runs or another prompt was accepted and has
     * not started its turn yet; `false` when it was refused. Whoever sends a prompt (the tool
     * window or a remote control, see `SandboxAgentRemoteControl`) goes through here, so there is
     * one turn at a time wherever it was sent from.
     *
     * The claim is taken before the turn is checked, and handed over once the turn runs (see
     * [sendPromptSuspending]): a second sender either finds the claim taken or the turn running.
     */
    fun trySendPrompt(prompt: String, context: List<AcpContextItem> = emptyList()): Boolean {
        val claim = Any()
        if (!promptClaimRef.compareAndSet(null, claim)) return false
        if (turnRunningRef.get()) {
            promptClaimRef.compareAndSet(claim, null)
            return false
        }
        val job = scope.launch { sendPromptSuspending(prompt, context) }
        // Released however the prompt ends, including the paths that never start a turn.
        job.invokeOnCompletion { promptClaimRef.compareAndSet(claim, null) }
        promptJobRef.set(job)
        return true
    }

    suspend fun sendPromptSuspending(prompt: String, context: List<AcpContextItem> = emptyList()) {
        val acpClient = client
        if (acpClient == null) {
            publish(SandboxAgentEvent.Error("Sandbox agent session is not connected"))
            return
        }
        // The session is normally created with the connection; it is only created here when that
        // eager `session/new` failed, or when the agent lost the session in between.
        val sessionId = sessionIdRef.get() ?: try {
            createSession(acpClient)
        } catch (e: SessionIdConflictException) {
            failWithConflict(e)
            return
        } catch (e: Exception) {
            publish(SandboxAgentEvent.Error(e.message ?: "session/new failed", e))
            return
        }
        markSessionUsed(sessionId)
        // Work the agent did after the last turn is wrapped up before this one starts, so its
        // thought does not end up in this turn.
        if (cancelAfterTurnPause()) publish(SandboxAgentEvent.AfterTurnWorkPaused)
        publish(SandboxAgentEvent.UserPrompt(prompt, context.map { it.toAttachment() }))
        // The agent edits the workspace from the sandbox: the IDE flushes its buffers and locks
        // the editors for the turn, so a local edit cannot race those writes.
        workspaceGuard()?.turnStarted(this, agentName())
        turnRunningRef.set(true)
        // The turn runs now and refuses further prompts on its own (see [trySendPrompt]).
        promptClaimRef.set(null)
        // What a replayed history or an earlier turn left unfinished is not this turn's to cancel.
        unfinishedToolCalls.clear()
        publish(SandboxAgentEvent.TurnStarted)
        try {
            val result = acpClient.prompt(
                SessionPromptParams(sessionId = sessionId, prompt = promptBlocks(prompt, context)),
            )
            finishTurn(result.stopReason)
        } catch (e: Exception) {
            // The turn may already have been ended locally by [cancelPrompt]; the late failure of
            // its abandoned `session/prompt` is then no longer worth reporting.
            if (turnRunningRef.get()) {
                publish(SandboxAgentEvent.Error(promptFailureMessage(e), e))
                // A failed turn says so where a turn ends, and in the snapshot: an agent does not
                // always stream the reason as an answer, and the turn would read as finished.
                finishTurn(StopReason.ofFailure(e))
            }
        } finally {
            finishTurn(null)
            cancelPendingRequests()
            // Unlocks the editors again and pulls in whatever the agent wrote during the turn.
            workspaceGuard()?.turnFinished(this)
            warnIfSignedOut()
            // The turn boundary is the only point where the transcript is complete and stable.
            saveSnapshotAfterTurn(sessionId)
        }
    }

    /**
     * Why a turn failed. An agent whose sign-in expired fails every turn the same way, so that
     * case says what to do; the turn is not sent again by itself, which would run it twice.
     */
    private fun promptFailureMessage(error: Throwable): String =
        authRequiredMessage(error) ?: error.message ?: "session/prompt failed"

    /**
     * What to do about an agent that has to sign in (`-32000`), or `null` for any other error.
     * Authentication is not part of the plugin: the agent is signed in inside the sandbox.
     */
    private fun authRequiredMessage(error: Throwable): String? {
        if (!error.isAuthRequired) return null
        // Every caller shows this message.
        authStatus.errorShown()
        return buildString {
            append("The agent has to sign in: log in to ")
            append(agentName())
            append(" inside the sandbox (Open Sandbox Terminal in the options menu of the tool window), ")
            append("then send the prompt again.")
            error.message?.takeIf { it.isNotBlank() }?.let {
                append("\nThe agent reported: ")
                append(it)
            }
        }
    }

    /**
     * Stores the transcript once the turn ended. `session/list` is re-read to keep the session
     * list current.
     */
    private suspend fun saveSnapshotAfterTurn(sessionId: String) {
        if (canListSessions) refreshSessionsSuspending()
        saveSnapshot(sessionId)
    }

    /**
     * Text first, then every attached file / selection: as an embedded resource block when the
     * agent declares `embeddedContext`, inlined into a text block otherwise (see [AcpContextItem]).
     * An attached image goes as an `image` block, and only to an agent declaring `image`: the
     * panel refuses to attach one otherwise, so this is a guard, not a path the UI takes.
     */
    private fun promptBlocks(prompt: String, context: List<AcpContextItem>): List<ContentBlock> {
        val capabilities = agentCapabilities.promptCapabilities
        val embeddedContext = capabilities?.embeddedContext == true
        val sendable = context.filter { it.image == null || capabilities?.image == true }
        if (sendable.size < context.size) log.warn("Dropped ${context.size - sendable.size} image(s) the agent does not take")
        return buildList {
            add(TextContentBlock(prompt))
            val paths = sandboxPaths()
            sendable.forEach { add(it.toContentBlock(embeddedContext, paths)) }
        }
    }

    /**
     * Interrupts the running turn with a `session/cancel` notification. The agent still answers
     * the pending `session/prompt`, usually with `stopReason = cancelled`.
     */
    fun cancelPrompt(): Job = scope.launch {
        val acpClient = client ?: return@launch
        val sessionId = sessionIdRef.get() ?: return@launch
        try {
            cancelPendingRequests()
            acpClient.cancel(sessionId)
        } catch (e: Exception) {
            publish(SandboxAgentEvent.Error(e.message ?: "session/cancel failed", e))
        }
        markUnfinishedToolCallsCancelled()
        endTurnWhenCancelIsIgnored()
    }

    /**
     * Marks the tool calls the cancelled turn left running as cancelled, as ACP asks a client to do
     * once it sent `session/cancel`. It goes out as an ordinary update of each call, so the card and
     * the recorded transcript agree; an update the agent sends afterwards still replaces it.
     */
    private fun markUnfinishedToolCallsCancelled() {
        unfinishedToolCalls.drain().forEach { id ->
            publish(SandboxAgentEvent.ToolCallUpdated(ToolCall(toolCallId = id, status = ToolCallStatus.CANCELLED)))
        }
    }

    /**
     * Safety net for agents that never answer the cancelled `session/prompt`: the turn would keep
     * running forever, leaving the Send button stuck on `Stop` and refusing every further prompt.
     * The turn boundary is published locally instead; a late answer of the agent is then ignored
     * by [finishTurn].
     */
    private suspend fun endTurnWhenCancelIsIgnored() {
        if (!turnRunningRef.get()) return
        val ended = withTimeoutOrNull(CANCEL_GRACE_MILLIS) {
            while (turnRunningRef.get()) delay(CANCEL_POLL_MILLIS)
            true
        }
        if (ended != null) return
        log.warn("The agent did not answer session/prompt after session/cancel; ending the turn locally")
        finishTurn(StopReason.CANCELLED)
    }

    /**
     * Publishes the turn boundary exactly once, whichever path ends the turn (the answer of the
     * agent, a failure, or the local fallback of [cancelPrompt]).
     */
    private fun finishTurn(stopReason: String?) {
        if (turnRunningRef.compareAndSet(true, false)) {
            cancelOpenCompactions()
            publish(SandboxAgentEvent.TurnFinished(stopReason))
        }
    }

    /**
     * An update of the work of the agent arrived. Outside a turn — the agent went on after
     * answering `session/prompt`, once a background task it waited for finished — nothing else
     * would ever wrap that work up: once no such update arrived for [AFTER_TURN_PAUSE_MILLIS], its
     * thought is filed away, the transcript is saved and the files it may have written are
     * refreshed (see [onAfterTurnWorkPaused]). The editors are not locked for it: it is no turn.
     */
    private fun noteWorkUpdate() {
        if (turnRunningRef.get() || replayingRef.get() || isReadOnly) return
        val pause = scope.launch(start = CoroutineStart.LAZY) {
            delay(AFTER_TURN_PAUSE_MILLIS)
            onAfterTurnWorkPaused(coroutineContext.job)
        }
        afterTurnPauseRef.getAndSet(pause)?.cancel()
        pause.start()
    }

    private fun onAfterTurnWorkPaused(pause: Job) {
        // Released first, and only when still the pending one: a turn starting right now wraps the
        // work up itself (see [sendPromptSuspending]), and a newer update has a pause of its own.
        if (!afterTurnPauseRef.compareAndSet(pause, null)) return
        if (turnRunningRef.get()) return
        val sessionId = sessionIdRef.get() ?: return
        publish(SandboxAgentEvent.AfterTurnWorkPaused)
        if (pristineSessionId() != sessionId) saveSnapshot(sessionId)
        workspaceGuard()?.refreshWorkspace()
    }

    /** Drops a pending [onAfterTurnWorkPaused]; `true` when one was pending. */
    private fun cancelAfterTurnPause(): Boolean {
        val pending = afterTurnPauseRef.getAndSet(null) ?: return false
        pending.cancel()
        return true
    }

    /** `true` when the agent takes a system prompt with its sessions (`append` mode). */
    private val canSendSystemPrompt: Boolean
        get() = agentCapabilities.sessionCapabilities?.systemPrompt == true

    /**
     * The system prompt to send when the current session is reconnected: the one it was created
     * with, as ACP asks, and not the one of the settings, which may have changed since. A session
     * without a recorded one is reconnected without.
     */
    private fun reconnectSystemPrompt(): SystemPrompt? {
        val recorded = sessionSystemPromptRef.get() ?: return null
        if (!canSendSystemPrompt) {
            publishSystemPromptUnsupported()
            return null
        }
        return SystemPrompt.append(recorded)
    }

    /**
     * The system prompt of the settings is not sent, so the user is told: otherwise it would seem
     * to be in effect. A notice, not an error: the session works all the same.
     */
    private fun publishSystemPromptUnsupported() {
        publish(
            SandboxAgentEvent.NoticeReceived(
                severity = NoticeSeverity.WARNING,
                title = "The system prompt of the settings was not sent: ${agentName()} does not take one.",
                description = null,
            ),
        )
    }

    /**
     * A compaction belongs to the turn it ran in: one the agent never reported an end for is
     * marked `cancelled` when the turn ends, as the unfinished tool calls are (claude-acp does
     * the same itself, so this only covers the agents that do not).
     */
    private fun cancelOpenCompactions() {
        val open = openCompactions.toList()
        openCompactions.clear()
        open.forEach { publish(SandboxAgentEvent.CompactionUpdated(CompactionUpdate(it, CompactionStatus.CANCELLED))) }
    }

    /** Answers a pending `session/request_permission`. Safe to call twice. */
    fun respondToPermission(request: PermissionRequest, option: PermissionOption): Boolean =
        request.resolve(option)

    /** Answers a pending `elicitation/create`. Safe to call twice. */
    fun respondToElicitation(request: ElicitationRequest, result: ElicitationResult): Boolean =
        request.resolve(result)

    fun selectMode(modeId: String): Job = select(SelectorChange.Mode(modeId), "session/set_mode")

    fun selectModel(modelId: String): Job = select(SelectorChange.Model(modelId), "session/set_model")

    /**
     * Applies a generic `configOptions` selector (`session/set_config_option`). Agents that report
     * the model this way do not implement `session/set_model`.
     */
    fun setConfigOption(configId: String, value: String): Job =
        select(SelectorChange.ConfigOption(configId, value), "session/set_config_option")

    /**
     * Applies a selector the user picked, and remembers the value that took effect for the next
     * new session of this agent (see [applyLastSelectors]).
     */
    private fun select(change: SelectorChange, method: String): Job = scope.launch {
        val acpClient = client ?: return@launch
        val sessionId = sessionIdRef.get() ?: return@launch
        try {
            val applied = requestChange(acpClient, sessionId, change, publishResult = true)
            lastSelectorsStore()?.let { store -> agentId?.let { store.remember(it, applied.key, applied.value) } }
        } catch (e: Exception) {
            publish(SandboxAgentEvent.Error(e.message ?: "$method failed", e))
        }
    }

    /**
     * Sends [change] and folds the answer into the cached selectors; returns the change that took
     * effect, which may differ from the requested one. [publishResult] `= false` leaves the UI to
     * whoever publishes the whole state afterwards (see [applyLastSelectors]).
     */
    private suspend fun requestChange(
        acpClient: AcpClient,
        sessionId: String,
        change: SelectorChange,
        publishResult: Boolean,
    ): SelectorChange = when (change) {
        is SelectorChange.Mode -> {
            val modeBeforeRequest = selectorsRef.get()?.modes?.currentModeId
            val reported = acpClient.setMode(sessionId, change.value).modes
            val merged = mergeSelectors { it.withRequestedMode(change.value, reported, modeBeforeRequest) }
            val effective = merged.modes?.currentModeId ?: change.value
            if (publishResult) {
                if (reported != null) publish(merged.toEvent())
                publish(SandboxAgentEvent.ModeChanged(effective))
            }
            SelectorChange.Mode(effective)
        }
        is SelectorChange.Model -> {
            val reported = acpClient.setModel(sessionId, change.value).models
            val merged = mergeSelectors { it.withModels(reported).withCurrentModel(change.value) }
            val effective = reported?.currentModelId ?: change.value
            if (publishResult) {
                if (reported != null) publish(merged.toEvent())
                publish(SandboxAgentEvent.ModelChanged(effective))
            }
            SelectorChange.Model(effective)
        }
        is SelectorChange.ConfigOption -> {
            // The agent may reject or coerce the value (`auto` → `acceptEdits`), so the answered
            // state — not `value` — is what the selectors are refreshed from.
            val type = selectorsRef.get()?.configOptions?.firstOrNull { it.id == change.configId }?.type
            val reported = acpClient.setConfigOption(sessionId, change.configId, change.value, type).configOptions
            val answered = reported.firstOrNull { it.id == change.configId }
            if (answered == null) {
                // Nothing says whether the change took effect: the selector keeps showing `value`.
                log.debug("session/set_config_option did not report '${change.configId}' back; assuming '${change.value}' took effect")
            }
            if (publishResult) applyConfigOptions(reported, replace = false) else mergeConfigOptions(reported, replace = false)
            change.copy(value = answered?.currentValue ?: change.value)
        }
    }

    /**
     * Sets the selectors of the brand new session [sessionId] to the values last picked for this
     * agent, as far as the session offers them; returns the state that results. Nothing is
     * published on the way: the caller announces the session with the final state, so the action
     * bar never shows the defaults first. A value the agent refuses is left at its default — the
     * session works anyway, so it is only logged.
     */
    private suspend fun applyLastSelectors(acpClient: AcpClient, sessionId: String): SessionSelectors? {
        val id = agentId ?: return selectorsRef.get()
        val remembered = lastSelectorsStore()?.lastSelectors(id).orEmpty()
        val attempted = mutableSetOf<String>()
        while (true) {
            val selectors = selectorsRef.get() ?: return null
            val change = selectors.nextRememberedChange(remembered, attempted) ?: return selectors
            attempted += change.key
            try {
                requestChange(acpClient, sessionId, change, publishResult = false)
                log.info("Restored the last ${change.key} of $id: ${change.value}")
            } catch (e: Exception) {
                log.info("Could not restore the last ${change.key} of $id (${change.value})", e)
            }
        }
    }

    /**
     * Single place a reported `configOptions` state reaches both the cache and the UI; [replace]
     * tells a whole state from a partial answer (see [SessionSelectors.withConfigOptions]).
     */
    private fun applyConfigOptions(reported: List<SessionConfigOption>, replace: Boolean) {
        val merged = mergeConfigOptions(reported, replace) ?: return
        publish(SandboxAgentEvent.ConfigOptionsChanged(merged.configOptions))
    }

    /** The cache half of [applyConfigOptions]; `null` when there was nothing to fold in. */
    private fun mergeConfigOptions(reported: List<SessionConfigOption>, replace: Boolean): SessionSelectors? {
        if (reported.isEmpty()) return null
        return mergeSelectors { it.withConfigOptions(reported, replace) }
    }

    /**
     * Folds a reported selector state into the cached one, so a tab switch or a `session/resume`
     * re-publishes the state that took effect instead of the one the session started with.
     */
    private fun mergeSelectors(transform: (SessionSelectors) -> SessionSelectors): SessionSelectors {
        val merged = transform(selectorsRef.get() ?: SessionSelectors.EMPTY)
        selectorsRef.set(merged)
        log.debug("Selector state applied: ${merged.presentableState()}")
        return merged
    }

    /** Tears the session down in the background; returns immediately. */
    fun disconnect(): Job = scope.launch {
        // An unused session would otherwise survive the connection it was created for.
        val deleted = discardPristineSession()
        closeSession(closeOnAgent = deleted == null)
    }

    /** [closeOnAgent] `= false` skips the `session/close` of a session that was just deleted. */
    private fun closeSession(closeOnAgent: Boolean = true) {
        // Written before anything is torn down: the recorder is cleared below, and with it what
        // the agent streamed after its last turn, or what a running turn streamed so far.
        saveTranscriptLeftBehind(async = true)
        cancelAfterTurnPause()
        // Detach only tears down the ACP agent process; the sandbox itself is left running
        // so it can keep serving other clients (IDE-independent work, other attach sessions, ...).
        cancelPendingRequests()
        client?.failPending(IllegalStateException("Session closed"))
        shutDownAgent(
            client,
            processManager,
            trafficLogger,
            sessionId = sessionIdRef.get()?.takeIf { closeOnAgent && canCloseSessions },
        )
        client = null
        processManager = null
        trafficLogger = null
        initializeResult = null
        // Ph2 SS4.5: closing the session releases both lock tiers right away, so the same session
        // can be reopened immediately from another window/tab instead of waiting out the TTL.
        sessionIdRef.getAndSet(null)?.let { releaseLock(it) }
        pristineSessionRef.set(null)
        selectorsRef.set(null)
        promptJobRef.set(null)
        // A closed session has no turn either: the send button must not stay on `Stop`.
        turnRunningRef.set(false)
        commandsRef.set(emptyList())
        sessionsRef.set(emptyList())
        foreignSessionsRef.set(emptySet())
        externalSessionsRef.set(emptySet())
        sessionTitleRef.set(null)
        sessionSystemPromptRef.set(null)
        sessionOriginRef.set(null)
        handoffFromRef.set(null)
        suppressedReplays.clear()
        recorder.clear()
        savedEntriesRef.set(null)
        openCompactions.clear()
        // A closed session runs no turn: the editors must not stay locked behind it.
        workspaceGuard()?.reset(this)
        if (state != SessionState.ERROR) {
            setState(SessionState.DISCONNECTED)
        }
    }

    /**
     * Stops the agent process. With a [sessionId] to close, `session/close` is sent first and
     * waited for (at most [SESSION_CLOSE_TIMEOUT_MILLIS]) off the service's own scope, which a
     * closed tab has already cancelled; the traffic log is closed last, so it records the answer.
     * While the IDE exits nothing is waited for: the process must not outlive it.
     */
    private fun shutDownAgent(
        acpClient: AcpClient?,
        manager: SandboxProcessManager?,
        logger: AcpTrafficLogger?,
        sessionId: String?,
    ) {
        val stop = {
            manager?.stopAgent()
            logger?.close()
        }
        if (acpClient == null || sessionId == null || isExiting()) {
            stop()
            return
        }
        TEARDOWN_SCOPE.launch {
            try {
                acpClient.closeSession(sessionId, SESSION_CLOSE_TIMEOUT_MILLIS)
            } catch (e: Exception) {
                log.info("session/close of $sessionId failed", e)
            } finally {
                stop()
            }
        }
    }

    private fun isExiting(): Boolean {
        val application: Application = ApplicationManager.getApplication() ?: return false
        return application.isExitInProgress || application.isDisposed
    }

    override fun dispose() {
        scope.cancel()
        if (isReadOnly) {
            // Nothing was started or locked, and resetting the workspace guard here would unlock
            // the editors behind a turn another tab is running.
            listeners.clear()
            return
        }
        closeSession()
        // Belt and braces: [closeSession] already released the current session's lock, this also
        // catches anything left over (e.g. a lock claimed but never adopted because of a race).
        releaseAllLocks()
        listeners.clear()
    }

    private fun variables(agentCommand: String) = SandboxVariables(
        projectName = project.name,
        projectRoot = project.basePath.orEmpty(),
        agentCommand = agentCommand,
    )

    private fun handleNotification(notification: JsonRpcNotification) {
        when (notification.method) {
            AcpMethods.SESSION_UPDATE -> handleSessionUpdate(notification.params as? JsonObject)
            AcpMethods.CANCEL_REQUEST -> handleCancelRequest(notification.params)
            AcpMethods.AUTH_STATUS_UPDATE -> {
                authStatus.report(AuthState.of(notification.params))
                warnIfSignedOut()
            }
            else -> log.debug("Unhandled ACP notification: ${notification.method}")
        }
    }

    /**
     * The agent withdraws a permission request or a form it sent (`$/cancel_request`), e.g. because
     * the tool call behind it was aborted. The request is still answered — with the `cancelled`
     * outcome or the `cancel` action, both valid answers to a cancelled request — and its card is
     * locked by the same resolution (see `TranscriptPanel`). A request that was answered already
     * has nothing left to cancel.
     */
    private fun handleCancelRequest(params: JsonElement?) {
        val key = cancelledRequestId(params)?.key ?: return
        val cancelled = (permissions[key]?.cancel() ?: false) or (elicitations[key]?.cancel() ?: false)
        if (!cancelled) log.debug("\$/cancel_request for $key, which is not waiting for an answer")
    }

    /** Decoding never throws: unknown variants degrade to `_unknown` and are only logged. */
    private fun handleSessionUpdate(params: JsonObject?) {
        if (params == null) return
        val notification = runCatching {
            AcpJson.decodeFromJsonElement(SessionNotification.serializer(), params)
        }.getOrElse {
            log.warn("Failed to decode session/update payload", it)
            return
        }
        val updatedSession = notification.sessionId ?: sessionIdRef.get()
        // A notice is live information, never history: it is shown even while a replay is
        // suppressed, and it is not recorded (see [SessionTranscriptRecorder]).
        (notification.update as? NoticeUpdate)?.let { notice ->
            publish(SandboxAgentEvent.NoticeReceived(notice.severity, notice.title, notice.description))
            return
        }
        val capture = updatedSession?.let { suppressedReplays[it] }
        if (capture != null) {
            // A background `session/load` is replaying a transcript the UI already shows: it is
            // only recorded aside, for the comparison with the local record.
            log.debug("Suppressed a replayed session/update of $updatedSession")
            runCatching { replayedEventsOf(notification.update).forEach(capture::record) }
                .onFailure { log.warn("Failed to record the replayed history of $updatedSession", it) }
            return
        }
        if (notification.update.isWork && updatedSession == sessionIdRef.get()) noteWorkUpdate()
        when (val update = notification.update) {
            is SessionInfoUpdate -> handleSessionInfo(updatedSession, update)
            is AgentMessageChunkUpdate -> when (val content = update.content) {
                is ImageContentBlock -> publish(SandboxAgentEvent.AgentImage(content, update.messageId))
                else -> publish(SandboxAgentEvent.AgentMessageChunk(content.plainText, update.messageId))
            }
            is ThoughtChunkUpdate -> publish(SandboxAgentEvent.AgentThoughtChunk(update.content.plainText))
            is UserMessageChunkUpdate -> publishUserMessageChunk(update.content)
            is ToolCallUpdateEvent -> {
                unfinishedToolCalls.track(update.toolCall)
                publish(SandboxAgentEvent.ToolCallStarted(update.toolCall))
            }
            is ToolCallProgressUpdate -> {
                unfinishedToolCalls.track(update.toolCall)
                publish(SandboxAgentEvent.ToolCallUpdated(update.toolCall))
            }
            is PlanUpdate -> publish(SandboxAgentEvent.PlanUpdated(update.entries))
            // Agents spell the switched mode as `currentModeId` or as `modeId`; a notification
            // that names neither says nothing worth publishing.
            // The cache is folded along, so a tab switch or a `session/resume` does not restore
            // the value the session started with (see [mergeSelectors]).
            is CurrentModeUpdate -> update.modeId?.let {
                mergeSelectors { selectors -> selectors.withCurrentMode(it) }
                publish(SandboxAgentEvent.ModeChanged(it))
            }
            is CurrentModelUpdate -> {
                mergeSelectors { it.withCurrentModel(update.currentModelId) }
                publish(SandboxAgentEvent.ModelChanged(update.currentModelId))
            }
            // A notification carries the whole selector state, so an option it stops reporting is
            // gone for this session (see [SessionSelectors.withConfigOptions]).
            is ConfigOptionUpdate -> applyConfigOptions(update.configOptions, replace = true)
            is AvailableCommandsUpdate -> {
                commandsRef.set(update.availableCommands)
                log.debug("available_commands_update: ${update.availableCommands.size} commands")
                publish(SandboxAgentEvent.CommandsAvailable(update.availableCommands))
            }
            is CompactionUpdate -> {
                if (update.status == CompactionStatus.IN_PROGRESS) openCompactions += update.compactionId
                else openCompactions -= update.compactionId
                publish(SandboxAgentEvent.CompactionUpdated(update))
            }
            is CompactionSummaryChunk -> {
                openCompactions += update.compactionId
                publish(SandboxAgentEvent.CompactionSummaryAppended(update.compactionId, update.content.plainText))
            }
            is UsageUpdate -> {
                log.debug("usage_update: used=${update.used} size=${update.size} cost=${update.cost}")
                publish(SandboxAgentEvent.UsageUpdated(update.used, update.size, update.cost))
            }
            else -> log.debug("Ignored session/update variant: $update")
        }
    }

    /** The transcript events a suppressed replay [update] stands for (see [suppressedReplays]). */
    private fun replayedEventsOf(update: SessionUpdate): List<SandboxAgentEvent> = when (update) {
        is AgentMessageChunkUpdate ->
            listOf(SandboxAgentEvent.AgentMessageChunk(update.content.plainText, update.messageId))
        is ThoughtChunkUpdate -> listOf(SandboxAgentEvent.AgentThoughtChunk(update.content.plainText))
        is UserMessageChunkUpdate -> {
            val text = update.content.userPromptText
            val attachments = hostAttachments(update.content)
            when {
                text != null -> listOf(SandboxAgentEvent.UserPrompt(text, attachments))
                attachments.isNotEmpty() -> listOf(SandboxAgentEvent.UserPromptAttachments(attachments))
                else -> emptyList()
            }
        }
        is ToolCallUpdateEvent -> listOf(SandboxAgentEvent.ToolCallStarted(update.toolCall))
        is ToolCallProgressUpdate -> listOf(SandboxAgentEvent.ToolCallUpdated(update.toolCall))
        is PlanUpdate -> listOf(SandboxAgentEvent.PlanUpdated(update.entries))
        is CompactionUpdate -> listOf(SandboxAgentEvent.CompactionUpdated(update))
        is CompactionSummaryChunk ->
            listOf(SandboxAgentEvent.CompactionSummaryAppended(update.compactionId, update.content.plainText))
        else -> emptyList()
    }

    /**
     * Attachments are replayed as extra chunks of the same prompt: only the typed text belongs in
     * the transcript as a message, while the attachment itself is reduced to its chip and joins
     * the prompt block it was sent with.
     */
    private fun publishUserMessageChunk(content: ContentBlock) {
        val text = content.userPromptText
        val attachments = hostAttachments(content)
        when {
            text != null -> publish(SandboxAgentEvent.UserPrompt(text, attachments))
            attachments.isNotEmpty() -> publish(SandboxAgentEvent.UserPromptAttachments(attachments))
        }
    }

    /**
     * Applies a `session_info_update`. An explicit rename wins: the user asked for that title, and
     * agents keep deriving their own one from the conversation.
     */
    private fun handleSessionInfo(sessionId: String?, update: SessionInfoUpdate) {
        val target = update.sessionId ?: sessionId ?: return
        val override = metadataStore()?.renameOverride(target)
        // The first prompt of a session started from a record is always much the same, so until the
        // agent names the session it goes by the title of the record.
        val title = override
            ?: update.title?.takeIf { it.isNotBlank() }
            ?: handoffFromRef.get()?.title?.takeIf { sessionIdRef.get() == target }
        if (sessionIdRef.get() == target) sessionTitleRef.set(title)
        sessionsRef.set(sessionsRef.get().map { if (it.sessionId == target) it.copy(title = title) else it })
        publish(SandboxAgentEvent.SessionTitleChanged(target, title))
    }

    /**
     * Handles agent initiated requests. Returns `false` for unsupported methods so [AcpClient]
     * answers them with a JSON-RPC "method not found" error.
     */
    private fun handleServerRequest(request: JsonRpcRequest): Boolean = when (request.method) {
        AcpMethods.SESSION_REQUEST_PERMISSION -> handlePermissionRequest(request)
        AcpMethods.ELICITATION_CREATE -> handleElicitationRequest(request)
        else -> false
    }

    private fun handlePermissionRequest(request: JsonRpcRequest): Boolean {
        val params = request.params as? JsonObject ?: return false
        val permissionParams = runCatching {
            AcpJson.decodeFromJsonElement(RequestPermissionParams.serializer(), params)
        }.getOrElse {
            log.warn("Failed to decode session/request_permission payload", it)
            return false
        }
        val permission = PermissionRequest(request.id, permissionParams)
        permissions[request.id.key] = permission
        awaitPermissionOutcome(permission)
        publish(SandboxAgentEvent.PermissionRequested(permission))
        if (!permission.isResolved && listeners.isEmpty()) {
            // Nobody can answer (no tool window attached): cancel instead of letting the agent hang.
            log.info("No listener can answer session/request_permission; cancelling it")
            permission.cancel()
        }
        return true
    }

    /**
     * A form the user can fill in. A request this client did not advertise (another mode) or whose
     * schema it cannot show is refused with "invalid params" — never rendered as something it is not.
     */
    private fun handleElicitationRequest(request: JsonRpcRequest): Boolean {
        val form = runCatching {
            ElicitationForm.parse(request.params as? JsonObject ?: throw IllegalArgumentException("params are missing"))
        }.getOrElse {
            log.warn("Refusing elicitation/create: ${it.message}")
            runCatching {
                client?.sendResponse(request.id, error = JsonRpcError(JsonRpcError.INVALID_PARAMS, it.message ?: "Invalid params"))
            }.onFailure { failure -> log.warn("Failed to refuse elicitation/create", failure) }
            return true
        }
        val elicitation = ElicitationRequest(request.id, form)
        elicitations[request.id.key] = elicitation
        awaitElicitationOutcome(elicitation)
        publish(SandboxAgentEvent.ElicitationRequested(elicitation))
        if (!elicitation.isResolved && listeners.isEmpty()) {
            log.info("No listener can answer elicitation/create; cancelling it")
            elicitation.cancel()
        }
        return true
    }

    private fun awaitElicitationOutcome(elicitation: ElicitationRequest) {
        scope.launch {
            val result = elicitation.outcome.await()
            val acpClient = client
            if (acpClient == null) {
                log.debug("Dropping elicitation result: the session is already closed")
            } else {
                runCatching { acpClient.respondToElicitation(elicitation.requestId, result) }
                    .onFailure { publish(SandboxAgentEvent.Error(it.message ?: "Failed to answer elicitation/create", it)) }
            }
            elicitations.remove(elicitation.requestId.key)
        }
    }

    /** Waits for the UI without blocking the transport thread. */
    private fun awaitPermissionOutcome(permission: PermissionRequest) {
        scope.launch {
            val outcome = permission.outcome.await()
            val acpClient = client
            if (acpClient == null) {
                log.debug("Dropping permission outcome: the session is already closed")
            } else {
                runCatching { acpClient.respondToPermission(permission.requestId, outcome) }
                    .onFailure { publish(SandboxAgentEvent.Error(it.message ?: "Failed to answer session/request_permission", it)) }
            }
            permissions.remove(permission.requestId.key)
        }
    }

    /** Releases the agent from waiting when the turn ends or the session goes away. */
    private fun cancelPendingRequests() {
        permissions.values.forEach { it.cancel() }
        elicitations.values.forEach { it.cancel() }
    }

    private fun setState(newState: SessionState, message: String? = null) {
        stateRef.set(newState)
        publish(SandboxAgentEvent.StateChanged(newState, message))
    }

    private fun publish(event: SandboxAgentEvent) {
        runCatching { recorder.record(event) }.onFailure { log.warn("Failed to record the transcript", it) }
        // Both empty the chat, and with it a warning about the sign-in.
        if (event is SandboxAgentEvent.SessionCleared || event is SandboxAgentEvent.SessionRestored) authStatus.transcriptCleared()
        listeners.forEach {
            runCatching { it.onEvent(event) }.onFailure { failure -> log.warn("Sandbox agent listener failed", failure) }
        }
    }

    /**
     * What this client offers the agent. A form is only advertised where it can be answered: the
     * plain text fallback of the transcript (no JCEF) has no way to fill one in, and an agent that
     * is told otherwise would wait for an answer nobody can give.
     */
    private fun clientInitializeParams(): InitializeParams = InitializeParams(
        clientCapabilities = ClientCapabilities(
            // Both are drawn without JCEF too: a toggle is Swing, a notice a line of plain text.
            session = ClientSessionCapabilities.SUPPORTED,
            elicitation = ElicitationCapabilities.FORM_ONLY.takeIf { JBCefApp.isSupported() },
        ),
    )

    /** Reads the persisted settings; `null` when the project service is unavailable (light tests). */
    private fun persistedConfig(): SandboxConfig? {
        val settings = settingsOrNull() ?: return null
        val agent = agent() ?: return null
        return settings.toSandboxConfig(agent.agent())
    }

    private fun settingsOrNull(): SandboxAgentSettingsState? =
        runCatching { SandboxAgentSettingsState.getInstance(project) }.getOrNull()

    /** `null` when the project service is unavailable (light tests): nothing is remembered then. */
    private fun lastSelectorsStore(): LastSelectorsStore? =
        runCatching { LastSelectorsStore.getInstance(project) }.getOrNull()

    /** `null` when the project service is unavailable (light tests), which disables rename/touch. */
    private fun metadataStore(): SessionMetadataStore? =
        runCatching { SessionMetadataStore.getInstance(project) }.getOrNull()

    /** `null` when the project service is unavailable (light tests), which disables the 1st tier. */
    private fun lockRegistry(): SessionLockRegistry? =
        runCatching { SessionLockRegistry.getInstance(project) }.getOrNull()

    /** `null` when the project service is unavailable (light tests), which disables the lock. */
    private fun workspaceGuard(): AgentWorkspaceGuard? = AgentWorkspaceGuard.getInstanceOrNull(project)

    companion object {
        fun getInstance(project: Project): SandboxAgentService = project.getService(SandboxAgentService::class.java)

        /** Silence that ends the work an agent does after its turn (see [noteWorkUpdate]). */
        private const val AFTER_TURN_PAUSE_MILLIS = 1_000L

        /** How long the answer of the agent to a cancelled `session/prompt` is waited for. */
        private const val CANCEL_GRACE_MILLIS = 5_000L
        private const val CANCEL_POLL_MILLIS = 50L

        /** Refresh interval of the elapsed time shown while the agent starts. */
        private const val STARTUP_TICK_MILLIS = 1_000L

        /** The status row is one line: a long `npx` progress line is cut instead of stretching it. */
        private const val STARTUP_DETAIL_LIMIT = 120

        /**
         * TTL of the duplicate-open lock (Ph2 SS3.4): long enough that the heartbeat keeps a live
         * lock well within it, short enough that a crashed owner's lock is not stuck for long.
         */
        private const val LOCK_TTL_MILLIS = 60_000L

        /** Heartbeat interval of a held lock; well under [LOCK_TTL_MILLIS] so it never lapses. */
        private const val LOCK_HEARTBEAT_MILLIS = 20_000L

        /**
         * How long `session/close` is waited for. Short: the agent only has to stop and free the
         * session, and on a closed tab its process is stopped once the wait is over anyway.
         */
        private const val SESSION_CLOSE_TIMEOUT_MILLIS = 3_000L

        /** Bound of `auth/status`; nothing waits for it, an agent may ask its own CLI first. */
        private const val AUTH_STATUS_TIMEOUT_MILLIS = 15_000L

        /** Runs the `session/close` of a closed tab, whose own scope is already cancelled. */
        private val TEARDOWN_SCOPE =
            CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("SandboxAgentTeardown"))
    }
}

/** A session id the agent handed out is owned by another agent in the local session directory. */
class SessionIdConflictException(val sessionId: String, val owner: String) :
    IllegalStateException("Session id $sessionId is owned locally by the agent $owner")

/**
 * An update of the work of the agent — its answer, thought, tool calls and plan — as opposed to
 * what it reports about the session (title, mode, usage, commands, ...).
 */
private val SessionUpdate.isWork: Boolean
    get() = this is AgentMessageChunkUpdate || this is ThoughtChunkUpdate || this is ToolCallUpdateEvent ||
        this is ToolCallProgressUpdate || this is PlanUpdate

/** Convenience helper for the transcript: `"Turn finished"`, `"Cancelled"`, ... */
fun SandboxAgentEvent.TurnFinished.presentableText(): String = StopReason.presentableText(stopReason)

/**
 * Rewrites a Windows drive path (`C:/Users/...`, or `C:\Users\...` before IntelliJ normalizes it
 * with [Project.getBasePath]) into the POSIX form (`/c/Users/...`) that Git Bash / MSYS / WSL
 * sandboxes expect as a `cwd`. Left untouched when the path is not a recognizable drive path.
 */
fun windowsPathToPosix(path: String): String {
    val normalized = path.replace('\\', '/')
    val match = Regex("^([A-Za-z]):/(.*)$").matchEntire(normalized) ?: return normalized
    val (drive, rest) = match.destructured
    return "/${drive.lowercase()}/$rest"
}
