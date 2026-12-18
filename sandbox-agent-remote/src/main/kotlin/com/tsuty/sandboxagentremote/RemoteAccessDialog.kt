package com.tsuty.sandboxagentremote

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import javax.swing.Action
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel

/**
 * Starts and stops smartphone access, pairs a phone and shows the one that is paired
 * (docs/development/REMOTE_COMPANION.md §4). The server itself is not part of this build yet: the
 * dialog shows what starting will do and where it would listen.
 */
class RemoteAccessDialog(project: Project) : DialogWrapper(project, true) {

    private val service = RemoteAccessService.getInstance()

    init {
        title = "Smartphone Access"
        setOKButtonText("Close")
        init()
    }

    override fun createActions(): Array<Action> = arrayOf(okAction)

    override fun createCenterPanel(): JComponent {
        val panel = JPanel()
        panel.layout = BoxLayout(panel, BoxLayout.Y_AXIS)
        panel.border = JBUI.Borders.empty(4)
        when (val state = service.state) {
            is RemoteAccessState.Unavailable -> panel.add(paragraph(state.reason, warning = true))
            is RemoteAccessState.Stopped -> {
                panel.add(paragraph(DESCRIPTION))
                panel.add(paragraph(RISK))
                state.lastStopReason?.let { panel.add(paragraph("Stopped: $it", warning = true)) }
                panel.add(addressRow())
            }
        }
        return panel
    }

    /** The addresses the server may listen on; never every network at once. */
    private fun addressRow(): JComponent {
        val addresses = ListenAddresses.current()
        val row = JPanel(BorderLayout(JBUI.scale(8), 0))
        row.alignmentX = JComponent.LEFT_ALIGNMENT
        row.border = JBUI.Borders.emptyTop(8)
        row.add(JBLabel("Listen on:"), BorderLayout.WEST)
        if (addresses.isEmpty()) {
            row.add(JBLabel("No network address to listen on: connect to a network first."), BorderLayout.CENTER)
            return row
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
        return row
    }

    private fun paragraph(text: String, warning: Boolean = false): JComponent =
        JBLabel("<html><body style='width: ${JBUI.scale(TEXT_WIDTH)}px'>$text</body></html>").apply {
            alignmentX = JComponent.LEFT_ALIGNMENT
            border = JBUI.Borders.emptyBottom(8)
            if (warning) foreground = JBColor.namedColor("Label.warningForeground", UIUtil.getLabelForeground())
        }

    private companion object {
        private const val TEXT_WIDTH = 380

        private const val DESCRIPTION =
            "Lets a smartphone on the same network read the open chats of Sandbox Agent, send prompts, " +
                "stop a turn and answer the permission requests and questions of the agent, from its browser."

        private const val RISK =
            "The connection is not encrypted: anyone on the same network could read it. " +
                "A paired phone can do everything you can do in the tool window, including allowing the agent to change files."
    }
}
