package com.tsuty.sandboxagentremote

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Disposer
import com.intellij.util.messages.Topic
import com.tsuty.sandboxagent.remote.RemoteControlConsumer
import com.tsuty.sandboxagent.remote.SandboxAgentRemoteControl
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** What smartphone access is doing; the status bar widget and the dialog show it. */
sealed interface RemoteAccessState {

    /**
     * Nothing listens. [lastStopReason] says why the server stopped on its own the last time, and
     * is kept until the next start (docs/development/REMOTE_COMPANION.md §8).
     */
    data class Stopped(val lastStopReason: String? = null) : RemoteAccessState

    /** The server listens on [address]; [authority] is `<address>:<port>`. */
    data class Running(val address: ListenAddress, val authority: String) : RemoteAccessState

    /** The installed Sandbox Agent Connector does not offer the API this plugin needs. */
    data class Unavailable(val reason: String) : RemoteAccessState
}

/**
 * Smartphone access for the whole IDE: one server for every open project (§2 of the design note).
 * It is off until the user starts it, and nothing of it outlives the IDE process: the pairing
 * token and the session cookie live in memory and are forgotten when the server stops.
 */
class RemoteAccessService : Disposable {

    @Volatile
    var state: RemoteAccessState = initialState()
        private set

    /** What one start of the server holds; disposed as a whole when it stops. */
    private class Run(val disposable: Disposable, val server: RemoteServer, val pairing: Pairing)

    @Volatile
    private var run: Run? = null

    /** The approval dialog on screen, so stopping can close it. */
    @Volatile
    private var approval: PairingApprovalDialog? = null

    private fun initialState(): RemoteAccessState {
        val problem = RemoteApiCompatibility.problem(RemoteApiCompatibility.installedVersion())
            ?: return RemoteAccessState.Stopped()
        // Said once, when the plugin is first used in this IDE session: the widget keeps saying it.
        notify("Sandbox Agent Remote cannot run", problem, NotificationType.ERROR)
        return RemoteAccessState.Unavailable(problem)
    }

    /**
     * Starts listening on [address] and opens the Remote Control API session, which the tool
     * windows show while it lasts. Returns why it could not start, or `null`. Call on the EDT.
     */
    fun start(address: ListenAddress): String? {
        ApplicationManager.getApplication().assertIsDispatchThread()
        if (state !is RemoteAccessState.Stopped) return null
        val disposable = Disposer.newDisposable("Sandbox Agent Remote server")
        Disposer.register(this, disposable)
        try {
            val pairing = Pairing()
            // The API session is opened before the server exists (the server needs it), so a notice
            // of changed tabs arriving in between finds no server yet and is dropped: nobody listens.
            var built: RemoteServer? = null
            val consumer = object : RemoteControlConsumer {
                override val displayName = "Smartphone on the same LAN"
                override fun onTabsChanged() {
                    built?.tabsChanged()
                }
            }
            val session = SandboxAgentRemoteControl.getInstance().open(consumer, disposable)
            // Stops on its own (§8). The reason is acted on on the EDT, and only while this very
            // run lasts: a stop and a new start in between are left alone.
            val autoStop = AutoStop(
                readNetwork = { NetworkWatch.read(address) },
                onStop = { reason ->
                    ApplicationManager.getApplication().invokeLater(
                        { if (run?.disposable === disposable) stop(reason) },
                        ModalityState.any(),
                    )
                },
            )
            Disposer.register(disposable, autoStop)
            val server = RemoteServer(
                address = address,
                api = session,
                pairing = pairing,
                approver = ::askUser,
                onActivity = autoStop::activity,
                onPaired = { publish() },
            )
            built = server
            Disposer.register(disposable, server)
            run = Run(disposable, server, pairing)
            autoStop.start()
            state = RemoteAccessState.Running(address, server.authority)
            LOG.info("Smartphone access started on ${server.authority}")
            publish()
            return null
        } catch (e: IOException) {
            Disposer.dispose(disposable)
            LOG.info("Smartphone access could not start on ${address.urlHost}: ${e.message}")
            return "Cannot listen on ${address.address.hostAddress}: ${e.message}"
        }
    }

    /**
     * Stops the server, closes every stream and the API session, and forgets the pairing. A
     * [reason] means it stopped on its own: the user is told, and the dialog keeps it.
     */
    fun stop(reason: String? = null) {
        val current = run ?: return
        run = null
        approval?.let { dialog -> ApplicationManager.getApplication().invokeLater({ dialog.close(DialogWrapper.CANCEL_EXIT_CODE) }, ModalityState.any()) }
        Disposer.dispose(current.disposable)
        state = RemoteAccessState.Stopped(reason)
        LOG.info("Smartphone access stopped" + (reason?.let { ": $it" } ?: ""))
        if (reason != null) notify("Smartphone access stopped", reason, NotificationType.WARNING)
        publish()
    }

    /** A fresh pairing token while no device is paired; the URL for the QR code and its expiry. */
    fun newPairingUrl(): Pair<String, Long>? {
        val current = run ?: return null
        if (current.pairing.device != null) return null
        val token = current.pairing.newToken()
        return current.server.pairingUrl(token.value) to token.expiresAt
    }

    /** The paired device, while the server runs and one is paired. */
    fun pairedDevice(): PairedDevice? = run?.pairing?.device

    /** Disconnects the paired device (§5): its session and streams end. */
    fun revoke() {
        val current = run ?: return
        current.pairing.revoke()
        current.server.disconnectStreams()
        publish()
    }

    override fun dispose() = stop()

    /** Asks at the IDE whether [device] may pair (§4); blocks the request until answered or [deadline]. */
    private fun askUser(device: PairedDevice, deadline: Long): Boolean {
        val answer = CompletableFuture<Boolean>()
        ApplicationManager.getApplication().invokeLater({
            if (run == null || answer.isDone) {
                answer.complete(false)
                return@invokeLater
            }
            val dialog = PairingApprovalDialog(device)
            approval = dialog
            try {
                answer.complete(dialog.showAndGet())
            } finally {
                approval = null
            }
        }, ModalityState.any())
        return try {
            answer.get((deadline - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            // Not answered in time, or the server stopped: a refusal. The dialog goes away.
            answer.complete(false)
            approval?.let { dialog ->
                ApplicationManager.getApplication().invokeLater({ dialog.close(DialogWrapper.CANCEL_EXIT_CODE) }, ModalityState.any())
            }
            false
        }
    }

    private fun publish() {
        ApplicationManager.getApplication().messageBus.syncPublisher(Listener.TOPIC).stateChanged()
    }

    private fun notify(title: String, content: String, type: NotificationType) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(title, content, type)
            .notify(null)
    }

    /** [state] (or the paired device) changed; published on the application message bus. */
    fun interface Listener {
        fun stateChanged()

        companion object {
            @Topic.AppLevel
            val TOPIC: Topic<Listener> = Topic(Listener::class.java, Topic.BroadcastDirection.NONE)
        }
    }

    companion object {
        private val LOG = logger<RemoteAccessService>()

        const val NOTIFICATION_GROUP = "Sandbox Agent Remote"

        fun getInstance(): RemoteAccessService =
            ApplicationManager.getApplication().getService(RemoteAccessService::class.java)
    }
}
