package com.tsuty.sandboxagent.settings

import com.tsuty.sandboxagent.acp.ProbeResult

/**
 * Removes the download of an agent that `npx` / `uvx` keeps inside the sandbox, so its next start
 * installs it again.
 *
 * Both launchers install a package once and start it from their cache from then on, even when
 * that install is broken — `npm` skips an optional dependency it fails to download without
 * failing, and a platform specific binary of an agent is shipped exactly that way. Only the
 * agent's own package is removed: the other agents keep their download.
 *
 * - `npx` installs every package spec into a directory of its own under `<npm cache>/_npx/`, named
 *   by a hash nobody can compute back. The directories holding the package are found by looking
 *   into them, which needs a shell; the script is fixed and the package name reaches it as `$1`,
 *   never as part of the script, so nothing typed or downloaded is ever read as shell code.
 * - `uvx` has `uv cache clean <package>`, which is run directly.
 *
 * A `binary` agent has nothing cached: the plugin installed nothing for it.
 */
object AgentCache {

    /** Bound of a clean; removing a few hundred megabytes is quick, a hung CLI proves nothing. */
    const val TIMEOUT_SECONDS: Long = 120

    /**
     * Removes every `_npx` directory that holds the package `$1` and reports how many it removed.
     * `npm config get cache` is asked rather than `~/.npm` assumed, since the cache can be moved.
     */
    private val NPX_SCRIPT = """
        cache=${'$'}(npm config get cache 2>/dev/null) || cache=
        [ -n "${'$'}cache" ] || cache="${'$'}HOME/.npm"
        removed=0
        for dir in "${'$'}cache"/_npx/*/; do
          [ -e "${'$'}{dir}node_modules/${'$'}1/package.json" ] || continue
          rm -rf "${'$'}dir" || exit 1
          removed=${'$'}((removed + 1))
        done
        echo "Removed ${'$'}removed cached install(s) of ${'$'}1 from ${'$'}cache/_npx"
    """.trimIndent()

    /** Whether [agent] has a download to remove at all. */
    fun isSupported(agent: AcpAgent): Boolean = arguments(agent) != null

    /**
     * The command run inside the sandbox to remove the download of [agent], as the argument vector
     * after `<cli> exec -i <name>`; `null` for an agent nothing is cached for.
     */
    fun arguments(agent: AcpAgent): List<String>? {
        val name = packageBaseName(agent) ?: return null
        return when (agent.launcher) {
            AgentLauncher.NPX -> listOf("sh", "-c", NPX_SCRIPT, "sh", name)
            AgentLauncher.UVX -> listOf("uv", "cache", "clean", name)
            AgentLauncher.BINARY -> null
        }
    }

    /**
     * The package of [agent] without the version it pins: `@scope/name@1.0.0` → `@scope/name`
     * for `npx`, `name==1.0.0` or `name@1.0.0` → `name` for `uvx`. `null` when there is none.
     */
    fun packageBaseName(agent: AcpAgent): String? {
        val spec = agent.packageName.trim()
        val name = when (agent.launcher) {
            AgentLauncher.NPX -> {
                val at = spec.indexOf('@', startIndex = if (spec.startsWith("@")) 1 else 0)
                if (at < 0) spec else spec.substring(0, at)
            }
            AgentLauncher.UVX -> PYTHON_NAME.find(spec)?.value.orEmpty()
            AgentLauncher.BINARY -> return null
        }
        return name.takeIf { it.isNotBlank() && it != "@" }
    }

    /** What the clean of [agentName] in [sandboxName] came to, for a notification. */
    fun resultMessage(agentName: String, sandboxName: String, result: ProbeResult): String = buildString {
        when {
            result.succeeded -> append("Cleared the cached download of $agentName in sandbox \"$sandboxName\".")
            result.timedOut -> append(
                "Clearing the cached download of $agentName in sandbox \"$sandboxName\" did not finish within ${TIMEOUT_SECONDS}s.",
            )
            else -> append(
                "Clearing the cached download of $agentName in sandbox \"$sandboxName\" failed (exit code ${result.exitCode}).",
            )
        }
        result.output.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { lines ->
            append('\n')
            append(lines.joinToString("\n"))
        }
    }

    /** A Python distribution name: the part of a requirement before any version or extra. */
    private val PYTHON_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*")
}
