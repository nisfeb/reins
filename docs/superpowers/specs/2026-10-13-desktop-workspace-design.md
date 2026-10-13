# Desktop session workspace

Status: approved to build (2026-10-13). Desktop-only. Android keeps today's phone navigation.

## Goal

On desktop, replace the one-session-at-a-time phone navigation with a tmux-style workspace: a toggleable session pane on the left, and a main area where several sessions are open at once, arranged as resizable tiled panes grouped into tabs. Sessions get generated short titles with the project shown prominently, and a session waiting on input is marked with an accent border.

## What the user asked for

- A left pane to select a session, toggleable open and closed.
- Sessions tiled or in tabs, tmux-style. Panes individually resizable.
- The session list keeps closed (finished) sessions in a collapsible group, default collapsed.
- Open (live) sessions show a live preview of their last couple of lines as subtext.
- A session waiting for input has an accent-color border.
- "Back" is an icon.
- Session titles are generated short summaries, and the project is more prominent than it is now.

## Why this is cheap

The data layer already follows every live session concurrently. `ReinsStore` holds each session's state in `sessions: StateFlow<Map<Sid, SessionUiState>>`, `refreshSessions` opens a feed on every live session, and `openExisting` is idempotent and only backfills history. So rendering N `SessionScreen`s side by side needs no store changes. This is a UI-shell change plus two small display helpers.

## Architecture

All new code is desktop-only, under `desktopMain`, reached through the existing `expect/actual` capability pattern (`ui/Capabilities.kt`). The shared `App` composable keeps its `backStack` of `Screen`s, but on desktop the `Screen.Session` case is no longer the whole window. Instead desktop wraps the logged-in content in a `DesktopShell` that owns the workspace, and routes session opens into it rather than onto the back stack. The non-session screens (Devices, Tasks, New session, Theme, Reports, Backups, Fleet update) stay exactly as they are and open as full-window overlays from a toolbar, dismissed with a back icon.

Three regions:

1. Toolbar rail: a thin vertical strip of icon buttons down the left edge. Devices, New session, Tasks, Theme, Reports (when a log exists), Fleet update, logout. Each opens its existing screen as a full-window overlay. The overlay's own back control becomes an `IconButton` with `Icons.AutoMirrored.Filled.ArrowBack`.
2. Session pane: a toggleable panel next to the rail. A collapse button hides and shows it, its open state kept in `FilePrefs`. Contents in the Session pane section below.
3. Workspace: the rest of the window. A row of tabs; the active tab owns a split tree of panes. Contents in the Workspace section below.

## Session pane

A desktop rework of the list in `SessionsList.kt`, sharing its data helpers:

- Open group: live sessions (`isLive()`), each row showing the generated title, the project prominently, and a two-line live preview of the session's last output read from `sessions[sid].log` (the same `lastOutputLine` style already used for notifications, extended to two lines). A row whose session is waiting on input gets an accent-color border (see Waiting state).
- Closed group: finished sessions, in a header that collapses, default collapsed. Its expanded state is kept in `FilePrefs`.
- Clicking a row opens that session into the workspace: it focuses the pane if the session is already open, else adds it as a leaf in the active tab (a new tab if there is none).
- The Remove action for unreachable sessions (shipped as a companion fix, see below) stays available here.

## Workspace

State model, held in `DesktopShell` and serialized to `FilePrefs` as JSON so the layout survives a restart:

```
WorkspaceState(tabs: List<Tab>, activeTab: Int)
Tab(root: PaneNode, title: String?)
PaneNode = Leaf(sid: Sid) | Split(dir: Horizontal|Vertical, ratio: Float, first: PaneNode, second: PaneNode)
```

Pure functions on the model, each unit-tested: `open(sid)` focuses or adds a leaf, `focus(sid)`, `splitActive(dir)` replaces the focused leaf with a split of itself and a copy, `closePane(sid)` removes a leaf and collapses its parent split into the sibling, `resize(path, ratio)`, `closeTab`, and JSON round-trip. Closing the last pane in a tab closes the tab. Closing the last tab leaves an empty workspace with a "pick a session" placeholder.

Rendering:

- Tabs: a tab strip; each tab labeled by its focused session's generated title, with a close affordance. A plus opens an empty tab.
- Panes: a recursive composable walks the `PaneNode` tree. A `Split` lays its two children out in a `Row` or `Column` with weights `ratio` and `1 - ratio`, and a divider between them. The divider is a thin `Box` with `Modifier.pointerInput` detecting horizontal or vertical drag, clamped to a sane min, writing the new `ratio` back into the model. A `Leaf` renders the existing `SessionScreen` for its `sid`, wrapped in a pane header.
- Pane header: the generated title with the project prominent, a split-horizontal control, a split-vertical control, and a close control. Clicking a pane focuses it.
- The focused pane drives `store.focused` so only it is quiet for notifications, matching today's behavior.

No tiling library is added. The split/divider is a few lines of `pointerInput`, which is lazier than a new experimental desktop-only dependency and gives the recursive tree we need anyway.

## Generated titles and prominent project

Two shared display helpers in `reins/SessionList.kt`, used by the pane rows, tab labels, and pane headers:

- `sessionSummaryTitle(summary)`: a short title derived client-side from the first user turn (`summary.title`). Strip a leading slash command, strip markdown emphasis and code fences, collapse whitespace, take the first sentence, trim to about 60 characters with an ellipsis. Falls back to the project, then `agent @ ~ship`, exactly as `displayTitle()` does today. `displayTitle()` call sites on desktop move to this.
- Project prominence: in the pane row, tab label, and pane header, the project is the strong primary element (bold, or an accent-tinted label) and the generated title is the secondary line. This flips today's arrangement, where the project hides inside the small dot-joined detail line.

Client-side generation was chosen over an LLM-written summary because the latter needs harness, Gall agent, protocol, and a redeploy, and is a separate feature. The helper is isolated so it can later be fed a real summary field without touching call sites.

## Waiting state

A session is "waiting on input" when its `SessionUiState` has a pending permission request, or its last output is a question awaiting an answer (the `AskUserQuestion` card state already modeled in the client). A small `isWaiting(state)` predicate centralizes this. Waiting sessions get an accent-color border on both their session-pane row and their workspace pane, using the theme accent already resolved in `ReinsTheme`.

## Error handling

- A session that finishes or is removed while open in a pane: the pane keeps rendering its last transcript (the store still holds the state until forgotten), and the finished footer offers Restart as today. Forgetting it closes its panes.
- A corrupt or version-skewed `WorkspaceState` in `FilePrefs` fails closed: parse errors fall back to an empty workspace, never a crash.
- Opening a session already open focuses it rather than duplicating a pane.

## Testing

- `WorkspaceStateTest` (pure logic, no display): open, focus, split, close-collapses-sibling, resize clamping, close-last-pane-closes-tab, JSON round-trip, corrupt-JSON falls back to empty.
- `SessionListTest` additions: `sessionSummaryTitle` cases (slash command, markdown, long first line, fallbacks) and `isWaiting`.
- UI smoke under `xvfb-run`, following `UiSmokeTest`: the shell renders, the pane toggles, a session opens into a pane, a split appears.

## Companion fix (shipped alongside, already done)

Ending a session did not always remove it: unreachable remote sessions sit in the active list and could not be ended (the host is unreachable) or cleared (the ship refused to forget a non-finished session). Fixed by letting a controller drop its mirror of a session at any status while a host still refuses to forget a live session it owns (`+forget` in `desk/app/reins.hoon`), and adding a Remove action with a warning confirm on orphaned and unreachable rows in the client. Covered by a new hoon test and a client test.

## Out of scope

- LLM-generated summaries.
- Android multi-pane. Phones keep the current navigation.
- Drag-and-drop of panes between tabs. Splits and close are enough for v1.
