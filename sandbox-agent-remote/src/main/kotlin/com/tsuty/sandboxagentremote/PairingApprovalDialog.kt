package com.tsuty.sandboxagentremote

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.text.DateFormat
import java.util.Date
import javax.swing.JComponent

/**
 * Asks whether a phone that opened the pairing address may operate the chats
 * (docs/development/REMOTE_COMPANION.md §4): what it sent as its User-Agent and where it came from.
 */
class PairingApprovalDialog(private val device: PairedDevice) : DialogWrapper(null, false, IdeModalityType.IDE) {

    init {
        title = "Pair a Smartphone"
        setOKButtonText("Allow")
        setCancelButtonText("Deny")
        init()
    }

    override fun createCenterPanel(): JComponent {
        val agent = StringUtil.escapeXmlEntities(device.userAgent.ifBlank { "(no User-Agent)" })
        val time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(device.pairedAt))
        return JBLabel(
            "<html><body style='width: ${JBUI.scale(TEXT_WIDTH)}px'>" +
                "<b>Allow this device to operate Sandbox Agent?</b><br><br>" +
                "Device: $agent<br>" +
                "Address: ${StringUtil.escapeXmlEntities(device.address)}<br>" +
                "Asked at: $time<br><br>" +
                "It will be able to read the open chats, send prompts, stop turns and answer the agent's " +
                "permission requests and questions. Allow it only if this is your phone and you just scanned the code." +
                "</body></html>",
        )
    }

    private companion object {
        private const val TEXT_WIDTH = 380
    }
}
