package com.tsuty.sandboxagent.settings

import com.tsuty.sandboxagent.acp.ProbeResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentCacheTest {

    private fun npx(packageName: String) = AcpAgent(id = "a", name = "A", packageName = packageName)

    private fun uvx(packageName: String) = npx(packageName).copy(launcher = AgentLauncher.UVX)

    @Test
    fun `the pinned version is left out of the package name`() {
        assertEquals("@agentclientprotocol/claude-agent-acp", AgentCache.packageBaseName(npx("@agentclientprotocol/claude-agent-acp@0.115.1")))
        assertEquals("@agentclientprotocol/claude-agent-acp", AgentCache.packageBaseName(npx("@agentclientprotocol/claude-agent-acp")))
        assertEquals("cline", AgentCache.packageBaseName(npx("cline@3.0.76")))
        assertEquals("pi-acp", AgentCache.packageBaseName(npx("pi-acp")))
        assertEquals("fast-agent-acp", AgentCache.packageBaseName(uvx("fast-agent-acp==0.10.66")))
        assertEquals("minion-code", AgentCache.packageBaseName(uvx("minion-code@0.1.44")))
        assertEquals("pkg", AgentCache.packageBaseName(uvx("pkg[extra]>=1.0")))
        assertNull(AgentCache.packageBaseName(npx("")))
        assertNull(AgentCache.packageBaseName(npx("@")))
    }

    @Test
    fun `npx removes its install through a fixed script that takes the package as an argument`() {
        val arguments = AgentCache.arguments(npx("@scope/agent@1.0.0"))!!
        assertEquals(listOf("sh", "-c"), arguments.take(2))
        assertEquals(listOf("sh", "@scope/agent"), arguments.takeLast(2))
        assertFalse(arguments[2].contains("@scope/agent"))
    }

    @Test
    fun `uvx cleans the package with uv, and a binary agent has nothing cached`() {
        assertEquals(listOf("uv", "cache", "clean", "fast-agent-acp"), AgentCache.arguments(uvx("fast-agent-acp==0.10.66")))
        val binary = npx("").copy(launcher = AgentLauncher.BINARY, customCommand = "/opt/agent")
        assertNull(AgentCache.arguments(binary))
        assertFalse(AgentCache.isSupported(binary))
        assertTrue(AgentCache.isSupported(npx("cline@3.0.76")))
    }

    @Test
    fun `the result quotes what the sandbox printed`() {
        val done = AgentCache.resultMessage("Claude Agent", "box", ProbeResult(0, listOf("Removed 1 cached install(s)")))
        assertEquals("Cleared the cached download of Claude Agent in sandbox \"box\".\nRemoved 1 cached install(s)", done)
        val failed = AgentCache.resultMessage("Claude Agent", "box", ProbeResult(1, listOf("rm: denied")))
        assertTrue(failed.contains("failed (exit code 1)") && failed.endsWith("rm: denied"))
        assertTrue(AgentCache.resultMessage("A", "box", ProbeResult(null, emptyList())).contains("did not finish"))
    }
}
