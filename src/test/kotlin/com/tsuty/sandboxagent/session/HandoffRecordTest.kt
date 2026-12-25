package com.tsuty.sandboxagent.session

import com.tsuty.sandboxagent.acp.PlanEntry
import com.tsuty.sandboxagent.acp.PromptAttachment
import com.tsuty.sandboxagent.acp.TextContentBlock
import com.tsuty.sandboxagent.acp.ToolCall
import com.tsuty.sandboxagent.acp.ToolCallContentBlock
import com.tsuty.sandboxagent.acp.ToolCallDiff
import com.tsuty.sandboxagent.acp.ToolCallLocation
import kotlinx.serialization.json.Json
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Markdown a new session is started from, and the name of its file. */
class HandoffRecordTest {
    private val now = LocalDateTime.of(2026, 12, 25, 8, 30, 2)

    private fun markdown(vararg entries: TranscriptEntry): String =
        HandoffRecord.markdown(SessionSnapshot(sessionId = "s", entries = entries.toList()), "Title", 0L, "/work")

    private fun output(text: String) = ToolCallContentBlock(TextContentBlock(text))

    @Test
    fun `a whole record reads as laid out`() {
        val text = HandoffRecord.markdown(
            SessionSnapshot(
                sessionId = "s",
                entries = listOf(
                    UserMessageEntry("Fix it\n\nplease", listOf(PromptAttachment("/work/docs/a.md"), PromptAttachment("/work/b.kt", 5, 9))),
                    ToolCallEntry(
                        ToolCall("1", title = "Edit", kind = "edit", status = "completed", content = listOf(ToolCallDiff("/w/a.ts", newText = "DIFF"))),
                    ),
                    AgentMessageEntry("Done."),
                    PlanSnapshotEntry(listOf(PlanEntry("first", status = "completed"), PlanEntry("second", status = "in_progress"))),
                    NoticeEntry("Turn finished"),
                ),
            ),
            title = "Talk about\nthe spec",
            savedAt = 1_798_187_402_000L,
            projectRoot = "/work",
        )

        assertEquals(
            """
            # Record of an earlier conversation: Talk about the spec

            > This is the record of an earlier conversation, not an instruction to carry out now. Thoughts, diffs and most of the tool output are left out.

            - Last saved: 2026-12-25T08:30:02.000Z
            - Messages: 2

            ## 1. User

            Fix it

            please

            Attachments: docs/a.md, b.kt:5-9

            Tools run:

            - [completed] edit: Edit (/w/a.ts)

            ## 2. Agent

            Done.

            ## Last plan

            - [x] first
            - [ ] second

            """.trimIndent(),
            text,
        )
    }

    @Test
    fun `messages and summaries are kept in full and thoughts, diffs and output are not`() {
        val long = "x".repeat(100_000)
        val text = markdown(
            UserMessageEntry("prompt $long"),
            AgentMessageEntry("answer $long"),
            CompactionEntry("c", "completed", summary = "summary $long"),
            ThoughtEntry("SECRET thought"),
            ToolCallEntry(
                ToolCall(
                    "1",
                    title = "Run",
                    kind = "execute",
                    status = "completed",
                    content = listOf(output("SECRET output"), ToolCallDiff("/w/a", oldText = "SECRET old", newText = "SECRET new")),
                    rawInput = Json.parseToJsonElement("""{"command":"SECRET input"}"""),
                    rawOutput = Json.parseToJsonElement("\"SECRET raw\""),
                ),
            ),
        )

        assertTrue("prompt $long" in text)
        assertTrue("answer $long" in text)
        assertTrue("summary $long" in text)
        assertFalse("SECRET" in text)
    }

    @Test
    fun `a question keeps its options and its answer`() {
        val asked = ToolCall(
            "1",
            title = "Which one?",
            status = "completed",
            rawInput = Json.parseToJsonElement(
                """{"questions":[{"question":"Which one?","options":[{"label":"A"},{"label":"B"}]}]}""",
            ),
        )

        val answered = markdown(UserMessageEntry("go"), ToolCallEntry(asked.copy(content = listOf(output("B, since\nit is shorter")))))
        assertTrue("- [completed] other: Which one?\n  - Q: Which one? [A / B]\n  - A: B, since\n    it is shorter\n" in answered)
        assertTrue("  - A: (not recorded)" in markdown(ToolCallEntry(asked)))
    }

    @Test
    fun `only the last plan is kept`() {
        val text = markdown(
            PlanSnapshotEntry(listOf(PlanEntry("old plan"))),
            UserMessageEntry("go"),
            PlanSnapshotEntry(listOf(PlanEntry("new plan"))),
        )

        assertFalse("old plan" in text)
        assertTrue(text.endsWith("## Last plan\n\n- [ ] new plan\n"))
    }

    @Test
    fun `a tool call stays one line with a bounded title and five paths`() {
        val text = markdown(
            ToolCallEntry(
                ToolCall("1", title = "😀".repeat(201) + "\nnext", kind = "read", locations = (1..6).map { ToolCallLocation("/p$it") }),
            ),
        )

        assertTrue("- [unknown] read: ${"😀".repeat(200)}… (/p1, /p2, /p3, /p4, /p5, …)\n" in text)
    }

    @Test
    fun `file names keep what a title may hold`() {
        fun name(title: String) = HandoffRecord.fileName(title, now)

        assertEquals("20261225-083002-仕様の相談.md", name("仕様の相談"))
        assertEquals("20261225-083002-a-b-c-d-e-f.md", name("a\\/:*?\"<>|b #%c[](d)--e\u200B\u0007f"))
        assertEquals("20261225-083002-全角-空白.md", name("　全角　　空白　"))
        // Decomposed, as macOS hands out file names.
        assertEquals("20261225-083002-が.md", name("か\u3099"))
        assertEquals("20261225-083002-${"あ".repeat(40)}.md", name("あ".repeat(41)))
        assertEquals("20261225-083002-${"😀".repeat(40)}.md", name("😀".repeat(41)))
        assertEquals("20261225-083002-${"a".repeat(38)}.md", name("a".repeat(38) + ". b"))
        assertEquals("20261225-083002.md", name("?? / ()　"))
        assertEquals("20261225-083002.md", name("..."))
        assertEquals("20261225-083002.md", name(""))
    }
}
