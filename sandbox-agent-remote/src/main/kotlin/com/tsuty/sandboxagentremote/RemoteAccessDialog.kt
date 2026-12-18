package com.tsuty.sandboxagentremote

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.text.DateFormat
import java.util.Date
import javax.swing.Action
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.ImageIcon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.Timer

/**
 * Starts and stops smartphone access, pairs a phone and shows the one that is paired
 * (docs/development/REMOTE_COMPANION.md §4). Its content follows the state of
 * [RemoteAccessService], whoever changes it.
 */
class RemoteAccessDialog(project: Project) : DialogWrapper(project, true) {

    private val service = RemoteAccessService.getInstance()
    private val content = JPanel(BorderLayout())

    /** Why the last `Start` failed, until the next one. */
    private var startError: String? = null

    /** The pairing address on display and when it expires. */
    private var pairingUrl: Pair<String, Long>? = null

    /** Turns the QR code into "expired" when its token runs out. */
    private val expiry = Timer(1000) {
        val expiresAt = pairingUrl?.second
        if (expiresAt != null && System.currentTimeMillis() >= expiresAt) render()
    }

    init {
        title = "Smartphone Access"
        setOKButtonText("Close")
        init()
        ApplicationManager.getApplication().messageBus.connect(disposable).subscribe(
            RemoteAccessService.Listener.TOPIC,
            RemoteAccessService.Listener {
                ApplicationManager.getApplication().invokeLater({ if (!isDisposed) render() }, ModalityState.any())
            },
        )
        // Opening the dialog shows a fresh code (§5).
        pairingUrl = service.newPairingUrl()
        render()
        expiry.start()
        Disposer.register(disposable) { expiry.stop() }
    }

    override fun createActions(): Array<Action> = arrayOf(okAction)

    override fun createCenterPanel(): JComponent = content

    private fun render() {
        val panel = JPanel()
        panel.layout = BoxLayout(panel, BoxLayout.Y_AXIS)
        panel.border = JBUI.Borders.empty(4)
        when (val state = service.state) {
            is RemoteAccessState.Unavailable -> panel.add(paragraph(state.reason, warning = true))
            is RemoteAccessState.Stopped -> stopped(panel, state)
            is RemoteAccessState.Running -> running(panel, state)
        }
        content.removeAll()
        content.add(panel, BorderLayout.CENTER)
        content.revalidate()
        content.repaint()
        if (window?.isShowing == true) pack()
    }

    private fun stopped(panel: JPanel, state: RemoteAccessState.Stopped) {
        panel.add(paragraph(DESCRIPTION))
        panel.add(paragraph(RISK))
        state.lastStopReason?.let { panel.add(paragraph("Stopped: ${escape(it)}", warning = true)) }
        startError?.let { panel.add(paragraph(escape(it), warning = true)) }
        val addresses = ListenAddresses.current()
        val row = JPanel(BorderLayout(JBUI.scale(8), 0))
        row.alignmentX = JComponent.LEFT_ALIGNMENT
        row.add(JBLabel("Listen on:"), BorderLayout.WEST)
        if (addresses.isEmpty()) {
            row.add(JBLabel("No network address to listen on: connect to a network first."), BorderLayout.CENTER)
            panel.add(row)
            return
        }
        val combo = ComboBox(addresses.toTypedArray())
        combo.renderer = object : ColoredListCellRenderer<ListenAddress>() {
            override fun customizeCellRenderer(
                list: JList<out ListenAddress>,
                value: ListenAddress?,
                index: Int,
                selected: Boolean,
                hasFocus: Boolean,
            ) {
                append(value?.label ?: "")
            }
        }
        row.add(combo, BorderLayout.CENTER)
        panel.add(row)
        panel.add(buttons(button("Start") {
            val address = combo.selectedItem as? ListenAddress ?: return@button
            startError = service.start(address)
            pairingUrl = service.newPairingUrl()
            render()
        }))
    }

    private fun running(panel: JPanel, state: RemoteAccessState.Running) {
        panel.add(paragraph("Listening on <b>http://${escape(state.authority)}</b>"))
        val device = service.pairedDevice()
        if (device != null) {
            pairingUrl = null
            val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(device.pairedAt))
            panel.add(paragraph(
                "Paired: ${escape(device.userAgent.ifBlank { "(no User-Agent)" })}<br>" +
                    "Address: ${escape(device.address)}, since $time",
            ))
            panel.add(buttons(
                button("Revoke") {
                    service.revoke()
                    pairingUrl = service.newPairingUrl()
                    render()
                },
                stopButton(),
            ))
            return
        }
        val url = pairingUrl
        if (url == null || System.currentTimeMillis() >= url.second) {
            panel.add(paragraph("The pairing code expired.", warning = true))
        } else {
            val code = JBLabel(ImageIcon(QrCodeImage.of(url.first, JBUI.scale(QR_MODULE))))
            code.alignmentX = JComponent.LEFT_ALIGNMENT
            panel.add(code)
            val until = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(url.second))
            panel.add(paragraph(
                "Scan the code with the phone's camera, then allow the phone here. " +
                    "Valid once, until $until.",
            ))
        }
        panel.add(buttons(
            button("Regenerate") {
                pairingUrl = service.newPairingUrl()
                render()
            },
            stopButton(),
        ))
    }

    private fun stopButton() = button("Stop") {
        service.stop()
        pairingUrl = null
        render()
    }

    private fun button(text: String, action: () -> Unit) = JButton(text).apply { addActionListener { action() } }

    private fun buttons(vararg buttons: JButton): JComponent =
        JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            alignmentX = JComponent.LEFT_ALIGNMENT
            border = JBUI.Borders.emptyTop(8)
            buttons.forEachIndexed { index, button ->
                if (index > 0) add(Box.createHorizontalStrut(JBUI.scale(8)))
                add(button)
            }
        }

    private fun paragraph(html: String, warning: Boolean = false): JComponent =
        JBLabel("<html><body style='width: ${JBUI.scale(TEXT_WIDTH)}px'>$html</body></html>").apply {
            alignmentX = JComponent.LEFT_ALIGNMENT
            border = JBUI.Borders.emptyBottom(8)
            if (warning) foreground = JBColor.namedColor("Label.warningForeground", UIUtil.getLabelForeground())
        }

    private fun escape(text: String) = StringUtil.escapeXmlEntities(text)

    private companion object {
        private const val TEXT_WIDTH = 380
        private const val QR_MODULE = 4

        private const val DESCRIPTION =
            "Lets a smartphone on the same network read the open chats of Sandbox Agent, send prompts, " +
                "stop a turn and answer the permission requests and questions of the agent, from its browser."

        private const val RISK =
            "The connection is not encrypted: anyone on the same network could read it. " +
                "A paired phone can do everything you can do in the tool window, including allowing the agent to change files."
    }
}
