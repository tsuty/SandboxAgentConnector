plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
rootProject.name = "SandboxAgentConnector"

// Sandbox Agent Remote, the companion plugin that lets a phone on the same LAN operate the chats
// (docs/development/REMOTE_COMPANION.md). It is built into a ZIP of its own.
include("sandbox-agent-remote")
