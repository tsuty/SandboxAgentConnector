package com.tsuty.sandboxagent.session

import com.tsuty.sandboxagent.acp.Patch
import com.tsuty.sandboxagent.acp.CompactionUpdate
import com.tsuty.sandboxagent.acp.CompactionStatus
import com.tsuty.sandboxagent.acp.ToolCallContentBlock
import com.tsuty.sandboxagent.acp.ImageContentBlock
import com.tsuty.sandboxagent.acp.PlanEntry
import com.tsuty.sandboxagent.acp.PromptAttachment
import com.tsuty.sandboxagent.acp.StopReason
import com.tsuty.sandboxagent.acp.ToolCall
import com.tsuty.sandboxagent.acp.ToolCallStatus
import com.tsuty.sandboxagent.service.SandboxAgentEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Folding of the event stream into the transcript a snapshot stores. */
class SessionTranscriptRecorderTest {

    @Test
    fun `a failed turn ends with its error and the stop reason of the failure`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.UserPrompt("fix the parser"))
        recorder.record(SandboxAgentEvent.AgentMessageChunk("Looking"))
        recorder.record(SandboxAgentEvent.Error("ACP error -32603: Internal error"))
        recorder.record(SandboxAgentEvent.TurnFinished(StopReason.ERROR))

        assertEquals(
            listOf(
                UserMessageEntry("fix the parser"),
                AgentMessageEntry("Looking"),
                NoticeEntry("ACP error -32603: Internal error", error = true),
                NoticeEntry("Stopped: error"),
            ),
            recorder.entries(),
        )
    }

    @Test
    fun `a pause of the work after a turn keeps the answer open for its continuation`() {
        val recorder = SessionTranscriptRecorder()
        recorder.record(SandboxAgentEvent.UserPrompt("run the tests"))
        recorder.record(SandboxAgentEvent.TurnFinished(StopReason.END_TURN))

        recorder.record(SandboxAgentEvent.AgentMessageChunk("```\nok", "m1"))
        recorder.record(SandboxAgentEvent.AfterTurnWorkPaused)
        recorder.record(SandboxAgentEvent.AgentMessageChunk("\n```", "m1"))

        val entries = recorder.entries()
        assertEquals(AgentMessageEntry("```\nok\n```", "m1"), entries.last())
        assertEquals(3, entries.size)
    }

    @Test
    fun `a pause of the work after a turn files its thought after the answer so far`() {
        val recorder = SessionTranscriptRecorder()
        recorder.record(SandboxAgentEvent.TurnFinished(StopReason.END_TURN))

        recorder.record(SandboxAgentEvent.AgentMessageChunk("The build passed.", "m1"))
        recorder.record(SandboxAgentEvent.AgentThoughtChunk("the task finished"))
        recorder.record(SandboxAgentEvent.AfterTurnWorkPaused)

        val entries = recorder.entries()
        assertEquals(AgentMessageEntry("The build passed.", "m1"), entries[1])
        assertEquals(ThoughtEntry("the task finished"), entries[2])
        assertEquals(3, entries.size)
    }

    @Test
    fun `streamed chunks are merged into whole messages`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.UserPrompt("fix the parser"))
        recorder.record(SandboxAgentEvent.AgentMessageChunk("Sure, "))
        recorder.record(SandboxAgentEvent.AgentMessageChunk("done."))
        recorder.record(SandboxAgentEvent.AgentThoughtChunk("the last token is dropped"))
        recorder.record(SandboxAgentEvent.TurnFinished(StopReason.END_TURN))

        val entries = recorder.entries()
        assertEquals("fix the parser", assertIs<UserMessageEntry>(entries[0]).text)
        assertEquals("Sure, done.", assertIs<AgentMessageEntry>(entries[1]).text)
        assertEquals("the last token is dropped", assertIs<ThoughtEntry>(entries[2]).text)
        assertEquals("Turn finished", assertIs<NoticeEntry>(entries[3]).text)
        assertEquals(4, entries.size)
    }

    @Test
    fun `a notice is live only and leaves the stored transcript alone`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.AgentMessageChunk("Retrying"))
        recorder.record(SandboxAgentEvent.NoticeReceived("warning", "Rate limited", null))
        recorder.record(SandboxAgentEvent.AgentMessageChunk(" now."))
        recorder.record(SandboxAgentEvent.TurnFinished(StopReason.END_TURN))

        assertEquals("Retrying now.", assertIs<AgentMessageEntry>(recorder.entries()[0]).text)
        assertEquals(2, recorder.entries().size)
    }

    @Test
    fun `the message id is kept, and a new id starts a new message`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.AgentMessageChunk("Look", "m1"))
        recorder.record(SandboxAgentEvent.AgentMessageChunk("ing.", "m1"))
        recorder.record(SandboxAgentEvent.AgentMessageChunk("Done.", "m2"))
        recorder.record(SandboxAgentEvent.AgentMessageChunk("No id."))

        assertEquals(
            listOf(AgentMessageEntry("Looking.", "m1"), AgentMessageEntry("Done.No id.", "m2")),
            recorder.entries(),
        )
    }

    @Test
    fun `a replayed history is closed without a stop reason notice, but still gets a turn end marker`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.UserPrompt("fix the parser"))
        recorder.record(SandboxAgentEvent.AgentThoughtChunk("the last token is dropped"))
        recorder.record(SandboxAgentEvent.AgentMessageChunk("Done."))
        recorder.record(SandboxAgentEvent.ReplayFinished)

        val entries = recorder.entries()
        assertEquals("Done.", assertIs<AgentMessageEntry>(entries[1]).text)
        assertEquals("the last token is dropped", assertIs<ThoughtEntry>(entries[2]).text)
        // No `NoticeEntry` (no stop reason to show), but the turn boundary must still be recorded,
        // otherwise a snapshot saved after a replay loses where this turn ended (see `TurnEndEntry`).
        assertIs<TurnEndEntry>(entries[3])
        assertEquals(4, entries.size)
    }

    @Test
    fun `the attachments of a prompt are recorded with it`() {
        val recorder = SessionTranscriptRecorder()
        val attachment = PromptAttachment(path = "/workspace/sample.json")

        recorder.record(SandboxAgentEvent.UserPrompt("fix the parser", listOf(attachment)))

        assertEquals(listOf(attachment), assertIs<UserMessageEntry>(recorder.entries().single()).attachments)
    }

    /** A replay reports the typed text and each attachment as a chunk of its own. */
    @Test
    fun `replayed attachments join the prompt they were sent with`() {
        val recorder = SessionTranscriptRecorder()
        val file = PromptAttachment(path = "/workspace/sample.json")
        val selection = PromptAttachment(path = "/workspace/sample.json", startLine = 5, endLine = 5)

        recorder.record(SandboxAgentEvent.UserPrompt("fix the parser"))
        recorder.record(SandboxAgentEvent.UserPromptAttachments(listOf(file)))
        // The same attachment reported twice must not double its chip.
        recorder.record(SandboxAgentEvent.UserPromptAttachments(listOf(file, selection)))

        val entries = recorder.entries()
        assertEquals(listOf(file, selection), assertIs<UserMessageEntry>(entries.single()).attachments)
    }

    /**
     * A replay can report the same selection twice, once with the snippet it was sent with and
     * once as a bare mention: one chip, and the one that can still show the snippet.
     */
    @Test
    fun `a selection reported twice keeps the content it was sent with`() {
        val recorder = SessionTranscriptRecorder()
        val bare = PromptAttachment(path = "/workspace/sample.json", startLine = 5, endLine = 5)
        val withContent = bare.copy(content = "[]")

        recorder.record(SandboxAgentEvent.UserPrompt("fix the parser"))
        recorder.record(SandboxAgentEvent.UserPromptAttachments(listOf(bare)))
        recorder.record(SandboxAgentEvent.UserPromptAttachments(listOf(withContent)))

        val attachments = assertIs<UserMessageEntry>(recorder.entries().single()).attachments
        assertEquals(listOf(withContent), attachments)
    }

    @Test
    fun `attachments reported before their prompt wait for it`() {
        val recorder = SessionTranscriptRecorder()
        val attachment = PromptAttachment(path = "/workspace/sample.json")

        recorder.record(SandboxAgentEvent.UserPromptAttachments(listOf(attachment)))
        recorder.record(SandboxAgentEvent.UserPrompt("fix the parser"))

        assertEquals(listOf(attachment), assertIs<UserMessageEntry>(recorder.entries().single()).attachments)
    }

    @Test
    fun `a tool call keeps its latest state in place`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(
            SandboxAgentEvent.ToolCallStarted(
                ToolCall(toolCallId = "call_1", title = "Edit Parser.kt", status = ToolCallStatus.PENDING),
            ),
        )
        recorder.record(
            SandboxAgentEvent.ToolCallUpdated(ToolCall(toolCallId = "call_1", status = ToolCallStatus.COMPLETED)),
        )

        val toolCall = assertIs<ToolCallEntry>(recorder.entries().single()).toolCall
        assertEquals("Edit Parser.kt", toolCall.title)
        assertEquals(ToolCallStatus.COMPLETED, toolCall.status)
    }

    @Test
    fun `an emptied plan keeps its place and an empty first plan is not recorded`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.PlanUpdated(emptyList()))
        assertTrue(recorder.entries().isEmpty())

        recorder.record(SandboxAgentEvent.PlanUpdated(listOf(PlanEntry(content = "fix"))))
        recorder.record(SandboxAgentEvent.PlanUpdated(emptyList()))
        assertTrue(assertIs<PlanSnapshotEntry>(recorder.entries().single()).entries.isEmpty())

        recorder.record(SandboxAgentEvent.PlanUpdated(listOf(PlanEntry(content = "next"))))
        assertEquals("next", assertIs<PlanSnapshotEntry>(recorder.entries().single()).entries.single().content)
    }

    @Test
    fun `the plan is refreshed instead of being appended again`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.PlanUpdated(listOf(PlanEntry(content = "fix", status = "in_progress"))))
        recorder.record(SandboxAgentEvent.PlanUpdated(listOf(PlanEntry(content = "fix", status = "completed"))))

        val plan = assertIs<PlanSnapshotEntry>(recorder.entries().single())
        assertEquals("completed", plan.entries.single().status)
    }

    @Test
    fun `errors are recorded as error notices`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.Error("session/prompt failed"))

        val notice = assertIs<NoticeEntry>(recorder.entries().single())
        assertEquals("session/prompt failed", notice.text)
        assertTrue(notice.error)
    }

    @Test
    fun `a restored snapshot keeps updating in place`() {
        val recorder = SessionTranscriptRecorder()
        val snapshot = SessionSnapshot(
            sessionId = "sess_1",
            entries = listOf(
                UserMessageEntry("fix the parser"),
                ToolCallEntry(ToolCall(toolCallId = "call_1", title = "Edit Parser.kt")),
                PlanSnapshotEntry(listOf(PlanEntry(content = "fix"))),
            ),
        )

        recorder.restore(snapshot)
        recorder.record(
            SandboxAgentEvent.ToolCallUpdated(ToolCall(toolCallId = "call_1", status = ToolCallStatus.COMPLETED)),
        )
        recorder.record(SandboxAgentEvent.PlanUpdated(listOf(PlanEntry(content = "fix", status = "completed"))))

        val entries = recorder.entries()
        assertEquals(3, entries.size)
        assertEquals(ToolCallStatus.COMPLETED, assertIs<ToolCallEntry>(entries[1]).toolCall.status)
        assertEquals("completed", assertIs<PlanSnapshotEntry>(entries[2]).entries.single().status)
    }

    @Test
    fun `clearing forgets the previous session`() {
        val recorder = SessionTranscriptRecorder()
        recorder.record(SandboxAgentEvent.UserPrompt("hi"))

        recorder.clear()

        assertTrue(recorder.entries().isEmpty())
    }

    @Test
    fun `images are stored as their placeholder, never with their data`() {
        val recorder = SessionTranscriptRecorder()
        val image = ImageContentBlock("iVBORw0KGgo=", "image/png")

        recorder.record(SandboxAgentEvent.AgentMessageChunk("Here: ", "m1"))
        recorder.record(SandboxAgentEvent.AgentImage(image, "m1"))
        recorder.record(
            SandboxAgentEvent.ToolCallStarted(ToolCall(toolCallId = "t1", content = listOf(ToolCallContentBlock(image)))),
        )

        assertEquals("Here: [image image/png]", assertIs<AgentMessageEntry>(recorder.entries()[0]).text)
        val stored = assertIs<ToolCallEntry>(recorder.entries()[1]).toolCall.content.single()
        assertEquals(ImageContentBlock("", "image/png"), assertIs<ToolCallContentBlock>(stored).content)
    }

    @Test
    fun `a compaction keeps the place it was first reported at and is patched there`() {
        val recorder = SessionTranscriptRecorder()

        recorder.record(SandboxAgentEvent.AgentMessageChunk("Working."))
        recorder.record(SandboxAgentEvent.CompactionSummaryAppended("cmp_1", "We fixed "))
        recorder.record(SandboxAgentEvent.AgentMessageChunk("Still working."))
        recorder.record(SandboxAgentEvent.CompactionSummaryAppended("cmp_1", "the parser."))
        recorder.record(SandboxAgentEvent.CompactionUpdated(CompactionUpdate("cmp_1", CompactionStatus.COMPLETED)))

        val entries = recorder.entries()
        assertEquals("Working.", assertIs<AgentMessageEntry>(entries[0]).text)
        assertEquals(CompactionEntry("cmp_1", "completed", summary = "We fixed the parser."), entries[1])
        assertEquals("Still working.", assertIs<AgentMessageEntry>(entries[2]).text)

        // A restored snapshot keeps patching the same entry.
        recorder.restore(SessionSnapshot(sessionId = "s", entries = entries))
        recorder.record(
            SandboxAgentEvent.CompactionUpdated(CompactionUpdate("cmp_1", CompactionStatus.COMPLETED, summary = Patch.Clear)),
        )
        assertEquals(CompactionEntry("cmp_1", "completed"), recorder.entries()[1])
    }
}
