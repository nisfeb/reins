# reins client

A Kotlin Compose Multiplatform app (Android + desktop JVM) for commanding the
AI agents running across a reins cluster. Log into your ship, browse the
devices it watches and their agents, then run conversational sessions —
complete with permission dialogs — against any agent on any machine in the
cluster.

It is the human-facing piece of [reins](../docs/superpowers/specs/2026-06-10-reins-design.md):
client → Eyre → controller ship → ames → host ship → Lick → harness → agent.

The `composeApp` KMP module holds everything: shared Kotlin (`commonMain`)
has the Urbit plumbing, wire shapes, API client, store, and all UI;
`desktopMain` and `androidMain` only supply entry points and a platform
session store. `androidApp` is a source-free Android application shell
(applicationId, signing, ABI splits) around it, because AGP 9 doesn't allow
`com.android.application` in a Kotlin Multiplatform module.

## Dev commands

All Gradle commands run from `client/` with these env vars:

```sh
cd client
export ANDROID_HOME=/home/sneagan/Android/Sdk
```

> **JDK note:** the build needs **JDK 25** (Gradle 9.8, Kotlin 2.4, AGP 9).
> Temurin 25 is a full JDK, which the unit/UI tests and the
> `:composeApp:run` desktop task need (a headless JDK lacks the X11 AWT
> toolkit). Point `JAVA_HOME` at it (here `~/jdk-install/jdk-25`, a symlink to
> the current Temurin 25; the build refuses anything older), and `REINS_UI_TEST_JDK` too if your
> default `java` is a headless JDK.

| Task | Command |
| --- | --- |
| Run the desktop app | `./gradlew :composeApp:run` |
| Build a desktop distributable | `./gradlew :composeApp:createDistributable` |
| Unit + parser tests | `./gradlew :composeApp:desktopTest` |
| Coverage gate (80% on client logic) | `./gradlew :composeApp:koverVerifyDesktop` (plain `koverVerify` also compiles Android and needs `ANDROID_HOME`) |
| Build the Android debug APK | `./gradlew :androidApp:assembleDebug` |

The UI smoke tests use Compose's desktop UI test runtime, so they need a
display. On a headless box run them under a virtual framebuffer, e.g.
`xvfb-run ./gradlew :composeApp:desktopTest`.

### Live cluster e2e

`LiveE2eTest` drives the whole stack against real ships and is gated off by
default. It needs the harness running against the host ship (~tyr) first:

```sh
# 1. start the harness against ~tyr
cd ../harness
REINS_PIER=/home/sneagan/software/tyr REINS_DRIVERS=echo npm start &

# 2. run the gated e2e (logs into ~zod, drives an echo session on ~tyr)
cd ../client
REINS_E2E=1 REINS_ZOD_URL=http://localhost:8080 \
  ./gradlew :composeApp:desktopTest --tests '*LiveE2eTest*'
```

`REINS_ZOD_URL` overrides the controller ship's HTTP endpoint (default points
at the dev fakezod). On this machine ~zod is `http://localhost:8080`.

## Android install

```sh
# build, then sideload
./gradlew :androidApp:assembleDebug
adb install androidApp/build/outputs/apk/debug/androidApp-universal-debug.apk
# or, with a device/emulator attached:
./gradlew :androidApp:installDebug
```

## Login

On the login screen enter your **ship URL** and your **+code**. For the dev
fakezod (~zod) on this machine:

- URL: `http://localhost:8080`
- +code: `lidlut-tabwed-pillex-ridrup`

(Get a real ship's code from its dojo with `+code`.)

## How to use

Log in → **Devices** → add `~tyr` if it isn't already listed → tap it → pick the
`echo` agent → start a new session (cwd defaults to `/tmp`) → chat, and answer
the permission prompt when it appears.

## Task Manager

A synced action-item list across the cluster. One designated **task-host** ship
owns the canonical list; every authorized ship subscribes to its `/tasks` feed
and routes mutations (add / mark-done / delete) to it as allow-gated pokes. The
task-host runs a ship-side **behn loop** that, on a global **tick** interval,
prompts each open task's assignee in one persistent reins session (start once,
then a short status-check nudge each tick) until the task completes — which
ends that session.

**Completion contract:** the first prompt instructs the agent to output the
exact token `%%reins-task-done%%` when the work is finished. The host detects
the token in the session's output and flips the task to `done` on its own; you
can still mark done / cancel manually at any time. Substring detection means an
agent that quotes the token completes the task early (the echo driver does this
by design — the gated e2e below leans on it).

An **assignee** is `[device, agent, model]`: the device ship hosts the session,
the agent is its agent-id, the model rides the session `opts`. So a task is just
a session the loop drives for you.

**Tasks screen.** Log in → **Tasks**. The list is grouped by `project`; each row
shows the item, its assignee (`device · agent · model`) and status, with
mark-done / cancel / delete. The **Add** form takes a project, an item, assignee
pickers (device dropdown from your devices, agent dropdown from that device's
inventory, a model field) and a cwd (default `/tmp`). A small **task-host**
control sets this ship or a peer as the host and an interval (`set-tick`, e.g.
`~m30`; clear to disarm); it shows the current host + armed/disarmed from
`/x/task-host`.

Under the hood: marks `reins-task-do` (mutations) and `reins-task-update`
(facts); admin pokes `set-task-host` / `set-tick` on `reins-admin`; scries
`/x/tasks` and `/x/task-host`; subscription `/tasks`.

### Gated task-loop e2e

`LiveE2eTest.taskLoopEcho` drives the whole single-ship task stack — `setTaskHost`
→ `setTick("~s5")` → `addTask(... echo ...)` → poll until the loop binds a
session and the echo harness echoes the wrapped prompt → poll until the task
**self-completes** off the echoed `%%reins-task-done%%` token (no manual
`markDone`) and the session is torn down → disarm. It is gated off by default
and runs against the **logged-in ship**, which must be both the task host and the
echo harness's ship:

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

`REINS_ZOD_URL` is the controller ship's HTTP endpoint and `REINS_ZOD_CODE`
its login `+code` (defaults to the fakezod code). On this machine
`http://localhost:8080` is `~tyr`, whose code you get from its dojo with
`+code`.

### Manual two-ship task mirror

The cross-ship leg (ship A adds a task → ship B mirrors it over ames) needs reins
installed on a **second** ship and is not automated here. To verify by hand:

1. Install `%reins` on both ships and start each one's echo harness.
2. On each ship `allow` the other (Devices → add the peer, or poke `reins-admin`
   `[%allow ~other]`).
3. Pick one ship as host on **both**: `setTaskHost(~host)` (the host designates
   itself; the peer subscribes to the host's `/tasks`).
4. On the **non-host** ship, add a task; confirm it appears on the host (and
   vice-versa) via the Tasks screen or `/x/tasks`. This is the same
   subscribe/replay/fact-over-ames path the session feature already uses.

## More

Full design and protocol: [`../docs/superpowers/specs/2026-06-10-reins-design.md`](../docs/superpowers/specs/2026-06-10-reins-design.md).
