package com.tsuty.sandboxagent.ui.transcript

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * What the transcript document asks the host to do: everything that needs the IDE (opening a file,
 * the diff viewer, the clipboard) or the agent (answering a permission, sending a prompt).
 *
 * Like [TranscriptEvent] this is plain Kotlin: a different host only has to map the same JSON.
 */
@Serializable
sealed interface TranscriptAction

/** The document finished loading and is ready to receive events. */
@Serializable
@SerialName("ready")
data object ReadyAction : TranscriptAction

@Serializable
@SerialName("openFile")
data class OpenFileAction(val path: String, val line: Int? = null) : TranscriptAction

/** Opens `ToolCall.diffs[diffIndex]` of the tool call in the platform diff viewer. */
@Serializable
@SerialName("openDiff")
data class OpenDiffAction(val toolCallId: String, val diffIndex: Int) : TranscriptAction

@Serializable
@SerialName("openUrl")
data class OpenUrlAction(val url: String) : TranscriptAction

/** Follows an attachment chip of a `You` block, addressed by `PromptAttachment.key`. */
@Serializable
@SerialName("openAttachment")
data class OpenAttachmentAction(val key: String) : TranscriptAction

/** Copies the Markdown source of a block; the document only knows its id, the host keeps the text. */
@Serializable
@SerialName("copyBlock")
data class CopyBlockAction(val id: String) : TranscriptAction

/** Copies a piece of text the document has itself, e.g. one code block of an answer. */
@Serializable
@SerialName("copyText")
data class CopyTextAction(val text: String) : TranscriptAction

/** Answers the pending `session/request_permission` of a card. */
@Serializable
@SerialName("permission")
data class PermissionAction(val id: String, val optionId: String) : TranscriptAction

/**
 * Answers the pending `elicitation/create` of a card: [action] is `accept`, `decline` or `cancel`,
 * and [content] holds the values of the form for `accept`.
 */
@Serializable
@SerialName("elicitation")
data class ElicitationAction(val id: String, val action: String, val content: JsonObject? = null) : TranscriptAction

/** Parsing of the actions, so a document that speaks an older protocol cannot break the host. */
object TranscriptProtocol {

    /**
     * Version of the events and actions as a document outside the IDE sees them (a remote
     * control, see `RemoteTranscriptAssets`): raised whenever either changes incompatibly.
     */
    const val VERSION: Int = 1

    val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        classDiscriminator = "type"
    }

    /**
     * [events] as the document takes them, sent at [now]: an open group carries how long it has
     * run so far (see [GroupEvent.sentAt]), however long ago it was posted.
     */
    fun encode(events: List<TranscriptEvent>, now: Long = System.currentTimeMillis()): String =
        json.encodeToString(
            ListSerializer(TranscriptEvent.serializer()),
            events.map { if (it is GroupEvent) it.sentAt(now) else it },
        )

    /** `null` for a message this host does not understand. */
    fun decodeAction(payload: String): TranscriptAction? =
        runCatching { json.decodeFromString<TranscriptAction>(payload) }.getOrNull()
}
