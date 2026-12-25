package com.tsuty.sandboxagent.ui

import com.intellij.openapi.util.text.HtmlBuilder
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.JBUI
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.Font
import java.awt.Insets
import java.awt.LayoutManager
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer

/**
 * The mark behind the title of a session this plugin did not create (see `SessionSnapshot.origin`).
 * Where a session is stored is another matter, told by the icon in front of the title.
 */
internal object ExternalSessionMark {
    const val TOOLTIP: String = "Created outside this plugin"

    fun label(): JLabel = JLabel(SandboxAgentIcons.ExternalSession).apply {
        border = JBUI.Borders.emptyLeft(4)
        accessibleContext.accessibleName = TOOLTIP
    }

    /** The session id, and for an [external] session what its mark means. */
    fun tooltip(sessionId: String, external: Boolean): String =
        if (!external) sessionId else HtmlBuilder().append(sessionId).br().append(TOOLTIP).wrapWith("html").toString()
}

/**
 * Lays a row out from the left: the title, its mark and, optionally, details. The title gives way
 * first, down to half of the row, and the details are cut after that; the mark is always in sight.
 */
internal class MarkedTitleLayout : LayoutManager {
    override fun addLayoutComponent(name: String?, component: Component?) = Unit

    override fun removeLayoutComponent(component: Component?) = Unit

    override fun preferredLayoutSize(parent: Container): Dimension {
        val sizes = parent.components.filter { it.isVisible }.map { it.preferredSize }
        val insets = parent.insets
        return Dimension(
            sizes.sumOf { it.width } + insets.left + insets.right,
            (sizes.maxOfOrNull { it.height } ?: 0) + insets.top + insets.bottom,
        )
    }

    override fun minimumLayoutSize(parent: Container): Dimension = Dimension(0, preferredLayoutSize(parent).height)

    override fun layoutContainer(parent: Container) {
        val insets = parent.insets
        val available = (parent.width - insets.left - insets.right).coerceAtLeast(0)
        val height = (parent.height - insets.top - insets.bottom).coerceAtLeast(0)
        val (title, mark) = parent.components
        val details = parent.components.getOrNull(2)
        val markWidth = if (mark.isVisible) mark.preferredSize.width else 0
        val room = (available - markWidth).coerceAtLeast(0)
        val titleWidth = minOf(title.preferredSize.width, maxOf(room - (details?.preferredSize?.width ?: 0), minOf(room, available / 2)))
        title.setBounds(insets.left, insets.top, titleWidth, height)
        mark.setBounds(insets.left + titleWidth, insets.top, markWidth, height)
        details?.setBounds(insets.left + titleWidth + markWidth, insets.top, room - titleWidth, height)
    }
}

/** What a row of the Recent sessions and of the local session search shows. */
internal class MarkedTitleRow(
    val icon: Icon,
    val title: String,
    val isExternal: Boolean,
    val details: List<Pair<String, SimpleTextAttributes>>,
    val sessionId: String,
    val isBold: Boolean = false,
    val insets: Insets = JBUI.insets(1, 2),
)

/** Paints a value as the [MarkedTitleRow] that [describe] makes of it. */
internal class MarkedTitleRenderer<T : Any>(private val describe: (T) -> MarkedTitleRow) : ListCellRenderer<T> {
    private val title = JLabel().apply {
        // The title is the text of a user or an agent: one starting with `<html>` stays text.
        putClientProperty("html.disable", true)
        iconTextGap = JBUI.scale(4)
    }
    private val mark = ExternalSessionMark.label()
    private val details = object : ColoredListCellRenderer<T>() {
        override fun customizeCellRenderer(list: JList<out T>, value: T, index: Int, selected: Boolean, hasFocus: Boolean) {
            ipad = JBUI.insetsLeft(8)
            describe(value).details.forEach { (text, attributes) -> append(text, attributes) }
        }
    }
    private val row = JPanel(MarkedTitleLayout()).apply {
        add(title)
        add(mark)
        add(details)
    }

    override fun getListCellRendererComponent(list: JList<out T>, value: T, index: Int, isSelected: Boolean, cellHasFocus: Boolean): Component {
        val content = describe(value)
        details.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
        // Unselected details have no colors of their own and hand back those of the row, which are
        // the ones of the row painted before.
        row.background = if (isSelected) details.background else list.background
        row.foreground = if (isSelected) details.foreground else list.foreground
        row.border = JBUI.Borders.empty(content.insets)
        title.text = content.title
        title.icon = content.icon
        title.font = if (content.isBold) list.font.deriveFont(Font.BOLD) else list.font
        title.foreground = row.foreground
        mark.isVisible = content.isExternal
        row.toolTipText = ExternalSessionMark.tooltip(content.sessionId, content.isExternal)
        row.accessibleContext.accessibleName = listOfNotNull(
            content.title,
            ExternalSessionMark.TOOLTIP.takeIf { content.isExternal },
            content.details.joinToString("") { it.first },
        ).joinToString(", ")
        return row
    }
}
