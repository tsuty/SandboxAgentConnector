package com.tsuty.sandboxagentremote

import com.intellij.openapi.util.text.StringUtil
import com.tsuty.sandboxagent.remote.RemoteTranscriptAssets

/**
 * The page the phone opens (docs/development/REMOTE_COMPANION.md §7): one document for every
 * view, assembled per request from `phone/page.html` — the transcript style sheet, script and
 * icons of Sandbox Agent Connector (so the chat looks as in the tool window) and the page's own
 * `page.css` / `page.js`, all inlined under the nonce of the response.
 */
object PhonePage {

    /** The version of the transcript events and actions `page.js` is written for. */
    const val TRANSCRIPT_PROTOCOL = 1

    fun contentSecurityPolicy(nonce: String): String =
        "default-src 'none'; script-src 'nonce-$nonce'; style-src 'nonce-$nonce'; img-src data:; " +
            "connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

    fun html(nonce: String, assets: RemoteTranscriptAssets): String {
        if (assets.protocolVersion != TRANSCRIPT_PROTOCOL) return unsupported(nonce, assets.protocolVersion)
        val values = mapOf(
            "NONCE" to nonce,
            "TRANSCRIPT_CSS" to assets.css,
            "PAGE_CSS" to read("page.css"),
            "ICONS" to assets.iconSprite,
            "PAGE_JS" to read("page.js"),
            "TRANSCRIPT_JS" to assets.js,
        )
        // One pass over the template, so nothing inserted is taken for a placeholder.
        return PLACEHOLDER.replace(read("page.html")) { match ->
            values[match.groupValues[1]] ?: error("Unknown placeholder ${match.value}")
        }
    }

    private fun unsupported(nonce: String, version: Int): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>Sandbox Agent</title>
        <style nonce="$nonce">body { font-family: system-ui, sans-serif; margin: 1.5rem; }</style>
        </head>
        <body>
        <p>${StringUtil.escapeXmlEntities(
            "This version of Sandbox Agent Remote cannot show the chats of the installed Sandbox Agent Connector " +
                "(transcript protocol $version, expected $TRANSCRIPT_PROTOCOL). Update Sandbox Agent Remote.",
        )}</p>
        </body>
        </html>
    """.trimIndent()

    private val PLACEHOLDER = Regex("""\{\{([A-Z_]+)}}""")

    private fun read(name: String): String =
        PhonePage::class.java.getResourceAsStream("/phone/$name")?.use { it.readBytes().decodeToString() }
            ?: error("Missing phone page resource: $name")
}
