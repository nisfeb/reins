# reins client

A Kotlin Compose Multiplatform app (Android and desktop JVM) for commanding the AI agents running across a reins cluster. Log into your ship, browse the machines it watches and their agents, then run conversational sessions against any agent on any machine in the cluster, with permission dialogs.

It is the human-facing piece of reins: client → Eyre → controller ship → ames → host ship → lick → harness → agent.

The `composeApp` KMP module holds everything. Shared Kotlin (`commonMain`) has the Urbit plumbing, wire shapes, API client, store, and all UI. `desktopMain` and `androidMain` only supply entry points and a platform session store. `androidApp` is a source-free Android application shell around it, holding the applicationId, signing and ABI splits. It exists because AGP 9 does not allow `com.android.application` in a Kotlin Multiplatform module.

## Features

- Sessions on any agent of any machine, with permission prompts, images (paste with Ctrl+V or attach), slash commands, prompt history and model switches.
- A desktop workspace of tabs and panes, with rebindable keyboard shortcuts.
- Tasks, schedules and feature requests, each on its own screen.
- New Session suggests a machine and account for a project (fleet dispatch).
- The Changes panel, a read-only view of a session's commits and diffs.
- Machines: each machine's agents, health and harness version. **Update harness** updates one machine, and **Update all** in the Machines menu updates every host's harness in turn.
- Accounts: each machine's Claude logins and usage, and the setup-token login.
- Harness settings (cost caps, backups, the line-mode shell), backups, session handoff and a new-project scaffold.
- An update-needed banner when the ship's desk, a machine's desk or a harness speaks another protocol than `CLIENT_PROTOCOL`.
- A once-a-day check for a newer release, which links to its GitHub page. See [`../RELEASING.md`](../RELEASING.md#the-in-app-update-check).
- A session keeps its newest 5000 log events in the app. The ship keeps 5000 too, and 200 for a shell session. Once a day the ship forgets finished sessions idle for 30 days.

## Keyboard shortcuts

Desktop only. Ctrl means Ctrl or Cmd. The global shortcuts can be rebound in Settings → Keyboard, and these are their defaults.

| Shortcut | Action |
| --- | --- |
| Ctrl+N | New session |
| Ctrl+Shift+N | New project |
| Ctrl+T | New tab |
| Ctrl+W | Close pane (an empty tab closes the tab) |
| Ctrl+] / Ctrl+[ | Next / previous pane |
| Ctrl+Shift+] / Ctrl+Shift+[ | Next / previous tab |
| Ctrl+J | Jump to the next session waiting on you |
| Ctrl+L | Focus the composer |
| Ctrl+F | Open search |
| Ctrl+. | Stop the turn |
| Ctrl+B | Show or hide the session list |

These are fixed:

| Shortcut | Action |
| --- | --- |
| Ctrl+1 to Ctrl+9 | Focus the Nth pane |
| Shift+click a session | Open it in a new tab |
| Enter / Shift+Enter | Send / new line, where Enter-to-send is on |
| Up / Down at the composer's start or end | Walk the prompt history |
| Alt+A / Alt+D | Allow / deny the pending permission prompt |
| Ctrl+V with an image on the clipboard | Attach the image |

## Dev commands

All Gradle commands run from `client/` with these env vars:

```sh
cd client
export ANDROID_HOME=/home/sneagan/Android/Sdk
```

> **JDK note:** the build needs **JDK 25** (Gradle 9.8, Kotlin 2.4, AGP 9). Temurin 25 is a full JDK, which the unit and UI tests and the `:composeApp:run` desktop task need. A headless JDK lacks the X11 AWT toolkit. Point `JAVA_HOME` at it. Here that is `~/jdk-install/jdk-25`, a symlink to the current Temurin 25. The build refuses anything older. Set `REINS_UI_TEST_JDK` too if your default `java` is a headless JDK.

| Task | Command |
| --- | --- |
| Run the desktop app | `./gradlew :composeApp:run` |
| Build a desktop distributable | `./gradlew :composeApp:createDistributable` |
| Unit + parser tests | `./gradlew :composeApp:desktopTest` |
| Coverage gate (80% on client logic) | `./gradlew :composeApp:koverVerifyDesktop` (plain `koverVerify` also compiles Android and needs `ANDROID_HOME`) |
| Build the Android debug APK | `./gradlew :androidApp:assembleDebug` |

The UI smoke tests use Compose's desktop UI test runtime, so they need a display. On a headless box run them under a virtual framebuffer, such as `xvfb-run ./gradlew :composeApp:desktopTest`.

Release builds (signed APK, AppImage) are in [`../RELEASING.md`](../RELEASING.md).

### Live cluster e2e

`LiveE2eTest` drives the whole stack against real ships and is gated off unless `REINS_E2E=1`. The usual way to run it is `scripts/fleet-e2e.sh` on the `reins` fleet set, which sets everything up. See [`../TESTING.md`](../TESTING.md#ship-tests).

To run it by hand against this machine's old ~zod/~tyr pair, start the harness against the host ship (~tyr) first:

```sh
# 1. start the harness against ~tyr
cd ../harness
REINS_PIER=/home/sneagan/software/tyr REINS_DRIVERS=echo npm start &

# 2. run the gated e2e (logs into ~zod, drives an echo session on ~tyr)
cd ../client
REINS_E2E=1 REINS_ZOD_URL=http://localhost:8081 \
  ./gradlew :composeApp:desktopTest --tests '*LiveE2eTest.fullStackEchoSession'
```

`REINS_ZOD_URL` is the logged-in ship's HTTP endpoint and `REINS_ZOD_CODE` its `+code`. `REINS_CONTROLLER` and `REINS_HOST` name the controller and host ships, with defaults `~zod` and `~tyr`. On this machine ~tyr is `http://localhost:8080` and ~zod is `http://localhost:8081`. The test's default URL is `http://localhost:8080` and its default code is the fakezod code, so set the URL, the code, or both for the ship you log in to.

## Android install

```sh
# build, then sideload
./gradlew :androidApp:assembleDebug
adb install androidApp/build/outputs/apk/debug/androidApp-universal-debug.apk
# or, with a device/emulator attached:
./gradlew :androidApp:installDebug
```

## Login

On the login screen enter your **ship URL** and your **+code**. The login screen starts at `http://localhost:8081`. For the dev fakezod (~zod) on this machine:

- URL: `http://localhost:8081`
- +code: `lidlut-tabwed-pillex-ridrup`

~tyr is at `http://localhost:8080`. Get a real ship's code from its dojo with `+code`.

## How to use

Log in → **Machines** → add `~tyr` if it is not already listed → tap it → pick the `echo` agent → start a new session (cwd defaults to `/tmp`) → chat, and answer the permission prompt when it appears.

## Task Manager

A synced action-item list across the cluster. One designated **task-host** ship owns the canonical list. Every authorized ship subscribes to its `/tasks` feed and routes mutations (add, mark-done, delete) to it as allow-gated pokes. The task host runs a ship-side **behn loop** that prompts each open task's assignee on a global **tick** interval. It uses one persistent reins session per task, started once and then nudged with a short status check each tick, until the task completes. Completion ends that session.

**Completion contract:** the first prompt tells the agent the exact token to output when the work is finished. The host detects the token in the session's output and flips the task to `done` on its own. You can still mark done or cancel manually at any time. Substring detection means an agent that quotes the token completes the task early. The echo driver does this by design, and the gated e2e below leans on it.

An **assignee** is `[device, agent, model]`. The device ship hosts the session, the agent is its agent id, and the model rides the session `opts`. A task is therefore a session the loop drives for you.

**Tasks screen.** Log in → **Tasks**. The list is grouped by `project`. Each row shows the item, its assignee (`device · agent · model`) and status, with mark-done, cancel and delete. The **Add** form takes a project, an item, assignee pickers and a cwd (default `/tmp`). The pickers are a device dropdown from your devices, an agent dropdown from that device's inventory, and a model field. A small **task-host** control sets the host and an interval (`set-tick`, such as `~m30`, cleared to disarm). It shows the current host and whether the loop is armed, from `/x/task-host`.

Under the hood, mutations use the mark `reins-task-do` and facts use `reins-task-update`. The admin pokes are `set-task-host` and `set-tick` on `reins-admin`. The scries are `/x/tasks` and `/x/task-host`, and the subscription is `/tasks`.

### Gated task-loop e2e

`LiveE2eTest.taskLoopEcho` drives the whole single-ship task stack. It sets the task host, arms the tick at `~s5` and adds an echo task. It polls until the loop binds a session and the echo harness echoes the wrapped prompt. Then it polls until the task **self-completes** off the echoed done token, with no manual `markDone`, and the session is torn down. Last it disarms. It is gated off by default and runs against the **logged-in ship**, which must be both the task host and the echo harness's ship:

```sh
# 1. echo harness up against the host ship (here ~tyr's socket)
cd ../harness
REINS_SOCKET=/home/sneagan/software/tyr/.urb/dev/reins/reins.sock \
  REINS_DRIVERS=echo node --import tsx src/index.ts &

# 2. run the gated task e2e (point the URL at that same ship)
cd ../client
REINS_E2E=1 REINS_ZOD_URL=http://localhost:8080 REINS_ZOD_CODE=<+code> \
  ./gradlew :composeApp:desktopTest --tests '*LiveE2eTest.taskLoopEcho'
```

On this machine `http://localhost:8080` is `~tyr`. Get its code from its dojo with `+code`.

### Manual two-ship task mirror

The cross-ship leg, where ship A adds a task and ship B mirrors it over ames, needs reins installed on a **second** ship and is not automated here. To verify by hand:

1. Install `%reins` on both ships and start each one's echo harness.
2. On each ship, `allow` the other. Use Machines → add the peer, or poke `reins-admin` with `[%allow ~other]`.
3. Pick one ship as host on **both** with `setTaskHost(~host)`. The host designates itself, and the peer subscribes to the host's `/tasks`.
4. On the **non-host** ship, add a task. Confirm it appears on the host, and the reverse, through the Tasks screen or `/x/tasks`. This is the same subscribe, replay and fact-over-ames path the session feature already uses.

## More

The original design and protocol spec is [`../docs/superpowers/specs/2026-06-10-reins-design.md`](../docs/superpowers/specs/2026-06-10-reins-design.md). It is historical. It describes the state-2 era, and the desk is now at state 15 and protocol 14.
