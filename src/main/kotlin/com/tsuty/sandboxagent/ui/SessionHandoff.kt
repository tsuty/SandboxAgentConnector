package com.tsuty.sandboxagent.ui

import com.tsuty.sandboxagent.session.HandoffSource
import com.tsuty.sandboxagent.session.LocalSessionFile

/**
 * Starting a new session from the local record of another one, as the panels of the tool window
 * ask for it; `SandboxAgentTabsPanel` does it, since it takes a tab of its own.
 */
interface SessionHandoff {
    /** Hands over [file] of [sessionId], or its current snapshot when `null`. */
    fun startFromRecord(sessionId: String, file: LocalSessionFile? = null)

    /** Opens the record a session was started from, read only. */
    fun openSource(source: HandoffSource)

    companion object {
        /** Not called a restore or a continuation: the new session only gets the record to read. */
        const val ACTION_TITLE: String = "New Session from This Record"

        private const val LINK_TITLE_LIMIT = 24

        /** The link back to the record; the tooltip has the title in full. */
        fun sourceLinkText(title: String): String {
            val shown = if (title.codePointCount(0, title.length) <= LINK_TITLE_LIMIT) {
                title
            } else {
                title.substring(0, title.offsetByCodePoints(0, LINK_TITLE_LIMIT)).trimEnd() + "…"
            }
            return "From record: $shown"
        }
    }
}
