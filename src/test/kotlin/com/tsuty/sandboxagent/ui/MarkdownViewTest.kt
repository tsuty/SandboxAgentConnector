package com.tsuty.sandboxagent.ui

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MarkdownViewTest {

    @Test
    fun `prose is converted to html`() {
        val html = MarkdownView.toHtmlBody("A [link](https://example.com) and `code`.")
        assertTrue(html.contains("<a href=\"https://example.com\">link</a>"), html)
        assertTrue(html.contains("<code>code</code>"), html)
    }

    @Test
    fun `a gfm table is converted to html`() {
        val html = MarkdownView.toHtmlBody("| a | b |\n| - | - |\n| 1 | 2 |")
        assertTrue(html.contains("<table>"), html)
        assertTrue(html.contains("<th"), html)
    }
}
