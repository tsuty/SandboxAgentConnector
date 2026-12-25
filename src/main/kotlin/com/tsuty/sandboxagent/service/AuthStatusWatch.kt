package com.tsuty.sandboxagent.service

import com.tsuty.sandboxagent.acp.AuthState

/**
 * Decides when to say that the agent of a connection is not signed in (`auth/status`): once, until
 * it signed in or the transcript that said so was cleared, and not at all when an error of the
 * agent said it already.
 */
internal class AuthStatusWatch {
    private var state: String? = null
    private var settled = false
    private var told = false

    /** A new connection: nothing is known yet, and nothing is told before [settle]. */
    @Synchronized
    fun reset() {
        state = null
        settled = false
        told = false
    }

    /**
     * The first `session/new` was answered. An agent may report its state before that, and one that
     * is not signed in may refuse the session, which is an error of its own.
     */
    @Synchronized
    fun settle() {
        settled = true
    }

    /** The agent reported [reported]; one that signed in is told about anew should it sign out. */
    @Synchronized
    fun report(reported: String?) {
        state = reported
        if (reported == AuthState.AUTHENTICATED) told = false
    }

    /** An error on screen asks for the sign-in already. */
    @Synchronized
    fun errorShown() {
        told = true
    }

    @Synchronized
    fun transcriptCleared() {
        told = false
    }

    /** `true` when the warning is due now; it then counts as told. */
    @Synchronized
    fun takeWarning(): Boolean {
        if (!settled || told || state != AuthState.UNAUTHENTICATED) return false
        told = true
        return true
    }
}
