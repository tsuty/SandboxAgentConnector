package com.tsuty.sandboxagent.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AgentUpdatesTest {

    private val installed = AcpAgent(
        id = "gemini",
        name = "Gemini CLI",
        packageName = "@google/gemini-cli@1.0.0",
        args = listOf("--acp"),
        version = "1.0.0",
        iconUrl = "g.svg",
    )
    private val latest = installed.copy(packageName = "@google/gemini-cli@1.1.0", version = "1.1.0")
    private val entry = AgentEntry.of(installed, iconSvg = "<svg/>")

    @Test
    fun `a newer registry version is offered`() {
        assertEquals(latest, AgentUpdates.available(entry, listOf(AcpAgentRegistry.FALLBACK_AGENT, latest)))
    }

    @Test
    fun `nothing is offered for the version already pinned, nor without the agent or a version`() {
        assertNull(AgentUpdates.available(entry, listOf(installed)))
        assertNull(AgentUpdates.available(entry, AcpAgentRegistry.fallbackAgents()))
        assertNull(AgentUpdates.available(entry, listOf(latest.copy(version = ""))))
    }

    @Test
    fun `a skipped version is not offered, the next one is`() {
        assertNull(AgentUpdates.available(entry, listOf(latest), skippedVersion = "1.1.0"))
        val next = latest.copy(version = "1.2.0")
        assertEquals(next, AgentUpdates.available(entry, listOf(next), skippedVersion = "1.1.0"))
    }

    @Test
    fun `a binary agent is never offered an update, nor one moved to binary`() {
        val binary = AgentEntry.of(installed.copy(launcher = AgentLauncher.BINARY, packageName = "", customCommand = "/opt/gemini"))
        assertNull(AgentUpdates.available(binary, listOf(latest)))
        assertNull(AgentUpdates.available(entry, listOf(latest.copy(launcher = AgentLauncher.BINARY, packageName = ""))))
    }

    @Test
    fun `an update keeps the drawing unless the icon file changed`() {
        val updated = AgentUpdates.updated(entry, latest)
        assertEquals("@google/gemini-cli@1.1.0", updated.packageName)
        assertEquals("1.1.0", updated.version)
        assertEquals("<svg/>", updated.iconSvg)
        assertEquals("", AgentUpdates.updated(entry, latest.copy(iconUrl = "g2.svg")).iconSvg)
    }

    @Test
    fun `an accepted update replaces the enabled agent and forgets its skipped version`() {
        val settings = SandboxAgentSettingsState()
        settings.updateAgents(listOf(AgentEntry.of(AcpAgentRegistry.FALLBACK_AGENT), entry), "claude-acp")
        settings.skippedAgentVersions["gemini"] = "1.0.5"

        settings.replaceAgent(AgentUpdates.updated(entry, latest))

        assertEquals(listOf("claude-acp", "gemini"), settings.enabledAgents().map { it.id })
        assertEquals("1.1.0", settings.agentById("gemini")?.version)
        assertNull(settings.skippedAgentVersions["gemini"])
        assertEquals("claude-acp", settings.defaultAgent().id)
    }

    @Test
    fun `an agent that is not enabled is not added by an update`() {
        val settings = SandboxAgentSettingsState()
        settings.replaceAgent(AgentUpdates.updated(entry, latest))
        assertEquals(listOf("claude-acp"), settings.enabledAgents().map { it.id })
    }

    @Test
    fun `an accepted update keeps the version it replaces, which a revert goes back to`() {
        val updated = AgentUpdates.updated(entry, latest)

        assertEquals("1.1.0", updated.version)
        assertEquals(AgentDistribution("@google/gemini-cli@1.0.0", listOf("--acp"), "1.0.0"), updated.agent().previous)
        val reverted = AgentUpdates.reverted(updated)
        assertEquals(installed, reverted?.agent())
        assertEquals("<svg/>", reverted?.iconSvg)
        assertNull(AgentUpdates.reverted(entry))
    }

    @Test
    fun `taking the same version again keeps what ran before it`() {
        val updated = AgentUpdates.updated(entry, latest)
        assertEquals(updated.agent().previous, AgentUpdates.updated(updated, latest).agent().previous)
    }

    @Test
    fun `a binary agent has nothing to go back to`() {
        val binary = installed.copy(launcher = AgentLauncher.BINARY, customCommand = "/opt/agent")
        val updated = binary.updatedTo(binary.copy(version = "2.0.0"))
        assertNull(updated.previous)
        assertNull(binary.copy(previous = installed.distribution).reverted())
    }
}
