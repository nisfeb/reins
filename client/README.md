# reins client

A Kotlin Compose Multiplatform app (desktop JVM and Android) for commanding AI agents running across a reins cluster. Log into your controller ship over Eyre, browse the machines and agents it watches, run conversational sessions with permission dialogs, use voice mode, and manage tasks, schedules, connections, and fleet health.

It is the human-facing piece of reins: `client -> Eyre -> controller ship -> Ames -> host ship -> lick -> harness -> agent`.

The `composeApp` KMP module holds all shared code (`commonMain` for Urbit plumbing, wire shapes, API client, store, voice loop, and UI; `desktopMain` and `androidMain` for entry points, speech engines, and platform storage). `androidApp` is a source-free Android application shell that holds `applicationId`, release signing, and ABI splits (AGP 9 does not allow `com.android.application` inside a Kotlin Multiplatform module).

## Features

- **Multi-agent sessions:** run Claude Code, Google Antigravity (Gemini), Hermes (OpenRouter), optional line-mode shells, and `echo` on any machine in the cluster. Supports permission prompts (starting in `auto` mode by default unless manual is chosen, with a mode chip on every session, and a `Write` over an existing file shown as the change it makes), image attachments (`Ctrl+V` paste or attach), slash commands, prompt history, model switching, message queuing, inject-now sends, general (no-project) sessions, peer review, and goal mode.
- **One layout everywhere:** a sidebar on the desktop and a bottom bar on the phone lead to Sessions, Board, Schedules, Machines and Settings (More on the phone). Sessions are grouped by what they need from you, or by machine or project. **Go to anything** finds sessions, pages and commands. Session details (cost, context, files, moves, export) open beside the talk, or as a page on the phone.
- **Themes:** light, dark, follow the system, custom themes and accents (shared with Talon through the ship), and text size, all under **Settings**. Every screen takes its colours from the theme.
- **Desktop workspace:** open multiple sessions in panes and tabs, drag sessions between tabs, switch quickly with **Go to anything** (`Ctrl+K`), receive corner toasts when another session needs attention, copy highlighted text directly to the Linux PRIMARY selection.
- **Cross-device read sync and bookmarks:** unread turn indicators, read marks, and starred/bookmarked sessions sync through the ship across devices. Starred sessions stay pinned near the top of the list and are skipped by End idle, Clear finished, and the 30-day forget sweep.
- **Voice mode and dictation:** built-in offline STT and TTS (sherpa-onnx), optional remote OpenAI-compatible STT/TTS server (`Settings -> Voice`) with automatic offline fallback, push-to-talk hold gesture on the composer microphone (quick tap toggles dictation; press-and-hold records until release across pauses), hands-free voice loop, and optional Meta smart glasses integration (including taking photos on Android).
- **Unified Kanban board, workstream sheets, and schedules:** a global 6-column Kanban board (**Board**) consolidating manual tasks, migrated feature requests, and collaborative Lattice `fods` workstream sheets with multi-facet filtering (workstream, project, source, and archived toggle), explicit human readiness gating, configurable workstream concurrency (with automatic per-task git worktrees when concurrency exceeds 1), frozen execution specs with post-start edit diffs, plus timer and event-driven schedules (with quiet-run switches, other accounts to use at a usage limit, outcome history, and **Repeat on a schedule** in a session's details).
- **Fleet dispatch, changes, and mobility:** **New session** is one form: a project, what the session should do (sent as its first message), and a line saying which agent, machine, model, mode and account it starts with, which **Change** opens for editing. It suggests the best machine and Claude account for the project. Inspect commits and diffs in the read-only Changes panel, rewind files to prior checkpoints, roll over long sessions, hand off transcripts, or move a session's work and transcript to another machine.
- **Connections:** manage IMAP/SMTP mail accounts, Gmail OAuth sign-in directly from the desktop app, and plain environment secrets, with per-project scopes, confirmation prompts, recipient allowlists, and an activity log.
- **Machines, owners, and watchdog:** view machine health, harness versions, watchdog checks, watcher-only badges, and alert mute controls. Run **Update harness** on one machine, or **Update when quiet** on the update card for every session host that is behind (watcher-only appliances are excluded). Pause, drain, or retire machines, manage owners and members, and copy configuration between ships.
- **Accounts and harness settings:** inspect Claude account logins and usage windows, paste setup tokens, configure cost caps, auto-allow timers, desk backups, and line-mode shell settings, free up disk space, and scaffold new projects.
- **Protocol and release checks:** displays an update-needed banner when a ship's desk or harness speaks a protocol other than `CLIENT_PROTOCOL` (currently `23`), and checks [GitHub Releases](https://github.com/nisfeb/reins/releases) at most once a day for newer versions.
- **Log bounds:** each session keeps its newest 5,000 log events in the app and on the ship (200 for a shell session). Finished sessions idle for 30 days are forgotten automatically.

## Keyboard shortcuts

Desktop only. `Ctrl` means `Ctrl` or `Cmd`. Global shortcuts can be rebound in **Settings -> Keyboard**, with these defaults:

| Shortcut | Action |
| --- | --- |
| `Ctrl+N` | New session |
| `Ctrl+Shift+N` | New project |
| `Ctrl+T` | New tab |
| `Ctrl+W` | Close pane (an empty tab closes the tab) |
| `Ctrl+]` / `Ctrl+[` | Next / previous pane |
| `Ctrl+Shift+]` / `Ctrl+Shift+[` | Next / previous tab |
| `Ctrl+J` | Jump to the next session waiting on you |
| `Ctrl+L` | Focus the composer |
| `Ctrl+F` | Open search |
| `Ctrl+.` | Stop the turn / interrupt |
| `Ctrl+B` | Show or hide the session list |
| `Ctrl+K` | Go to anything |
| `Ctrl+Shift+P` | Go to anything (the same list) |

Fixed shortcuts:

| Shortcut | Action |
| --- | --- |
| `Ctrl+1` to `Ctrl+9` | Focus the Nth pane |
| `Shift+click` a session | Open it in a new tab |
| `Enter` / `Shift+Enter` | Send / new line (when Enter-to-send is on) |
| `Up` / `Down` at the composer's start or end | Walk prompt history |
| `Alt+A` / `Alt+D` | Allow / deny the pending permission prompt |
| `Ctrl+V` with an image on the clipboard | Attach the image |

## Voice setup

- **Built-in offline voice:** the client bundles sherpa-onnx speech recognition and text-to-speech models for Android and desktop. On Android, tap the composer microphone to toggle dictation, or press and hold for push-to-talk (release to finish and transcribe).
- **Desktop dictation command:** in **Settings -> Voice**, you can also configure a custom local STT command (for example `whisper-cli -m ~/models/ggml-base.en.bin -nt -f {file}`).
- **Optional remote voice server:** set a base URL (such as `http://100.64.0.1:10205`) pointing at any OpenAI-compatible `/v1/audio/transcriptions` and `/v1/audio/speech` server (for example a GPU host over Tailscale) and choose a voice. If the remote server is unreachable, the client falls back to on-device sherpa-onnx automatically.
- **Hands-free mode:** enables continuous voice conversation with headset mic and play/pause controls, optional confirmation before sending, spoken session briefings, and voice answers to permission prompts.

## Dev commands

Run all Gradle commands from `client/` with JDK 25 and Android SDK 35 configured:

```sh
cd client
export JAVA_HOME=<path-to-jdk-25>
export ANDROID_HOME=<path-to-android-sdk>
```

> **JDK note:** the build requires **JDK 25** (Gradle 9.8, Kotlin 2.4, AGP 9). Use a full (non-headless) Temurin 25 JDK so Compose desktop runs and UI tests have the X11 AWT toolkit. Set `REINS_UI_TEST_JDK` if your system default `java` is headless.

| Task | Command |
| --- | --- |
| Run the desktop app | `./gradlew :composeApp:run` |
| Build a desktop distributable | `./gradlew :composeApp:createDistributable` |
| Unit + Compose UI tests | `./gradlew :composeApp:desktopTest` |
| Coverage gate (80% on client logic) | `./gradlew :composeApp:koverVerifyDesktop` (`koverVerify` also compiles Android and needs `ANDROID_HOME`) |
| Build the Android debug APK | `./gradlew :androidApp:assembleDebug` |

The Compose desktop UI smoke tests require a display. On a headless machine run them under a virtual framebuffer:

```sh
xvfb-run -a ./gradlew :composeApp:desktopTest
```

Release builds (signed `arm64-v8a` APK and Linux `x86_64` AppImage) are documented in [`../RELEASING.md`](../RELEASING.md).

## Android install

`androidApp` builds the `arm64-v8a` ABI split by default:

```sh
./gradlew :androidApp:assembleDebug
adb install androidApp/build/outputs/apk/debug/androidApp-arm64-v8a-debug.apk
# Or, with a device or emulator attached:
./gradlew :androidApp:installDebug
```

## Login and first session

Enter your ship's URL and `+code` (from your ship's dojo). For a local fakezod on port 8081:

- URL: `http://localhost:8081`
- `+code`: `lidlut-tabwed-pillex-ridrup`

After logging in, open **Machines**, add a host ship if it is not already listed, select an agent (such as `echo` for testing or `claude-code`), start a session, and answer permission prompts as they appear.

## Task manager

One designated **task host** ship owns the canonical synced task list. Authorized peers subscribe to its `/tasks` feed and route mutations (add, mark done, park, cancel, prompt now, delete) to it as allow-gated pokes. On a global `@dr` tick interval (such as `~m30`), the task host prompts each open task's persistent session until it completes.

**Completion contract:** the first prompt gives the agent an exact completion token to output when the work is done. When that token appears in output, the host marks the task `done` and ends the session. Substring detection means an agent that quotes the token completes the task early (the `echo` driver triggers this by design for end-to-end testing).

## Live cluster end-to-end tests

`LiveE2eTest` exercises the full stack against running ships and is gated off unless `REINS_E2E=1`. The standard way to run all 8 end-to-end cases is `scripts/fleet-e2e.sh` against the `reins` dev fleet set. See [`../TESTING.md`](../TESTING.md#ship-tests).

To run a single test manually against a local two-ship pair (controller on `:8081`, host on `:8080`):

```sh
# 1. Start the echo harness against the host ship's pier
cd ../harness
REINS_PIER=<path-to-host-pier> REINS_DRIVERS=echo npm start &

# 2. Run the gated e2e test against the controller ship
cd ../client
REINS_E2E=1 REINS_ZOD_URL=http://localhost:8081 REINS_ZOD_CODE=<controller-code> \
  REINS_CONTROLLER=~zod REINS_HOST=~bus \
  ./gradlew :composeApp:desktopTest --tests '*LiveE2eTest.fullStackEchoSession'
```

`REINS_ZOD_URL` and `REINS_ZOD_CODE` identify the ship the client logs into (defaults: `http://localhost:8080` and the standard fakezod code). `REINS_CONTROLLER` and `REINS_HOST` name the controller and host ships.

For the single-ship task loop test (`LiveE2eTest.taskLoopEcho`), point `REINS_ZOD_URL` and `REINS_ZOD_CODE` at the ship running the echo harness:

```sh
cd ../harness
REINS_PIER=<path-to-ship-pier> REINS_DRIVERS=echo npm start &

cd ../client
REINS_E2E=1 REINS_ZOD_URL=http://localhost:8080 REINS_ZOD_CODE=<ship-code> \
  ./gradlew :composeApp:desktopTest --tests '*LiveE2eTest.taskLoopEcho'
```

### Manual two-ship task mirror check

To verify cross-ship task mirroring by hand:

1. Install `%reins` on both ships and start each ship's echo harness.
2. On each ship, allow the other via **Machines** or `:reins &reins-admin [%allow ~other]`.
3. Designate the same ship as task host on both ships.
4. Add a task from the non-host ship and confirm it appears on both ships via the Tasks screen or `/x/tasks`.

## More

- `%reins` Gall agent reference (currently **state 26**, **protocol 23**): [`../desk/README.md`](../desk/README.md)
- Original design spec (historical, state-2 era): [`../docs/superpowers/specs/2026-06-10-reins-design.md`](../docs/superpowers/specs/2026-06-10-reins-design.md)
