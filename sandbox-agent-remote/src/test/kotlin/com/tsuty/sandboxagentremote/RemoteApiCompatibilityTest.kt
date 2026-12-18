package com.tsuty.sandboxagentremote

import com.tsuty.sandboxagent.remote.SandboxAgentRemoteControl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whether the installed Sandbox Agent Connector offers the API this plugin was built against. */
class RemoteApiCompatibilityTest {

    @Test
    fun `the plugin is built against the API of the same commit`() {
        assertEquals(SandboxAgentRemoteControl.API_VERSION, RemoteApiCompatibility.EXPECTED)
    }

    @Test
    fun `only the expected version is accepted`() {
        assertNull(RemoteApiCompatibility.problem(RemoteApiCompatibility.EXPECTED))

        val newer = assertNotNull(RemoteApiCompatibility.problem(RemoteApiCompatibility.EXPECTED + 1))
        assertTrue(newer.contains("offers version ${RemoteApiCompatibility.EXPECTED + 1}"), newer)

        val missing = assertNotNull(RemoteApiCompatibility.problem(null))
        assertTrue(missing.contains("has no remote control API"), missing)
    }
}
