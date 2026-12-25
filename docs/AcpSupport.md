# ACP Support Status

The [Agent Client Protocol](https://agentclientprotocol.com/) keeps evolving: every
[release](https://github.com/agentclientprotocol/agent-client-protocol/releases) adds unstable
features, stabilizes some of them and tightens the wording of the stable ones. This document
records how far the plugin follows it, so that "does it support X?" has one answer.

A feature also needs the agent: the plugin can only use what the agent declares in its
`initialize` answer. What the registry agents declare is in
[AGENT_SESSION_CAPABILITIES.md](development/AGENT_SESSION_CAPABILITIES.md).

---

## 1. Baseline

| Item | Value |
|---|---|
| Protocol version | `1` (sent in `initialize`; an agent answering less than 1 is an error) |
| Checked against | ACP release `v1.26.0` / `schema-v1.39.0` (2026-12-16), `schema/v1/schema.json` and `meta.json` |
| Plugin version | 0.0.13 |
| Unstable features (`schema.unstable.json`) | Not implemented, see §7 |
| ACP v2 (`schema-v2.0.0-alpha.*`) | Not implemented |

Legend used below:

* **Yes** — implemented.
* **Partial** — implemented with the limits stated.
* **By design** — deliberately not implemented: it would break the isolation of the sandbox, or
  the plugin covers the need another way.
* **No** — not implemented yet.

---

## 2. Client capabilities advertised in `initialize`

| Capability | Advertised | Notes |
|---|---|---|
| `fs.readTextFile` / `fs.writeTextFile` | `false` (by design) | The agent works on the files inside the sandbox. |
| `terminal` | `false` (by design) | Commands run inside the sandbox. |
| `elicitation.form` | `{}` while JCEF is available | Without JCEF the field is omitted. |
| `elicitation.url` | Omitted (by design) | The URL would be opened in the browser of the host, outside the sandbox, and a callback to `localhost` would reach the host rather than the sandbox. |
| `auth.terminal` | Omitted (by design) | Authentication is set up in the sandbox beforehand. |
| `session.configOptions.boolean` | `{}` | Drawn as a toggle (§5), with or without JCEF. |
| `session.notices` | `{}` | Shown as a line of the transcript (§4), with or without JCEF. |
| `session.compaction` | `{}` | Compactions are shown as an entry of the transcript (§4), with or without JCEF. |
| `plan` | Omitted (by design) | The plan is drawn from `plan`. Plan operations (`plan_update` / `plan_removed`) would show little more: claude-agent-acp shares one task list between its agents and shows the plan of its plan mode in the permission card already, and codex-acp sends the plan of its plan mode as an agent message once it is complete (by their sources, 2026-12-25). |
| `subagents` | Omitted (no) | Child sessions of subagents are not received. |

An omitted capability means "unsupported" to the agent, which then must not use the feature.

---

## 3. Methods

### 3.1. Client → Agent

| Method | Status | Notes |
|---|---|---|
| `initialize` | Yes | Idle timeout instead of a hard deadline (first-run `npx` downloads). |
| `authenticate` | By design | `authMethods` are only logged; authentication is done in the sandbox. |
| `logout` | By design | Authentication is set up in the sandbox, and the IDE could not log in again. |
| `auth/status` | Partial | When `agentCapabilities.auth.status` is declared: asked once the tab is connected and whenever another session is entered. `unauthenticated` is told as a warning in the chat, and prompts are not held back. The accounts are neither shown nor written to the IDE log. |
| `session/new` | Yes | `mcpServers` is always `[]` (by design): an MCP server of the IDE would run in the sandbox with what the IDE hands it, and the IDE's own MCP server would reach the host. `additionalDirectories` is not sent (by design): the IDE does not know the mounts of the sandbox, which are set up on its side. `systemPrompt` is the one of the project settings, in the `append` mode, when the agent declares `sessionCapabilities.systemPrompt` (otherwise a notice says it was not sent); `override` is never sent (by design): it would drop the tool guidance and safety notes of the agent. The value sent is recorded in the snapshot. |
| `session/options` | By design | Not sent, and neither is `configOptions` on `session/new` / `session/load` / `session/resume`. The session is created as soon as the tab is connected, so its options can be picked before the first prompt anyway, and the values last picked are set on it one by one. Handing them over with `session/new` was no faster (claude-agent-acp 0.119.2, 2026-12-25: about 1.3 s either way, nearly all of it the change of the model), and agents without the capability would still need the present way. |
| `session/load` | Yes | When `loadSession` is declared. `systemPrompt` is the one recorded in the snapshot, not the current setting; none without a record. A failure is shown under the local record, which stays on screen. |
| `session/resume` | Yes | When `sessionCapabilities.resume` is declared. `systemPrompt` as for `session/load`. |
| `session/list` | Yes | When `sessionCapabilities.list` is declared; pages are followed. |
| `session/delete` | Yes | When `sessionCapabilities.delete` is declared. |
| `session/close` | Yes | When `sessionCapabilities.close` is declared: for the session left by `New session`, by entering another session, and by closing the tab or the connection. Best effort, waits at most 3 s. |
| `session/set_title` | Yes | When `sessionCapabilities.title` is declared: `Rename` sends the new title, and the title the agent stored is the one shown. The local title applies either way; a refusal is told as a notice. Clearing the local title sends nothing, since the method cannot clear one. |
| `session/prompt` | Partial | See §5 for the content sent. No timeout. A JSON-RPC error ends the turn with the plugin's own stop reason (§5); `-32000` asks the user to sign the agent in inside the sandbox, and the prompt is not sent again by itself. |
| `session/cancel` | Yes | Pending permission requests and forms are answered as cancelled. |
| `session/set_mode` | Yes | |
| `session/set_config_option` | Yes | `select` and `boolean` options (§5). |
| `session/set_model` | Yes (legacy) | Not in the v1 schema; kept for agents that still report `models` instead of a `model` config option. |
| `$/cancel_request` | Yes | Sent for a request that timed out or whose caller went away, except `session/prompt` (it has `session/cancel`). |

### 3.2. Agent → Client

| Method | Status | Notes |
|---|---|---|
| `session/update` | Yes | Variants in §4. |
| `session/request_permission` | Yes | Inline permission card; answered `cancelled` when the turn is stopped. |
| `elicitation/create` | Partial | Form mode only; a form with a property the plugin cannot draw is refused with `-32602`. |
| `elicitation/complete` | By design | Belongs to URL mode, which is not advertised. |
| `$/cancel_request` | Yes | Withdraws a pending permission request or form. |
| `auth/status_update` | Partial | As the answer of `auth/status`: only `unauthenticated` is told, once until the agent signed in. |
| `fs/*`, `terminal/*` | By design | Answered with `-32601` (method not found), as is any other unknown request. |

---

## 4. `session/update` variants

| Variant | Status | Notes |
|---|---|---|
| `user_message_chunk` | Yes | Replayed history. |
| `agent_message_chunk` | Yes | `messageId` is used to compare replayed history with the local transcript. An answer streamed after the turn ended (the agent went on once a background task finished) is saved and followed by a refresh of the workspace once no update arrived for 1 s; its block stays open, so a continuation of the same message is added to it. |
| `agent_thought_chunk` | Yes | |
| `tool_call` / `tool_call_update` | Yes | `title`, `name`, `kind`, `status`, `content`, `locations`, `rawInput`, `rawOutput`. `name` is the title of a card without `title`. |
| `plan` | Yes | One card, refreshed in place; hidden while the plan is empty. |
| `available_commands_update` | Yes | Slash command popup. |
| `current_mode_update` | Yes | |
| `current_model_update` | Yes (legacy) | Not in the v1 schema. |
| `config_option_update` | Yes | |
| `session_info_update` | Yes | Title / update time. |
| `usage_update` | Yes | Context usage and cost. |
| `notice` | Yes | One line of plain text, colored by `severity`; live only, never stored in the snapshot. |
| `compaction_update` / `compaction_summary_chunk` | Yes | One entry per `compactionId`, kept where it was first reported and patched there; the summary is folded away. Stored in the snapshot. One still `in_progress` when the turn ends is marked `cancelled`. |

| `plan_update` / `plan_removed` | By design | Not sent: the `plan` client capability is not advertised. Ignored if received. |
| `subagent_update` / `session_message` / `session_message_chunk` | No | Not sent: the `subagents` client capability is not advertised. Ignored if received. |

Any variant the plugin does not know is ignored and logged, never a decoding failure.

---

## 5. Content

| Item | Status | Notes |
|---|---|---|
| Prompt: `text` | Yes | |
| Prompt: `resource` (embedded) | Yes | Selections, and whole files when `attachFilesAsLinks` is off, when the agent declares `promptCapabilities.embeddedContext`. Otherwise they are inlined into a `text` block as `<context ref="file://…">…</context>`. |
| Prompt: `resource_link` | Yes | Directories, and whole files by default (`attachFilesAsLinks`), and always the record a new session is started from: the agent reads them inside the sandbox. Every attachment URI names the sandbox path (the project root is the `cwd`). |
| Prompt: `image` | Yes | Attached image files (PNG, JPEG, GIF, WebP up to 5 MiB) when `promptCapabilities.image` is declared, with the file's `file://` URI as `uri`. Their chip shows a thumbnail. Not from the clipboard. |
| Prompt: `audio` | No | |
| Shown: `text` | Yes | Markdown, sanitized. |
| Shown: `resource_link` / `resource` | Partial | As text: the link's text, title, name or URI; the resource's text. |
| Shown: `image` | Yes | In agent messages and tool call results: PNG, JPEG, GIF and WebP (told by their bytes, not by `mimeType`) up to about 5 MiB. Anything else, and every image of a restored snapshot (images are not stored), is a `[image <mime>]` placeholder. |
| Shown: `audio` | Partial | Shown as an `[audio <mime>]` placeholder. |
| Tool call content: `content` / `diff` | Yes | Diffs open in the IDE diff viewer. |
| Tool call content: `terminal` | By design | Only meaningful with the `terminal` client capability. |
| Config option type `select` | Yes | Grouped options are flattened. `mode`, `model`, `thought_level` categories are recognized; any other option (e.g. `speed`, `model_config`) gets a selector of its own. |
| Config option type `boolean` | Yes | A toggle in the prompt action bar; set with `type: "boolean"` and a JSON boolean. |
| Stop reasons | Yes | `end_turn`, `max_tokens`, `max_turn_requests`, `refusal`, `cancelled`. A `session/prompt` that fails with a JSON-RPC error ends with the plugin's own `auth_required` (`-32000`) or `error`, after a line with the error; both are stored in the snapshot. |
| System prompt content | Partial | One `text` block, `append` mode only. |

---

## 6. Stabilized features by release

The features each release promoted from unstable to stable, and where the plugin stands. Releases
that only clarified wording are left out.

| Release | Stabilized | Plugin |
|---|---|---|
| v0.10.8 | Session config options | Yes (`select`) |
| v0.11.1 | `session/list`, `session_info_update` | Yes |
| v0.12.2 | `session/resume` | Yes |
| v0.12.2 | `session/close` | Yes |
| v0.13.3 | `logout` | By design |
| v0.13.5 | `additionalDirectories` for sessions | By design |
| v0.13.6 | Optional message IDs (`messageId`) | Yes |
| v0.13.6 | `usage_update` | Yes |
| v0.13.6 | `session/delete` | Yes |
| v1.1.0 | `model` config option category | Yes |
| v1.2.0 | Request cancellation (`$/cancel_request`) | Yes |
| v1.3.0 | Boolean session config options | Yes |
| v1.7.0 | Elicitation | Partial (form mode; URL mode by design) |
| v1.7.0 | Terminal authentication | By design |
| v1.8.0 | Tool call `name` | Yes |
| v1.11.0 | Session notices | Yes |
| v1.11.0 | Session compaction | Yes |
| v1.16.0 | Client system prompt (`systemPrompt`) | Partial (`append` only; `override` by design) |
| v1.20.0 | Plan operations (`plan` capability, `plan_update` / `plan_removed`) | By design (§2, `plan`) |
| v1.20.0 | Subagent sessions (`subagents` capability, `subagent_update`, `session_message`, …) | No |
| v1.23.0 | Authentication status (`auth.status` capability, `auth/status`, `auth/status_update`) | Partial (a warning while not signed in; accounts are not shown) |
| v1.23.0 | `speed` config option category | Yes (as an option without a fixed slot) |
| v1.24.0 | Session titles (`sessionCapabilities.title`, `session/set_title`) | Yes |
| v1.26.0 | Session options (`sessionCapabilities.options`, `session/options`, initial `configOptions` on `session/new` / `session/load` / `session/resume`) | By design (§3.1, `session/options`) |

---

## 7. Unstable features

Nothing of `schema.unstable.json` is implemented. As of v1.26.0 that includes, among others:
`session/fork`, `session/archive` / `session/unarchive`, `session/status`,
`providers/*`, `quota/status` / `quota/status_update`,
`prompt_suggestions_update`, `cursor_update`, `mcp/message`, and the proxy methods
`proxy/initialize` / `proxy/successor`. An unstable feature is looked at once it is stabilized.

---

## 8. Known deviations

None known.

---

## 9. Keeping this document current

Before every plugin release (it is a step of [RELEASE.md](development/RELEASE.md)), and whenever ACP
handling changes:

1. Read the release notes: `gh api repos/agentclientprotocol/agent-client-protocol/releases`.
   The `v<x.y.z>` releases are the ones to read; `schema-v*` releases repeat their schema part.
2. Add every newly stabilized feature to §6, and to §3–§5 where it belongs.
3. Compare the methods with `schema/v1/meta.json` and the `session/update` variants with
   `SessionUpdate` in `schema/v1/schema.json` of the release tag.
4. Update the release in §1.
