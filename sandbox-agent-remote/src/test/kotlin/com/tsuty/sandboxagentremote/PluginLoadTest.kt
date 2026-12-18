package com.tsuty.sandboxagentremote

import com.intellij.testFramework.junit5.TestApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Both plugins loaded into one application, as in an IDE: this plugin finds the remote control API
 * of Sandbox Agent Connector and starts stopped.
 */
@TestApplication
class PluginLoadTest {

    @Test
    fun `the API of Sandbox Agent Connector is found and accepted`() {
        assertEquals(RemoteApiCompatibility.EXPECTED, RemoteApiCompatibility.installedVersion())
        assertIs<RemoteAccessState.Stopped>(RemoteAccessService.getInstance().state)
    }
}
