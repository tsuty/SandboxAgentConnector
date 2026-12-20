package com.tsuty.sandboxagent.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.project.DumbAwareAction
import com.tsuty.sandboxagent.ui.PromptInputPanel
import javax.swing.SwingUtilities

/**
 * Registered purely so its shortcut is rebindable under `Settings > Keymap`. The actual key
 * handling is wired locally per editor in [PromptInputPanel] via
 * `KeymapUtil.getActiveKeymapShortcuts(ID)`, this action is a fallback for invocation through
 * the action system (e.g. Find Action).
 *
 * Its shortcut is global, so it is disabled outside a [PromptInputPanel]: an enabled action would
 * take the key from every other text field of the IDE (e.g. a text area in the settings).
 */
class InsertNewlineAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = promptInputPanel(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        promptInputPanel(e)?.insertNewlineFromAction()
    }

    private fun promptInputPanel(e: AnActionEvent): PromptInputPanel? =
        e.getData(PlatformDataKeys.CONTEXT_COMPONENT)
            ?.let { SwingUtilities.getAncestorOfClass(PromptInputPanel::class.java, it) as PromptInputPanel? }

    companion object {
        const val ID = "com.tsuty.sandboxagent.actions.InsertNewline"
    }
}
