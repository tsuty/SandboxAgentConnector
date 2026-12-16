package com.tsuty.sandboxagent.remote

import com.intellij.openapi.Disposable
import com.tsuty.sandboxagent.ui.transcript.TranscriptAction
import com.tsuty.sandboxagent.ui.transcript.TranscriptPanel

/**
 * What a [RemoteControlSession] acts on: the chats open in the tool windows of the IDE
 * ([ToolWindowRemoteTarget]), or a fake of them in the tests. The session checks and logs; the
 * target only carries out.
 *
 * Every method may be called on any thread.
 */
internal interface RemoteControlTarget {

    fun projects(): List<RemoteProject>

    fun tabs(projectId: String): List<RemoteTab>

    /** Follows the transcript of [tab]; `null` when there is no such tab. */
    fun subscribe(tab: RemoteTabRef, subscriber: TranscriptPanel.Subscriber): Disposable?

    fun sendPrompt(tab: RemoteTabRef, text: String): RemoteResult

    fun cancelTurn(tab: RemoteTabRef): RemoteResult

    /** [action] is one of the actions that answer the agent (see [RemoteControlSession.perform]). */
    fun perform(tab: RemoteTabRef, action: TranscriptAction): RemoteResult
}
