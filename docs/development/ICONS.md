# Icons

How the drawings of the plugin are kept, and how the ones the transcript document needs are turned
into something a browser can use.

## 1. Two families, two sets of rules

The plugin paints in two completely different places, and an icon cannot serve both:

| | Swing / IDE icons | Transcript icons |
| --- | --- | --- |
| Where | toolbars, buttons, the tool window stripe, the plugin list | inside the JCEF document (`TRANSCRIPT_WEBVIEW.md`) |
| Loaded by | `IconLoader` (`SandboxAgentIcons`), `plugin.xml` | the document itself, as an inlined SVG sprite |
| Theme | two files, `x.svg` and `x_dark.svg` — `IconLoader` picks one | one file; the color comes from CSS (`currentColor`) |
| Colors | baked into the file (`#6c707e` light, `#ced0d6` dark) | none; a color in the file is thrown away |
| Geometry | whatever the drawing needs (`0 0 14 14`, `0 0 13.6 8.89`, …) | **square**, `0 0 16 16` |
| Directory | `src/main/resources/icons/` | `src/main/resources/icons/transcript/` |

Keeping them apart is what lets each side stay simple: the Swing set may keep its exported colors
and its `_dark` twins, and the transcript set is guaranteed to be monochrome and square, which is
the only shape the sprite can normalize automatically.

Platform icons (`AllIcons.*`) are still used on the Swing side wherever the IDE has the right
drawing already. They are **not** available to the transcript: `AllIcons` hands out a Swing `Icon`,
not an SVG resource, so nothing can be handed to the browser. Every icon the document shows has to
exist as a file under `icons/transcript/`.

## 2. Inventory

`src/main/resources/icons/` — Swing / IDE, each with its `_dark` twin:

| File | Used by | Keep? |
| --- | --- | --- |
| `send.svg` | `SandboxAgentIcons.Send` — the send / stop button | yes |
| `stop.svg` | `SandboxAgentIcons.Stop` — the same button while a turn runs | yes |
| `disconnected.svg` | `SandboxAgentIcons.Disconnected` — a tab's agent, for one without a drawing of its own | yes |
| `disconnectedStatus.svg` | `SandboxAgentIcons.DisconnectedStatus` — the mark of an agent that is not attached, as a layer of its own, painted over the drawing of the agent (see §4) | no (one red for both themes) |
| `notification.svg` | `SandboxAgentIcons.Notification` — the mark of an agent waiting for an answer, as a layer of its own, sharing the corner of `disconnectedStatus.svg` (see §4) | no (one blue for both themes) |
| `tokenUsage.svg` | `SandboxAgentIcons.TokenUsage` — the usage readout | yes |
| `console.svg` | `SandboxAgentIcons.Console`, `plugin.xml` — `Open Sandbox Terminal` | yes |
| `settings.svg` | `SandboxAgentIcons.Settings`, `plugin.xml` — `Settings` | yes |
| `newSession.svg` | `SandboxAgentIcons.NewSession` — `New Session` | yes |
| `externalSession.svg` | `SandboxAgentIcons.ExternalSession` — behind the title of a session created outside this plugin (12x12, smaller than the icons of the rows) | yes |
| `toolWindowIcon.svg`, `toolWindowIcon@20x20.svg` | `plugin.xml`, the tool window stripe | yes |

`src/main/resources/META-INF/pluginIcon.svg` stays where it is: the marketplace and the plugin list
look it up by that exact path.

## 3. Transcript icons

### 3.1 The files

```text
src/main/resources/icons/transcript/
    user.svg agent.svg plan.svg error.svg          block headers and notices
    copy.svg up.svg down.svg                       icon buttons
    read.svg edit.svg delete.svg move.svg search.svg execute.svg
    think.svg fetch.svg switch_mode.svg other.svg  ToolKind
```

The file name is the whole mapping table: it is the icon name the document asks for, the id of the
`<symbol>` it becomes (`ra-icon-<name>`), and — for a tool call — the ACP `ToolKind` verbatim. A
kind nobody drew falls back to `other.svg`, and `TranscriptIconsTest` fails when a `ToolKind` has no
file, so the fallback stays a safety net instead of a silent hole.

The tool call kinds, spelled out (`ToolKind` in `AcpModels.kt`, label from
`ToolCallPresentation.kindLabel`):

| `kind` | File | Symbol | Drawing | Label |
| --- | --- | --- | --- | --- |
| `read` | `read.svg` | `ra-icon-read` | eye | `Read file` |
| `edit` | `edit.svg` | `ra-icon-edit` | pencil over a page | `Edit file` |
| `delete` | `delete.svg` | `ra-icon-delete` | trash can | `Delete file` |
| `move` | `move.svg` | `ra-icon-move` | arrow into a page | `Move file` |
| `search` | `search.svg` | `ra-icon-search` | magnifying glass | `Search` |
| `execute` | `execute.svg` | `ra-icon-execute` | terminal prompt (`>_`) | `Execute command` |
| `think` | `think.svg` | `ra-icon-think` | light bulb | `Think` |
| `fetch` | `fetch.svg` | `ra-icon-fetch` | globe | `Fetch` |
| `switch_mode` | `switch_mode.svg` | `ra-icon-switch_mode` | toggle switch | `Switch mode` |
| `other` | `other.svg` | `ra-icon-other` | info mark in a circle | `Tool call` |
| missing (`null`) | `other.svg` | `ra-icon-other` | info mark in a circle | `Tool call` |
| unknown string | `other.svg` | `ra-icon-other` | info mark in a circle | the kind verbatim |

A missing kind is turned into `other` by `TranscriptToolCall`. An unknown one reaches the
document as it is, and `icon()` in `transcript.js` falls back to `ra-icon-other` because no such
symbol exists.

### 3.2 What the drawing has to look like

Two rules, and they are the only two:

1. **`viewBox` is square, ideally `0 0 16 16`.** The document draws every icon in a square box
   sized from the text (1.25em, 16×16 at the default base font size); a non-square drawing is
   squeezed into it.
2. **One color.** The color is applied by the browser, so whatever the file says is discarded.
   Multi-color icons are not possible here.

Everything else is cleaned up on the way in, so an export can be dropped in as it comes out of the
drawing tool. No `_dark` variant is needed — or wanted: `currentColor` follows the theme by itself.

### 3.3 From files to the document

```text
icons/transcript/*.svg
   |  TranscriptIcons.sprite()   strip, recolor, wrap in <symbol id="ra-icon-…">
   v
<svg class="icon-sprite"><defs><symbol/>…</defs></svg>
   |  TranscriptDocument.html()  replaces {{ICONS}} in transcript.html
   v
transcript.js:  icon(name) -> <svg class="icon"><use href="#ra-icon-name"/></svg>
```

`TranscriptIcons.sprite()` normalizes each file:

* drops the XML declaration, comments, `<title>` / `<desc>` and `<metadata>`;
* **drops every `id`** — the drawing tool writes `id="uuid-…"`, and two files carrying ids would
  collide in one document and break `<use>`;
* drops `width` / `height` (the size is the CSS's business) and keeps `viewBox`, which moves onto
  the `<symbol>`;
* replaces every color literal in `fill` / `stroke` with `currentColor`, leaving `fill="none"`
  alone — that is what makes an outline icon stay an outline;
* wraps the remainder in `<symbol id="ra-icon-<file name>">`.

The sprite is built once per document, next to the style sheet and the script that are inlined the
same way (`TranscriptDocument`). It is a pure function over the resources, so it is unit tested
headless like the rest of the transcript pipeline.

Because the sprite lives in the document, `transcript.js` holds no drawing at all: it asks for a
name and gets a `<use>`. A long transcript with hundreds of tool call rows therefore carries the
geometry exactly once.

### 3.4 Why at runtime and not in the build

A Gradle task generating a `.js` (or a `.svg`) from the files would need the generated artifact to
be kept in sync — a regeneration nobody ran, or a commit nobody made, is a bug that only shows up
in the UI. Reading sixteen small files while the one document is built costs nothing measurable, so
there is no reason to trade that away for a build step.

### 3.5 Adding an icon

1. Draw it 16×16, one color, and export it to `src/main/resources/icons/transcript/<name>.svg`.
   For a tool call the `<name>` is the ACP `ToolKind` string (`execute`, `switch_mode`, …).
2. Use it: `icon('<name>')` in `transcript.js` (a `ToolKind` needs no code at all — the kind of the
   event is the name).
3. `./gradlew test` — `TranscriptIconsTest` checks that every name the document can ask for exists,
   that the sprite carries no `id` and no color literal, and that every `ToolKind` is covered.

## 4. The agent's own icon

An entry of the ACP registry ships an `icon` next to its `name` and its `distribution` (see
`AcpAgentRegistry`), and the agent that was picked is drawn with it instead of the bundled drawing:
the agent of every tab chip, and the header of every agent block in the transcript.

The file is downloaded once, when the agent is picked in the settings, and the markup itself is
persisted (`SandboxAgentSettingsState.agentIconSvg`): the icon is drawn on every start of the IDE,
and reaching the CDN for it would make the toolbar depend on the network. Before it is stored it is
cut down to its shapes (`AgentIcon.sanitize`) — scripts, event handlers and references leaving the
file are dropped, because the markup ends up in two places that both take markup and one of them is
the transcript document.

It is the one drawing whose colors are kept. A brand icon is recognized by them, and it has neither
a `_dark` twin nor a monochrome variant to fall back on:

| | Bundled icons | The icon of the agent |
| --- | --- | --- |
| Source | files of this repository | the ACP registry, stored in the settings |
| Swing | `IconLoader`, `_dark` twin | rasterized with its own colors kept (`SandboxAgentIcons.agent`) |
| Transcript | `<symbol>`, recolored to `currentColor` | `<symbol>`, colors kept (`TranscriptIcons.agentSymbol`) |

Kept colors, however, are not the same thing as a color for everything: every entry of the registry
currently ships a *monochrome* drawing asking for `currentColor`, which is a statement about the
color of its surroundings rather than a color of its own. The transcript has the browser resolve it
against the text, and the Swing side has to resolve it itself — the SVG loader of the platform
turns `currentColor`, and any shape without a `fill`, into black, and black on the toolbar of a
dark theme is the color of nothing: the button showed its connection dot and nothing else.
`SandboxAgentIcons` therefore paints what the drawing left open in the grey of the bundled icons
(`#6c707e` light, `#ced0d6` dark) before it hands the markup to the loader, so an agent icon
carries the weight of the icons next to it. A shape the drawing colored itself is left alone.

The raster belongs to the scale and the theme it was made for, so the markup — not the pixels — is
what the icon holds: it asks for a raster while painting, and the cache is keyed by markup, scale
and color. A moved window or a switched theme renders again instead of painting the drawing that
was made for the other one.

On the Swing side the drawing replaces `disconnected.svg`, and what the state of a tab asks to be
marked is layered over it (`SandboxAgentIcons.agentIcon`, which takes an `AgentMark`):

| `AgentMark` | Layer | When |
| --- | --- | --- |
| `DISCONNECTED` | `disconnectedStatus.svg` | the session of that tab is **not** up |
| `NOTIFICATION` | `notification.svg` | the agent asked for a permission nobody has answered yet, on a tab that is not in front |
| `NONE` | — | attached with nothing pending |

The mark is on the exception rather than on the normal state: a tab attaches itself the moment it
is opened (Ph2 §2), so being attached with nothing pending is the state to say nothing about. Both
marks are drawn into the **same** corner and therefore share it in that order — a tab with no agent
up cannot be waiting for an answer either.

It is fitted into the chip rather than painted as it comes: the icon measures 16x16 like a bundled
one, while the drawing itself is scaled into 13x13 in its lower left corner — which is the margin
the bundled icon paints with, and which leaves the upper right corner to the mark. Every state
places the drawing identically, so a mark coming or going never moves or resizes anything. The
raster is asked for the pixels of the current scale and painted into that box, because an icon
reporting the device pixels as its own size (`JBImageIcon`) shows up twice as large on a HiDPI
screen.

While a turn of the tab runs, the whole icon — mark included — is painted at a pulsing opacity
(`SandboxAgentIcons.translucent`, driven by a `Timer` of the chip): a triangle wave from full down
to 0.35 and back over a second, which reads as breathing rather than as a blinking warning. The
composite is set on a copy of the graphics, so nothing painted after the icon fades with it.
In the transcript it replaces the `ra-icon-agent` symbol of the sprite, so the blocks already on
screen follow it — the host sends it as an `agent` event (see `TRANSCRIPT_WEBVIEW.md`).

Without an icon (a registry entry that has none, a download that failed) nothing
changes: the bundled drawings and the title `Agent` stay.

## 5. Tests

| Test | Guards |
| --- | --- |
| `AgentIconTest` | what is stored from the registry is a single `<svg>` of shapes: colors kept, scripts / handlers / external references gone |
| `SandboxAgentIconsTest` | the Swing icons load, carry a geometry, and paint something once they went through the loader the IDE uses (an export with a `c2pa` provenance blob renders as an empty image); the drawing of an agent measures like a bundled icon and keeps that size whatever it is marked with; both marks are drawn into the same corner, and the pulse of a running turn changes nothing but the opacity; a drawing without a color of its own is painted in the theme grey instead of black, and one with colors keeps them |
| `TranscriptIconsTest` | every icon name the document uses has a file, every `ToolKind` has one, and the sprite is normalized (no `id`, no color literal, one `<symbol>` per file) |
| `TranscriptProtocolTest` | the built document contains the sprite, the style sheet and the script |

## 6. Notes

* The icons the transcript ships are drawn to *resemble* the IDE ones; they are not the platform
  drawings and will not match them pixel for pixel. Replacing one is a matter of overwriting a file
  under `icons/transcript/`.
* The icons follow the text: `.icon` is sized in `em` (`1.25em`, so 16 px at the default base size
  of 13 px), because the base font size is a plugin setting and an icon left at 16 px would look
  lost next to 20 px text.
* `aria-hidden="true"` is on every icon: the meaning is carried by the text next to it.
