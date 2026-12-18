package com.tsuty.sandboxagentremote

import com.tsuty.sandboxagent.remote.RemoteTranscriptAssets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhonePageTest {

    private val assets = RemoteTranscriptAssets(
        protocolVersion = PhonePage.TRANSCRIPT_PROTOCOL,
        css = ".transcript-css {}",
        js = "window.transcriptJs = '{{NONCE}}';",
        iconSprite = "<svg id=\"sprite\"></svg>",
    )

    @Test
    fun `the transcript document and the page's own parts, all under the nonce`() {
        val html = PhonePage.html("n0nce", assets)
        assertTrue(".transcript-css {}" in html && "<svg id=\"sprite\"></svg>" in html)
        assertTrue("window.transcriptHost = function" in html, "page.js")
        assertTrue("body.view-chat" in html, "page.css")
        assertFalse(Regex("""\{\{[A-Z_]+}}""").containsMatchIn(html.replace("'{{NONCE}}'", "")), "every placeholder is filled")
        assertTrue("window.transcriptJs = '{{NONCE}}';" in html, "what is inserted is not taken for a placeholder")
        val tags = Regex("""<(script|style)( [^>]*)?>""").findAll(html).toList()
        assertEquals(4, tags.size)
        tags.forEach { assertTrue("nonce=\"n0nce\"" in it.value, it.value) }
    }

    @Test
    fun `the page installs the host bridge before the transcript script runs`() {
        val html = PhonePage.html("n", assets)
        assertTrue(html.indexOf("window.transcriptHost = function") < html.indexOf("window.transcriptJs"))
        // Every element transcript.js looks up by id is there.
        listOf("transcript", "search", "search-input", "search-count", "scroll-down", "toast").forEach {
            assertTrue("id=\"$it\"" in html, it)
        }
    }

    @Test
    fun `another transcript protocol is not drawn`() {
        val html = PhonePage.html("n", assets.copy(protocolVersion = PhonePage.TRANSCRIPT_PROTOCOL + 1))
        assertFalse("window.transcriptJs" in html)
        assertTrue("Update Sandbox Agent Remote" in html)
    }

    @Test
    fun `the policy allows nothing but the inlined parts and the server itself`() {
        assertEquals(
            "default-src 'none'; script-src 'nonce-n'; style-src 'nonce-n'; img-src data:; connect-src 'self'; " +
                "base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
            PhonePage.contentSecurityPolicy("n"),
        )
    }
}
