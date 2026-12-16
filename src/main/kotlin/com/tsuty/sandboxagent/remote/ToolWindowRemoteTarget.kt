package com.tsuty.sandboxagent.remote

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.tsuty.sandboxagent.service.SandboxAgentService
import com.tsuty.sandboxagent.service.SessionState
import com.tsuty.sandboxagent.ui.SandboxAgentMainPanel
import com.tsuty.sandboxagent.ui.SandboxAgentTab
import com.tsuty.sandboxagent.ui.SandboxAgentTabsPanel
import com.tsuty.sandboxagent.ui.transcript.TranscriptAction
import com.tsuty.sandboxagent.ui.transcript.TranscriptPanel

/**
 * The chats open in the tool windows of the IDE, as a [RemoteControlTarget].
 *
 * Everything is done on the EDT, where the tabs and the transcripts live. The calls wait for it in
 * any modality: a remote user is not in front of a dialog the IDE may be showing, and what is done
 * here (a prompt, an answer, a subscription) never touches the documents of the project.
 */
internal class ToolWindowRemoteTarget : RemoteControlTarget {

    override fun projects(): List<RemoteProject> = onEdt {
        openProjects().map { project ->
            RemoteProject(
                id = project.locationHash,
                name = project.name,
                hasConnectedTab = tabsOf(project).any { it.service.state == SessionState.READY },
            )
        }
    }

    override fun tabs(projectId: String): List<RemoteTab> = onEdt {
        val project = projectOf(projectId) ?: return@onEdt emptyList()
        tabsOf(project).map { tab -> remoteTab(projectId, tab) }
    }

    override fun subscribe(tab: RemoteTabRef, subscriber: TranscriptPanel.Subscriber): Disposable? = onEdt {
        val subscription = find(tab)?.panel?.transcript?.subscribe(subscriber) ?: return@onEdt null
        Disposable { onEdt { Disposer.dispose(subscription) } }
    }

    override fun sendPrompt(tab: RemoteTabRef, text: String): RemoteResult = onEdt {
        find(tab)?.panel?.sendRemotePrompt(text) ?: RemoteResult.TAB_GONE
    }

    override fun cancelTurn(tab: RemoteTabRef): RemoteResult = onEdt {
        find(tab)?.panel?.cancelRemoteTurn() ?: RemoteResult.TAB_GONE
    }

    override fun perform(tab: RemoteTabRef, action: TranscriptAction): RemoteResult = onEdt {
        find(tab)?.panel?.answerRemotely(action) ?: RemoteResult.TAB_GONE
    }

    private fun openProjects(): List<Project> =
        ProjectManager.getInstance().openProjects.filter { !it.isDisposed && !it.isDefault }

    private fun projectOf(id: String): Project? = openProjects().firstOrNull { it.locationHash == id }

    /** The tabs of [project] that have a connection to act on: Read Only tabs never do. */
    private fun tabsOf(project: Project): List<SandboxAgentTab<SandboxAgentService, SandboxAgentMainPanel>> =
        SandboxAgentTabsPanel.find(project)?.remoteTabs().orEmpty()

    private fun find(ref: RemoteTabRef): SandboxAgentTab<SandboxAgentService, SandboxAgentMainPanel>? {
        val project = projectOf(ref.projectId) ?: return null
        return tabsOf(project).firstOrNull { it.id == ref.tabId }
    }

    private fun remoteTab(projectId: String, tab: SandboxAgentTab<SandboxAgentService, SandboxAgentMainPanel>): RemoteTab =
        RemoteTab(
            ref = RemoteTabRef(projectId, tab.id),
            title = tab.service.presentableSessionTitle(),
            agentName = tab.service.agentName(),
            state = when (tab.service.state) {
                SessionState.DISCONNECTED -> RemoteTabState.DISCONNECTED
                SessionState.CONNECTING -> RemoteTabState.CONNECTING
                SessionState.READY -> RemoteTabState.READY
                SessionState.ERROR -> RemoteTabState.ERROR
            },
            turnRunning = tab.service.isTurnRunning,
            awaitingAnswer = tab.panel.transcript.hasPendingAnswers,
        )

    private fun <T> onEdt(action: () -> T): T {
        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread) return action()
        var result: Result<T>? = null
        application.invokeAndWait({ result = runCatching(action) }, ModalityState.any())
        return result!!.getOrThrow()
    }
}
