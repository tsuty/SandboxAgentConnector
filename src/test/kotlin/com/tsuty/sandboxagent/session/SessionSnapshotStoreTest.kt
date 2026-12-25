package com.tsuty.sandboxagent.session

import com.tsuty.sandboxagent.acp.PlanEntry
import com.tsuty.sandboxagent.acp.PromptAttachment
import com.tsuty.sandboxagent.acp.ToolCall
import com.tsuty.sandboxagent.acp.ToolCallDiff
import com.tsuty.sandboxagent.acp.ToolCallStatus
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Save / load, schema fallback and freshness checks of the local transcript snapshots. */
class SessionSnapshotStoreTest {

    private fun tempStore(now: Long = 1_000L): Pair<SessionSnapshotStore, File> {
        val directory = Files.createTempDirectory("session-snapshot-test").toFile()
        return SessionSnapshotStore(directory = directory, clock = { now }) to directory
    }

    @Test
    fun `a saved snapshot is loaded back with every entry kind`() {
        val (store, _) = tempStore(now = 5_000L)
        val entries = listOf(
            UserMessageEntry("fix the parser"),
            AgentMessageEntry("Done, see the diff."),
            ThoughtEntry("the parser drops the last token"),
            ToolCallEntry(
                ToolCall(
                    toolCallId = "call_1",
                    title = "Edit Parser.kt",
                    status = ToolCallStatus.COMPLETED,
                    content = listOf(ToolCallDiff(path = "/workspace/Parser.kt", newText = "fixed")),
                ),
            ),
            PlanSnapshotEntry(listOf(PlanEntry(content = "fix", status = "completed"))),
            NoticeEntry("Turn finished"),
        )

        store.save("sess_1", entries, title = "Fix the parser")

        val snapshot = assertNotNull(store.load("sess_1"))
        assertEquals(SESSION_SNAPSHOT_SCHEMA_VERSION, snapshot.schemaVersion)
        assertEquals("sess_1", snapshot.sessionId)
        assertEquals("Fix the parser", snapshot.title)
        assertEquals(entries.size, snapshot.entries.size)
        assertEquals("fix the parser", assertIs<UserMessageEntry>(snapshot.entries[0]).text)
        val toolCall = assertIs<ToolCallEntry>(snapshot.entries[3]).toolCall
        assertEquals("/workspace/Parser.kt", toolCall.diffs.single().path)
        assertEquals("completed", assertIs<PlanSnapshotEntry>(snapshot.entries[4]).entries.single().status)
    }

    @Test
    fun `a snapshot that cannot be read is backed up before it is replaced`() {
        val unreadable = listOf(
            "{ damaged",
            """{"schemaVersion":99,"sessionId":"sess_1","entries":[]}""",
            """{"schemaVersion":1,"sessionId":"sess_1","entries":[{"entry":"from_the_future"}]}""",
        )
        for (content in unreadable) {
            val (store, directory) = tempStore(now = 7L)
            File(directory, "sess_1.json").writeText(content)

            // The second save finds a snapshot it can read, which is no reason for a backup.
            repeat(2) { assertEquals(SaveResult.SAVED, store.save("sess_1", listOf(UserMessageEntry("new")), agent = SnapshotAgent("a", "A", "a"))) }

            assertEquals(content, File(directory, "sess_1.json.7.backup").readText())
            assertEquals(1, store.index().of("sess_1")?.backups?.size)
            assertEquals(UserMessageEntry("new"), store.load("sess_1")?.entries?.single())
        }
    }

    @Test
    fun `a snapshot that can be neither read nor backed up is not replaced`() {
        val (store, directory) = tempStore()
        // A directory in its place that is not empty: neither a copy nor a replacement is possible.
        val blocked = File(directory, "sess_1.json").apply { mkdirs() }
        File(blocked, "kept").writeText("kept")

        assertEquals(SaveResult.FAILED, store.save("sess_1", listOf(UserMessageEntry("new"))))
        assertEquals("kept", File(blocked, "kept").readText())
    }

    @Test
    fun `the system prompt a session was created with is kept, also by a replaced snapshot`() {
        val (store, _) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m1")), systemPrompt = "Be brief.")
        assertEquals("Be brief.", assertNotNull(store.load("sess_1")).systemPrompt)

        val replayed = listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m2"), TurnEndEntry)
        assertEquals("Be brief.", assertNotNull(store.replaceIfChanged("sess_1", replayed)).systemPrompt)

        store.save("sess_2", listOf(UserMessageEntry("a")))
        assertNull(assertNotNull(store.load("sess_2")).systemPrompt)
    }

    @Test
    fun `saving twice leaves no temporary file behind`() {
        val (store, directory) = tempStore()

        store.save("sess_1", listOf(UserMessageEntry("first")))
        store.save("sess_1", listOf(UserMessageEntry("second")))

        assertEquals(listOf("sess_1.json"), directory.listFiles().orEmpty().map { it.name })
        assertEquals("second", assertIs<UserMessageEntry>(assertNotNull(store.load("sess_1")).entries.single()).text)
    }

    @Test
    fun `the session id is sanitized when used in the file name`() {
        val (store, directory) = tempStore()

        store.save("sess/weird:id", listOf(UserMessageEntry("hi")))

        assertEquals("sess_weird_id.json", directory.listFiles().orEmpty().single().name)
        assertNotNull(store.load("sess/weird:id"))
    }

    @Test
    fun `an unknown schema version and a corrupt file are treated as no local history`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        File(directory, "sess_future.json").writeText(
            """{"schemaVersion":99,"sessionId":"sess_future","entries":[]}""",
        )
        File(directory, "sess_broken.json").writeText("{not json")

        assertNull(store.load("sess_future"))
        assertNull(store.load("sess_broken"))
        assertNull(store.load("sess_missing"))
    }

    @Test
    fun `readText returns the raw file or null`() {
        val (store, directory) = tempStore()
        store.save("sess_1", listOf(UserMessageEntry("hi")))

        val text = assertNotNull(store.readText(File(directory, "sess_1.json")))

        assertTrue(text.contains("\"text\":\"hi\""), text)
        assertNull(store.readText(File(directory, "sess_missing.json")))
    }

    @Test
    fun `a snapshot with entries is always restored`() {
        val entries = listOf(UserMessageEntry("hi"))

        assertTrue(SessionSnapshot(sessionId = "sess_1", entries = entries).isRestorable)
        // An empty snapshot is never worth showing.
        assertFalse(SessionSnapshot(sessionId = "sess_1").isRestorable)
    }

    /**
     * Snapshots written before the prompt attachments were filtered out hold one entry per
     * attachment; reading them must not bring those blocks back on screen.
     */
    @Test
    fun `loading drops the attachment entries of an older snapshot`() {
        val (store, _) = tempStore()
        store.save(
            "sess_1",
            listOf(
                UserMessageEntry("sort the array"),
                UserMessageEntry("[@sample.json](file:///workspace/tmp/sample.json)"),
                UserMessageEntry("<context ref=\"file:///workspace/tmp/sample.json\">[]</context>"),
                AgentMessageEntry("Done."),
            ),
        )

        val entries = assertNotNull(store.load("sess_1")).entries

        assertEquals(2, entries.size)
        assertEquals("sort the array", assertIs<UserMessageEntry>(entries[0]).text)
        assertEquals("Done.", assertIs<AgentMessageEntry>(entries[1]).text)
    }

    /** What was attached to a prompt is part of it, so a restore has to show the same chips. */
    @Test
    fun `the attachments of a prompt survive a save and load`() {
        val (store, _) = tempStore()
        val attachments = listOf(
            PromptAttachment(path = "/workspace/tmp/sample.json"),
            PromptAttachment(path = "/workspace/tmp/sample.json", startLine = 5, endLine = 5),
        )
        store.save("sess_1", listOf(UserMessageEntry("sort the array", attachments)))

        val entry = assertIs<UserMessageEntry>(assertNotNull(store.load("sess_1")).entries.single())

        assertEquals(attachments, entry.attachments)
        assertEquals(listOf("sample.json", "sample.json:5-5"), entry.attachments.map { it.label })
    }

    /** A snapshot written before the chips existed simply has none, and stays readable. */
    @Test
    fun `a prompt saved without attachments loads with an empty list`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        File(directory, "sess_old.json").writeText(
            """{"schemaVersion":1,"sessionId":"sess_old","entries":[{"entry":"user_message","text":"hi"}]}""",
        )

        val entry = assertIs<UserMessageEntry>(assertNotNull(store.load("sess_old")).entries.single())

        assertEquals("hi", entry.text)
        assertTrue(entry.attachments.isEmpty())
    }

    private fun tickingStore(): Pair<SessionSnapshotStore, File> {
        val directory = Files.createTempDirectory("session-snapshot-test").toFile()
        var now = 1_000L
        return SessionSnapshotStore(directory = directory, clock = { now++ }) to directory
    }

    private fun File.names(): List<String> = listFiles().orEmpty().map { it.name }.sorted()

    /** Backs the current snapshot of [sessionId] up by replacing it with a replay of a new message. */
    private fun SessionSnapshotStore.backUpByReplay(sessionId: String, messageId: String) {
        assertNotNull(replaceIfChanged(sessionId, listOf(AgentMessageEntry("replayed", messageId))))
    }

    @Test
    fun `the backup is a loadable copy of the snapshot next to it`() {
        val (store, directory) = tempStore(now = 7_000L)
        store.save("sess_1", listOf(UserMessageEntry("hi")))

        store.backUpByReplay("sess_1", "m1")

        assertEquals(listOf("sess_1.json", "sess_1.json.7000.backup"), directory.names())
        val backup = File(directory, "sess_1.json.7000.backup")
        assertEquals("hi", assertIs<UserMessageEntry>(assertNotNull(store.loadFile(backup)).entries.single()).text)
    }

    @Test
    fun `an unchanged replay keeps the local record and makes no backup`() {
        val (store, directory) = tickingStore()
        val live = listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m1"), NoticeEntry("Turn finished"))
        store.save("sess_1", live, title = "Old")
        val before = assertNotNull(store.load("sess_1"))

        val replayed = listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m1"), TurnEndEntry)
        assertNull(store.replaceIfChanged("sess_1", replayed, title = "New"))

        assertEquals(listOf("sess_1.json"), directory.names())
        assertEquals(before, store.load("sess_1"))
    }

    @Test
    fun `a changed replay backs the local record up and becomes the snapshot`() {
        val (store, directory) = tickingStore()
        val live = listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m1"), NoticeEntry("Turn finished"))
        store.save("sess_1", live, title = "Old")

        val replayed = listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m2"), TurnEndEntry)
        val replaced = assertNotNull(store.replaceIfChanged("sess_1", replayed, title = null))

        assertEquals(replayed, replaced.entries)
        assertEquals("Old", replaced.title)
        assertEquals(replaced, store.load("sess_1"))
        val backup = assertNotNull(store.index().of("sess_1")).backups.single()
        assertEquals(live, assertNotNull(store.loadFile(backup.file)).entries)
        assertEquals(2, directory.names().size)
    }

    /** A snapshot written before the ids were kept has none: it is backed up and replaced. */
    @Test
    fun `a local record without message ids counts as changed`() {
        val (store, directory) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("a"), AgentMessageEntry("b")))

        val replayed = listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m1"), TurnEndEntry)
        assertNotNull(store.replaceIfChanged("sess_1", replayed))

        assertEquals(1, directory.names().count { it.endsWith(".backup") })
    }

    @Test
    fun `a replay without message ids or without a local snapshot changes nothing`() {
        val (store, directory) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("a"), AgentMessageEntry("b")))

        // An agent that replays nothing, or sends no ids, tells nothing about its history.
        assertNull(store.replaceIfChanged("sess_1", listOf(TurnEndEntry)))
        assertNull(store.replaceIfChanged("sess_1", listOf(UserMessageEntry("a"), AgentMessageEntry("c"))))
        assertNull(store.replaceIfChanged("sess_missing", listOf(AgentMessageEntry("a", "m1"))))

        assertEquals(listOf("sess_1.json"), directory.names())
    }

    @Test
    fun `the comparison looks at the message ids only`() {
        val call = ToolCall(toolCallId = "call_1", title = "Edit", status = ToolCallStatus.COMPLETED)
        val live = listOf(
            UserMessageEntry("fix it", listOf(PromptAttachment(path = "/workspace/A.kt"))),
            ThoughtEntry("thinking"),
            AgentMessageEntry("Looking", "m1"),
            ToolCallEntry(call),
            AgentMessageEntry(" at it.", "m1"),
            NoticeEntry("Turn finished"),
            UserMessageEntry("again"),
            AgentMessageEntry("ok", "m2"),
            NoticeEntry("Turn finished"),
        )
        // Other text, other splits, other boundaries: the same messages all the same.
        val replayed = listOf(
            UserMessageEntry("fix it!"),
            AgentMessageEntry("Looking at it", "m1"),
            ToolCallEntry(call.copy(status = ToolCallStatus.FAILED)),
            UserMessageEntry("again"),
            AgentMessageEntry("okay", "m2"),
            TurnEndEntry,
        )

        assertTrue(SessionSnapshotStore.sameTranscript(live, replayed))
    }

    @Test
    fun `the comparison sees messages missing, added, reordered or without an id`() {
        val m1 = AgentMessageEntry("a", "m1")
        val m2 = AgentMessageEntry("b", "m2")
        assertTrue(SessionSnapshotStore.sameTranscript(listOf(m1, m2), listOf(m1, m2)))
        assertFalse(SessionSnapshotStore.sameTranscript(listOf(m1, m2), listOf(m1)))
        assertFalse(SessionSnapshotStore.sameTranscript(listOf(m1), listOf(m1, m2)))
        assertFalse(SessionSnapshotStore.sameTranscript(listOf(m1, m2), listOf(m2, m1)))
        assertFalse(SessionSnapshotStore.sameTranscript(listOf(AgentMessageEntry("a")), listOf(AgentMessageEntry("a"))))
        assertFalse(SessionSnapshotStore.sameTranscript(listOf(m1, AgentMessageEntry("b")), listOf(m1, m2)))
    }

    @Test
    fun `backups are never pruned`() {
        val (store, directory) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("a")))
        repeat(26) { store.backUpByReplay("sess_1", "m$it") }

        assertEquals(26, directory.names().count { it.endsWith(".backup") })
    }

    @Test
    fun `moving to deleted renames the snapshot and its backups`() {
        val (store, directory) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("hi")))
        store.save("sess_2", listOf(UserMessageEntry("other")))
        store.backUpByReplay("sess_1", "m1")
        val backupFile = assertNotNull(store.index().of("sess_1")).backups.single()
        val backup = backupFile.file
        val backupTimestamp = assertNotNull(backupFile.timestamp)
        store.backUpByReplay("sess_2", "m1")

        store.moveToDeleted("sess_1")

        val names = directory.names()
        assertFalse("sess_1.json" in names)
        assertFalse(backup.exists())
        assertTrue(names.none { it.startsWith("sess_1.") && it.endsWith(".backup") })
        val files = assertNotNull(store.index().of("sess_1"))
        assertNull(files.current)
        assertEquals(2, files.deleted.size)
        // The former backup keeps the time it was taken at.
        assertTrue(files.deleted.any { it.timestamp == backupTimestamp })
        files.deleted.forEach { assertNotNull(store.loadFile(it.file)) }
        assertNull(store.load("sess_1"))
        // Other sessions are untouched.
        assertTrue("sess_2.json" in names)
        assertTrue(names.any { it.startsWith("sess_2.json.") && it.endsWith(".backup") })
    }

    @Test
    fun `moving a session without a snapshot to deleted still moves its backups`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        File(directory, "sess_1.json.5.backup").writeText("{}")

        store.moveToDeleted("sess_1")

        assertEquals(listOf("sess_1.json.5.deleted"), directory.names())
    }

    @Test
    fun `deleting one backup renames it to a deleted backup with the time it was taken at`() {
        val (store, directory) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("hi")))
        store.backUpByReplay("sess_1", "m1")
        store.backUpByReplay("sess_1", "m2")
        val (newer, older) = assertNotNull(store.index().of("sess_1")).backups

        val moved = assertNotNull(store.moveBackupToDeleted(older.file))

        assertEquals("sess_1.json.${older.timestamp}.deleted-backup", moved.name)
        assertFalse(older.file.exists())
        assertNotNull(store.loadFile(moved))
        val files = assertNotNull(store.index().of("sess_1"))
        assertEquals(listOf(newer), files.backups)
        assertEquals(listOf(older.timestamp), files.deletedBackups.map { it.timestamp })
        assertTrue(files.deleted.isEmpty())
        assertTrue("sess_1.json" in directory.names())
    }

    @Test
    fun `deleting a backup moves on by a millisecond while the name is taken`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        File(directory, "sess_1.json.5.backup").writeText("{}")
        File(directory, "sess_1.json.5.deleted-backup").writeText("{}")

        val moved = assertNotNull(store.moveBackupToDeleted(File(directory, "sess_1.json.5.backup")))

        assertEquals("sess_1.json.6.deleted-backup", moved.name)
        assertEquals(listOf("sess_1.json.5.deleted-backup", "sess_1.json.6.deleted-backup"), directory.names())
    }

    @Test
    fun `only a backup of the store's own directory is moved to deleted`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        listOf("sess_1.json", "sess_1.json.5.deleted", "sess_1.json.6.deleted-backup").forEach {
            File(directory, it).writeText("{}")
        }
        val elsewhere = Files.createTempDirectory("elsewhere").toFile()
        val foreign = File(elsewhere, "sess_1.json.7.backup").apply { writeText("{}") }

        assertNull(store.moveBackupToDeleted(File(directory, "sess_1.json")))
        assertNull(store.moveBackupToDeleted(File(directory, "sess_1.json.5.deleted")))
        assertNull(store.moveBackupToDeleted(File(directory, "sess_1.json.6.deleted-backup")))
        assertNull(store.moveBackupToDeleted(File(directory, "sess_1.json.8.backup")))
        assertNull(store.moveBackupToDeleted(foreign))
        assertTrue(foreign.exists())
        assertEquals(listOf("sess_1.json", "sess_1.json.5.deleted", "sess_1.json.6.deleted-backup"), directory.names())
    }

    @Test
    fun `deleting a session leaves its deleted backups as they are`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        File(directory, "sess_1.json.5.backup").writeText("{}")
        File(directory, "sess_1.json.6.deleted-backup").writeText("{}")

        store.moveToDeleted("sess_1")

        assertEquals(listOf("sess_1.json.5.deleted", "sess_1.json.6.deleted-backup"), directory.names())
    }

    @Test
    fun `the permanent deletion erases exactly the requested backups of the session`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        val names = listOf(
            "sess_1.json",
            "sess_1.json.1.backup",
            "sess_1.json.2.deleted-backup",
            "sess_1.json.3.backup",
            "sess_1.json.4.deleted",
            "sess_2.json.5.backup",
        )
        names.forEach { File(directory, it).writeText("{}") }
        fun f(name: String) = File(directory, name)

        val result = store.deleteBackupsPermanently(
            "sess_1",
            listOf(
                f("sess_1.json.1.backup"),
                f("sess_1.json.2.deleted-backup"),
                // Not erasable through this call, whatever is asked:
                f("sess_1.json"),
                f("sess_1.json.4.deleted"),
                f("sess_2.json.5.backup"),
                // Already gone: neither erased nor failed.
                f("sess_1.json.9.backup"),
            ),
        )

        assertEquals(listOf(f("sess_1.json.1.backup"), f("sess_1.json.2.deleted-backup")), result.deleted)
        assertEquals(listOf(f("sess_1.json"), f("sess_1.json.4.deleted"), f("sess_2.json.5.backup")), result.failed)
        // A backup that was not requested (made while the confirmation was shown) is kept.
        assertEquals(
            listOf("sess_1.json", "sess_1.json.3.backup", "sess_1.json.4.deleted", "sess_2.json.5.backup"),
            directory.names(),
        )
    }

    @Test
    fun `a deleted backup of another agent still blocks its id`() {
        val (store, directory) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("claude's")), agent = claude)
        store.backUpByReplay("sess_1", "m1")
        val backup = assertNotNull(store.index().of("sess_1")).backups.single()
        assertNotNull(store.moveBackupToDeleted(backup.file))
        File(directory, "sess_1.json").delete()

        assertEquals("claude-acp", store.conflictingOwner("sess_1", gemini))
    }

    @Test
    fun `moving to deleted does nothing without any file`() {
        val (store, directory) = tempStore()

        store.moveToDeleted("sess_1")

        assertTrue(directory.names().isEmpty())
    }

    @Test
    fun `a corrupt file loads as null`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        val broken = File(directory, "sess_1.json.5.backup").apply { writeText("{not json") }

        assertNull(store.loadFile(broken))
    }

    @Test
    fun `migration of the current version is a no-op and unknown versions are rejected`() {
        val (store, _) = tempStore()
        store.save("sess_1", listOf(UserMessageEntry("hi")))

        assertEquals(SESSION_SNAPSHOT_SCHEMA_VERSION, assertNotNull(store.load("sess_1")).schemaVersion)
        assertNull(SessionSnapshotMigrators.migrate(JsonObject(emptyMap()), 0))
    }

    private val claude = SnapshotAgent(id = "claude-acp", name = "Claude Agent", legacyId = "claude-acp")
    private val gemini = SnapshotAgent(id = "gemini", name = "Gemini CLI", legacyId = "claude-acp")

    @Test
    fun `a snapshot names its agent and the time it was saved`() {
        val (store, _) = tempStore(now = 9_000L)

        assertEquals(SaveResult.SAVED, store.save("sess_1", listOf(UserMessageEntry("hi")), agent = gemini))

        val snapshot = assertNotNull(store.load("sess_1"))
        assertEquals("gemini", snapshot.agentId)
        assertEquals("Gemini CLI", snapshot.agentName)
        assertEquals(9_000L, snapshot.savedAt)
        assertEquals(SESSION_SNAPSHOT_SCHEMA_VERSION, snapshot.schemaVersion)
    }

    @Test
    fun `a snapshot written before the agent was kept belongs to the legacy agent`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        File(directory, "sess_old.json").writeText(
            """{"schemaVersion":1,"sessionId":"sess_old","entries":[{"entry":"user_message","text":"hi"}]}""",
        )

        val snapshot = assertNotNull(store.load("sess_old"))
        assertNull(snapshot.agentId)
        assertNull(snapshot.savedAt)
        assertEquals("claude-acp", snapshot.ownerAgentId("claude-acp"))
        assertNull(store.conflictingOwner("sess_old", claude))
        assertEquals("claude-acp", store.conflictingOwner("sess_old", gemini))
    }

    @Test
    fun `the new fields are left out of a file that has none`() {
        val (store, directory) = tempStore()

        store.save("sess_1", listOf(UserMessageEntry("hi")))

        val text = assertNotNull(store.readText(File(directory, "sess_1.json")))
        assertFalse(text.contains("agentId"), text)
        assertTrue(text.contains("savedAt"), text)
    }

    @Test
    fun `a snapshot of another agent is never overwritten`() {
        val (store, _) = tempStore()
        store.save("sess_1", listOf(UserMessageEntry("claude's")), agent = claude)

        assertEquals(SaveResult.CONFLICT, store.save("sess_1", listOf(UserMessageEntry("gemini's")), agent = gemini))

        val snapshot = assertNotNull(store.load("sess_1"))
        assertEquals("claude-acp", snapshot.agentId)
        assertEquals("claude's", assertIs<UserMessageEntry>(snapshot.entries.single()).text)
        assertEquals(SaveResult.SAVED, store.save("sess_1", listOf(UserMessageEntry("again")), agent = claude))
    }

    @Test
    fun `a deleted session of another agent still blocks its id`() {
        val (store, _) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("claude's")), agent = claude)
        store.moveToDeleted("sess_1")

        assertEquals("claude-acp", store.conflictingOwner("sess_1", gemini))
        assertEquals(SaveResult.CONFLICT, store.save("sess_1", listOf(UserMessageEntry("gemini's")), agent = gemini))
        assertNull(store.conflictingOwner("sess_1", claude))
        assertNull(store.conflictingOwner("sess_unknown", gemini))
    }

    @Test
    fun `a replaced snapshot keeps its owner`() {
        val (store, _) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m1")), agent = gemini)

        val replaced = assertNotNull(store.replaceIfChanged("sess_1", listOf(AgentMessageEntry("c", "m2"))))

        assertEquals("gemini", replaced.agentId)
        assertEquals("Gemini CLI", replaced.agentName)
        assertNotNull(replaced.savedAt)
    }

    @Test
    fun `the owner of a current snapshot follows its rewrites`() {
        val (store, directory) = tempStore()
        assertNull(store.ownerOf("sess_1", "claude-acp"))
        store.save("sess_1", listOf(UserMessageEntry("hi")), agent = gemini)
        assertEquals("gemini", store.ownerOf("sess_1", "claude-acp"))

        // Rewritten by a version that does not know the owner: the legacy agent's again.
        val file = File(directory, "sess_1.json")
        file.writeText("""{"schemaVersion":1,"sessionId":"sess_1","entries":[]}""")
        file.setLastModified(file.lastModified() + 10_000)
        assertEquals("claude-acp", store.ownerOf("sess_1", "claude-acp"))
    }

    @Test
    fun `a compaction is stored with its summary and read back`() {
        val (store, _) = tempStore()
        val entries = listOf(
            AgentMessageEntry("Before."),
            CompactionEntry("cmp_1", "completed", summary = "We fixed the parser.", error = null),
        )

        store.save("sess_1", entries, title = null)

        assertEquals(entries, assertNotNull(store.load("sess_1")).entries)
    }

    @Test
    fun `the origin is kept by a save, a replay, its backup and a deletion`() {
        val (store, directory) = tickingStore()
        store.save("sess_1", listOf(UserMessageEntry("a"), AgentMessageEntry("b", "m1")), origin = SessionOrigin.EXTERNAL)

        val replaced = store.replaceIfChanged("sess_1", listOf(AgentMessageEntry("b", "m2")))
        assertTrue(assertNotNull(replaced).isExternal)
        assertTrue(assertNotNull(store.load("sess_1")).isExternal)

        store.moveToDeleted("sess_1")
        val files = assertNotNull(LocalSessionIndex.scan(directory).of("sess_1")).deleted
        assertEquals(2, files.size)
        assertTrue(files.all { store.loadFile(it.file)?.isExternal == true })
    }

    @Test
    fun `an unknown origin neither marks nor drops a snapshot`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        File(directory, "sess_1.json").writeText(
            """{"schemaVersion":1,"sessionId":"sess_1","entries":[],"origin":"something-new"}""",
        )
        assertFalse(assertNotNull(store.load("sess_1")).isExternal)

        store.save("sess_2", listOf(UserMessageEntry("hi")))
        assertFalse(assertNotNull(store.readText(File(directory, "sess_2.json"))).contains("origin"))
    }

    @Test
    fun `a listed session is external by its record or for want of any trace`() {
        val (store, directory) = tempStore()
        store.save("own", listOf(UserMessageEntry("hi")))
        store.save("entered", listOf(UserMessageEntry("hi")), origin = SessionOrigin.EXTERNAL)
        File(directory, "corrupt.json").writeText("{")
        File(directory, "orphan.json.10.backup").writeText("{}")
        File(directory, "deleted.json.10.deleted").writeText("{}")
        val index = store.index()
        fun external(id: String, isOpen: Boolean = false) = store.isExternal(id, index.of(id), isOpen)

        assertFalse(external("own"))
        assertTrue(external("entered"))
        assertTrue(external("entered", isOpen = true))
        assertFalse(external("corrupt"))
        assertFalse(external("orphan"))
        assertFalse(external("deleted"))
        assertTrue(external("unknown"))
        assertFalse(external("unknown", isOpen = true), "the first turn of another tab's session is not recorded yet")
    }

    @Test
    fun `the origin on entering follows the newest local file`() {
        val (store, directory) = tempStore()
        directory.mkdirs()
        fun write(name: String, origin: String?) = File(directory, name).writeText(
            """{"schemaVersion":1,"sessionId":"s","entries":[]${origin?.let { ",\"origin\":\"$it\"" }.orEmpty()}}""",
        )
        write("a.json.10.backup", null)
        write("a.json.20.backup", SessionOrigin.EXTERNAL)
        write("b.json.10.backup", SessionOrigin.EXTERNAL)
        write("b.json.20.deleted", null)
        File(directory, "corrupt.json").writeText("{")

        assertEquals(SessionOrigin.EXTERNAL, store.originOnEntering("a"))
        assertNull(store.originOnEntering("b"))
        assertNull(store.originOnEntering("corrupt"))
        assertEquals(SessionOrigin.EXTERNAL, store.originOnEntering("unknown"))
    }
}
