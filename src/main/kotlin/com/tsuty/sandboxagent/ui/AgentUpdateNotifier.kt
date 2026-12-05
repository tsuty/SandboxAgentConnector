package com.tsuty.sandboxagent.ui

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.tsuty.sandboxagent.settings.AcpAgent
import com.tsuty.sandboxagent.settings.AcpAgentRegistry
import com.tsuty.sandboxagent.settings.AgentIcon
import com.tsuty.sandboxagent.settings.AgentUpdates
import com.tsuty.sandboxagent.settings.SandboxAgentSettingsBridge
import com.tsuty.sandboxagent.settings.SandboxAgentSettingsState

/**
 * Tells of a newer version of an agent when a tab of it opens, so the update offered by the
 * settings dialog ([AgentUpdates]) is learnt of without opening the settings.
 *
 * The check never holds the tab up: the registry is read off the EDT (from memory when it was
 * read recently, see [AcpAgentRegistry.load]) while the tab connects, and a newer version is
 * offered in a balloon — `Update` stores it for the agents started from then on, the running ones
 * keep their version; `Skip This Version` stops the offer until the registry ships the next
 * one. A version is offered once per project and IDE session: closing the balloon is a "later"
 * that the next start of the IDE asks again.
 */
class AgentUpdateNotifier(private val project: Project) {

    /** `agentId` → the version offered for it already, so every further tab stays quiet. */
    private val offered = HashMap<String, String>()

    /** Checks the agent of a tab that just opened; [agentId] is the registry id it runs. */
    fun check(agentId: String) {
        val application = ApplicationManager.getApplication()
        application.executeOnPooledThread {
            val registry = AcpAgentRegistry.load()
            application.invokeLater({ offer(agentId, registry) }, project.disposed)
        }
    }

    private fun offer(agentId: String, registry: List<AcpAgent>) {
        val settings = SandboxAgentSettingsState.getInstance(project)
        val entry = settings.agentById(agentId) ?: return
        val latest = AgentUpdates.available(entry, registry, settings.skippedAgentVersions[agentId]) ?: return
        if (offered[agentId] == latest.version) return
        offered[agentId] = latest.version
        val current = entry.version.ifBlank { "unknown" }
        NotificationGroupManager.getInstance()
            .getNotificationGroup(SandboxTerminal.NOTIFICATION_GROUP)
            .createNotification(
                "${entry.nameOrDefault()} ${latest.version} is available",
                "Version $current is started now. An update applies to the agents started from now on; " +
                    "the running ones keep their version.",
                NotificationType.INFORMATION,
            )
            .addAction(NotificationAction.createSimpleExpiring("Update") { update(agentId, entry.version, latest) })
            .addAction(NotificationAction.createSimpleExpiring("Skip This Version") { skip(agentId, latest.version) })
            .notify(project)
    }

    /**
     * Stores [latest], unless the agent was removed or changed meanwhile — in the settings, or by
     * an earlier balloon of the same agent.
     */
    private fun update(agentId: String, offeredFrom: String, latest: AcpAgent) {
        val settings = SandboxAgentSettingsState.getInstance(project)
        val entry = settings.agentById(agentId) ?: return
        if (entry.version != offeredFrom) return
        val updated = AgentUpdates.updated(entry, latest)
        settings.replaceAgent(updated)
        SandboxAgentSettingsBridge.apply(project)
        if (updated.iconSvg.isBlank()) downloadIcon(agentId, updated.iconUrl)
    }

    private fun skip(agentId: String, version: String) {
        SandboxAgentSettingsState.getInstance(project).skippedAgentVersions[agentId] = version
    }

    /** The registry entry now names another drawing: fetched like the settings dialog does it. */
    private fun downloadIcon(agentId: String, url: String) {
        if (url.isBlank()) return
        val application = ApplicationManager.getApplication()
        application.executeOnPooledThread {
            val svg = AgentIcon.download(url) ?: return@executeOnPooledThread
            application.invokeLater({
                val settings = SandboxAgentSettingsState.getInstance(project)
                // The agent was removed, or now names another file, meanwhile: not its drawing.
                if (settings.agentById(agentId)?.iconUrl != url) return@invokeLater
                settings.updateAgentIcon(agentId, url, svg)
                SandboxAgentSettingsBridge.apply(project)
            }, project.disposed)
        }
    }
}
