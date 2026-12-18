package com.tsuty.sandboxagentremote

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.util.Consumer
import java.awt.event.MouseEvent
import javax.swing.Icon

/** The phone in the status bar of every project frame: the way into smartphone access. */
class RemoteAccessWidgetFactory : StatusBarWidgetFactory {

    override fun getId(): String = ID

    override fun getDisplayName(): String = "Sandbox Agent Remote"

    override fun createWidget(project: Project): StatusBarWidget = RemoteAccessWidget(project)

    companion object {
        const val ID = "SandboxAgentRemote"
    }
}

/**
 * A phone icon, green while the server runs; a click opens [RemoteAccessDialog]. The state is the
 * same in every frame, since there is one server for the whole IDE.
 */
class RemoteAccessWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.IconPresentation {

    private var statusBar: StatusBar? = null

    override fun ID(): String = RemoteAccessWidgetFactory.ID

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            RemoteAccessService.Listener.TOPIC,
            RemoteAccessService.Listener {
                ApplicationManager.getApplication().invokeLater { this.statusBar?.updateWidget(ID()) }
            },
        )
    }

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun getIcon(): Icon = when (RemoteAccessService.getInstance().state) {
        is RemoteAccessState.Running -> RemoteIcons.PhoneActive
        is RemoteAccessState.Stopped, is RemoteAccessState.Unavailable -> RemoteIcons.Phone
    }

    override fun getTooltipText(): String = when (val state = RemoteAccessService.getInstance().state) {
        is RemoteAccessState.Stopped -> "Smartphone access: off"
        is RemoteAccessState.Running ->
            if (RemoteAccessService.getInstance().pairedDevice() != null) "Smartphone access: on, a phone is paired"
            else "Smartphone access: on, waiting for a phone to pair (${state.authority})"
        is RemoteAccessState.Unavailable -> "Smartphone access is unavailable: ${state.reason}"
    }

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer { RemoteAccessDialog(project).show() }

    override fun dispose() {
        statusBar = null
    }
}

object RemoteIcons {
    /** Off (or unavailable): the color of the other status bar icons. */
    val Phone: Icon = IconLoader.getIcon("/icons/phone.svg", RemoteIcons::class.java)

    /** On: the server listens. */
    val PhoneActive: Icon = IconLoader.getIcon("/icons/phoneActive.svg", RemoteIcons::class.java)
}
