package com.tsuty.sandboxagent.remote

import com.intellij.ide.plugins.cl.PluginAwareClassLoader
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.messages.Topic
import com.tsuty.sandboxagent.ui.transcript.TranscriptDocument
import com.tsuty.sandboxagent.ui.transcript.TranscriptProtocol
import org.jetbrains.annotations.ApiStatus
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The application service behind [SandboxAgentRemoteControl]: keeps the open sessions, tells the
 * tool windows when that set changes (they show who controls them, see [Listener]) and tells the
 * consumers when the tabs change.
 */
@ApiStatus.Internal
class SandboxAgentRemoteControlImpl internal constructor(
    private val target: RemoteControlTarget,
    /** Runs a task on a thread that is not the EDT, after [delayMs] milliseconds. */
    private val schedule: (delayMs: Long, task: Runnable) -> Unit,
    /** Creates an executor running one task at a time, for the events of one subscription. */
    private val sequentialExecutor: () -> (Runnable) -> Unit,
    private val pluginOf: (RemoteControlConsumer) -> Pair<String, String>,
    private val publish: () -> Unit,
) : SandboxAgentRemoteControl, Disposable {

    /** The instance of the platform, acting on the tool windows of the IDE. */
    constructor() : this(
        target = ToolWindowRemoteTarget(),
        schedule = { delayMs, task ->
            AppExecutorUtil.getAppScheduledExecutorService().schedule(task, delayMs, TimeUnit.MILLISECONDS)
        },
        sequentialExecutor = {
            val executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("Sandbox Agent remote control", 1)
            ({ task: Runnable -> executor.execute(task) })
        },
        pluginOf = { consumer ->
            // The class loader of a plugin knows its plugin; a class of the platform or of a test has none.
            val plugin = (consumer.javaClass.classLoader as? PluginAwareClassLoader)?.pluginDescriptor
            (plugin?.pluginId?.idString ?: "unknown plugin") to (plugin?.name ?: "unknown plugin")
        },
        publish = {
            ApplicationManager.getApplication().messageBus.syncPublisher(Listener.TOPIC).sessionsChanged()
        },
    )

    private val sessions = CopyOnWriteArrayList<RemoteControlSessionImpl>()

    private val tabsChangePending = AtomicBoolean(false)

    override val apiVersion: Int get() = SandboxAgentRemoteControl.API_VERSION

    override fun open(consumer: RemoteControlConsumer, parent: Disposable): RemoteControlSession {
        val (pluginId, pluginName) = pluginOf(consumer)
        val session = RemoteControlSessionImpl(
            target = target,
            consumer = consumer,
            pluginId = pluginId,
            pluginName = pluginName,
            assets = ::assets,
            pumpFactory = { listener, onOverflow ->
                val deliver = sequentialExecutor()
                RemoteEventPump(
                    listener = listener,
                    deliver = deliver,
                    schedule = { task -> schedule(RemoteEventPump.COALESCE_MS, task) },
                    onOverflow = onOverflow,
                )
            },
            onDisposed = { closed ->
                sessions.remove(closed)
                publish()
            },
        )
        check(Disposer.tryRegister(parent, session)) { "The parent of a remote control session is already disposed" }
        sessions += session
        LOG.info("Remote control by $pluginId started (${consumer.displayName})")
        publish()
        return session
    }

    /** Who controls the chats now, as the tool window names them: `<display name> (<plugin name>)`. */
    fun activeControllers(): List<String> =
        sessions.filter { it.isOpen }.map { "${it.consumer.displayName} (${it.pluginName})" }

    /**
     * Tells every consumer that the tabs changed, at most once per [TABS_CHANGED_DELAY_MS]: a turn
     * that starts redraws several things of a tab at once, and one question is enough.
     */
    fun tabsChanged() {
        if (sessions.isEmpty()) return
        if (!tabsChangePending.compareAndSet(false, true)) return
        schedule(TABS_CHANGED_DELAY_MS, Runnable {
            tabsChangePending.set(false)
            sessions.forEach { session ->
                try {
                    session.consumer.onTabsChanged()
                } catch (e: Exception) {
                    LOG.warn("A remote control consumer failed on a change of the tabs", e)
                }
            }
        })
    }

    private fun assets(): RemoteTranscriptAssets {
        val parts = TranscriptDocument.parts()
        return RemoteTranscriptAssets(
            protocolVersion = TranscriptProtocol.VERSION,
            css = parts.css,
            js = parts.js,
            iconSprite = parts.iconSprite,
        )
    }

    override fun dispose() {
        sessions.toList().forEach { Disposer.dispose(it) }
    }

    /** The set of open remote control sessions changed (see [activeControllers]). */
    fun interface Listener {
        fun sessionsChanged()

        companion object {
            @Topic.AppLevel
            val TOPIC: Topic<Listener> = Topic(Listener::class.java, Topic.BroadcastDirection.NONE)
        }
    }

    companion object {
        private val LOG = Logger.getInstance(SandboxAgentRemoteControlImpl::class.java)

        private const val TABS_CHANGED_DELAY_MS = 200L

        /** The running instance, `null` while nobody has used the API: a tab change does not create it. */
        fun getInstanceIfCreated(): SandboxAgentRemoteControlImpl? =
            ApplicationManager.getApplication().getServiceIfCreated(SandboxAgentRemoteControl::class.java)
                as? SandboxAgentRemoteControlImpl
    }
}
