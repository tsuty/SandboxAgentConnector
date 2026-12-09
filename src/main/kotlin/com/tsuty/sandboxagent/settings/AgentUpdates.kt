package com.tsuty.sandboxagent.settings

/**
 * Whether the ACP registry ships a newer version of an enabled agent, and the entry that runs it.
 *
 * The same offer as the `Update` button of the settings ([AgentSelector]), made where an agent is
 * actually started: a tab notices it when it opens (see `AgentUpdateNotifier`), so a new version
 * is learnt of without opening the settings. Nothing is ever taken without being accepted.
 */
object AgentUpdates {

    /**
     * The registry entry of [entry] when it ships another version than the one [entry] pins, or
     * `null`. Versions are compared for equality only, as the settings dialog does: the registry
     * names the version it ships, which is the one to run, whatever its number says.
     *
     * Never offered for a `binary` agent, whose typed command pins nothing — nor when the
     * registry has since moved the agent to `binary`, which would drop the command that runs it —
     * nor for [skippedVersion], the version the user asked not to be told of again.
     */
    fun available(entry: AgentEntry, registry: List<AcpAgent>, skippedVersion: String? = null): AcpAgent? {
        val current = entry.agent()
        if (current.launcher.isCustom) return null
        val latest = registry.firstOrNull { it.id == entry.id } ?: return null
        if (latest.launcher.isCustom || latest.version.isBlank()) return null
        if (latest.version == current.version || latest.version == skippedVersion) return null
        return latest
    }

    /**
     * [entry] moved to [latest], keeping what it ran so far to go back to (see [reverted]). The
     * drawing stays unless the registry entry now points at another file, which then has to be
     * downloaded again (as [AgentListEdits.update] does).
     */
    fun updated(entry: AgentEntry, latest: AcpAgent): AgentEntry {
        val iconSvg = if (latest.iconUrl.orEmpty() == entry.iconUrl) entry.iconSvg else ""
        return AgentEntry.of(entry.agent().updatedTo(latest), iconSvg)
    }

    /**
     * [entry] back on the version it ran before its last update, or `null` when there is none.
     * Only what is started changes: the name and the drawing are the agent's, not a version's.
     */
    fun reverted(entry: AgentEntry): AgentEntry? =
        entry.agent().reverted()?.let { AgentEntry.of(it, entry.iconSvg) }
}
