package com.tsuty.sandboxagent.ui

import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.JBLabel
import javax.swing.JList
import javax.swing.ListCellRenderer

/**
 * A list cell that is one label, set up by [render]; an empty selection stays blank. Stands in for
 * the factory methods of [SimpleListCellRenderer], which 2026.3 schedules for removal, and draws
 * the same cell.
 */
internal fun <T : Any> labelListCellRenderer(render: JBLabel.(T) -> Unit): ListCellRenderer<T> =
    object : SimpleListCellRenderer<T>() {
        override fun customize(list: JList<out T>, value: T?, index: Int, selected: Boolean, hasFocus: Boolean) {
            if (value != null) render(value)
        }
    }
