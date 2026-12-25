package com.tsuty.sandboxagent.service

import com.tsuty.sandboxagent.acp.AuthState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuthStatusWatchTest {
    private val watch = AuthStatusWatch()

    @Test
    fun `a signed out agent is told about once`() {
        watch.settle()
        watch.report(AuthState.UNAUTHENTICATED)
        assertTrue(watch.takeWarning())
        watch.report(AuthState.UNAUTHENTICATED)
        assertFalse(watch.takeWarning())
    }

    @Test
    fun `a state reported early waits for the first session`() {
        watch.report(AuthState.UNAUTHENTICATED)
        assertFalse(watch.takeWarning())
        watch.settle()
        assertTrue(watch.takeWarning())
    }

    @Test
    fun `nothing is told for a signed in, an unknown or an unheard of state`() {
        watch.settle()
        listOf(AuthState.AUTHENTICATED, "unknown", "later", null).forEach {
            watch.report(it)
            assertFalse(watch.takeWarning())
        }
    }

    @Test
    fun `an error that asks for the sign-in replaces the warning`() {
        watch.report(AuthState.UNAUTHENTICATED)
        watch.errorShown()
        watch.settle()
        assertFalse(watch.takeWarning())
    }

    @Test
    fun `it is told again after a sign-in, a cleared transcript and a new connection`() {
        watch.settle()
        watch.report(AuthState.UNAUTHENTICATED)
        assertTrue(watch.takeWarning())

        watch.report(AuthState.AUTHENTICATED)
        watch.report(AuthState.UNAUTHENTICATED)
        assertTrue(watch.takeWarning())

        watch.transcriptCleared()
        assertTrue(watch.takeWarning())

        watch.reset()
        watch.report(AuthState.UNAUTHENTICATED)
        assertFalse(watch.takeWarning())
        watch.settle()
        assertTrue(watch.takeWarning())
    }
}
