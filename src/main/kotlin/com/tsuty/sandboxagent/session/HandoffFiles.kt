package com.tsuty.sandboxagent.session

import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.LocalDateTime

/**
 * Writes the records new sessions are started from (see [HandoffRecord]) to [DIRECTORY] of the
 * project: unlike the session files, the agent has to see them, and the project is what the
 * sandbox shares with the IDE. The directory ignores itself in the VCS.
 *
 * Nothing is overwritten or deleted: the agent may read a record again later on.
 */
object HandoffFiles {
    const val DIRECTORY: String = ".sandbox-agent/handoff"

    /**
     * Writes the record of [snapshot] below [projectRoot] and returns the file, or `null` without
     * writing anything when there is no conversation in it. Throws [IOException] when it cannot be
     * written. Not to be called on the EDT.
     */
    fun write(projectRoot: Path, snapshot: SessionSnapshot, title: String, savedAt: Long?, now: LocalDateTime = LocalDateTime.now()): Path? {
        if (!snapshot.hasConversation) return null
        val directory = directoryIn(projectRoot)
        createIfMissing(directory.resolve(".gitignore"), "*\n")
        val text = HandoffRecord.markdown(snapshot, title, savedAt, projectRoot.toString().replace('\\', '/'))
        val name = HandoffRecord.fileName(title, now)
        var file = directory.resolve(name)
        var number = 2
        while (!createIfMissing(file, text)) {
            file = directory.resolve("${name.removeSuffix(".md")}-$number.md")
            number++
        }
        return file
    }

    /**
     * The directory, created when missing. The agent can write to the project, so a symbolic link
     * in its place is refused: it would lead the IDE to write outside of what the sandbox shares.
     */
    private fun directoryIn(projectRoot: Path): Path {
        var directory = projectRoot
        for (name in DIRECTORY.split('/')) {
            directory = directory.resolve(name)
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(directory)) throw IOException("$directory is a symbolic link")
                Files.createDirectory(directory)
            }
        }
        return directory
    }

    /** `false` when [file] exists already, which is then left as it is. */
    private fun createIfMissing(file: Path, text: String): Boolean = try {
        Files.writeString(file, text, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        true
    } catch (_: FileAlreadyExistsException) {
        false
    }
}
