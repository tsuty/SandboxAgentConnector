package com.tsuty.sandboxagentremote

import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.junit5.TestApplication
import com.tsuty.sandboxagent.remote.SandboxAgentRemoteControlImpl
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Starting and stopping in an application with both plugins loaded. */
@TestApplication
class RemoteAccessServiceTest {

    private val service get() = RemoteAccessService.getInstance()
    /** The loopback under the name its interface has here (`lo`, `lo0`, …), so the network watch finds it. */
    private val loopback = InetAddress.getLoopbackAddress().let { address ->
        ListenAddress(NetworkInterface.getByInetAddress(address)?.name ?: "lo", "loopback", address)
    }

    @AfterTest
    fun tearDown() = onEdt { service.stop() }

    @Test
    fun `start opens the API session and listens, stop ends both`() {
        assertNull(onEdt { service.start(loopback) })
        val running = assertIs<RemoteAccessState.Running>(service.state)
        val controllers = SandboxAgentRemoteControlImpl.getInstanceIfCreated()?.activeControllers().orEmpty()
        assertTrue(controllers.single().startsWith("Smartphone on the same LAN"), "the tool windows say so")
        val port = running.authority.substringAfterLast(':').toInt()
        assertEquals(200, status(running.authority, port))

        val (url, expiresAt) = assertNotNull(service.newPairingUrl())
        assertTrue(url.startsWith("http://${running.authority}/pair#"))
        assertTrue(expiresAt > System.currentTimeMillis())
        assertNull(service.pairedDevice())

        onEdt { service.stop() }
        assertEquals(RemoteAccessState.Stopped(), service.state)
        assertTrue(SandboxAgentRemoteControlImpl.getInstanceIfCreated()?.activeControllers().orEmpty().isEmpty())
        assertNull(service.newPairingUrl())
        assertTrue(runCatching { Socket(InetAddress.getLoopbackAddress(), port).close() }.isFailure, "nothing listens")
    }

    @Test
    fun `a reason to stop is kept until the next start`() {
        onEdt { service.start(loopback) }
        onEdt { service.stop("The network changed.") }
        assertEquals(RemoteAccessState.Stopped("The network changed."), service.state)
        onEdt { service.start(loopback) }
        assertIs<RemoteAccessState.Running>(service.state)
    }

    private fun status(authority: String, port: Int): Int =
        Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
            socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: $authority\r\nConnection: close\r\n\r\n".toByteArray())
            socket.getInputStream().bufferedReader().readLine().split(' ')[1].toInt()
        }

    private fun <T> onEdt(action: () -> T): T {
        var result: Result<T>? = null
        ApplicationManager.getApplication().invokeAndWait { result = runCatching(action) }
        return result!!.getOrThrow()
    }
}
