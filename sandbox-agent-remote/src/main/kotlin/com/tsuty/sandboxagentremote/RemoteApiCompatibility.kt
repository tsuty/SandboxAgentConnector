package com.tsuty.sandboxagentremote

import com.tsuty.sandboxagent.remote.SandboxAgentRemoteControl

/**
 * Whether the installed Sandbox Agent Connector offers the remote control API this plugin was
 * built against. `<depends>` cannot name a version, so it is checked at runtime.
 */
object RemoteApiCompatibility {

    /** The version this plugin was compiled against: the constant is inlined at compile time. */
    const val EXPECTED: Int = SandboxAgentRemoteControl.API_VERSION

    /** `null` when [actual] is the expected version, otherwise what to tell the user. */
    fun problem(actual: Int?): String? = when (actual) {
        EXPECTED -> null
        null -> "The installed Sandbox Agent Connector has no remote control API. " +
            "Update it to the version released with Sandbox Agent Remote."
        else -> "Sandbox Agent Remote needs version $EXPECTED of the remote control API, " +
            "and the installed Sandbox Agent Connector offers version $actual. " +
            "Install the versions of both plugins that were released together."
    }

    /**
     * The version the installed Sandbox Agent Connector offers, `null` when it has no API at all
     * (a release older than the API, where its classes are missing).
     */
    fun installedVersion(): Int? = try {
        SandboxAgentRemoteControl.getInstance().apiVersion
    } catch (_: LinkageError) {
        null
    }
}
