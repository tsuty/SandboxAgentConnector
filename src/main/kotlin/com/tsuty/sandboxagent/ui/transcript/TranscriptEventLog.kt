package com.tsuty.sandboxagent.ui.transcript

/**
 * What a transcript document has to be told to show the session as it is now: every event since
 * the last [ResetEvent], with what a newer event made stale dropped (see [record]).
 *
 * The events are a patch protocol, so a fresh document — one loaded again, or a remote one that
 * just connected — is filled by replaying this log after a reset. The events themselves are
 * immutable and shared, so several logs of the same transcript only cost their lists.
 *
 * Not thread safe: the transcript runs on the EDT.
 */
class TranscriptEventLog {

    private val entries = mutableListOf<TranscriptEvent>()

    val size: Int get() = entries.size

    /** A copy of the log, oldest first. */
    fun events(): List<TranscriptEvent> = entries.toList()

    /** A copy of the entries from [index] on. */
    fun eventsFrom(index: Int): List<TranscriptEvent> = entries.subList(index.coerceIn(0, entries.size), entries.size).toList()

    /**
     * Appends [event], dropping what it makes stale — the log is replayed, so it keeps what the
     * transcript is, not how it came to be.
     *
     * A [ResetEvent] drops the entries before it, the theme and the agent excepted: neither the
     * colors nor who the agent is are part of what a reset clears, and the host only sends them
     * again when the IDE theme or the settings change. A Markdown rendering of a stream
     * ([BlockHtmlEvent]) covers every chunk of it before, and every earlier rendering.
     *
     * [onRemoved] is told the index of every dropped entry, at the time it was dropped.
     */
    fun record(event: TranscriptEvent, onRemoved: (Int) -> Unit = {}) {
        when (event) {
            is ThemeEvent -> forget(onRemoved) { it is ThemeEvent }
            is AgentEvent -> forget(onRemoved) { it is AgentEvent }
            is ResetEvent -> forget(onRemoved) { it !is ThemeEvent && it !is AgentEvent }
            is BlockHtmlEvent -> forget(onRemoved) {
                (it is StreamEvent && it.id == event.id) || (it is BlockHtmlEvent && it.id == event.id)
            }
            else -> Unit
        }
        entries += event
    }

    /** Drops every entry [stale] answers for; [onRemoved] is told the index of each. */
    fun forget(onRemoved: (Int) -> Unit = {}, stale: (TranscriptEvent) -> Boolean) {
        var index = 0
        while (index < entries.size) {
            if (!stale(entries[index])) {
                index++
                continue
            }
            entries.removeAt(index)
            onRemoved(index)
        }
    }
}
