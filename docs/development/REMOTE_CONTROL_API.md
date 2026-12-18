# Remote Control API — Design Note

Status: the API and the changes of this plugin are implemented (phases 1 and 2 of §10, package
`com.tsuty.sandboxagent.remote`, §4.5 of [Specification.md](../Specification.md)), and so is the
companion plugin ([REMOTE_COMPANION.md](REMOTE_COMPANION.md)).
Scope: an API of this plugin through which **another plugin** remote-controls the chats open in the
tool window, and what this plugin changes to offer it. The plugin that uses it (the first one is a
companion that lets a smartphone on the same LAN operate the chats) is described here only as far
as the API depends on it.

---

## 1. Why

A turn can run for a long time, and an agent often stops to ask: a permission card, a question
card, a choice to send. Answering them away from the desk needs the chats reachable from outside
the IDE — for example from the browser of a phone on the same LAN: read the open chats, send a
prompt, stop a turn, answer the cards.

This plugin does not do it itself. Opening a port on the network is the opposite of what the
plugin stands for (full isolation, §1 of the specification), so the network part lives in a
separate plugin that a user installs only when they want it, and this plugin offers that plugin a
narrow API.

## 2. Decisions

| Topic | Decision |
| --- | --- |
| What it is | **An API for remote-controlling this plugin from an external plugin**, and it says so: in its name (`SandboxAgentRemoteControl`), its KDoc and the specification. It is not presented as a generic event or extension API. |
| Hidden or not | **Not hidden.** Plugins of an IDE share one JVM with the same rights, so a plugin could already reach `SandboxAgentService` by reflection; hiding the API protects nothing, and an entry point of unclear purpose that can answer permission cards would undermine the trust the plugin rests on. The repository is public anyway. |
| Generic or narrow | **Narrow.** It offers exactly what remote control needs (§3). What it does not offer cannot be done through it, which is how the limits of remote control are kept — not by documentation. |
| Transport | **None.** The API knows nothing about HTTP, LAN, phones or pairing. Reaching a remote user safely is the job of the consumer plugin (§7). |
| Consumers | Any plugin may call it; it is not restricted to a list of plugin ids (such a check would be advisory only). The supported consumer is the companion plugin of this repository. |
| Stability | `@ApiStatus.Experimental`. Its version is an integer (`apiVersion`) the consumer checks at runtime, since `<depends>` cannot name a version (§8). |
| Visibility | While a consumer holds a control session (§5.1), the tool window says so and names the plugin (§6.5). A user must always be able to tell that the chats can be operated from elsewhere. |
| Audit | Opening and closing a control session and every action taken through it are written to the IDE log with the id of the plugin behind it (§6.6). |
| Effect of a remote user | **The same as a user at the IDE.** Answering a permission card lets the agent write to the workspace, which is mounted from the host. The API does not weaken this; it is stated in the specification instead. |

## 3. Scope

**Offered**

* The open projects, and per project the chat tabs in tool window order with their title, agent,
  connection state, whether a turn runs and whether an answer is awaited.
* The transcript of a tab: everything it shows now, then every change, as the events the tool
  window draws (§5.3).
* Sending a prompt to a tab: text only, refused while a turn runs (§6.2).
* Stopping the turn of a tab (`Stop`).
* Answering a permission card, a question card (elicitation form) and a choice list (`Send` of a
  Markdown task list).
* The bundled transcript document (style sheet, script, icons), so the consumer draws the events
  exactly as the tool window does (§5.4).

**Not offered**

* The session history, entering another session, `New Session`, opening or closing tabs.
* Mode / Model / Effort and any other `configOptions` selector, the settings.
* Attachments and context: a remote prompt carries no file, selection or image, and
  `Auto-attach context` is not applied to it.
* Files: the links of the transcript (open a file, a diff, an attachment) do nothing remotely,
  and nothing is copied to the clipboard of the host.
* Read Only tabs (§4.4 of the specification): they have no connection to act on.
* The Thinking strip above the prompt editor is Swing, not part of the transcript, so a remote
  user sees a thought only once it is filed into the transcript at the end of the turn (see §9).

## 4. Security model

* **The API is not a security boundary.** An installed plugin is trusted like the IDE itself; the
  API cannot keep one out, and does not try.
* **The boundary is between the consumer and its remote user.** Who may operate the chats, from
  where, for how long, and how they are authenticated is decided by the consumer (§7). The API
  assumes that whoever the consumer lets in acts on behalf of the user at the IDE.
* **This plugin still guards its own state.** Everything that comes in through the API is checked
  as input from outside (§6.4): an unknown tab, permission option or action is refused without
  touching the session, and a remote action never reaches the editor, the clipboard or the file
  system of the host.
* **Nothing is reachable without a consumer.** No port is opened by this plugin. Installing it
  alone changes nothing about what the IDE exposes.

## 5. API

### 5.1. Entry point and control sessions

An application service of this plugin:

```kotlin
@ApiStatus.Experimental
interface SandboxAgentRemoteControl {
    /** Raised whenever the API changes incompatibly; a consumer refuses to run on another. */
    val apiVersion: Int

    /**
     * Starts remote control on behalf of the calling plugin. Until the session is closed (or
     * [parent] is disposed) the tool window shows that the chats can be operated remotely.
     * Throws `IllegalStateException` when [parent] is already disposed.
     */
    fun open(consumer: RemoteControlConsumer, parent: Disposable): RemoteControlSession

    companion object {
        const val API_VERSION: Int = 1
        fun getInstance(): SandboxAgentRemoteControl
    }
}

interface RemoteControlConsumer {
    /** Shown in the tool window, e.g. "Smartphone on the same LAN". */
    val displayName: String
    /** Projects or tabs were opened, closed, renamed or changed state; on a background thread. */
    fun onTabsChanged()
}
```

Everything else is reached through the `RemoteControlSession`, so nothing can be done without an
open session, and closing it (or disposing `parent`) ends every subscription it made. The plugin
behind a session is found with the class loader of the consumer (`PluginAwareClassLoader.pluginDescriptor`) for the
indicator and the audit log. Several sessions may be open at once (one per consumer).
`onTabsChanged` is called at most once per 200 ms: a turn that starts changes several things of a
tab at once, and asking for the tabs once is enough.

### 5.2. Projects and tabs

```kotlin
interface RemoteControlSession : Disposable {
    fun projects(): List<RemoteProject>
    fun tabs(projectId: String): List<RemoteTab>
    fun subscribe(tab: RemoteTabRef, listener: RemoteTranscriptListener): Disposable?  // null: no such tab
    fun sendPrompt(tab: RemoteTabRef, text: String): RemoteResult
    fun cancelTurn(tab: RemoteTabRef): RemoteResult
    fun perform(tab: RemoteTabRef, actionJson: String): RemoteResult
    fun transcriptAssets(): RemoteTranscriptAssets
}

data class RemoteProject(val id: String, val name: String, val hasConnectedTab: Boolean)

data class RemoteTabRef(val projectId: String, val tabId: Int)

data class RemoteTab(
    val ref: RemoteTabRef,
    val title: String,
    val agentName: String,
    val state: RemoteTabState,    // DISCONNECTED / CONNECTING / READY / ERROR
    val turnRunning: Boolean,
    val awaitingAnswer: Boolean,  // a permission card or form waits, as the tab chip marks it
)
```

* A project id is stable for as long as the project is open (it is not its path). A tab is named
  by the stable `id` the tab controller already gives it, not by its position.
* `tabs` lists the tabs that have a connection, in the order of the tool window, and leaves Read
  Only tabs out.
* The types are plain data on purpose: no `Project`, `SandboxAgentService` or Swing type crosses
  the API, so the consumer is not tied to the inside of this plugin.
* The project id is `Project.getLocationHash()`.
* Every method may be called from any thread that holds no read or write action. The work is
  done on the EDT, where the tabs live, in any modality: a remote user is not in front of a dialog
  the IDE may be showing, and nothing done here touches the documents of the project.

### 5.3. Transcript

```kotlin
fun interface RemoteTranscriptListener {
    /** A batch of events, encoded as the tool window's document receives them. */
    fun onEvents(json: String)
    /** The subscription ended on its own: TAB_CLOSED or FELL_BEHIND. */
    fun onClosed(reason: RemoteSubscriptionEnd) {}
}
```

* On `subscribe` the listener first receives the **whole current transcript** as one batch (the
  same replay a reloaded document gets, starting with a reset), then every later batch.
* Events are passed as the JSON of `TranscriptProtocol.encode`, opaque to the consumer: it hands
  them to the bundled script (`window.transcript.apply`) without reading them. The event classes
  stay internal to this plugin and can change together with the script.
* `ToastEvent`s are not sent (they confirm actions of the host, such as a copy).
* Delivery is ordered per subscription, one batch at a time, and never runs on the EDT: the
  events of 50 ms go out as one batch, so a streamed answer is not one call per chunk.
* Each subscription has a bounded queue (20,000 events). A consumer that falls behind is dropped
  with `onClosed(FELL_BEHIND)`, and subscribing again starts with the whole transcript — the same
  way a phone that reconnects catches up. The batch that arrives while nothing waits is always
  taken, so the whole transcript a subscription starts with is never refused for its size.
* A closed tab (or project) ends its subscriptions with `onClosed(TAB_CLOSED)`. A subscription the
  consumer disposes itself, or that ends with its session, is not reported.

### 5.4. Transcript document

```kotlin
data class RemoteTranscriptAssets(
    val protocolVersion: Int,
    val css: String,
    val js: String,
    val iconSprite: String,
)
```

The consumer serves these with its own page and bridge script (the two calls of the document,
`window.transcript.apply` and `window.transcriptHost`, wired to its transport), under its own CSP.
Taking them from this plugin at runtime keeps the drawing and the events of the same version.

### 5.5. Actions and results

* `perform` accepts the actions of the document that answer the agent and nothing else:
  `PermissionAction`, `ElicitationAction` and `SubmitChoicesAction` (in the JSON of
  `TranscriptProtocol`). Every other action (`OpenFile`, `OpenDiff`, `OpenUrl`, `OpenAttachment`,
  `CopyBlock`, `CopyText`, `Ready`) is refused.
* Results are a closed set the consumer can show (`RemoteResult`): `DONE`, `TURN_RUNNING`,
  `NO_TURN` (nothing to stop), `NOT_READY`, `EMPTY`, `TAB_GONE`, `ALREADY_ANSWERED`, `INVALID`.
* When the IDE and a remote user answer the same card, the first answer wins and the other gets
  `AlreadyAnswered`; both documents show the outcome, as the resolved card is an ordinary event.

## 6. Changes in this plugin

### 6.1. The event log moves up

The log a document is replayed from was kept inside `JcefTranscriptView`, and the plain text
fallback had none. The rules of what a newer event makes stale now live in `TranscriptEventLog`,
and `TranscriptPanel` keeps a log of its own that the subscriptions of §5.3 start from
(`TranscriptPanel.subscribe`); every event of a transcript goes through one `post` that records
it, hands it to the subscribers and to the view. The browser view keeps its log too, since it is
also its queue; both hold the same immutable events, so the second log only costs a list. A
transcript drawn as plain text can be followed as well. The behaviour of the tool window does
not change.

### 6.2. One turn at a time, wherever it was sent from

`SandboxAgentMainPanel.submitPrompt` checked `isTurnRunning` and `sendPrompt` set the flag later,
in a coroutine, so two senders could both pass. The service has `trySendPrompt`, used by the tool
window and the API alike: it takes a claim (a token in an `AtomicReference`) before it looks at
the turn, and the claim is handed over once the turn runs — a second sender either finds the claim
taken or the turn running. The claim is released when the prompt ends without a turn, and only
its own token is released, so the claim of the next prompt is never dropped by an earlier one. A
remote prompt during a turn gets `TURN_RUNNING`; a prompt typed in the IDE that lost the race
stays in the prompt editor with its chips. The tool window already follows a turn it did not start (it reacts to
`TurnStarted` / `TurnFinished`), so its `Send` button turns into `Stop` for a remote turn as well.

### 6.3. Remote prompts

Text only, sent as typed: no attachment, no auto-attached context, the workspace locked for the
turn as usual. The prompt is drawn in the transcript like any other.

### 6.4. Input checks

* A tab that is gone, read only or not `Ready` is refused.
* A permission answer naming an option the card does not have is refused as `Invalid` — today the
  document's handler cancels the request in that case, which is right for the bundled script but
  not for input from outside.
* A form answer that fails the schema the host kept is refused as `Invalid` and leaves the form
  open, instead of answering `cancel`.
* A choice list is sent only when its id names a block of the transcript that offers choices; it
  is then a prompt like any other (refused while a turn runs). The host does not know which lists
  a document already sent, so the same list may be sent again, as in the IDE.
* Empty prompts (`EMPTY`) and prompts longer than 100,000 characters (`INVALID`) are refused.

### 6.5. Indicator

While a control session is open, every tool window of the IDE shows a line under its tab strip,
with an information icon, naming every consumer and its plugin (for example
`Remote control: Smartphone on the same LAN (Sandbox Agent Remote)`); its tooltip says what a
remote user can do. It goes away when the last session closes. The service publishes the change
on an application topic (`SandboxAgentRemoteControlImpl.Listener`).

### 6.6. Audit

The IDE log gets one line per opened and closed control session and per action taken through it
(prompt sent, turn stopped, card answered), with the plugin id, the project and the tab. The
prompt text is not repeated there: the ACP traffic log already records what reached the agent.

## 7. The consumer plugin (informative)

What the companion plugin has to do; its design is in [REMOTE_COMPANION.md](REMOTE_COMPANION.md):

* An HTTP server (`com.sun.net.httpserver`; the IDE's built-in server only listens on localhost)
  on an address the user picks, never `0.0.0.0`, started by the user and off by default.
* Pairing by a QR code with a short-lived, one-time token, approved in a dialog of the IDE; one
  device; an `HttpOnly`, `SameSite=Strict` cookie; `Host` and `Origin` checks.
* Stopping, and forgetting the pairing, on a network change, after sleep, after an hour without
  requests and when the IDE exits. The JVM has no sleep event, so sleep is told by a jump of the
  wall clock between the ticks of a timer.
* The phone page: projects, tabs, the transcript drawn with the assets of §5.4, a prompt field and
  `Stop`.
* What the user is told before starting: the traffic is not encrypted, and a paired device can do
  everything the user at the IDE can do (§2).

## 8. Packaging

* Both plugins are built from this repository as Gradle modules, each into its own zip, so a
  change of the API and of its consumer land in one commit.
* The companion declares `<depends>com.tsuty.sandboxagent</depends>` and checks `apiVersion` when
  it starts; on a mismatch it says so in a notification and does nothing else.
* Both stay dynamic plugins: updating this plugin unloads the companion with it, so every server,
  subscription and session is tied to a `Disposable` and closed then.
* `verifyPlugin` runs for both, the companion against this plugin's build.

## 9. Open questions

* Whether the live Thinking strip should be offered as well (it is Swing today and not part of the
  transcript events).
* Whether a prompt sent remotely should be marked as such in the transcript and the snapshot.
* Whether `RemoteControlConsumer.onTabsChanged` is enough, or the tab state should be pushed with
  the change instead of being asked for again.

## 10. Phases

1. Done — this plugin: the event log of §6.1, `trySendPrompt` of §6.2, the input checks of §6.4.
2. Done — this plugin: the API of §5 with the indicator and the audit log, and tests against a fake
   target and fake consumers (`src/test/kotlin/.../remote/`).
3. Done — the companion plugin, with its own design note ([REMOTE_COMPANION.md](REMOTE_COMPANION.md)).
4. [Specification.md](../Specification.md) and [AcpSupport.md](../AcpSupport.md) (if anything of
   ACP changes) are updated as each phase lands.
