package com.tsuty.sandboxagent.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.Messages
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindIntValue
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows
import com.tsuty.sandboxagent.acp.ProbeResult
import com.tsuty.sandboxagent.acp.SandboxProcessManager
import com.tsuty.sandboxagent.acp.SandboxVariables
import javax.swing.DefaultComboBoxModel

/** `Settings > Tools > Sandbox Agent Connector`. */
class SandboxAgentSettingsConfigurable(private val project: Project) : BoundConfigurable("Sandbox Agent Connector") {
    private val settings get() = SandboxAgentSettingsState.getInstance(project)

    private val sandboxTypeCombo = ComboBox(DefaultComboBoxModel(SandboxTypes.ALL.toTypedArray())).apply {
        renderer = SimpleListCellRenderer.create("") { it.label }
    }

    private val sandboxNameField = JBTextField().apply {
        emptyText.text = project.name
    }

    private val loginShellCombo = ComboBox(DefaultComboBoxModel(LoginShells.ALL.toTypedArray())).apply {
        renderer = SimpleListCellRenderer.create("") { it.label }
    }

    // The command line these settings produce is deliberately not shown: it carries nothing the
    // user has to act on and can grow long (an agent may need environment variables of its own).
    // What was actually started is written to the IDE log instead (see `SandboxProcessManager`).
    // The one exception is an agent shipped as a pre-built binary, whose command is typed here
    // because nothing else can know it (see `AgentSelector`).
    private val agentList = AgentListPanel().apply { onClearCache = ::clearAgentCache }

    // Every section shares the grid of the panel (`groupRowsRange` instead of `group`), which is
    // what keeps the label column — and with it the left edge of every drop down, field and
    // spinner — the same one from the first section to the last.
    override fun createPanel(): DialogPanel = panel {
        groupRowsRange("Sandbox") {
            row("Sandbox type:") {
                cell(sandboxTypeCombo)
                    .onReset { sandboxTypeCombo.selectedItem = SandboxTypes.byId(settings.sandboxTypeId) }
                    .onIsModified { selectedSandboxType().id != settings.sandboxTypeId }
                    .onApply { settings.sandboxTypeId = selectedSandboxType().id }
            }
            row {
                comment(
                    "The sandbox is attached to with <code>exec -i</code>, which every listed CLI spells the " +
                        "same way; the plugin never starts or stops the sandbox itself.",
                )
            }
            row("Sandbox name:") {
                cell(sandboxNameField)
                    .align(AlignX.FILL)
                    .onReset { sandboxNameField.text = settings.sandboxName }
                    .onIsModified { sandboxNameField.text.trim() != settings.sandboxName }
                    .onApply { settings.sandboxName = sandboxNameField.text.trim() }
            }
            row {
                comment("Name of the running sandbox. Empty uses the project name (<code>${project.name}</code>).")
            }
            row("Login shell:") {
                cell(loginShellCombo)
                    .onReset { loginShellCombo.selectedItem = LoginShells.byId(settings.loginShellId) }
                    .onIsModified { selectedLoginShell().id != settings.loginShellId }
                    .onApply { settings.loginShellId = selectedLoginShell().id }
            }
            row {
                comment(
                    "Shell started by <b>Open Sandbox Terminal</b> in the options menu of the tool window, " +
                        "which runs <code>exec -i -t</code> with it instead of the agent.",
                )
            }
            row("ACP Agents:") {
                cell(agentList)
                    .align(AlignX.FILL)
                    .validationRequestor { agentList.onValidationChanged = it }
                    .onReset {
                        agentList.reset(settings)
                        loadAgentRegistry()
                    }
                    .onIsModified { agentList.isModified(settings) }
                    // A binary agent is started with a typed command, and a command that cannot
                    // work is refused here rather than at the sandbox (see `AgentCommandValidator`).
                    .validationOnApply { agentList.commandError()?.let { error(it) } }
                    .onApply {
                        agentList.apply(settings)
                        downloadMissingIcons(null)
                    }
            }
            row {
                comment(
                    "Every agent of the list can be started in a tab of its own, in the same sandbox: <b>+</b> " +
                        "of the tool window opens a tab with the checked one, and its arrow lists all of them. " +
                        "Sessions of an agent that is removed stay readable in the IDE, but only as Read Only tabs.",
                )
            }
            row {
                comment(
                    "<b>Color</b> paints the selected agent on its tabs and on the <b>Agent</b> header of the " +
                        "transcript, one for every theme. Only what the drawing of the agent leaves uncolored takes " +
                        "it; the colors of a brand icon are kept. Without a color the agent is drawn as before. " +
                        "The color of a removed agent is kept for when it is added again.",
                )
            }
            row {
                comment(
                    "Agents are read from the <a href='$ACP_REGISTRY_URL'>ACP registry</a>. One runnable with a " +
                        "single <code>npx</code> / <code>uvx</code> command needs nothing else: the command is " +
                        "built from the registry entry, which pins the version of the agent, so a newer one is " +
                        "offered as an update instead of being taken silently.",
                )
            }
            row {
                comment(
                    "An agent shipped as a pre-built <code>binary</code> is started with the command entered " +
                        "below the list: the plugin never installs anything into the sandbox, so the " +
                        "executable has to be there already and only its path says where. It is started as an " +
                        "argument list and not through a shell, so pipes, redirections and variables are refused " +
                        "— they would reach the agent as literal text. No update is offered for it either, the " +
                        "command being the one the user owns.",
                )
            }
            row {
                comment(
                    "Credentials and any other environment the agent needs (<code>ANTHROPIC_API_KEY</code> and " +
                        "the like) have to be set inside the sandbox beforehand: the plugin passes no environment " +
                        "into it. The registry entries that name environment variables of their own show them " +
                        "below the list.",
                )
            }
            row("Agent startup idle timeout (s):") {
                spinner(
                    SandboxAgentSettingsState.MIN_INITIALIZE_IDLE_TIMEOUT_SECONDS..
                        SandboxAgentSettingsState.MAX_INITIALIZE_IDLE_TIMEOUT_SECONDS,
                    step = 10,
                ).bindIntValue(settings::initializeIdleTimeoutSeconds)
            }
            row {
                comment(
                    "Not a deadline: attaching is only given up when the agent produced no output at all " +
                        "for that long. A first run downloads the agent with <code>npx</code>, which reports " +
                        "its progress next to the connection status, and that progress keeps the wait alive.",
                )
            }
        }

        groupRowsRange("ACP Session") {
            row("Sandbox workspace path (CWD):") {
                textField().bindText(settings::sandboxWorkspacePath).align(AlignX.FILL)
            }
            row {
                comment("Sent as the ACP <code>cwd</code> of <code>session/new</code>, e.g. /workspace. Empty uses the local project root.")
            }
            row("System prompt (appended):") {
                textArea()
                    .rows(SYSTEM_PROMPT_ROWS)
                    .align(AlignX.FILL)
                    .bindText(settings::systemPrompt)
            }
            row {
                comment(
                    "Added to the instructions of the agent for every new session of this project, whichever " +
                        "agent runs it. It is sent as the ACP <code>systemPrompt</code> in the <code>append</code> " +
                        "mode, so the agent's own instructions are kept; an agent that does not take one is " +
                        "started without, and the transcript says so. A session keeps the text it was created " +
                        "with: a change applies to the sessions started afterwards.",
                )
            }
        }

        groupRowsRange("Workspace") {
            row {
                checkBox("Make the workspace read-only in the IDE while a turn is running")
                    .bindSelected(settings::lockEditorsDuringTurn)
            }
            row {
                comment(
                    "Prevents a local edit from racing the agent. Only the IDE is locked: the sandbox keeps " +
                        "writing to the files, and the changes are refreshed into the IDE when the turn ends.",
                )
            }
        }

        groupRowsRange("Context Attach") {
            row {
                checkBox("Auto-attach context (active file or selection)").bindSelected(settings::autoAttachContext)
            }
            row {
                checkBox("Send attached files as links").bindSelected(settings::attachFilesAsLinks)
            }
            row {
                comment(
                    "The agent reads a linked file inside the sandbox, so the IDE sends no file contents. Turn it " +
                        "off when the sandbox does not see the files of the IDE (a clone of the workspace, a path " +
                        "that is not mounted): the contents are sent instead. A selection is always sent with its contents.",
                )
            }
        }

        groupRowsRange("Appearance") {
            row("Transcript font size:") {
                spinner(
                    SandboxAgentSettingsState.MIN_TRANSCRIPT_FONT_SIZE..SandboxAgentSettingsState.MAX_TRANSCRIPT_FONT_SIZE,
                ).bindIntValue(settings::transcriptFontSize)
            }
            row {
                comment(
                    "Base size of the transcript, in pixels. Every other size is derived from it: code blocks " +
                        "read at the same size, and the quiet rows (timestamps, tool calls) one step smaller.",
                )
            }
        }
    }

    override fun apply() {
        super.apply()
        SandboxAgentSettingsBridge.apply(project)
    }

    /**
     * Removes the download of [agent] from the sandbox of the stored settings, after asking: the
     * tabs running it keep running what they started from, and should be reopened.
     */
    private fun clearAgentCache(agent: AcpAgent) {
        val command = AgentCache.arguments(agent) ?: return
        val config = settings.toSandboxConfig(agent)
        val manager = SandboxProcessManager(
            config,
            SandboxVariables(project.name, project.basePath.orEmpty(), config.agentCommand),
        )
        val sandboxName = manager.sandboxName
        val answer = Messages.showOkCancelDialog(
            agentList,
            "Remove the cached download of ${agent.name} from sandbox \"$sandboxName\"? It is installed again " +
                "when the agent starts next. Tabs running it now keep running and should be reopened.",
            "Clear Agent Cache",
            "Clear Cache",
            Messages.getCancelButton(),
            Messages.getQuestionIcon(),
        )
        if (answer != Messages.OK) return
        var result = ProbeResult(exitCode = null, output = emptyList())
        ProgressManager.getInstance().runProcessWithProgressSynchronously(
            { result = manager.run(command, AgentCache.TIMEOUT_SECONDS) },
            "Clearing the Cached Download of ${agent.name}",
            false,
            project,
            agentList,
        )
        val message = AgentCache.resultMessage(agent.name, sandboxName, result)
        if (result.succeeded) {
            Messages.showInfoMessage(agentList, message, "Clear Agent Cache")
        } else {
            Messages.showErrorDialog(agentList, message, "Clear Agent Cache")
        }
    }

    private companion object {
        /** Height of the system prompt field, in lines; it scrolls beyond. */
        const val SYSTEM_PROMPT_ROWS = 5
    }

    private fun selectedSandboxType(): SandboxType =
        sandboxTypeCombo.selectedItem as? SandboxType ?: SandboxTypes.DEFAULT

    private fun selectedLoginShell(): LoginShell =
        loginShellCombo.selectedItem as? LoginShell ?: LoginShells.DEFAULT

    /** The registry is fetched off the EDT; the list is refilled once it answers. */
    private fun loadAgentRegistry() {
        val application = ApplicationManager.getApplication()
        application.executeOnPooledThread {
            val agents = AcpAgentRegistry.load()
            application.invokeLater({ if (!project.isDisposed) agentList.setRegistry(agents) }, ModalityState.any())
            // Fills in the drawings of the persisted agents, which an installation from before
            // there was one does not have yet — and which is not a modification of the settings,
            // so nothing here waits for an `Apply` that has no reason to happen.
            onEdt { downloadMissingIcons(agents) }
        }
    }

    /**
     * Downloads the drawing of every enabled agent that has none for its icon file (see
     * [AgentIcon]). [registry] lends the file to an agent stored before the file was kept;
     * `null` downloads only what the stored agents name themselves. Runs on the EDT, downloads
     * off it, and nothing the dialog shows is touched, so this cannot fight the user.
     */
    private fun downloadMissingIcons(registry: List<AcpAgent>?) {
        settings.enabledAgents().forEach { entry ->
            val url = entry.iconUrl.ifBlank { registry?.firstOrNull { it.id == entry.id }?.iconUrl.orEmpty() }
            if (url.isBlank() || (url == entry.iconUrl && entry.iconSvg.isNotBlank())) return@forEach
            ApplicationManager.getApplication().executeOnPooledThread {
                val svg = AgentIcon.download(url) ?: return@executeOnPooledThread
                onEdt {
                    // The agent was removed, or now names another file, meanwhile: not its drawing.
                    val current = settings.agentById(entry.id) ?: return@onEdt
                    if (current.iconUrl.isNotBlank() && current.iconUrl != url) return@onEdt
                    settings.updateAgentIcon(entry.id, url, svg)
                    SandboxAgentSettingsBridge.apply(project)
                }
            }
        }
    }

    private fun onEdt(action: () -> Unit) {
        ApplicationManager.getApplication().invokeLater(
            { if (!project.isDisposed) action() },
            ModalityState.any(),
        )
    }
}
