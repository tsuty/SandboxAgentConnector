package com.tsuty.sandboxagent.ui.transcript

import kotlin.test.Test
import kotlin.test.assertEquals

/** The log a transcript document is filled from: what it keeps, and what a newer event makes stale. */
class TranscriptEventLogTest {

    private val theme = ThemeEvent(mapOf("--bg" to "#fff"), dark = false)
    private val agent = AgentEvent(name = "Claude Agent")

    @Test
    fun `a reset drops the transcript but keeps the theme and the agent`() {
        val log = TranscriptEventLog()
        log.record(theme)
        log.record(agent)
        log.record(BlockEvent("user-1", TranscriptRole.USER, "<p>hi</p>"))
        log.record(ResetEvent())

        assertEquals(listOf(theme, agent, ResetEvent()), log.events())
    }

    @Test
    fun `a newer theme or agent replaces the older one`() {
        val log = TranscriptEventLog()
        val dark = ThemeEvent(mapOf("--bg" to "#000"), dark = true)
        log.record(theme)
        log.record(agent)
        log.record(dark)
        log.record(AgentEvent(name = "Gemini CLI"))

        assertEquals(listOf(dark, AgentEvent(name = "Gemini CLI")), log.events())
    }

    @Test
    fun `a Markdown rendering covers the chunks and the earlier renderings of its block`() {
        val log = TranscriptEventLog()
        val opened = BlockEvent("agent-1", TranscriptRole.AGENT, streaming = true)
        log.record(opened)
        log.record(StreamEvent("agent-1", "Hel"))
        log.record(StreamEvent("agent-2", "other"))
        log.record(BlockHtmlEvent("agent-1", "<p>Hel</p>"))
        log.record(StreamEvent("agent-1", "lo"))
        val rendered = BlockHtmlEvent("agent-1", "<p>Hello</p>")
        log.record(rendered)

        assertEquals(listOf(opened, StreamEvent("agent-2", "other"), rendered), log.events())
    }

    @Test
    fun `dropped entries are reported by the index they had`() {
        val log = TranscriptEventLog()
        log.record(BlockEvent("agent-1", TranscriptRole.AGENT, streaming = true))
        log.record(StreamEvent("agent-1", "a"))
        log.record(StreamEvent("agent-1", "b"))
        val removed = mutableListOf<Int>()

        log.record(BlockHtmlEvent("agent-1", "<p>ab</p>")) { removed += it }

        // Each removal shifts the rest down, so both chunks are taken from index 1.
        assertEquals(listOf(1, 1), removed)
        assertEquals(2, log.size)
    }

    @Test
    fun `eventsFrom returns a copy of the tail`() {
        val log = TranscriptEventLog()
        log.record(theme)
        log.record(agent)
        val tail = log.eventsFrom(1)
        log.record(ResetEvent())

        assertEquals(listOf(agent), tail)
        assertEquals(emptyList(), log.eventsFrom(10))
    }
}
