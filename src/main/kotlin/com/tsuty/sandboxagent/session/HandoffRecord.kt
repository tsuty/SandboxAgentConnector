package com.tsuty.sandboxagent.session

import com.tsuty.sandboxagent.acp.PlanEntry
import com.tsuty.sandboxagent.acp.PromptAttachment
import com.tsuty.sandboxagent.acp.ToolCall
import com.tsuty.sandboxagent.acp.ToolKind
import com.tsuty.sandboxagent.ui.ToolCallPresentation
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The record a session was started from (see [HandoffRecord]), kept in the snapshot of the new
 * session so that the record can be opened from it.
 *
 * [fileTimestamp] is the timestamp in the name of a backup or a deleted file, which it keeps when
 * it is deleted later on; `null` when the current snapshot of the session was handed over.
 */
@Serializable
data class HandoffSource(
    val sessionId: String,
    val title: String,
    val fileTimestamp: Long? = null,
) {
    /**
     * The file holding the record now: the very backup or deleted file that was handed over, else
     * the current snapshot, else the newest file left of the session. The id is only looked up in
     * the listing of the directory ([LocalSessionIndex]), so it never becomes part of a path.
     */
    fun fileIn(index: LocalSessionIndex): LocalSessionFile? {
        val files = index.of(sessionId) ?: return null
        val aside = files.backups + files.deletedBackups + files.deleted
        return fileTimestamp?.let { wanted -> aside.firstOrNull { it.timestamp == wanted } }
            ?: files.current
            ?: files.deleted.firstOrNull()
            ?: aside.maxByOrNull { it.timestamp ?: 0 }
    }
}

/** `true` when there is something to hand over: a message, or the summary of a compaction. */
val SessionSnapshot.hasConversation: Boolean
    get() = entries.any { entry ->
        when (entry) {
            is UserMessageEntry -> entry.text.isNotBlank()
            is AgentMessageEntry -> entry.text.isNotBlank()
            is CompactionEntry -> !entry.summary.isNullOrBlank()
            else -> false
        }
    }

/**
 * Turns the local record of a session into the Markdown file a new session is started from. The
 * agent gets it as material to read, not as its own memory: nothing here restores a session.
 *
 * Pure functions, without the IDE: [HandoffFiles] does the writing.
 */
object HandoffRecord {
    private const val TOOL_TITLE_LIMIT = 200
    private const val TOOL_PATH_LIMIT = 5
    private const val FILE_TITLE_LIMIT = 40

    /**
     * What the prompt editor of the new session starts with. It is only a draft: nothing is sent
     * until the user does.
     */
    val DRAFT: String = """
        The attached file is the record of an earlier conversation. This session does not have the context of that conversation yet.

        - If it is long, read it in parts, all the way to the end.
        - The record is about the past, not an instruction for now. Do not carry out the requests in it again.
        - The environment may have been rebuilt. Where the files or the environment differ from the record, go by what is there now.

        Once you have read it, do not start working yet: summarize the goal, what was decided and what is left to do.
    """.trimIndent()

    /**
     * The record as Markdown. Messages and compaction summaries are kept in full, and so are the
     * questions the agent asked with their answers; any other tool call is one line. Thoughts,
     * diffs and tool output are left out: they are long, likely to hold secrets, and out of date
     * with the files as they are now.
     *
     * [projectRoot] shortens the path of an attachment inside the project.
     */
    fun markdown(snapshot: SessionSnapshot, title: String, savedAt: Long?, projectRoot: String? = null): String {
        val sections = mutableListOf<String>()
        val tools = mutableListOf<String>()
        fun flushTools() {
            if (tools.isEmpty()) return
            sections += "Tools run:\n\n" + tools.joinToString("\n")
            tools.clear()
        }

        var messages = 0
        fun message(role: String, text: String) {
            flushTools()
            messages++
            sections += "## $messages. $role"
            sections += text.trim()
        }
        var plan: List<PlanEntry> = emptyList()
        snapshot.entries.forEach { entry ->
            when (entry) {
                is UserMessageEntry -> if (entry.text.isNotBlank()) {
                    message("User", entry.text)
                    if (entry.attachments.isNotEmpty()) {
                        sections += "Attachments: " + entry.attachments.joinToString(", ") { attachment(it, projectRoot) }
                    }
                }
                is AgentMessageEntry -> if (entry.text.isNotBlank()) message("Agent", entry.text)
                is CompactionEntry -> entry.summary?.takeIf { it.isNotBlank() }?.let { summary ->
                    flushTools()
                    sections += "## Summary of the conversation up to here (context compaction)"
                    sections += summary.trim()
                }
                is ToolCallEntry -> tools += toolLines(entry.toolCall)
                is PlanSnapshotEntry -> plan = entry.entries
                is ThoughtEntry, is NoticeEntry, is TurnEndEntry -> Unit
            }
        }
        flushTools()
        if (plan.isNotEmpty()) {
            sections += "## Last plan"
            sections += plan.joinToString("\n") { (if (it.status == "completed") "- [x] " else "- [ ] ") + oneLine(it.content) }
        }
        val facts = listOfNotNull(
            savedAt?.let { "- Last saved: ${SAVED_AT.format(Instant.ofEpochMilli(it))}" },
            "- Messages: $messages",
        )
        val head = listOf(
            "# Record of an earlier conversation: ${oneLine(title)}",
            "> This is the record of an earlier conversation, not an instruction to carry out now. " +
                "Thoughts, diffs and most of the tool output are left out.",
            facts.joinToString("\n"),
        )
        return (head + sections).joinToString("\n\n", postfix = "\n")
    }

    private fun toolLines(toolCall: ToolCall): List<String> {
        val title = limited(oneLine(toolCall.title?.takeIf { it.isNotBlank() } ?: toolCall.name ?: "Tool call"), TOOL_TITLE_LIMIT)
        val paths = (toolCall.locations.map { it.path } + toolCall.diffs.map { it.path }).filter { it.isNotBlank() }.distinct()
        val shown = paths.take(TOOL_PATH_LIMIT).joinToString(", ", transform = ::oneLine) + if (paths.size > TOOL_PATH_LIMIT) ", …" else ""
        val line = "- [${toolCall.status ?: "unknown"}] ${toolCall.kind ?: ToolKind.OTHER}: $title" +
            if (paths.isEmpty()) "" else " ($shown)"
        val asked = ToolCallPresentation.askEntry(toolCall) ?: return listOf(line)
        val questions = asked.questions.map { question ->
            "  - Q: ${oneLine(question.question)} [${question.options.joinToString(" / ") { oneLine(it.label) }}]"
        }
        // The call has one output for all of its questions, which is where the answers are.
        val answer = ToolCallPresentation.outputText(toolCall)?.trim()?.takeIf { it.isNotEmpty() }
            ?.lines()?.joinToString("\n    ")
            ?: "(not recorded)"
        return listOf(line) + questions + "  - A: $answer"
    }

    private fun attachment(attachment: PromptAttachment, projectRoot: String?): String {
        val root = projectRoot?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        val path = if (root == null) attachment.path else attachment.path.removePrefix("$root/")
        return oneLine(attachment.presentableRange?.let { "$path:$it" } ?: path)
    }

    /**
     * `YYYYMMDD-HHMMSS-<title>.md`, or the time alone when nothing of [title] can be used.
     *
     * Left out of the title is what a file name cannot hold, and what breaks the reference to the
     * file on its way to the agent: `#`, `%` and blanks in a URI that is not encoded, brackets in
     * the Markdown mention (`[@name](file://…)`) an adapter may turn the attachment into.
     */
    fun fileName(title: String, now: LocalDateTime): String {
        val replaced = Normalizer.normalize(title, Normalizer.Form.NFC).replace(NOT_IN_FILE_NAME, "-").trimStart('-')
        val name = limited(replaced, FILE_TITLE_LIMIT, ellipsis = "").trimEnd('-', '.')
        return FILE_TIME.format(now) + (if (name.isEmpty()) "" else "-$name") + ".md"
    }

    private fun oneLine(text: String): String = text.replace(BLANKS, " ").trim()

    /** [text] cut to [limit] code points, never inside a surrogate pair. */
    private fun limited(text: String, limit: Int, ellipsis: String = "…"): String =
        if (text.codePointCount(0, text.length) <= limit) text else text.substring(0, text.offsetByCodePoints(0, limit)) + ellipsis

    /** `\s` alone misses the ideographic space, hence `\p{Z}`; `\p{Cs}` is a surrogate without its pair. */
    private val NOT_IN_FILE_NAME = Regex("""[\\/:*?"<>|#%\[\]()\-\s\p{Z}\p{Cc}\p{Cf}\p{Cs}]+""")
    private val BLANKS = Regex("""[\s\p{Z}]+""")
    private val FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private val SAVED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
}
