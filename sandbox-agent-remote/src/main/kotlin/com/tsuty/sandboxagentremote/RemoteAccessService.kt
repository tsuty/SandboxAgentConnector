package com.tsuty.sandboxagentremote

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.util.messages.Topic

/** What smartphone access is doing; the status bar widget and the dialog show it. */
sealed interface RemoteAccessState {

    /**
     * Nothing listens. [lastStopReason] says why the server stopped on its own the last time, and
     * is kept until the next start (docs/development/REMOTE_COMPANION.md §8).
     */
    data class Stopped(val lastStopReason: String? = null) : RemoteAccessState

    /** The installed Sandbox Agent Connector does not offer the API this plugin needs. */
    data class Unavailable(val reason: String) : RemoteAccessState
}

/**
 * Smartphone access for the whole IDE: one server for every open project (§2 of the design note).
 * It is off until the user starts it, and nothing of it outlives the IDE process.
 */
class RemoteAccessService : Disposable {

    @Volatile
    var state: RemoteAccessState = initialState()
        private set

    private fun initialState(): RemoteAccessState {
        val problem = RemoteApiCompatibility.problem(RemoteApiCompatibility.installedVersion())
            ?: return RemoteAccessState.Stopped()
        // Said once, when the plugin is first used in this IDE session: the widget keeps saying it.
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification("Sandbox Agent Remote cannot run", problem, NotificationType.ERROR)
            .notify(null)
        return RemoteAccessState.Unavailable(problem)
    }

    override fun dispose() = Unit

    /** [state] changed; published on the application message bus. */
    fun interface Listener {
        fun stateChanged()

        companion object {
            @Topic.AppLevel
            val TOPIC: Topic<Listener> = Topic(Listener::class.java, Topic.BroadcastDirection.NONE)
        }
    }

    companion object {
        const val NOTIFICATION_GROUP = "Sandbox Agent Remote"

        fun getInstance(): RemoteAccessService =
            ApplicationManager.getApplication().getService(RemoteAccessService::class.java)
    }
}
