package com.tsuty.sandboxagent.session

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Writing the record into the project, and finding the record a session was started from. */
class HandoffFilesTest {
    private val now = LocalDateTime.of(2026, 12, 25, 8, 30, 2)
    private val snapshot = SessionSnapshot(sessionId = "s", entries = listOf(UserMessageEntry("hello")))

    private fun project(): Path = Files.createTempDirectory("handoff-test")

    @Test
    fun `an existing record gets a sibling with a number`() {
        val root = project()

        val files = (1..3).map { assertNotNull(HandoffFiles.write(root, snapshot.copy(entries = listOf(UserMessageEntry("no $it"))), "T", 0, now)) }

        assertEquals(listOf("20261225-083002-T.md", "20261225-083002-T-2.md", "20261225-083002-T-3.md"), files.map { it.name })
        files.forEachIndexed { index, file -> assertTrue("no ${index + 1}" in file.readText()) }
    }

    @Test
    fun `the directory ignores itself and an existing gitignore is kept`() {
        val root = project()
        HandoffFiles.write(root, snapshot, "T", 0, now)
        val ignore = root.resolve(HandoffFiles.DIRECTORY).resolve(".gitignore")
        assertEquals("*\n", ignore.readText())

        ignore.writeText("mine")
        HandoffFiles.write(root, snapshot, "T", 0, now)
        assertEquals("mine", ignore.readText())
    }

    @Test
    fun `nothing is written for a record without a conversation`() {
        val root = project()
        val empty = snapshot.copy(entries = listOf(ThoughtEntry("hm"), NoticeEntry("failed", error = true), CompactionEntry("c", "failed")))

        assertNull(HandoffFiles.write(root, empty, "T", 0, now))
        assertTrue(root.listDirectoryEntries().isEmpty())
        assertTrue(snapshot.copy(entries = listOf(CompactionEntry("c", "completed", summary = "so far"))).hasConversation)
    }

    @Test
    fun `a symbolic link in place of the directory is refused`() {
        val outside = project()
        val root = project()
        Files.createSymbolicLink(root.resolve(".sandbox-agent"), outside)

        assertFailsWith<IOException> { HandoffFiles.write(root, snapshot, "T", 0, now) }
        assertTrue(outside.listDirectoryEntries().isEmpty())
    }

    @Test
    fun `the source of a session survives saving, replacing and being absent`() {
        val directory = project().toFile()
        val store = SessionSnapshotStore(directory)
        val source = HandoffSource("old", "Old title", 7L)
        store.save("new", listOf(AgentMessageEntry("a", "1")), handoffFrom = source)
        assertEquals(source, store.load("new")?.handoffFrom)
        store.replaceIfChanged("new", listOf(AgentMessageEntry("b", "2")))
        assertEquals(source, store.load("new")?.handoffFrom)

        directory.resolve("legacy.json").writeText("""{"schemaVersion":1,"sessionId":"legacy","entries":[{"entry":"user_message","text":"hi"}]}""")
        val legacy = assertNotNull(store.load("legacy"))
        assertNull(legacy.handoffFrom)
        assertTrue(legacy.hasConversation)
    }

    @Test
    fun `the source is found after it was deleted, and nothing outside of the directory is`() {
        val directory = project().toFile()
        val store = SessionSnapshotStore(directory, clock = { 50L })
        store.save("old", listOf(UserMessageEntry("hi")))
        directory.resolve("old.json.20.backup").writeText(directory.resolve("old.json").readText())
        val current = HandoffSource("old", "T")
        val backup = HandoffSource("old", "T", 20L)
        assertEquals("old.json", current.fileIn(store.index())?.file?.name)
        assertEquals("old.json.20.backup", backup.fileIn(store.index())?.file?.name)

        store.moveToDeleted("old")
        assertEquals("old.json.50.deleted", current.fileIn(store.index())?.file?.name)
        assertEquals("old.json.20.deleted", backup.fileIn(store.index())?.file?.name)

        assertNull(HandoffSource("gone", "T").fileIn(store.index()))
        assertNull(HandoffSource("../${directory.name}/old", "T").fileIn(store.index()))
        assertFalse(directory.resolve("old.json").toPath().exists())
    }
}
