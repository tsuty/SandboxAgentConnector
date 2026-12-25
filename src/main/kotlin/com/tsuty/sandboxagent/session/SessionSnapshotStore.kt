package com.tsuty.sandboxagent.session

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.project.getProjectCacheFileName
import com.tsuty.sandboxagent.acp.CompactionStatus
import com.tsuty.sandboxagent.acp.CompactionUpdate
import com.tsuty.sandboxagent.acp.PlanEntry
import com.tsuty.sandboxagent.acp.applyTo
import com.tsuty.sandboxagent.acp.PromptAttachment
import com.tsuty.sandboxagent.acp.ToolCall
import com.tsuty.sandboxagent.acp.promptTextWithoutAttachments
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/** Schema version written by this plugin version; see [SessionSnapshotMigrators]. */
const val SESSION_SNAPSHOT_SCHEMA_VERSION: Int = 1

/**
 * One rendered block of a transcript. This is the display state, not the ACP wire format: chunks
 * are already merged into whole messages, and a tool call is stored in its final state only.
 */
@Serializable
sealed interface TranscriptEntry

/**
 * A prompt as it was sent, including the chips of the files / selections attached to it: the
 * attachment is part of what the user asked, so it is stored and redrawn with the prompt (see
 * [PromptAttachment], which is why only the reference is kept, never the attached content).
 */
@Serializable
@SerialName("user_message")
data class UserMessageEntry(
    val text: String,
    val attachments: List<PromptAttachment> = emptyList(),
) : TranscriptEntry

@Serializable
@SerialName("agent_message")
data class AgentMessageEntry(
    val text: String,
    /**
     * ACP `messageId` of the message; the agent repeats it when it replays the session, which is
     * what [SessionSnapshotStore.sameTranscript] compares. `null` for an agent that sends none and
     * for snapshots written before the id was kept.
     */
    val messageId: String? = null,
) : TranscriptEntry

@Serializable
@SerialName("thought")
data class ThoughtEntry(val text: String) : TranscriptEntry

@Serializable
@SerialName("tool_call")
data class ToolCallEntry(val toolCall: ToolCall) : TranscriptEntry

@Serializable
@SerialName("plan")
data class PlanSnapshotEntry(val entries: List<PlanEntry> = emptyList()) : TranscriptEntry

/** Side information of the transcript: `Turn finished`, errors, session notices, ... */
@Serializable
@SerialName("notice")
data class NoticeEntry(val text: String, val error: Boolean = false) : TranscriptEntry

/**
 * Marks the end of a turn that has no [NoticeEntry] of its own (a replayed turn has no stop
 * reason to show, see [SessionTranscriptRecorder.record]'s `ReplayFinished` branch). Without this
 * marker a restored snapshot has no record at all of where a replayed turn ended, and every
 * `You`/`Agent` block it contains renders back to back as if it were a single turn.
 */
@Serializable
@SerialName("turn_end")
data object TurnEndEntry : TranscriptEntry

/**
 * A compaction of the context (`compaction_update`), in its latest state: it is part of the
 * history — the agent replays it — unlike a notice. Added without a schema version bump, like
 * the optional fields of [SessionSnapshot]: a version that does not know the entry cannot read
 * such a snapshot at all, which is accepted, since compacting is what the backups are for.
 */
@Serializable
@SerialName("compaction")
data class CompactionEntry(
    val compactionId: String,
    val status: String,
    val summary: String? = null,
    val error: String? = null,
) : TranscriptEntry {
    /** This compaction with [update] applied; the patch semantics are ACP's. */
    fun applying(update: CompactionUpdate): CompactionEntry = copy(
        status = update.status,
        summary = update.summary.applyTo(summary),
        error = update.error.applyTo(error),
    )

    fun appending(text: String): CompactionEntry = copy(summary = summary.orEmpty() + text)

    val isFinished: Boolean get() = status != CompactionStatus.IN_PROGRESS

    companion object {
        /** A compaction first seen through [update]. */
        fun of(update: CompactionUpdate): CompactionEntry =
            CompactionEntry(update.compactionId, update.status).applying(update)

        /** A compaction first seen through a summary chunk, which opens it in progress. */
        fun opened(compactionId: String): CompactionEntry = CompactionEntry(compactionId, CompactionStatus.IN_PROGRESS)
    }
}

/** Values of [SessionSnapshot.origin]. */
object SessionOrigin {
    /** The session was not created by this plugin: another client of the agent, or its own CLI. */
    const val EXTERNAL: String = "external"
}

/**
 * Locally stored display state of one session.
 *
 * The agent's update time is not kept: the agent moves it on a mere `session/load` /
 * `session/resume`, so it cannot decide whether the snapshot is shown (see [isRestorable]).
 * [savedAt] is the time *this plugin* wrote the file instead, which is what the list of recent
 * sessions sorts and dates by.
 *
 * [agentId], [agentName], [savedAt], [systemPrompt], [origin] and [handoffFrom] were added without a schema version bump:
 * they are optional, so a version that does not know them still reads the file (it ignores
 * unknown keys), and a file written before them reads with `null` (see [ownerAgentId]).
 */
@Serializable
data class SessionSnapshot(
    val schemaVersion: Int = SESSION_SNAPSHOT_SCHEMA_VERSION,
    val sessionId: String,
    val title: String? = null,
    val entries: List<TranscriptEntry> = emptyList(),
    /** Registry id of the agent the session belongs to; `null` in a file written before it was kept. */
    val agentId: String? = null,
    /** Name of that agent, so a session of an agent that is no longer enabled can still be labelled. */
    val agentName: String? = null,
    /** Epoch millis of the write; `null` in a file written before it was kept. */
    val savedAt: Long? = null,
    /**
     * The system prompt the session was created with (`append` mode), which is sent again when it
     * is reconnected, as ACP asks; `null` when none was sent.
     */
    val systemPrompt: String? = null,
    /**
     * [SessionOrigin.EXTERNAL] for a session this plugin did not create; `null` for its own ones
     * and in a file written before it was kept. A plain string, so that a value a later version
     * adds never makes the file unreadable.
     */
    val origin: String? = null,
    /** The record the session was started from; `null` for a session started without one. */
    val handoffFrom: HandoffSource? = null,
) {
    /** `true` when the snapshot says that this plugin did not create the session. */
    val isExternal: Boolean get() = origin == SessionOrigin.EXTERNAL

    /**
     * The agent the session belongs to. A file written before [agentId] was kept belongs to
     * [legacyAgentId]: the one agent the plugin could run back then.
     */
    fun ownerAgentId(legacyAgentId: String): String = agentId ?: legacyAgentId

    /**
     * `true` when the snapshot is shown instead of replaying the history: whenever it holds
     * anything. The local record always wins over the agent's, which only a replay of a session
     * without local history ever uses.
     */
    val isRestorable: Boolean get() = entries.isNotEmpty()
}

/**
 * The agent a snapshot is written for. [legacyId] is the owner of the files written before the
 * owner was kept (see [SessionSnapshot.ownerAgentId]), so that they are told apart from [id] too.
 */
data class SnapshotAgent(val id: String, val name: String, val legacyId: String)

/** Outcome of [SessionSnapshotStore.save]. */
enum class SaveResult {
    SAVED,

    /** A file of the same session id belongs to another agent and was left as it is. */
    CONFLICT,

    /** Writing failed; it was logged. */
    FAILED,
}

/** Outcome of [SessionSnapshotStore.deleteBackupsPermanently]: the files erased and those left. */
data class PermanentDeletion(val deleted: List<File>, val failed: List<File>)

/**
 * Per version upgrade of a raw snapshot document.
 *
 * A version without a migrator is treated as "no local history" (see [SessionSnapshotStore.load]),
 * so a schema change only has to add the entry that upgrades the previous version.
 */
object SessionSnapshotMigrators {
    private val migrators: Map<Int, (JsonObject) -> JsonObject> = emptyMap()

    /** Upgrades [document] to [SESSION_SNAPSHOT_SCHEMA_VERSION], or `null` when impossible. */
    fun migrate(document: JsonObject, fromVersion: Int): JsonObject? {
        var current = document
        var version = fromVersion
        while (version != SESSION_SNAPSHOT_SCHEMA_VERSION) {
            val migrator = migrators[version] ?: return null
            current = migrator(current)
            version = current[SCHEMA_VERSION_FIELD]?.jsonPrimitive?.int ?: return null
        }
        return current
    }

    const val SCHEMA_VERSION_FIELD: String = "schemaVersion"
}

/**
 * Stores the rendered transcript of each session as a JSON file, so reopening a session shows its
 * history instantly instead of waiting for (or living without) an agent side replay.
 *
 * Sessions belong to one project, so the files live in a directory of that project outside of its
 * tree ([directoryFor]), one per `sessionId`: a transcript must not end up in the VCS, and it must
 * not be shared between projects either. Writes go through a temporary
 * file and an atomic move, so a crash or a disconnect in the middle of a save never leaves a
 * truncated snapshot behind.
 */
class SessionSnapshotStore(
    private val directory: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val log = Logger.getInstance(SessionSnapshotStore::class.java)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = false
        classDiscriminator = "entry"
    }

    /**
     * Writes the snapshot of [sessionId] for [agent]; failures are logged and never propagated to
     * the caller.
     *
     * Session ids are chosen by the agents, so two agents may in theory hand out the same one, and
     * every agent shares this directory. A file of that id owned by another agent is therefore
     * never overwritten: [SaveResult.CONFLICT] is returned instead (see [conflictingOwner]).
     *
     * Neither is a file that cannot be read, because it is damaged or a later version of the plugin
     * wrote it: [entries] know nothing of what it holds, so it is backed up first, and nothing is
     * written when that fails.
     */
    @Synchronized
    fun save(
        sessionId: String,
        entries: List<TranscriptEntry>,
        title: String? = null,
        agent: SnapshotAgent? = null,
        systemPrompt: String? = null,
        origin: String? = null,
        handoffFrom: HandoffSource? = null,
    ): SaveResult {
        if (agent != null && conflictingOwner(sessionId, agent) != null) return SaveResult.CONFLICT
        val existing = fileOf(sessionId)
        if (existing.exists() && read(existing) == null) {
            val kept = backup(sessionId) ?: return SaveResult.FAILED
            log.warn("The session snapshot ${existing.name} cannot be read; it was kept as ${kept.name}")
        }
        val snapshot = SessionSnapshot(
            sessionId = sessionId,
            title = title,
            entries = entries,
            agentId = agent?.id,
            agentName = agent?.name,
            savedAt = clock(),
            systemPrompt = systemPrompt,
            origin = origin,
            handoffFrom = handoffFrom,
        )
        return try {
            write(snapshot)
            SaveResult.SAVED
        } catch (e: Exception) {
            log.warn("Failed to save the session snapshot of $sessionId", e)
            SaveResult.FAILED
        }
    }

    /**
     * The agent owning a local file of [sessionId] when that is not [agent], or `null` when no
     * other agent owns any. The current snapshot decides as soon as there is one — every backup
     * of it was copied from it — and only without one are the backups, the deleted files and the
     * deleted backups read, which is the first save of a session and nothing more.
     */
    @Synchronized
    fun conflictingOwner(sessionId: String, agent: SnapshotAgent): String? {
        read(fileOf(sessionId))?.let { current ->
            return current.ownerAgentId(agent.legacyId).takeIf { it != agent.id }
        }
        val files = LocalSessionIndex.scan(directory).of(sessionId) ?: return null
        return (files.backups + files.deleted + files.deletedBackups).firstNotNullOfOrNull { file ->
            read(file.file)?.ownerAgentId(agent.legacyId)?.takeIf { it != agent.id }
        }
    }

    private fun write(snapshot: SessionSnapshot) {
        directory.mkdirs()
        val target = fileOf(snapshot.sessionId).toPath()
        val temporary = Files.createTempFile(target.parent, target.fileName.toString(), ".tmp")
        Files.write(
            temporary,
            json.encodeToString(SessionSnapshot.serializer(), snapshot).toByteArray(StandardCharsets.UTF_8),
        )
        moveAtomically(temporary, target)
    }

    /**
     * Reads the snapshot of [sessionId], or `null` when there is none, when the file is corrupt or
     * when its schema version cannot be migrated to [SESSION_SNAPSHOT_SCHEMA_VERSION].
     */
    @Synchronized
    fun load(sessionId: String): SessionSnapshot? = read(fileOf(sessionId))

    /**
     * Reads any snapshot file of the directory — a current snapshot, a backup or a deleted one —
     * with the same migration and clean up as [load]; `null` when it is missing or corrupt.
     */
    @Synchronized
    fun loadFile(file: File): SessionSnapshot? = read(file)

    private fun read(file: File): SessionSnapshot? {
        if (!file.isFile) return null
        return try {
            val document = json.parseToJsonElement(file.readText(StandardCharsets.UTF_8)) as? JsonObject ?: return null
            val version = document[SessionSnapshotMigrators.SCHEMA_VERSION_FIELD]?.jsonPrimitive?.int ?: return null
            val migrated = SessionSnapshotMigrators.migrate(document, version)
            if (migrated == null) {
                log.info("Dropping the snapshot ${file.name}: schema version $version cannot be migrated")
                return null
            }
            val snapshot = json.decodeFromJsonElement(SessionSnapshot.serializer(), migrated)
            snapshot.copy(entries = withoutPromptAttachments(snapshot.entries))
        } catch (e: Exception) {
            log.warn("Failed to read the session snapshot ${file.name}", e)
            null
        }
    }

    /**
     * Drops the attachment markup out of the recorded prompts. Snapshots written before prompts
     * were filtered hold one block per attachment (the file mention and the whole file body), and
     * those are cleaned up on read instead of through a schema migration: the entries are display
     * state, so an older file stays readable by every version.
     *
     * The chips of an entry survive this: they are the deliberate record of what was attached,
     * not the replayed markup this drops.
     */
    private fun withoutPromptAttachments(entries: List<TranscriptEntry>): List<TranscriptEntry> =
        entries.mapNotNull { entry ->
            if (entry !is UserMessageEntry) return@mapNotNull entry
            promptTextWithoutAttachments(entry.text)?.let { entry.copy(text = it) }
        }

    /**
     * Raw text of a file of the directory, as the local session search matches it; `null` when it
     * is missing or unreadable. Read under the same lock as the writes, so a file being replaced or
     * moved aside is never read half way.
     */
    @Synchronized
    fun readText(file: File): String? =
        if (!file.isFile) null else runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull()

    /**
     * Copies the current snapshot of [sessionId] to `{id}.json.{epochMillis}.backup` before a
     * replayed history replaces it (see [replaceIfChanged]), or a save one that cannot be read
     * (see [save]); `null` when there is nothing to
     * protect or the copy failed.
     */
    private fun backup(sessionId: String): File? {
        val source = fileOf(sessionId)
        if (!source.isFile) return null
        return try {
            var timestamp = clock()
            var target = siblingOf(sessionId, timestamp, BACKUP_SUFFIX)
            while (target.exists()) {
                timestamp += 1
                target = siblingOf(sessionId, timestamp, BACKUP_SUFFIX)
            }
            Files.copy(source.toPath(), target.toPath())
            target
        } catch (e: Exception) {
            log.warn("Failed to back up the session snapshot of $sessionId", e)
            null
        }
    }

    /**
     * Settles the history the agent replayed for [sessionId] against the local snapshot.
     *
     * The two are compared by the ids of their agent messages only ([sameTranscript]). When they
     * hold the same conversation the local record wins — it carries what a replay cannot
     * reproduce (stop reasons, error notices, attachment chips, ...) — and nothing is written:
     * `null` is returned. When they differ, the local snapshot is first copied to a backup, then
     * replaced by [replayed], and the new snapshot is returned for the caller to redraw it.
     *
     * A [replayed] without any message id tells nothing (an agent may reconnect without replaying
     * anything, or send no ids at all), and a failed backup must not cost the local record: both
     * keep the local snapshot as it is. A local snapshot missing ids, on the other hand, counts as
     * changed: it is backed up and replaced by the replay, which carries them.
     */
    @Synchronized
    fun replaceIfChanged(
        sessionId: String,
        replayed: List<TranscriptEntry>,
        title: String? = null,
    ): SessionSnapshot? {
        val local = read(fileOf(sessionId)) ?: return null
        if (messageIdOutline(replayed).none { it != null }) return null
        if (sameTranscript(local.entries, replayed)) return null
        backup(sessionId) ?: return null
        // The replay is the same session of the same agent: the owner of the local record stays,
        // and so do the system prompt it was created with, its origin and what it was started from.
        val snapshot = SessionSnapshot(
            sessionId = sessionId,
            title = title ?: local.title,
            entries = replayed,
            agentId = local.agentId,
            agentName = local.agentName,
            savedAt = clock(),
            systemPrompt = local.systemPrompt,
            origin = local.origin,
            handoffFrom = local.handoffFrom,
        )
        return try {
            write(snapshot)
            snapshot
        } catch (e: Exception) {
            log.warn("Failed to replace the snapshot of $sessionId with the replayed history", e)
            null
        }
    }

    /**
     * Deletes a session locally without erasing any of its files: the snapshot is renamed to
     * `{id}.json.{epochMillis}.deleted` (the time of the deletion), and each of its backups to
     * `{id}.json.{backupEpochMillis}.deleted` (the time of the backup, which dates its content).
     *
     * Backups are part of the session: left as `.backup`, a deleted session would keep showing up
     * in a search that does not include deleted sessions. The snapshot goes first, and a failure
     * there leaves the backups alone, so the session is never half visible because of this call.
     * Deleted backups ([moveBackupToDeleted]) are already out of that search and stay as they are.
     */
    @Synchronized
    fun moveToDeleted(sessionId: String) {
        val source = fileOf(sessionId)
        if (source.isFile) {
            try {
                moveAtomically(source.toPath(), freeSibling(sanitize(sessionId), clock(), DELETED_SUFFIX).toPath())
            } catch (e: Exception) {
                log.warn("Failed to move the session snapshot of $sessionId aside", e)
                return
            }
        }
        LocalSessionIndex.scan(directory).of(sessionId)?.backups?.forEach { backup ->
            try {
                val target = freeSibling(backup.sanitizedId, backup.timestamp ?: clock(), DELETED_SUFFIX)
                moveAtomically(backup.file.toPath(), target.toPath())
            } catch (e: Exception) {
                log.warn("Failed to move the backup ${backup.file.name} aside", e)
            }
        }
    }

    /**
     * Deletes one backup without erasing it: [backup] is renamed to
     * `{id}.json.{backupEpochMillis}.deleted-backup`, keeping the time it was taken at. Returns the
     * new file, or `null` when [backup] is not a backup of this directory (any more) or the move
     * failed.
     */
    @Synchronized
    fun moveBackupToDeleted(backup: File): File? {
        val file = ownFile(backup, setOf(LocalSessionKind.BACKUP)) ?: return null
        return try {
            val target = freeSibling(file.sanitizedId, file.timestamp ?: clock(), DELETED_BACKUP_SUFFIX)
            moveAtomically(file.file.toPath(), target.toPath())
            target
        } catch (e: Exception) {
            log.warn("Failed to move the backup ${backup.name} aside", e)
            null
        }
    }

    /**
     * Erases [files] for good — the backups and deleted backups of [sessionId] counted for the
     * confirmation, so a backup made since is kept. A file that is no longer such a file of
     * [sessionId] is left alone, and one that cannot be erased is logged: both end up in
     * [PermanentDeletion.failed], unless the file is simply gone already.
     */
    @Synchronized
    fun deleteBackupsPermanently(sessionId: String, files: List<File>): PermanentDeletion {
        val deleted = mutableListOf<File>()
        val failed = mutableListOf<File>()
        files.forEach { requested ->
            val file = ownFile(requested, setOf(LocalSessionKind.BACKUP, LocalSessionKind.DELETED_BACKUP))
            if (file == null || file.sanitizedId != sanitize(sessionId)) {
                if (requested.exists()) failed += requested
                return@forEach
            }
            try {
                Files.deleteIfExists(file.file.toPath())
                deleted += file.file
            } catch (e: Exception) {
                log.warn("Failed to delete the backup ${requested.name}", e)
                failed += requested
            }
        }
        return PermanentDeletion(deleted, failed)
    }

    /** [file] read as a file of this directory of one of [kinds], or `null`. */
    private fun ownFile(file: File, kinds: Set<LocalSessionKind>): LocalSessionFile? {
        if (file.absoluteFile.parentFile != directory.absoluteFile || !file.isFile) return null
        val (id, kind, timestamp) = LocalSessionIndex.parse(file.name) ?: return null
        if (kind !in kinds) return null
        return LocalSessionFile(file, id, kind, timestamp, file.length())
    }

    /** `{id}.json.{timestamp}.{suffix}`, moved on by a millisecond while that name is taken. */
    private fun freeSibling(sanitizedId: String, timestamp: Long, suffix: String): File {
        var current = timestamp
        var target = sanitizedSiblingOf(sanitizedId, current, suffix)
        while (target.exists()) {
            current += 1
            target = sanitizedSiblingOf(sanitizedId, current, suffix)
        }
        return target
    }

    /** What the session list asks about a current snapshot, as of the modification time [stamp]. */
    private data class SnapshotHead(val stamp: Long, val agentId: String?, val isExternal: Boolean)

    /** The [SnapshotHead] of the current snapshot of a path. */
    private val headCache = ConcurrentHashMap<String, SnapshotHead>()

    /**
     * The head of the current snapshot of [sessionId]; `null` without a readable one. The session
     * list asks this for every row after every turn, so the answer is kept for as long as the file
     * is not written again.
     */
    private fun headOf(sessionId: String): SnapshotHead? {
        val file = fileOf(sessionId)
        if (!file.isFile) return null
        val stamp = file.lastModified()
        headCache[file.path]?.takeIf { it.stamp == stamp }?.let { return it }
        val snapshot = read(file) ?: return null
        return SnapshotHead(stamp, snapshot.agentId, snapshot.isExternal).also { headCache[file.path] = it }
    }

    /**
     * The agent owning the current snapshot of [sessionId] (see [SessionSnapshot.ownerAgentId]);
     * `null` without a readable one.
     */
    @Synchronized
    fun ownerOf(sessionId: String, legacyAgentId: String): String? =
        headOf(sessionId)?.let { it.agentId ?: legacyAgentId }

    /**
     * `true` when a session the agent lists was not created by this plugin. [files] are its local
     * files, of whichever agent: a session another agent's tab created is the plugin's own too.
     *
     * The current snapshot decides, and an unreadable one says nothing, like one written before
     * the origin was kept. Without one, a session [isOpen] in a tab of this IDE is its own: a
     * session is only recorded once its first turn ended. Neither is a session of which backups or
     * deleted files are left. Only a session without any trace here is somebody else's.
     */
    @Synchronized
    fun isExternal(sessionId: String, files: LocalSessionFiles?, isOpen: Boolean): Boolean = when {
        files?.current != null -> headOf(sessionId)?.isExternal == true
        isOpen -> false
        else -> files == null
    }

    /**
     * The [SessionSnapshot.origin] to record for a session that is entered without a readable
     * current snapshot: the one of its newest other file, or [SessionOrigin.EXTERNAL] without any
     * local file. An unreadable file leaves the origin unknown, which is not marked.
     */
    @Synchronized
    fun originOnEntering(sessionId: String): String? {
        val files = LocalSessionIndex.scan(directory).of(sessionId) ?: return SessionOrigin.EXTERNAL
        if (files.current != null) return read(files.current.file)?.origin
        return (files.backups + files.deleted + files.deletedBackups)
            .maxByOrNull { it.timestamp ?: 0 }
            ?.let { read(it.file)?.origin }
    }

    /** Lists the directory once; see [LocalSessionIndex]. */
    @Synchronized
    fun index(): LocalSessionIndex = LocalSessionIndex.scan(directory)

    private fun siblingOf(sessionId: String, timestamp: Long, suffix: String): File =
        sanitizedSiblingOf(sanitize(sessionId), timestamp, suffix)

    private fun sanitizedSiblingOf(sanitizedId: String, timestamp: Long, suffix: String): File =
        File(directory, "$sanitizedId.json.$timestamp.$suffix")

    /** `ATOMIC_MOVE` is unsupported on a few file systems, where a plain replace is the best effort. */
    private fun moveAtomically(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            log.debug("Atomic move is unsupported here, replacing the snapshot instead", e)
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun fileOf(sessionId: String): File = File(directory, "${sanitize(sessionId)}.json")

    companion object {
        private val shared = ConcurrentHashMap<String, SessionSnapshotStore>()

        /**
         * The one store of the snapshot directory of [project]. Every tab, the session list and
         * the local session search go through it: its methods are synchronized on the instance,
         * so a second store on the same directory would read and move files without that lock.
         * Creating it brings in the files of earlier versions, before anything reads the directory.
         */
        fun forProject(project: Project): SessionSnapshotStore {
            val directory = directoryFor(project).absoluteFile
            return shared.computeIfAbsent(directory.path) {
                runCatching {
                    val sources = LegacySessionMigration.sources(PathManager.getSystemDir().toFile(), project.getProjectCacheFileName())
                    LegacySessionMigration.migrate(sources, directory)
                }.onFailure { Logger.getInstance(SessionSnapshotStore::class.java).warn("Failed to migrate session files", it) }
                SessionSnapshotStore(directory)
            }
        }

        private const val BACKUP_SUFFIX = "backup"
        private const val DELETED_SUFFIX = "deleted"
        private const val DELETED_BACKUP_SUFFIX = "deleted-backup"

        private val ILLEGAL_FILENAME_CHARS = Regex("[^A-Za-z0-9_.-]")

        /** File name stem of [sessionId]; also the key of [LocalSessionIndex]. */
        internal fun sanitize(sessionId: String): String = sessionId.replace(ILLEGAL_FILENAME_CHARS, "_")

        /**
         * Same conversation as far as a replay can tell: both transcripts hold the same agent
         * messages, by id and in the same order ([messageIdOutline]). A message without an id
         * cannot be matched, so any `null` makes the transcripts differ.
         *
         * Contents are not compared: the ids are stable between a live turn and its replay,
         * whereas the text, the way it is split into entries, the turn boundaries and everything
         * around the messages are not. Prompts are left out too: a prompt sent from the IDE has
         * no id of its own.
         */
        internal fun sameTranscript(before: List<TranscriptEntry>, after: List<TranscriptEntry>): Boolean {
            val local = messageIdOutline(before)
            val replayed = messageIdOutline(after)
            if (local.any { it == null } || replayed.any { it == null }) return false
            return local == replayed
        }

        /**
         * Ids of the `agent_message` entries, in order, one per message: consecutive entries of
         * the same message (split by a tool call or a thought in between) count once.
         */
        internal fun messageIdOutline(entries: List<TranscriptEntry>): List<String?> {
            val ids = mutableListOf<String?>()
            for (entry in entries) {
                if (entry !is AgentMessageEntry) continue
                val id = entry.messageId
                if (id != null && ids.lastOrNull() == id) continue
                ids += id
            }
            return ids
        }

        /** Directory of [project] holding its snapshots, which survives an update of the IDE. */
        fun directoryFor(project: Project): File = PluginDataDirectories.sessions(project)
    }
}
