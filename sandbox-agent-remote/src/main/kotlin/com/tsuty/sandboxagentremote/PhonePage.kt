package com.tsuty.sandboxagentremote

/**
 * The page the phone opens (docs/development/REMOTE_COMPANION.md §7): one document for every
 * view, its CSS and script inlined under a nonce of the request.
 *
 * Until the phone page lands (§11, phase 3) it only names the plugin.
 */
object PhonePage {

    fun contentSecurityPolicy(nonce: String): String =
        "default-src 'none'; script-src 'nonce-$nonce'; style-src 'nonce-$nonce'; img-src data:; " +
            "connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

    fun html(nonce: String): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>Sandbox Agent Remote</title>
        <style nonce="$nonce">body { font-family: system-ui, sans-serif; margin: 1.5rem; }</style>
        </head>
        <body>
        <p>Sandbox Agent Remote</p>
        </body>
        </html>
    """.trimIndent()
}
