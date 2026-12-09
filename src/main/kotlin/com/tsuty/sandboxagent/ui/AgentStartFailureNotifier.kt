package com.tsuty.sandboxagent.ui

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.tsuty.sandboxagent.service.SandboxAgentService
import com.tsuty.sandboxagent.settings.AgentCache
import com.tsuty.sandboxagent.settings.SandboxAgentSettingsBridge
import com.tsuty.sandboxagent.settings.SandboxAgentSettingsState

/**
 * Offers the two ways out of an agent that was started but did not come up with a session (see
 * `SandboxAgentEvent.Error.agentStartFailed`), next to the error the transcript already shows:
 *
 * - `Clear Cache and Reconnect` removes the download of the agent from the sandbox and starts it
 *   again (see [AgentCache]): `npx` / `uvx` keep starting a broken install otherwise;
 * - `Revert to <version> and Reconnect`, only once an update was accepted, puts the agent back on
 *   the version it ran before (see [SandboxAgentSettingsState.revertAgent]).
 *
 * Neither is offered for a `binary` agent: nothing was installed for it, and its typed command
 * pins no version. Both act on the tab that failed only; the other tabs keep what they run.
 */
class AgentStartFailureNotifier(private val project: Project) {

    fun offer(service: SandboxAgentService) {
        val entry = service.agent() ?: return
        val agent = entry.agent()
        val canClear = AgentCache.isSupported(agent)
        val previous = agent.reverted()
        if (!canClear && previous == null) return
        val version = entry.version.ifBlank { "unknown" }
        val notification = NotificationGroupManager.getInstance()
            .getNotificationGroup(SandboxTerminal.NOTIFICATION_GROUP)
            .createNotification(
                "${entry.nameOrDefault()} $version did not start",
                "A download that was cut short stays in the cache of the sandbox, and a new version can break. " +
                    "The error is shown in the tab.",
                NotificationType.WARNING,
            )
        if (canClear) {
            notification.addAction(
                NotificationAction.createSimpleExpiring("Clear Cache and Reconnect") { service.clearCacheAndReconnect() },
            )
        }
        if (previous != null) {
            notification.addAction(
                NotificationAction.createSimpleExpiring("Revert to ${previous.version.ifBlank { "the previous version" }} and Reconnect") {
                    revert(service, entry.id, entry.version)
                },
            )
        }
        notification.notify(project)
    }

    /** Reverts, unless the agent was removed or changed meanwhile; the tab reconnects either way. */
    private fun revert(service: SandboxAgentService, agentId: String, failedVersion: String) {
        val settings = SandboxAgentSettingsState.getInstance(project)
        if (settings.agentById(agentId)?.version == failedVersion && settings.revertAgent(agentId) != null) {
            SandboxAgentSettingsBridge.apply(project)
        }
        service.reconnect()
    }
}
