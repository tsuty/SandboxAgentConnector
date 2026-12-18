# Sandbox Agent Remote — Design Note

Status: implemented (§11); the checks on real machines of §10 are pending.
Scope: **Sandbox Agent Remote** (`com.tsuty.sandboxagent.remote`), a companion plugin that lets a
smartphone on the same LAN operate the chats of Sandbox Agent Connector from its browser. It is
the first consumer of the [Remote Control API](REMOTE_CONTROL_API.md) and the only part of the
project that opens a port.

---

## 1. Why

A turn can run for a long time, and an agent often stops to ask. A user who stepped away from the
desk wants to see what the agent does and to answer it from the phone in their pocket — at home,
on the same network as the computer, not from anywhere on the internet. A service relaying the IDE
through the internet would make the chats reachable from everywhere; this plugin keeps them
reachable only from a device that was paired in front of the screen, and only while both stay on
the same LAN.

Sandbox Agent Connector itself never opens a port (its point is isolation). Everything about the
network lives here, in a plugin a user installs only when they want it.

## 2. Decisions

| Topic | Decision |
| --- | --- |
| Reach | The phone and the computer on **the same LAN** (a home network). Different networks (a phone on mobile data, an office with client isolation) are not supported. No relay, no internet exposure. |
| Client | **A browser only.** No app for the phone: store distribution and review are out of proportion. |
| Transport | **Plain HTTP, no TLS.** Someone on the same LAN could read the traffic and steal the session cookie; that risk is accepted, and limited to the time the server runs (§8). Self-signed HTTPS would mean a warning on every visit or a CA installed on the phone; it may be offered later as an option. |
| Consequences of HTTP | The page is not a secure context: no `navigator.clipboard`, Service Worker (PWA), Web Notifications or Web Crypto. Copying uses `document.execCommand('copy')`. |
| Power of a paired device | **The same as the user at the IDE** (Remote Control API §2): it answers permission cards, so the agent may write to the workspace. Pairing is therefore approved at the IDE, for one device (§5). |
| One server | One server per IDE process (an application service), for every open project. Two JetBrains IDEs running at the same time run a server each, on ports the OS picks, paired separately; one phone can be paired with both (§6.2). |
| Listening address | The user picks the network interface and its address when starting; **never `0.0.0.0`**, so other networks of the computer (a VPN, a second adapter) do not see it. The port is a free one, picked anew at every start. |
| Off by default | Nothing listens until the user starts it, and starting is not remembered across IDE restarts. |
| Discovery | None (no mDNS): the QR code carries the address. |
| Server | `com.sun.net.httpserver` of the JetBrains Runtime. The IDE's built-in server listens on localhost only and is shared with the IDE, so it is not used. |
| QR code | [Nayuki qrcodegen](https://www.nayuki.io/page/qr-code-generator-library) (MIT), a single class, bundled. |
| Language | English, like the rest of the plugin. |

## 3. What the phone can do

The phone follows the shape of the IDE: the projects → a project → its chat tabs.

* **Projects**: every open project is listed; only those with a connected tab can be opened
  (`RemoteProject.hasConnectedTab`). The phone never opens a project, a tool window or a sandbox.
* **Tabs**: the connected tabs of the project, with the titles and the order of the IDE, each
  marked while a turn runs or an answer is awaited. Read Only tabs are not listed.
* **A chat**: its transcript, drawn by the bundled transcript document (the same HTML, CSS and
  script as the tool window, taken from the API at runtime), a prompt field with `Send`, and
  `Stop` while a turn runs. Permission cards, question cards and choice lists are answered in the
  transcript, as in the IDE.
* **Not offered** (the API offers none of it): the session history, a new session, Mode / Model,
  attachments, files. The links of the transcript (files, diffs, attachments, web links) do
  nothing; a code block's copy button works on the phone, the `Copy` of a whole answer does not
  (its Markdown stays in the IDE).
* **One turn at a time**: a prompt while a turn runs is refused with `A turn is running`; a turn
  started from the phone shows as running in the IDE.

## 4. The IDE side

* **Status bar widget** (every project frame): a phone icon, green while the server runs. A click
  opens the dialog.
* **Dialog**:
  * Stopped: what the feature does and that the traffic is not encrypted; why it stopped last time
    (when it stopped on its own, highlighted, until the next start); the address to listen on (a
    list of the interfaces with their IPv4 / IPv6 addresses, loopback and link-local left out);
    `Start`.
  * Running: `Listening on <address>:<port>`; while no device is paired, the QR code with
    `Valid until <time>` and `Regenerate`; once paired, the device (its User-Agent, its address,
    when it was paired) with `Revoke`; `Stop`.
* **Pairing approval**: a modal dialog of the IDE — `Allow this device to operate Sandbox Agent?`
  with the User-Agent and the address of the device.
* **Remote Control API**: a session is opened on `Start` (display name `Smartphone on the same
  LAN`) and closed on stop, so the tool windows show `Remote control: Smartphone on the same LAN
  (Sandbox Agent Remote)` exactly while the server runs.
* **API version**: checked when the plugin starts. On a mismatch the widget says so in its
  tooltip and stays disabled, and a notification names both versions.

## 5. Pairing

1. The dialog shows a QR code of `http://<address>:<port>/pair#<token>`. The token is 32 random
   bytes (URL-safe Base64), valid once and for 5 minutes. Opening the dialog and `Regenerate`
   make a new one, and the previous one stops working. After 10 wrong tokens the current one is
   dropped as well.
2. The phone opens `/pair`; its script takes the token from the fragment (which never reaches the
   server log or a `Referer`), removes it from the address bar and posts it to `/api/pair`.
3. The IDE asks for approval (§4). Refused, or not answered within the token's lifetime: the
   phone shows `Pairing was not allowed`.
4. Approved: the response sets the session cookie — 32 random bytes, `HttpOnly`,
   `SameSite=Strict`, `Path=/` (no `Secure`: there is no TLS) — and the phone moves on to the
   projects.
5. **One device.** Approving another one disconnects the first. `Revoke` disconnects the paired
   device and shows a fresh QR code.

Tokens and the session are kept in memory only and forgotten when the server stops (§8).

## 6. HTTP

### 6.1. Checks on every request

* `Host` must be exactly `<address>:<port>` of the server (DNS rebinding); otherwise `421`.
* Everything under `/api/` but `/api/pair` needs the session cookie; otherwise `401`.
* Requests that change something (`POST`) must carry `Origin: http://<address>:<port>`; otherwise
  `403` (CSRF; `SameSite=Strict` covers it as well).
* Bodies are JSON of at most 256 KiB; prompts are limited by the API (100,000 characters).
* Every response: `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`,
  `Referrer-Policy: no-referrer`; pages add `X-Frame-Options: DENY` and the CSP below.

### 6.2. Endpoints

| Method and path | What |
| --- | --- |
| `GET /`, `GET /pair` | The page (one document for every view, §7). |
| `POST /api/pair` | `{token}` → waits for the approval, sets the cookie. |
| `GET /api/projects` | The projects (§3). |
| `GET /api/tabs?project=` | The tabs of a project. |
| `GET /api/stream?project=&tab=` | Server-Sent Events: `transcript` (a batch of events, the first one the whole transcript), `tabs` (the tab list, whenever the API reports a change), `closed` (the subscription ended). |
| `POST /api/prompt` | `{project, tab, text}` → `RemoteResult`. |
| `POST /api/stop` | `{project, tab}` → `RemoteResult`. |
| `POST /api/action` | `{project, tab, action}` → `RemoteResult`; `action` is the JSON the transcript document produced. |

* A stream is a subscription of the API. It is closed when the subscription ends (`closed` with
  the reason first); the phone reconnects and gets the whole transcript again. `Last-Event-ID` is
  not supported: sending the whole transcript again is simpler and loses nothing.
* A comment line goes out every 20 seconds so proxies and phones keep the stream open.
* Responses are JSON: `{"projects":[{id, name, hasConnectedTab}]}`,
  `{"tabs":[{project, tab, title, agentName, state, turnRunning, awaitingAnswer}]}` (the `tabs` event
  carries the same), `{"result":"<RemoteResult>"}`, `{"paired":true}`; a refusal is
  `{"error":"<what>"}` with the status of §6.1, `400` for a request that does not fit, `404` for an
  unknown path or tab, `405` for the wrong method and `413` for a body that is too large. The
  `closed` event is `{"reason":"TAB_CLOSED" | "FELL_BEHIND"}`.
* The session cookie is `sandbox_agent_remote_<port>`. Browsers keep cookies per host, not per port, so
  with the port in the name a phone stays paired with two IDEs on the same computer (each runs its own
  server on its own port) instead of the second pairing overwriting the first.

## 7. The phone page

* One HTML document, assembled per request like the transcript document of the tool window: the
  transcript CSS, script and icons from `RemoteControlSession.transcriptAssets()`, plus the page's
  own CSS and script (`phone/page.html`, `page.css`, `page.js` of the plugin), inlined with a fresh
  nonce. The page's script comes first: the transcript script calls `window.transcriptHost` as it
  loads. A transcript protocol other than the one the page is written for gets a page asking to
  update Sandbox Agent Remote instead.
* The views are named by the fragment of the address — none for the projects, `#p=<project>` for
  its tabs, `#p=<project>&t=<tab>` for a chat — so the phone's Back works. The lists are read again
  every 5 seconds while on screen; a chat follows its tab through the `tabs` events (its title, and
  `Send` or `Stop`).
* CSP: `default-src 'none'; script-src 'nonce-…'; style-src 'nonce-…'; img-src data:;
  connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`.
* The page's script is plain JavaScript without a build step. It shows the views of §3, opens the
  stream of the chat on screen and hands its batches to `window.transcript.apply`, and implements
  `window.transcriptHost`: the answers of the agent go to `/api/action`, `copyText` is copied
  locally, everything else is ignored.
* The colors are the IDE's (the theme event of the transcript); the fonts are the phone's system
  fonts: the page drops the font tokens of the theme event and sets its own.
* A result other than `DONE` is shown as a toast (`A turn is running`, `Already answered`, …);
  `TAB_GONE` and a `closed` event with `TAB_CLOSED` go back to the tabs, `FELL_BEHIND` reconnects.
* When the stream breaks (the screen was turned off, the network dropped), the page checks the
  session with `/api/projects` and reconnects, waiting a second longer each time; after 5 attempts
  in a row, or when the check fails, it shows `Disconnected` and stops trying. A `401` anywhere says
  the phone is not paired (any more).

## 8. Stopping

The server stops, closes every stream, closes the API session and forgets the token and the
cookie:

* on `Stop`;
* when **the network changes**: at start the plugin records the address it listens on, the default
  gateway and the gateway's MAC address, and checks them every 5 seconds — the address must still
  be on its interface, the gateway and its MAC unchanged. Home routers often hand out the same
  addresses (`192.168.1.x`), so the gateway's MAC is what tells one network from another. A short
  drop of the link may stop the server; that is accepted. The gateway is read with the commands of
  each OS, run directly (never through a shell): `route -n get default` and `arp -n <gateway>` on
  macOS, `ip route show default` and `ip neigh show <gateway>` on Linux, `route print -4 0.0.0.0`
  and `arp -a <gateway>` on Windows, without relying on their words (Windows translates them).
  When the gateway or its MAC cannot be read at start, that value is not checked; a MAC missing
  later (the neighbor cache dropped the entry) is not a change, another one is. A gateway that is
  gone is a change;
* after **sleep**: the JVM has no event for it, so a timer ticking every 5 seconds that finds more
  than 30 seconds of wall-clock time passed takes it as sleep — on waking, the computer may be
  elsewhere. The server does not keep the computer awake;
* after **an hour without requests** from the phone: loading the page, opening a chat, a prompt,
  `Stop`, an answer. An open stream and the refresh of the lists do not count;
* when the IDE exits or the plugin is unloaded — unloading Sandbox Agent Connector unloads this
  plugin with it, which closes the API session as well. No notification is shown then.

Screen lock does **not** stop it: the feature is for being away from the desk.

When it stopped on its own, a notification of the IDE says why, and the dialog keeps the reason
until the next start. The phone shows `Disconnected`.

## 9. Packaging

* A Gradle subproject in this repository, `sandbox-agent-remote/`, built into its own ZIP; the
  root project stays Sandbox Agent Connector. A change of the API and of its consumer lands in one
  commit.
* `<depends>com.tsuty.sandboxagent</depends>`; the dependency is given to the IntelliJ Platform
  Gradle Plugin as the root project, so the companion compiles and runs against the plugin of the
  same commit (`runIde` of the subproject starts the IDE with both).
* Code lives in `com.tsuty.sandboxagentremote`, not in a package of Sandbox Agent Connector, so no
  package is split between the two plugins' class loaders.
* qrcodegen comes from Maven Central (`io.nayuki:qrcodegen`) and is bundled in the ZIP, with
  kotlinx-serialization-json for the JSON of §6 (the version Sandbox Agent Connector bundles). Their
  licenses are in `META-INF/THIRD_PARTY_NOTICES.txt` of the plugin's JAR.
* Both plugins stay dynamic: everything the companion starts is tied to a `Disposable` of its own
  and ends when it is unloaded.
* The ZIP is `sandbox-agent-remote/build/distributions/SandboxAgentRemote-<version>.zip`; the
  version is `remotePluginVersion` in `gradle.properties`, separate from Sandbox Agent Connector's.
* The tasks of the root project (`test`, `buildPlugin`, `verifyPlugin`, …) run for both projects
  when called without a project path; `:sandbox-agent-remote:<task>` runs only the companion's.
* `PluginLoadTest` loads both plugins into a test application (`@TestApplication`, which needs
  JUnit Jupiter 5.12 or later, so the subproject pins the JUnit BOM).
* `verifyPlugin` runs for both. The verifier resolves dependencies from the Marketplace only, so it
  reports Sandbox Agent Connector of the same commit as a missing dependency (not a failure level)
  and its API package is given as an external prefix; that the two fit together is covered by
  compiling against it and by `PluginLoadTest`. The Kotlin compiler runs with
  `-jvm-default=no-compatibility`, so no compatibility stub overrides a deprecated default method
  of a platform interface (`StatusBarWidget.getPresentation(PlatformType)`). Releasing the companion (its version, change notes, the release
  workflow) is added to [RELEASE.md](RELEASE.md) when it is first released.

## 10. To be checked on real machines

What the sandbox the plugin is developed in cannot show:

* The Windows firewall prompt when the IDE starts listening, and what refusing it looks like.
* Whether macOS 15's Local Network privacy asks for an incoming-only server.
* The output of the gateway commands on macOS and Windows, in other display languages too.
* iOS Safari and Android Chrome: the stream after the screen was turned off and on, the page at
  phone widths, `execCommand('copy')`.

## 11. Phases

1. The Gradle subproject, the plugin descriptor, the API version check and the status bar widget
   with an empty dialog. *Done*: the dialog shows the description, the last reason to stop and the
   addresses to listen on, without `Start`.
2. The server: listening, pairing, the checks of §6.1, the endpoints of §6.2, with tests that drive
   it through HTTP against a fake API session. *Done*, with `Start` / `Stop`, the QR code,
   `Regenerate`, `Revoke` and the approval in the IDE; the page of `/` and `/pair` only names the
   plugin until phase 3.
3. The phone page. *Done*; driven in a DOM emulation against the server, not yet on a phone (§10).
4. Stopping on its own (§8). *Done*; the trial with a phone is described in §9 of
   [LOCAL_INSTALL.md](LOCAL_INSTALL.md).
5. [Specification.md](../Specification.md) and [REMOTE_CONTROL_API.md](REMOTE_CONTROL_API.md) are
   updated as the phases land. *Done*.
