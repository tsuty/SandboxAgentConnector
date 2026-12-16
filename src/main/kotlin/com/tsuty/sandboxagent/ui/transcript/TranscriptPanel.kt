package com.tsuty.sandboxagent.ui.transcript

import com.intellij.ide.BrowserUtil
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonShortcuts
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.jcef.JBCefApp
import com.tsuty.sandboxagent.acp.CompactionUpdate
import com.tsuty.sandboxagent.acp.ElicitationResult
import com.tsuty.sandboxagent.acp.ImageContentBlock
import com.tsuty.sandboxagent.acp.NoticeSeverity
import com.tsuty.sandboxagent.acp.PermissionOption
import com.tsuty.sandboxagent.acp.PlanEntry
import com.tsuty.sandboxagent.acp.PromptAttachment
import com.tsuty.sandboxagent.acp.ToolCall
import com.tsuty.sandboxagent.acp.ToolKind
import com.tsuty.sandboxagent.acp.key
import com.tsuty.sandboxagent.acp.plainText
import com.tsuty.sandboxagent.service.ElicitationRequest
import com.tsuty.sandboxagent.service.PendingAnswer
import com.tsuty.sandboxagent.service.PermissionRequest
import com.tsuty.sandboxagent.session.CompactionEntry
import com.tsuty.sandboxagent.settings.SandboxAgentSettingsBridge
import com.tsuty.sandboxagent.settings.AgentEntry
import com.tsuty.sandboxagent.settings.SandboxAgentSettingsState
import com.tsuty.sandboxagent.ui.PromptAttachmentNavigation
import com.tsuty.sandboxagent.ui.SandboxAgentColors
import com.tsuty.sandboxagent.ui.ToolCallPresentation
import kotlinx.serialization.json.JsonObject
import java.awt.BorderLayout
import java.awt.Color
import java.awt.datatransfer.StringSelection
import javax.swing.JPanel
import javax.swing.Timer

/**
 * Scrollable transcript of the session: user prompts, streamed agent text, the agent's thoughts,
 * tool call cards, inline permission cards, the current plan and completion notices.
 *
 * The panel itself draws nothing any more — it keeps the state a transcript needs (which block is
 * streaming, which group of tool calls is open, what a `Copy` has to yield) and turns the session
 * events into [TranscriptEvent]s for the document that does the drawing (see [TranscriptView]).
 *
 * Every method must be called on the EDT.
 *
 * [onSubmitPrompt] sends a follow up prompt on behalf of the transcript: agents offer choices as a
 * Markdown task list, which the document renders as check boxes with a `Send` action. It returns
 * `false` when the prompt could not be sent.
 */
class TranscriptPanel(
    private val project: Project,
    /** The agent of the tab, whose name and drawing head its blocks; `null` uses the bundled ones. */
    private val agent: () -> AgentEntry? = { null },
    private val onSubmitPrompt: (String) -> Boolean = { false },
) : JPanel(BorderLayout()), Disposable {

    private val view: TranscriptView =
        if (JBCefApp.isSupported()) {
            JcefTranscriptView(
                parent = this,
                onAction = { onAction(it) },
                onPageSource = { html -> showPageSource(html) },
            )
        } else {
            PlainTextTranscriptView()
        }

    /** Ids are handed out by the host: they are what every later patch of an entry addresses. */
    private var sequence = 0

    /** Block the agent answer streams into, `null` when nothing is streaming. */
    private var streamingId: String? = null
    private val streamed = StringBuilder()

    /** Length of [streamed] the streaming block last got its Markdown rendering for. */
    private var renderedLength = 0

    /**
     * Renders the streaming block as Markdown at most once per [STREAM_RENDER_MS] while chunks
     * arrive, so an answer reads as Markdown shortly after its last chunk even when nothing closes
     * it — an agent may go on working after its turn ended, and the answer it streams then is
     * followed by no turn end and no other entry.
     */
    private val streamRenderTimer = Timer(STREAM_RENDER_MS) { renderStreaming() }.apply {
        isRepeats = false
    }

    private var planId: String? = null

    /** Block that started the current turn, which its `moveUp` action scrolls back to. */
    private var turnStartId: String? = null

    /** Last `You` / `Agent` block, which the action closing a turn is anchored to. */
    private var lastMessageId: String? = null

    /** Last `You` block, so attachments reported after their prompt still land in it. */
    private var userBlockId: String? = null

    /** Attachments drawn as chips, by key: a chip is followed through the host, not the document. */
    private val shownAttachments = LinkedHashMap<String, PromptAttachment>()

    /** Markdown source of the blocks that offer a `Copy`, which is what it puts on the clipboard. */
    private val sources = mutableMapOf<String, String>()

    /** The latest state of each compaction on screen; its `compactionId` is also its entry id. */
    private val compactions = mutableMapOf<String, CompactionEntry>()

    /** Group collecting the tool calls of the current run; every other entry closes it. */
    private var group: OpenGroup? = null

    /** Group a tool call was filed into, so an update never opens a second one. */
    private val toolCallGroups = mutableMapOf<String, String?>()

    /** Latest state of every tool call of the session, merged from its updates. */
    private val toolCalls = mutableMapOf<String, ToolCall>()

    private val permissions = mutableMapOf<String, Pending>()

    /** Forms the agent waits for, by the id of their request. */
    private val elicitations = mutableMapOf<String, PendingForm>()

    /** Blocks that offer a Markdown task list as choices, the only ones a remote `Send` may name. */
    private val choiceBlocks = mutableSetOf<String>()

    /**
     * The transcript as a document has to be told it, kept here for the documents outside this
     * panel: the [subscribers] get it whole when they subscribe (see [subscribe]). The view keeps
     * a log of its own as well, since it is also its queue; the events are shared between both.
     */
    private val log = TranscriptEventLog()

    private val subscribers = mutableListOf<Subscriber>()

    /** A document outside this panel that follows the transcript (see [subscribe]). */
    interface Subscriber {
        /** Events in the order they were posted; the first batch is the whole transcript. */
        fun onEvents(events: List<TranscriptEvent>)

        /** The panel went away: no more events will come. */
        fun onClosed()
    }

    private class OpenGroup(val id: String, val startedAt: Long?)

    private class Pending(
        val request: PermissionRequest,
        val options: List<PermissionOption>,
        val onSelect: (PermissionOption) -> Unit,
    )

    private class PendingForm(
        val request: ElicitationRequest,
        val onAnswer: (ElicitationResult) -> Unit,
    )

    init {
        isOpaque = true
        add(view.component, BorderLayout.CENTER)
        postTheme()
        postAgent()
        // The document keeps its DOM across a theme change, so only the CSS variables are resent:
        // the scroll position and every folded entry survive a light / dark switch.
        val connection = ApplicationManager.getApplication().messageBus.connect(this)
        connection.subscribe(LafManagerListener.TOPIC, LafManagerListener { postTheme() })
        connection.subscribe(
            EditorColorsManager.TOPIC,
            EditorColorsListener { _: EditorColorsScheme? -> postTheme() },
        )
        // A new base font size is a theme change as well: the sizes of the document are derived
        // from the one the settings carry (see ThemeTokens).
        project.messageBus.connect(this).subscribe(
            SandboxAgentSettingsBridge.TOPIC,
            SandboxAgentSettingsBridge.Listener {
                postTheme()
                // Another agent was picked, or its drawing finished downloading (see `AgentIcon`).
                postAgent()
            },
        )
        object : DumbAwareAction() {
            override fun actionPerformed(event: AnActionEvent) = view.showSearch()
        }.registerCustomShortcutSet(CommonShortcuts.getFind(), this, this)
    }

    override fun getBackground(): Color = SandboxAgentColors.PANEL_BACKGROUND

    /** Colors of the current IDE theme, sized with the base font size of the settings. */
    private fun postTheme() {
        val baseFontSize = SandboxAgentSettingsState.getInstance(project).transcriptFontSizeOrDefault()
        post(ThemeTokens.event(baseFontSize))
    }

    /**
     * Name and drawing of the agent of the tab, which is what its blocks are headed with. A
     * drawing that cannot be turned into a `<symbol>` is simply not sent, and the bundled one stays.
     */
    private fun postAgent() {
        val settings = SandboxAgentSettingsState.getInstance(project)
        val entry = agent()
        val svg = entry?.iconSvgOrNull()
        val color = entry?.let { settings.agentColorOrNull(it.id) }
        val symbol = svg?.let { runCatching { TranscriptIcons.agentSymbol(it, color) }.getOrNull() }
        post(AgentEvent(name = entry?.nameOrDefault() ?: AgentEntry.DEFAULT_AGENT_NAME, iconSymbol = symbol))
    }

    /**
     * Draws a prompt with the files / selections that were attached to it: what was attached is
     * part of what the user asked, so it stays readable in the transcript instead of vanishing
     * with the editor. The `Copy` action keeps yielding the typed text alone.
     */
    fun appendUserPrompt(text: String, attachments: List<PromptAttachment> = emptyList()) {
        val id = block(TranscriptRole.USER, text)
        turnStartId = id
        lastMessageId = id
        userBlockId = id
        shownAttachments.clear()
        appendUserPromptAttachments(attachments)
    }

    /** Adds chips to the last `You` block; ignored when no prompt is on screen to attach them to. */
    fun appendUserPromptAttachments(attachments: List<PromptAttachment>) {
        val id = userBlockId ?: return
        val added = attachments.filter { shownAttachments.put(it.key, it) == null }
        if (added.isEmpty()) return
        post(
            AttachmentsEvent(
                id = id,
                chips = added.map { TranscriptChip(key = it.key, label = it.label, tooltip = it.path) },
            ),
        )
    }

    fun appendSystemMessage(text: String) {
        block(TranscriptRole.SYSTEM, text)
    }

    fun appendError(text: String) {
        block(TranscriptRole.ERROR, text)
    }

    /**
     * A `notice` of the agent, as one line: plain text by definition, so it is escaped rather
     * than read as Markdown. An unknown [severity] is shown as an informational one.
     */
    fun appendNotice(severity: String?, title: String, description: String?) {
        val role = when (severity) {
            NoticeSeverity.ERROR -> TranscriptRole.ERROR
            NoticeSeverity.WARNING -> TranscriptRole.WARNING
            else -> TranscriptRole.SYSTEM
        }
        val text = listOfNotNull(title.trim().ifEmpty { null }, description?.trim()?.ifEmpty { null })
            .joinToString(" — ")
            .ifEmpty { return }
        endStreaming()
        closeGroup()
        post(BlockEvent(id = nextId(role.name.lowercase()), role = role, html = "<p>${TranscriptHtml.escape(text)}</p>"))
    }

    /** Appends a chunk of the agent answer, creating the streaming block on demand. */
    fun appendAgentChunk(text: String) {
        if (text.isEmpty()) return
        val id = streamingId ?: startStreaming()
        streamed.append(text)
        post(StreamEvent(id, text))
        if (!streamRenderTimer.isRunning) streamRenderTimer.restart()
    }

    /**
     * Adds an image to the agent answer being streamed (a block is opened for it when none is),
     * or its placeholder when the transcript does not draw it (see [TranscriptImages]).
     */
    fun appendAgentImage(image: ImageContentBlock) {
        val src = TranscriptImages.dataUri(image) ?: return appendAgentChunk(image.plainText)
        val id = streamingId ?: startStreaming()
        post(ImagesEvent(id, listOf(src), alt = image.plainText))
    }

    /**
     * Draws a compaction of the context, or redraws it in place: it stays where it was first
     * reported, as ACP asks. A restored snapshot draws its final state the same way.
     */
    fun showCompaction(entry: CompactionEntry) {
        if (entry.compactionId !in compactions) {
            endStreaming()
            closeGroup()
        }
        compactions[entry.compactionId] = entry
        post(TranscriptCompaction.event(entryIdOf(entry.compactionId), entry))
    }

    fun updateCompaction(update: CompactionUpdate) {
        showCompaction(compactions[update.compactionId]?.applying(update) ?: CompactionEntry.of(update))
    }

    fun appendCompactionSummary(compactionId: String, text: String) {
        val current = compactions[compactionId] ?: CompactionEntry.opened(compactionId)
        showCompaction(current.appending(text))
    }

    /** Entry id of a compaction: prefixed, so an agent's id cannot collide with a block of ours. */
    private fun entryIdOf(compactionId: String): String = "compaction:$compactionId"

    /**
     * Appends a whole agent answer at once, which is how a restored snapshot is drawn: the text is
     * already complete, so it goes straight to its Markdown rendering.
     */
    fun appendAgentMessage(text: String) {
        if (text.isBlank()) return
        appendAgentChunk(text)
        endStreaming()
    }

    /**
     * Files the chain of thought of a finished turn away: it streams live in the strip above the
     * prompt editor (see `ThinkingStatusPanel`) and is only kept here as a folded, quiet anchor.
     */
    fun appendThought(text: String) {
        if (text.isBlank()) return
        block(TranscriptRole.THOUGHT, text.trim())
    }

    fun appendCompletion(text: String) {
        block(TranscriptRole.COMPLETION, text)
        anchorTurnEnd()
    }

    /**
     * Marks the end of a turn that has no completion notice of its own, which is how a session
     * restored by replaying its history ends: there is no stop reason to show, but the turn still
     * deserves the action jumping back to its `You` prompt.
     */
    fun markTurnEnd() {
        endStreaming()
        closeGroup()
        anchorTurnEnd()
    }

    /** Shows or refreshes the plan reported by a `plan` session update. */
    fun showPlan(entries: List<PlanEntry>) {
        // Written as a GFM task list so the document draws real check boxes; the running task is
        // the only one emphasized. The plan is read only, so they stay check boxes and never
        // become an answerable choice.
        val text = entries.joinToString("\n") { entry ->
            when (entry.status) {
                "completed" -> "- [x] ${entry.content}"
                "in_progress" -> "- [ ] **${entry.content}**"
                else -> "- [ ] ${entry.content}"
            }
        }
        val id = planId
        if (id != null) {
            post(BlockHtmlEvent(id, TranscriptHtml.render(text)))
            return
        }
        planId = block(TranscriptRole.PLAN, text, interactive = false)
    }

    /**
     * Draws a `tool_call` as a card, or refreshes the card it already has, and returns the merged
     * state of the call (an update only carries what changed).
     *
     * Every kind but `switch_mode` joins the foldable group of the current run: a mode switch
     * changes what the agent is allowed to do for the rest of the session, so its framed block
     * stays an entry of its own. [restored] marks a card redrawn from a stored transcript or
     * replayed by the agent, which its group must not time as a live run.
     */
    fun showToolCall(toolCall: ToolCall, restored: Boolean = false): ToolCall {
        val id = toolCall.toolCallId
        val known = toolCalls[id]
        val merged = known?.mergeWith(toolCall) ?: toolCall
        toolCalls[id] = merged
        val groupId = when {
            // An update keeps the group its card was filed into when it was first drawn.
            toolCallGroups.containsKey(id) -> toolCallGroups[id]
            merged.kind == ToolKind.SWITCH_MODE -> {
                endStreaming()
                closeGroup()
                null
            }

            else -> {
                endStreaming()
                openGroup(timed = !restored).id
            }
        }
        toolCallGroups[id] = groupId
        post(TranscriptToolCall.event(merged, groupId))
        return merged
    }

    /**
     * Shows the inline approval card of a `session/request_permission`.
     *
     * The buttons are the options the agent sent (`allow_once`, `reject_always`, ...); the card
     * never invents one of its own. A request without any option can only be cancelled, which is
     * the one button it gets.
     */
    fun showPermission(request: PermissionRequest, onSelect: (PermissionOption) -> Unit) {
        endStreaming()
        closeGroup()
        val id = request.requestId.key
        permissions[id] = Pending(request, request.options, onSelect)
        lockWhenResolvedElsewhere(request, id) { permissions.remove(id) != null }
        // The request carries the state of its tool call, which is what the diff of its card is
        // opened from: an approval may arrive before any `tool_call` update drew a card for it.
        val toolCall = request.toolCall
        val merged = toolCalls[toolCall.toolCallId]?.mergeWith(toolCall) ?: toolCall
        toolCalls[toolCall.toolCallId] = merged
        val event = TranscriptToolCall.permissionEvent(id, merged, request.options)
        post(
            if (event.options.isEmpty()) {
                event.copy(options = listOf(TranscriptPermissionOption(CANCEL_OPTION, "Cancel")))
            } else {
                event
            },
        )
    }

    /**
     * Shows the inline form of an `elicitation/create`. The fields are the ones the agent asked
     * for; [onAnswer] gets what the user did with them, already checked against the schema.
     */
    fun showElicitation(request: ElicitationRequest, onAnswer: (ElicitationResult) -> Unit) {
        endStreaming()
        closeGroup()
        val id = request.requestId.key
        elicitations[id] = PendingForm(request, onAnswer)
        lockWhenResolvedElsewhere(request, id, elicitation = true) { elicitations.remove(id) != null }
        post(TranscriptElicitation.event(id, request.form))
    }

    /**
     * Locks the card of [request] as cancelled once the request is answered by anything but the
     * card: the agent withdrew it (`$/cancel_request`), the turn was stopped, the session went.
     *
     * The card's own answer takes its entry out of the map before it resolves the request, so
     * [takePending] finds nothing then and the status the card already shows is left alone.
     */
    private fun lockWhenResolvedElsewhere(
        request: PendingAnswer,
        id: String,
        elicitation: Boolean = false,
        takePending: () -> Boolean,
    ) {
        request.onResolved {
            ApplicationManager.getApplication().invokeLater {
                if (!takePending()) return@invokeLater
                post(if (elicitation) ElicitationResolvedEvent(id, "Cancelled") else PermissionResolvedEvent(id, "Cancelled"))
            }
        }
    }

    /** Locks every card that is still waiting for an answer (the turn finished, the session went). */
    fun cancelPermissions() {
        permissions.keys.toList().forEach { id ->
            permissions.remove(id)
            post(PermissionResolvedEvent(id, "Cancelled"))
        }
        elicitations.keys.toList().forEach { id ->
            elicitations.remove(id)
            post(ElicitationResolvedEvent(id, "Cancelled"))
        }
    }

    fun clear() {
        streamRenderTimer.stop()
        streamingId = null
        streamed.setLength(0)
        renderedLength = 0
        planId = null
        turnStartId = null
        lastMessageId = null
        userBlockId = null
        shownAttachments.clear()
        sources.clear()
        group = null
        toolCallGroups.clear()
        toolCalls.clear()
        permissions.clear()
        compactions.clear()
        choiceBlocks.clear()
        post(ResetEvent())
    }

    /**
     * Lets [subscriber] follow the transcript: it gets the whole transcript at once (a reset and
     * then the log), then every event as it is posted, until the returned [Disposable] is disposed
     * or this panel goes away ([Subscriber.onClosed]).
     *
     * A toast is never forwarded: it confirms an action of the IDE, not of the subscriber.
     */
    fun subscribe(subscriber: Subscriber): Disposable {
        subscribers += subscriber
        subscriber.onEvents(listOf(ResetEvent()) + log.events())
        return Disposable { subscribers.remove(subscriber) }
    }

    /** `true` while a permission card or a form waits for an answer. */
    val hasPendingAnswers: Boolean
        get() = permissions.isNotEmpty() || elicitations.isNotEmpty()

    /** Every event of the transcript goes through here: to the view, the log and the subscribers. */
    private fun post(event: TranscriptEvent) {
        log.record(event)
        if (subscribers.isNotEmpty()) {
            val batch = listOf(event)
            subscribers.toList().forEach { it.onEvents(batch) }
        }
        view.post(event)
    }

    fun showSearch() = view.showSearch()

    /** Moves to the newest entry, which is where a prompt that was just sent is answered. */
    fun scrollToBottom() = view.scrollToBottom()

    /** The tab of this transcript was brought to the front again (see [TranscriptView.onShown]). */
    fun onShown() = view.onShown()

    /** The tab of this transcript was sent to the background (see [TranscriptView.onHidden]). */
    fun onHidden() = view.onHidden()

    // ------------------------------------------------------------------ blocks

    /**
     * Adds a block of the conversation. Anything but a tool call closes the open group, which is
     * what makes a group span exactly the calls between two entries of the conversation.
     */
    private fun block(role: TranscriptRole, text: String, interactive: Boolean = true): String {
        endStreaming()
        closeGroup()
        val id = nextId(role.name.lowercase())
        val body = if (interactive && role == TranscriptRole.AGENT) {
            TranscriptHtml.renderInteractive(text)
        } else {
            TranscriptHtml.Body(TranscriptHtml.render(text))
        }
        post(BlockEvent(id = id, role = role, html = body.html, choices = body.choices))
        if (body.choices.isNotEmpty()) choiceBlocks += id
        if (role == TranscriptRole.USER || role == TranscriptRole.AGENT) {
            sources[id] = text
            lastMessageId = id
        }
        return id
    }

    private fun startStreaming(): String {
        closeGroup()
        val id = nextId("agent")
        streamingId = id
        streamed.setLength(0)
        renderedLength = 0
        post(BlockEvent(id = id, role = TranscriptRole.AGENT, streaming = true))
        lastMessageId = id
        return id
    }

    /**
     * Closes the streaming block so the next chunk starts a new one, giving it the Markdown
     * rendering of everything it streamed.
     */
    private fun endStreaming() {
        streamRenderTimer.stop()
        renderStreaming()
        streamingId = null
        streamed.setLength(0)
        renderedLength = 0
    }

    /**
     * Replaces the body of the streaming block with the Markdown rendering of what it streamed so
     * far; the chunks arriving afterwards are shown as plain text below it until the next one.
     */
    private fun renderStreaming() {
        val id = streamingId ?: return
        if (streamed.length == renderedLength) return
        renderedLength = streamed.length
        val text = streamed.toString()
        if (text.isBlank()) return
        sources[id] = text
        val body = TranscriptHtml.renderInteractive(text)
        if (body.choices.isNotEmpty()) choiceBlocks += id else choiceBlocks -= id
        post(BlockHtmlEvent(id, body.html, body.choices))
    }

    private fun anchorTurnEnd() {
        val block = lastMessageId ?: return
        val target = turnStartId ?: return
        post(TurnEndEvent(block, target))
    }

    private fun openGroup(timed: Boolean): OpenGroup {
        group?.let { return it }
        val opened = OpenGroup(nextId("group"), if (timed) System.currentTimeMillis() else null)
        group = opened
        post(GroupEvent(id = opened.id, timed = timed))
        return opened
    }

    /** Closes the open group, turning its `Working…` title into the time the run took. */
    private fun closeGroup() {
        val open = group ?: return
        group = null
        post(
            GroupEvent(
                id = open.id,
                timed = open.startedAt != null,
                closed = true,
                elapsedMs = open.startedAt?.let { System.currentTimeMillis() - it },
            ),
        )
    }

    private fun nextId(prefix: String): String = "$prefix-${++sequence}"

    // ------------------------------------------------------------------ actions

    /** Everything the document cannot do on its own: the IDE, the clipboard and the agent. */
    private fun onAction(action: TranscriptAction) {
        when (action) {
            ReadyAction -> postTheme()
            is OpenFileAction -> ToolCallPresentation.openFile(project, action.path, action.line)
            is OpenDiffAction -> toolCalls[action.toolCallId]?.diffs?.getOrNull(action.diffIndex)
                ?.let { ToolCallPresentation.openFullDiff(project, it) }

            is OpenUrlAction -> BrowserUtil.browse(action.url)
            is OpenAttachmentAction -> followAttachment(action.key)
            is CopyBlockAction -> copy(sources[action.id])
            is CopyTextAction -> copy(action.text)
            is SubmitChoicesAction -> onSubmitPrompt(action.markdown)
            is PermissionAction -> answerPermission(action)
            is ElicitationAction -> answerElicitation(action)
        }
    }

    /**
     * A selection chip shows the text that was sent (which may have changed in the editor since),
     * a file chip opens the file — the same two behaviours the strip above the prompt editor has.
     */
    private fun followAttachment(key: String) {
        val attachment = shownAttachments[key] ?: return
        if (!PromptAttachmentNavigation.isNavigable(attachment)) return
        if (attachment.isSelection) {
            PromptAttachmentNavigation.showAttachedContent(project, attachment)
        } else {
            PromptAttachmentNavigation.openInEditor(project, attachment)
        }
    }

    private fun answerPermission(action: PermissionAction) {
        val pending = permissions.remove(action.id) ?: return
        val option = pending.options.firstOrNull { it.optionId == action.optionId }
        if (option == null) {
            pending.request.cancel()
            post(PermissionResolvedEvent(action.id, "Cancelled"))
            return
        }
        pending.onSelect(option)
        post(PermissionResolvedEvent(action.id, option.presentableName))
    }

    /**
     * The document checks the form before it sends it, so an `accept` that does not fit the schema
     * is not expected; when it comes anyway the agent is told the user cancelled rather than being
     * handed values that break the schema it asked for.
     */
    private fun answerElicitation(action: ElicitationAction) {
        val pending = elicitations.remove(action.id) ?: return
        val (result, status) = when (action.action) {
            ElicitationResult.ACCEPT -> runCatching { pending.request.form.coerce(action.content ?: JsonObject(emptyMap())) }
                .map { ElicitationResult.accept(it) to "Submitted" }
                .getOrElse {
                    LOG.warn("Dropping an elicitation answer that does not fit the schema: ${it.message}")
                    ElicitationResult.cancel() to "Cancelled"
                }

            ElicitationResult.DECLINE -> ElicitationResult.decline() to "Declined"
            else -> ElicitationResult.cancel() to "Cancelled"
        }
        pending.onAnswer(result)
        post(ElicitationResolvedEvent(action.id, status))
    }

    // ------------------------------------------------------------------ remote answers

    /** What [answerRemotely] made of an action that came from outside the IDE. */
    sealed interface RemoteAnswer {
        /** The card was answered. */
        data object Answered : RemoteAnswer

        /** The card is not waiting any more: answered in the IDE, withdrawn, or never shown. */
        data object AlreadyAnswered : RemoteAnswer

        /** The answer does not fit the card; the card is left waiting. */
        data object Invalid : RemoteAnswer

        /** The choices of a block were sent: [text] is to be sent as a prompt by the caller. */
        data class Prompt(val text: String) : RemoteAnswer
    }

    /**
     * Answers a card with an action that came from outside the IDE (see `SandboxAgentRemoteControl`).
     *
     * Unlike the actions of the bundled document, this is input from elsewhere and is checked as
     * such: an answer that does not fit the card is refused and leaves the card waiting, instead
     * of cancelling the request the way [answerPermission] / [answerElicitation] do for the
     * document. Only the actions that answer the agent are taken; everything that would touch the
     * IDE (files, diffs, the clipboard) is [RemoteAnswer.Invalid].
     */
    fun answerRemotely(action: TranscriptAction): RemoteAnswer = when (action) {
        is PermissionAction -> {
            val pending = permissions[action.id]
            when {
                pending == null -> RemoteAnswer.AlreadyAnswered
                pending.options.none { it.optionId == action.optionId } &&
                    !(pending.options.isEmpty() && action.optionId == CANCEL_OPTION) -> RemoteAnswer.Invalid
                else -> {
                    answerPermission(action)
                    RemoteAnswer.Answered
                }
            }
        }

        is ElicitationAction -> {
            val pending = elicitations[action.id]
            when {
                pending == null -> RemoteAnswer.AlreadyAnswered
                action.action == ElicitationResult.ACCEPT -> {
                    val values = runCatching { pending.request.form.coerce(action.content ?: JsonObject(emptyMap())) }.getOrNull()
                    if (values == null) {
                        RemoteAnswer.Invalid
                    } else {
                        elicitations.remove(action.id)
                        pending.onAnswer(ElicitationResult.accept(values))
                        post(ElicitationResolvedEvent(action.id, "Submitted"))
                        RemoteAnswer.Answered
                    }
                }

                action.action == ElicitationResult.DECLINE || action.action == ElicitationResult.CANCEL -> {
                    answerElicitation(action)
                    RemoteAnswer.Answered
                }

                else -> RemoteAnswer.Invalid
            }
        }

        is SubmitChoicesAction ->
            if (action.id in choiceBlocks && action.markdown.isNotBlank()) RemoteAnswer.Prompt(action.markdown) else RemoteAnswer.Invalid

        else -> RemoteAnswer.Invalid
    }

    /**
     * Shows the markup of the transcript document in a read only editor tab, which is what the
     * `Show Page Source` entry of the internal mode context menu ends in (see [JcefTranscriptView]).
     * The tab is backed by an in memory file: nothing is written to the project.
     */
    private fun showPageSource(html: String) {
        if (html.isEmpty()) return
        val file = LightVirtualFile("transcript-page-source.html", html)
        file.isWritable = false
        FileEditorManager.getInstance(project).openFile(file, true)
    }

    /**
     * Writes to the clipboard and says so in the document: the button the reader pressed lives in
     * the browser, so the only way to confirm the copy is to send the message back.
     */
    private fun copy(text: String?) {
        if (text.isNullOrEmpty()) return
        CopyPasteManager.getInstance().setContents(StringSelection(text))
        view.post(ToastEvent(COPIED_MESSAGE))
    }

    override fun dispose() {
        streamRenderTimer.stop()
        permissions.clear()
        elicitations.clear()
        val gone = subscribers.toList()
        subscribers.clear()
        gone.forEach { it.onClosed() }
    }

    private companion object {
        private val LOG = Logger.getInstance(TranscriptPanel::class.java)

        /** Longest a streamed chunk waits for its Markdown rendering. */
        private const val STREAM_RENDER_MS = 1000

        /** Option id of the `Cancel` button a request without any option of its own gets. */
        private const val CANCEL_OPTION = "__cancel"

        /** Confirmation of every copy button of the transcript (see [copy]). */
        private const val COPIED_MESSAGE = "Copied to clipboard"
    }
}
