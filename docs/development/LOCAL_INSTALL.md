# Sandbox Agent Connector Local Installation Guide

This document provides step-by-step instructions for building the `SandboxAgentConnector` plugin from source and installing it into your local JetBrains IDE via "Install Plugin from Disk".

Publishing and signing for JetBrains Marketplace (`publishPlugin` / `signPlugin`) are not performed, as they are unnecessary for local installation.

---

## 1. Prerequisites

| Item | Requirement |
|---|---|
| JDK | JDK 25 (`javaVersion=25` in `../../gradle.properties` is applied via `kotlin { jvmToolchain(25) }`). Gradle must be able to resolve a JDK 25 toolchain (the JVM that runs Gradle itself only needs 17 or higher) |
| Build Tool | Bundled Gradle Wrapper (`./gradlew`) |
| Target IDE | JetBrains IDE with build number `261` (2026.1 branch) or later, with the Markdown and Web Browser (JCEF) plugins enabled (IntelliJ IDEA, GoLand, WebStorm, PyCharm, etc.) |
| Network | Required during the initial build to download the IntelliJ Platform and dependencies |

The plugin declares three mandatory dependencies (`com.intellij.modules.platform`, `org.intellij.plugins.markdown` and `com.intellij.modules.jcef`) and one optional dependency (`org.jetbrains.plugins.terminal`).
The Markdown plugin is bundled with most JetBrains IDEs, so the plugin can also be used in IDEs tailored for specific languages, but it **cannot be installed or enabled in IDEs where the Markdown plugin is missing or disabled**. The same goes for the bundled Web Browser (JCEF) plugin from 2026.2 on; in 2026.1 JCEF is part of the platform.
The Terminal plugin is used for the "Open Sandbox Terminal" feature; if it is missing, that specific feature will be unavailable, but the rest of the plugin will function normally.

---

## 2. Building

Run the following command in the repository root:

```bash
./gradlew clean buildPlugin
```

Artifact:

```
build/distributions/SandboxAgentConnector-0.0.1.zip
```

The `0.0.1` part corresponds to `pluginVersion` in `../../gradle.properties`.

Internal structure of the ZIP (`unzip -l build/distributions/SandboxAgentConnector-0.0.1.zip`):

```
SandboxAgentConnector/lib/SandboxAgentConnector-0.0.1-searchableOptions.jar
SandboxAgentConnector/lib/SandboxAgentConnector-0.0.1.jar
SandboxAgentConnector/lib/kotlinx-serialization-core-jvm-1.11.0.jar
SandboxAgentConnector/lib/kotlinx-serialization-json-jvm-1.11.0.jar
```

> The initial clean build takes about 2 minutes because `buildSearchableOptions` launches a headless IDE.
> Subsequent builds reuse the Configuration Cache and complete in a few hundred milliseconds.
> (These timings are rough estimates and depend on your machine and network.)

### Optional: Pre-installation Verification

```bash
./gradlew verifyPluginProjectConfiguration   # Verify project configuration
./gradlew verifyPluginStructure              # Verify ZIP structure and plugin.xml
./gradlew verifyPlugin                       # Verify binary compatibility using Plugin Verifier
```

The report from `verifyPlugin` will be generated at `build/reports/pluginVerifier/<IDE build number>/report.html`.
Verification targets are explicitly configured in `../../build.gradle.kts` under `pluginVerification { ides { ... } }` (the baseline IntelliJ IDEA 2026.1.5.3 and the latest release 2026.3.2, both as IU).
As of version 0.0.1, there are **0 compatibility issues (Compatible)** for both IDEs.

---

## 3. Installation to IDE

1. Launch your target IDE.
2. Open `Settings/Preferences` (macOS: `⌘,` / Windows & Linux: `Ctrl+Alt+S`).
3. Select `Plugins` in the left sidebar.
4. Click the gear icon **⚙** at the top and select `Install Plugin from Disk...`.
5. In the file chooser dialog, select `../../build/distributions/SandboxAgentConnector-0.0.1.zip`.
   (Do not extract the ZIP file; select the ZIP file directly.)
6. When the `Restart IDE` button appears, click it to restart the IDE.

---

## 4. Verification (Smoke Check)

After restarting, verify the following points:

1. **Tool Window**
   - `Sandbox Agent` is displayed on the right sidebar of the IDE.
   - Clicking it opens the tool window.
   - If it is not displayed, you can open it via `View → Tool Windows → Sandbox Agent`.
2. **Settings Page**
   - `Settings/Preferences → Tools → Sandbox Agent Connector` exists.
   - You can configure the sandbox CLI path, agent execution command, etc.
3. **Plugin List**
   - `Sandbox Agent Connector` (version `0.0.1`) is listed and enabled under `Settings/Preferences → Plugins → Installed`.

---

## 5. Updating, Uninstalling, and Reinstalling

### Updating (Replacing with the same version number)

If you overwrite-install a ZIP when the same plugin ID (`com.tsuty.sandboxagent`) is already installed, older JAR files may remain depending on the environment.
To ensure a clean replacement, uninstall the plugin first.

1. Select `Sandbox Agent Connector` under `Settings → Plugins → Installed`.
2. Click the gear icon **⚙** → `Uninstall`.
3. Restart the IDE.
4. Install the new ZIP via `Install Plugin from Disk...` and restart the IDE again.

### Distributing with an Incremented Version

Update `pluginVersion` in `../../gradle.properties`, run `./gradlew clean buildPlugin`, and install the newly named ZIP file.

### Uninstalling

Perform only steps 1 to 3 above. Configuration values (`SandboxAgentSettingsState`) remain in the IDE's configuration directory, so they will be preserved upon reinstallation.

---

## 6. Compatibility Policy

- `pluginSinceBuild=261` — Can be installed on IDE build `261` (2026.1 branch) and later.
  Support covers the IDE releases of the last year: when a release line turns one year old, `pluginSinceBuild`, `platformVersion`, the lower bound of the verification targets and Kotlin `apiVersion` (the Kotlin bundled with that IDE) move up together.
- `until-build` is **intentionally not specified**.
  This ensures future IDE builds will not reject the plugin as "incompatible" and can be installed directly.
- The build platform is fixed to `platformVersion=2026.1.5.3` (`IU`; IntelliJ IDEA has no IC distribution from 2026.1 on).
  It is the oldest supported IDE, and we mechanically check for missing APIs in newer IDEs using Plugin Verifier.
- The mandatory dependencies are `com.intellij.modules.platform`, `org.intellij.plugins.markdown` and `com.intellij.modules.jcef`, which are bundled with most IDEs.
  Therefore the plugin can be installed not only on IntelliJ IDEA, but also on GoLand, WebStorm, PyCharm, etc. — as long as the Markdown and Web Browser (JCEF) plugins are present and enabled.
- The optional dependency `org.jetbrains.plugins.terminal` is used to provide the sandbox terminal feature within the IDE.

---

## 7. Troubleshooting

### "Plugin is incompatible" is displayed

- The target IDE build number may be older than `261`.
  Check your build number under `Help → About`. Versions `253.x` and earlier are not supported.
- Check whether an extracted directory or a standalone JAR was selected instead of the ZIP file.
  Make sure to select `SandboxAgentConnector-<version>.zip`.

### Tool window is not displayed

- Check whether the plugin is disabled under `Settings → Plugins → Installed`.
- Check whether the required `Markdown` or `Web Browser (JCEF)` plugin is disabled; if one is, this plugin is automatically disabled as well.
- Try opening via `View → Tool Windows → Sandbox Agent`.
- If it still does not appear, check `idea.log` for exceptions (see below).

### Kotlin stdlib Exceptions (`NoSuchMethodError` / `ClassNotFoundException`, etc.)

The plugin does not bundle the Kotlin standard library: it uses the one bundled with the IDE
(`kotlin-stdlib-*.jar` must not appear in `lib/` of the generated ZIP).
`../../build.gradle.kts` pins `apiVersion` to the Kotlin version bundled with the oldest supported IDE
(`KOTLIN_2_3`: 2026.1 ships Kotlin 2.3.20), as the official documentation (*Kotlin for Plugin Development*) recommends.
An exception like this therefore usually means `apiVersion` is newer than the Kotlin bundled with the IDE; keep it in step with `pluginSinceBuild`.

### Nothing happens after installation / Error dialog appears at startup

Check `idea.log`. The fastest way to open it from the IDE is `Help → Show Log in Finder/Explorer` (or `Help → Collect Logs and Diagnostic Data`).

Example paths (`<Product>` refers to the product directory such as `IntelliJIdea2026.1`):

| OS | Path |
|---|---|
| macOS | `~/Library/Logs/JetBrains/<Product>/idea.log` |
| Linux | `~/.cache/JetBrains/<Product>/log/idea.log` |
| Windows | `%LOCALAPPDATA%\JetBrains\<Product>\log\idea.log` |

Search for `com.tsuty.sandboxagent` to filter stack traces originating from this plugin.

### Use the Sandbox for Development Verification

If you want to verify behavior without modifying your main IDE environment, launch the sandbox IDE:

```bash
./gradlew runIde
```

The plugin is placed in `build/idea-sandbox/<ide-build>/plugins/SandboxAgentConnector/lib/`, and settings/logs are isolated under the sandbox directory (`build/idea-sandbox/<ide-build>/log/idea.log`).

---

## 8. Final Verification Checklist on Actual IDE

Follow and check off each item below in order:

- [ ] `./gradlew clean buildPlugin` finishes with `BUILD SUCCESSFUL`
- [ ] `../../build/distributions/SandboxAgentConnector-0.0.1.zip` exists
- [ ] Target IDE's build number in `Help → About` is `261` or later
- [ ] The `Markdown` and (2026.2 or later) `Web Browser (JCEF)` plugins are enabled under `Settings → Plugins` in the target IDE
- [ ] Successfully selected the ZIP via `Settings → Plugins → ⚙ → Install Plugin from Disk...`
- [ ] Clicked `Restart IDE` and the IDE restarted normally
- [ ] `Sandbox Agent Connector 0.0.1` appears in `Settings → Plugins → Installed` in an enabled state
- [ ] `Sandbox Agent` tool window appears on the right sidebar of the IDE and opens upon clicking
- [ ] The settings page at `Settings → Tools → Sandbox Agent Connector` opens and values can be saved
- [ ] `idea.log` has no ERROR / exceptions originating from `com.tsuty.sandboxagent`
- [ ] (Optional) Start a session with the configured agent command and receive a response

---

## 9. Sandbox Agent Remote (smartphone access)

**Sandbox Agent Remote** is a separate plugin, built from `sandbox-agent-remote/` in this repository, that lets a smartphone on the same LAN read the open chats of Sandbox Agent Connector, send prompts, stop a turn and answer permission requests and questions from its browser.
It is optional: Sandbox Agent Connector itself never opens a port. The design is described in `REMOTE_COMPANION.md`.

> **Before trying it:** while it runs, a paired phone can do everything you can do in the tool window, including allowing the agent to change files, and the connection is plain HTTP — anyone on the same network could read it.
> Use it on a network you trust (your home Wi-Fi), and stop it when you do not need it.

### Building

```bash
./gradlew :sandbox-agent-remote:buildPlugin
```

Artifact:

```
sandbox-agent-remote/build/distributions/SandboxAgentRemote-0.0.1.zip
```

The version is `remotePluginVersion` in `../../gradle.properties`, separate from Sandbox Agent Connector's.
`./gradlew buildPlugin` without a project path builds both ZIPs.

### Trying it without touching your IDE

```bash
./gradlew :sandbox-agent-remote:runIde
```

This starts a sandbox IDE with **both** plugins installed (Sandbox Agent Connector of the same commit, and Sandbox Agent Remote).
Its log is `sandbox-agent-remote/build/idea-sandbox/<ide-build>/log/idea.log`.

### Installing into your IDE

1. Install Sandbox Agent Connector first (sections 2 and 3). Sandbox Agent Remote depends on it and cannot be installed without it.
2. Install `SandboxAgentRemote-<version>.zip` the same way (`Settings → Plugins → ⚙ → Install Plugin from Disk...`) and restart the IDE.
3. Both plugins have to come from the same commit: Sandbox Agent Remote checks the version of the API of Sandbox Agent Connector when it starts, and on a mismatch it shows an error notification and does nothing.

To uninstall, remove Sandbox Agent Remote (Sandbox Agent Connector keeps working without it). Uninstalling Sandbox Agent Connector disables Sandbox Agent Remote as well.

### Trying it with a phone

What you need: the computer and the phone on **the same network** (for example the same home Wi-Fi), and a chat connected in the Sandbox Agent tool window.

1. Click the **phone icon** in the status bar at the bottom of the IDE window. The `Smartphone Access` dialog opens.
2. Under `Listen on:`, pick the address of the network the phone is on (usually the Wi-Fi interface, e.g. `192.168.1.20 (en0)`), then click `Start`. The icon turns green.
3. Scan the QR code with the phone's camera and open the address it shows. The code is valid once, for 5 minutes; `Regenerate` shows a new one.
4. The IDE asks `Allow this device to operate Sandbox Agent?` with the phone's browser and address. Click `Allow` if it is your phone.
5. On the phone: pick a project, then a chat. The transcript appears as in the tool window; write a prompt and tap `Send`, tap `Stop` while a turn runs, and answer permission cards and questions in the transcript.
6. Click `Stop` in the dialog when you are done.

Only one phone can be paired at a time: allowing another one disconnects the first, and `Revoke` disconnects the paired one.
Nothing is remembered: after `Stop` or an IDE restart the phone has to be paired again.
This is per IDE: with two IDEs running (IntelliJ IDEA and GoLand, say), each has its own server, port and pairing, and one phone can be paired with both and switch between their addresses.

### When it stops on its own

The server stops by itself, and the IDE shows a notification with the reason, when:

- the network changes (the address it listened on is gone, another default gateway, or the same addresses on another router);
- the computer was asleep;
- the phone was not used for an hour (opening a chat, sending, `Stop` or an answer counts; an open chat by itself does not).

It also stops, without a notification, when the IDE exits or one of the two plugins is unloaded.
Locking the computer's screen does not stop it. The phone shows `Disconnected`; start again and scan a new code.

### Permissions of the OS

The IDE (in `runIde`, the `java` process) listens for connections, so the OS may ask about it the first time:

- **macOS**: with the firewall on, `Do you want the application to accept incoming network connections?` — click `Allow`. macOS may also ask about access to the local network.
- **Windows**: Windows Defender Firewall asks whether to allow the app on networks — allow it for **private** networks.

If you refused, the phone cannot reach the IDE; change the decision in the firewall settings of the OS.

### Troubleshooting

| Symptom | What to check |
|---|---|
| `runIde` shows only a Java icon in the Dock, no window, and `Quit` does nothing | The IDE hung while starting (seen once on the first start of a new sandbox, in a deadlock of the platform, not of the plugins). Find the process with `jps -lv \| grep sandbox-agent-remote`, stop it with `kill -9 <pid>` and run `runIde` again. To report it, first save a thread dump with `jcmd <pid> Thread.print > threads.txt` |
| The phone cannot open the address | The phone is on the same Wi-Fi (not on mobile data or a guest network); the network does not isolate its clients (guest networks, many office and hotel networks do); the address picked under `Listen on:` is the one of that network (not a VPN); the firewall of the OS allows the IDE |
| `Pairing was not allowed` | The code expired, was used already, or `Deny` was clicked: click `Regenerate` and scan again |
| `This phone is not paired (any more)` | The server was stopped and started again, or another phone was paired: scan a new code |
| `Disconnected` | The server stopped (see above); the reason is in the IDE notification and in the dialog |
| The project cannot be opened on the phone | Only projects with a connected chat can be opened; Read Only tabs are not listed |
| No phone icon in the status bar | Check that the widget is enabled (right-click the status bar) and that the plugin is enabled in `Settings → Plugins` |

Search `idea.log` for `com.tsuty.sandboxagentremote` (the companion) and `com.tsuty.sandboxagent.remote` (the API in Sandbox Agent Connector, which logs every action taken from the phone).

### Checklist

- [ ] `./gradlew :sandbox-agent-remote:buildPlugin` finishes with `BUILD SUCCESSFUL`
- [ ] Sandbox Agent Connector and Sandbox Agent Remote from the same commit are installed and enabled (or `./gradlew :sandbox-agent-remote:runIde` is running)
- [ ] The phone icon appears in the status bar, and the dialog lists the address of the network the phone is on
- [ ] After `Start`, the tool window says `Remote control: Smartphone on the same LAN (Sandbox Agent Remote)`
- [ ] The phone opens the QR code's address, the IDE asks for approval, and after `Allow` the phone lists the projects
- [ ] The chat shows the transcript in the colors of the IDE; a prompt sent from the phone appears in the tool window and the answer streams to the phone
- [ ] `Stop` on the phone stops a running turn; a permission card answered on the phone is answered in the IDE as well
- [ ] After turning the phone's screen off and on, the chat comes back with the whole transcript
- [ ] `Stop` in the dialog shows `Disconnected` on the phone, and the tool window no longer says `Remote control`
