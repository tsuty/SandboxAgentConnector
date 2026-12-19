package com.tsuty.sandboxagent.ui

import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser

/**
 * Reads the Markdown the agent (and the user) writes.
 *
 * The parser is the one bundled with the IDE (`org.intellij.markdown`, shipped with the Markdown
 * plugin) with the GFM flavour, so the transcript understands the same documents the IDE Markdown
 * preview does — tables, task lists, strikethrough.
 *
 * What comes out is [toHtmlBody], the HTML the transcript renders (sanitized and styled by
 * `TranscriptHtml` / `transcript.css`). Nothing here draws anything: the transcript is rendered in
 * the embedded browser (see `docs/development/TRANSCRIPT_WEBVIEW.md`).
 */
object MarkdownView {

    /** Converts [markdown] to an HTML body; the caller sanitizes it (see `TranscriptHtml`). */
    fun toHtmlBody(markdown: String): String {
        val tree = MarkdownParser(FLAVOUR).buildMarkdownTreeFromString(markdown)
        return HtmlGenerator(markdown, tree, FLAVOUR).generateHtml()
    }

    private val FLAVOUR = GFMFlavourDescriptor()
}
