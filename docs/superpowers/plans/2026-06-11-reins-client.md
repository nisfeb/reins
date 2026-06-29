# reins Client Implementation Plan (Plan C of 3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

> **HARD RULES (override any skill default):**
> 1. **NEVER run `git commit`.** Suggest a commit message at each checkpoint.
> 2. **Ship work on fakes only:** ~zod (pier `/home/sneagan/software/zod`, dojo tmux pane `0:2.0`, HTTP **localhost:8081**), ~tyr (pier `/home/sneagan/software/tyr`, pane `0:8.0`, HTTP **localhost:8082**). Never ~ricsul-bilwyt. Never boot/restart/kill piers.
> 3. Kill every background process you start (harness, gradle daemons are fine to leave).
> 4. Reference repos are READ-ONLY: `/home/sneagan/software/personal/talon`, `/home/sneagan/software/personal/lattice`. Copy/adapt, never modify them.

**Goal:** `client/` — a Kotlin Compose Multiplatform app (Android + desktop JVM) for commanding cluster AI agents: log into your ship, see devices and their agents, run conversational sessions with permission dialogs.

**Architecture:** Single `composeApp` KMP module modeled on lattice/talon (both targets are JVM-backed → OkHttp + okhttp-sse live in commonMain). Urbit plumbing is lifted from talon (`UrbitSession`, `UrbitChannel`, `SessionStore`); the reins layer is new: wire shapes ↔ the ship's pinned JSON (marks grow/grab json), a store that mirrors session logs from facts with seq-gap refetch, and three screens. The ship needs a small prelude (admin mark + `/x/devices` scry) so the client can manage the cluster.

**Tech Stack:** Kotlin 2.0.20, Compose Multiplatform 1.7.3, AGP 8.7.3, OkHttp 4.12.0 (+okhttp-sse), kotlinx-serialization 1.7.2, kotlinx-coroutines 1.8.1, MockWebServer, kover (80% gate on client logic), JDK 17+ (lattice builds need a full JDK: `JAVA_HOME=/usr/lib/jvm/java-21-openjdk` per project memory — verify what's installed).

**Out of scope (v1):** iOS target (structure permits later), local persistence of session logs (ship is source of truth; Room deferred), notifications, in-app updater, multi-ship UI (SessionStore supports it; UI uses one active ship).

---

## Ship API consumed by the client (pinned by Plans A/B)

- **Auth:** POST `/~/login`, `password=+code` → `urbauth-~ship` cookie. Fakezod ~zod's code is `lidlut-tabwed-pillex-ridrup`; get ~tyr's via dojo `+code` if needed.
- **Pokes** (Eyre channel, `app: "reins"`):
  - mark `reins-do`, json `{"host":"~tyr","command":{...}}` where command is `{"action":"start-session","sid":{...},"agentId":"echo","cwd":"/tmp","opts":"{}"}` | `{"action":"send-turn","sid","text"}` | `{"action":"answer-permission","sid","reqId","verdict":"allow"|"deny"}` | `{"action":"end-session","sid"}`.
  - mark `reins-admin` (NEW — Task 1), json `{"action":"allow"|"disallow"|"watch-device","ship":"~tyr"}`.
- **Subscriptions** (facts arrive as %json via mark grow):
  - `/session/<controller>/<key>` → `reins-update` facts `{"sid":{...},"seq":N,"event":{...}}`; **on-watch replays the full backlog** — the client gets history for free on subscribe.
  - `/inventory` → `reins-inventory` facts `{"harness":"up"|"down","agents":[{id,type,name,meta}]}` (own ship's local inventory — used when commanding the local machine).
- **Scries** (GET `/~/scry/reins/<path>.json`):
  - `/x/devices` (NEW — Task 1) → `{"devices":[{"ship":"~tyr","online":true,"harness":"up"|"down"|"unknown"}]}`
  - `/x/sessions` → array of `{sid,host,agentId,cwd,status,events}`
  - `/x/session/<ship>/<key>/log/<from>` → ascending `[{seq,event}]`
  - `/x/inventory` → `{"harness":...,"agents":[...]}`
- **Session events** (the `event` object): `{"type":"output","content":"<raw json text>"}` (content parses to `{"text":...}` or `{"toolUse":{name,input}}`), `{"type":"permission-request","reqId","tool","input"}`, `{"type":"status","status":"starting|running|done|failed|killed|orphaned|unreachable","detail"}`.
- **sid:** `{"controller":"~zod","key":"0vX.YYYYY.ZZZZZ"}` — the CLIENT mints the key; it must parse under Hoon's `slaw %uv` (canonical dotted base-32, alphabet `0-9a-v`, first group 1–5 digits no leading zero, later groups exactly 5).

## File structure (end state)

```
desk/…                               (Task 1 additions: mar/reins/admin.hoon, lib/app changes)
client/
├── settings.gradle.kts              rootProject "reins-client"; include(":composeApp")
├── gradle/libs.versions.toml        versions per lattice/talon (see Tech Stack)
├── gradle/wrapper/…                 copied from lattice/app
├── composeApp/build.gradle.kts      androidTarget + jvm("desktop"), kover gate, version literals
└── composeApp/src/
    ├── commonMain/kotlin/io/nisfeb/reins/
    │   ├── urbit/UrbitSession.kt    ported from talon
    │   ├── urbit/UrbitChannel.kt    ported from talon
    │   ├── urbit/SessionStore.kt    ported from talon (interface + SavedSession)
    │   ├── urbit/JsonHelpers.kt     ported from talon
    │   ├── reins/Models.kt          Sid, UvKey, AgentDesc, Device, SessionEvent, …
    │   ├── reins/WireShapes.kt      poke/command JSON builders + fact/scry parsers
    │   ├── reins/ReinsApi.kt        channel+scry wrapper (pokes, subscribes, scries)
    │   ├── reins/ReinsStore.kt      app state: devices, inventories, session mirrors
    │   └── ui/…                     App.kt, LoginScreen, DevicesScreen, AgentsScreen,
    │                                SessionScreen, theme/
    ├── androidMain/…                MainActivity, AndroidSessionStore, manifest
    ├── desktopMain/…                Main.kt, FileSessionStore
    └── desktopTest/kotlin/io/nisfeb/reins/
        ├── WireShapesTest.kt  UvKeyTest.kt  ReinsApiTest.kt  ReinsStoreTest.kt
        ├── Fakes.kt                 MockWebServer + FakeSessionStore (per lattice)
        └── LiveE2eTest.kt           gated by REINS_E2E=1 — real ~zod
```

---

### Task 1: Ship prelude — admin mark + `/x/devices` scry (Hoon, TDD)

**Files:** Create `desk/mar/reins/admin.hoon`. Modify `desk/lib/reins.hoon`, `desk/app/reins.hoon`, `desk/tests/lib/reins.hoon`.

The client must manage the cluster over Eyre, and render the device list. Workflow: edit `desk/`, `./deploy.sh zod`, dojo tests `tmux send-keys -t 0:2.0 -- '-test /=reins=/tests ~' Enter` (12 expected after this task).

- [x] **Step 1: failing tests** — append to `desk/tests/lib/reins.hoon`:

```hoon
++  test-de-admin
  ;:  weld
    %+  expect-eq
      !>  `(unit admin:reins)``[%allow ~tyr]
      !>  %-  de-admin:reins
          :-  %o
          %-  malt
          ^-  (list [@t json])
          ~[['action' [%s 'allow']] ['ship' [%s '~tyr']]]
  ::
    %+  expect-eq
      !>  `(unit admin:reins)``[%watch-device ~tyr]
      !>  %-  de-admin:reins
          :-  %o
          %-  malt
          ^-  (list [@t json])
          ~[['action' [%s 'watch-device']] ['ship' [%s '~tyr']]]
  ::
    %+  expect-eq  !>(~)
    !>  (de-admin:reins [%o (malt ~[['action' [%s 'allow']] ['ship' [%s 'xyz']]])])
  ==
```

- [x] **Step 2: red** (build failure: `de-admin` undefined).

- [x] **Step 3: implement.** In `desk/lib/reins.hoon` (before final `--`):

```hoon
::  +de-admin: client admin poke {action, ship}
::
++  de-admin
  |=  jon=json
  ^-  (unit admin:reins)
  ?.  ?=([%o *] jon)  ~
  =/  act  (so-at p.jon 'action')
  =/  shp  (so-at p.jon 'ship')
  ?:  |(?=(~ act) ?=(~ shp))  ~
  ?~  who=(slaw %p (need shp))  ~
  ?+  (need act)  ~
    %'allow'         `[%allow u.who]
    %'disallow'      `[%disallow u.who]
    %'watch-device'  `[%watch-device u.who]
  ==
::  +en-devices: /x/devices scry body
::
++  en-devices
  |=  devs=(list [=ship online=? harness=?(%up %down %unknown)])
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :_  ~
  :-  'devices'
  :-  %a
  %+  turn  devs
  |=  [=ship online=? harness=?(%up %down %unknown)]
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['ship' [%s (scot %p ship)]]
      ['online' [%b online]]
      ['harness' [%s `@t`harness]]
  ==
```

Create `desk/mar/reins/admin.hoon` (mold-style noun grab — gate-style breaks dais, see the spec's implementation notes):

```hoon
/-  reins
/+  lib=reins
|_  =admin:reins
++  grab
  |%
  ++  noun  admin:reins
  ++  json  |=(j=^json ~|('reins: bad admin json' (need (de-admin:lib j))))
  --
++  grow
  |%
  ++  noun  admin
  --
++  grad  %noun
--
```

In `desk/app/reins.hoon`:
1. `on-poke`: add a `%reins-admin` branch — `?> =(our.bowl src.bowl)` then run the SAME logic as the `%noun` branch (refactor: extract the admin `?-` into a helper `++ handle-admin |= act=admin:reins` in the helper door returning `(quip card _state)`, called from both branches).
2. `on-peek`: add `[%x %devices ~]` → ``json+!>((en-devices:lib ~(tap by devices)))`` — note `devices` is `(map ship device)`; `~(tap by …)` yields `[ship device]` pairs whose shape matches en-devices's argument (device is `[online=? harness=…]`; if the tuple nesting fights you, `%+ turn ~(tap by devices) |=([s=ship d=device:reins] [s online.d harness.d])`).

- [x] **Step 4: green.** `./deploy.sh zod` → 12/12 tests. Live check: dojo `:reins &reins-admin [%watch-device ~tyr]` works (idempotent no-op since ~tyr is already watched — no crash), and `.^(json %gx /=reins=/devices/json)` shows ~tyr with online/harness fields. Deploy to ~tyr too (`./deploy.sh tyr`) so both ships carry the new mark.

- [x] **Step 5: checkpoint** — suggest: `feat: admin mark with json grab and devices scry`

---

### Task 2: Client scaffold

**Files:** Create `client/settings.gradle.kts`, `client/gradle/libs.versions.toml`, `client/composeApp/build.gradle.kts`, gradle wrapper, Android manifest stub, `.gitignore` additions.

- [x] **Step 1:** Check the toolchain: `java -version` (need 17+; prefer the JDK lattice uses — see Tech Stack), `ls /usr/lib/jvm/`. Copy the gradle wrapper from `/home/sneagan/software/personal/lattice/app/gradle/wrapper/` + `gradlew*`.
- [x] **Step 2:** Write `libs.versions.toml` with the versions in Tech Stack (model on `/home/sneagan/software/personal/lattice/app/gradle/libs.versions.toml` — read it and reuse its plugin aliases; include okhttp-sse like talon since we need SSE).
- [x] **Step 3:** `settings.gradle.kts` (rootProject `reins-client`, include `:composeApp`, pluginManagement repos per lattice). `composeApp/build.gradle.kts` modeled on lattice's: plugins (kotlin-multiplatform, android-application, kotlin-compose, compose-multiplatform, kotlin-serialization, kover), `androidTarget` + `jvm("desktop")` both JVM_17, commonMain deps (compose.runtime/foundation/material3/ui, okhttp, okhttp-sse, kotlinx-serialization-json, kotlinx-coroutines), desktopTest deps (kotlin-test, junit, coroutines-test, mockwebserver), android block (namespace `io.nisfeb.reins`, compileSdk 35, minSdk 26, targetSdk 35), compose.desktop application block (mainClass `io.nisfeb.reins.MainKt`), version literals `reinsVersionCode = 1` / `reinsVersionName = "0.1.0"`, kover verify rule (80%, exclude `io.nisfeb.reins.ui.*`, platform actuals, entry points — copy lattice's exclusion list shape). Skip ProGuard for desktop and `lint { checkReleaseBuilds = false }` per both repos' documented pain points.
- [x] **Step 4:** Minimal `commonMain` `App.kt` placeholder + desktop `Main.kt` + Android `MainActivity` + manifest so both targets COMPILE: `cd client && ./gradlew :composeApp:compileKotlinDesktop :composeApp:assembleDebug` (assembleDebug builds the Android APK — this is the Android-support gate from day one). Add `client/.gradle`, `client/build`, `client/composeApp/build`, `local.properties` to the repo `.gitignore`. If the Android SDK location is needed, check `ls ~/Android` (project memory says Android tooling exists; write `client/local.properties` with `sdk.dir=` accordingly — it's gitignored).
- [x] **Step 5:** checkpoint — `chore: client KMP scaffold building for android and desktop`

---

### Task 3: Port the urbit core from talon (TDD where logic is touched)

**Files:** Create `urbit/UrbitSession.kt`, `urbit/UrbitChannel.kt`, `urbit/SessionStore.kt`, `urbit/JsonHelpers.kt` in commonMain; `FileSessionStore.kt` (desktopMain), `AndroidSessionStore.kt` (androidMain); `desktopTest/Fakes.kt` + a session test.

- [x] **Step 1:** Copy from talon (`composeApp/src/commonMain/kotlin/io/nisfeb/talon/urbit/`): `UrbitSession.kt`, `UrbitChannel.kt`, `SessionStore.kt`, `JsonHelpers.kt`. Package-rename `io.nisfeb.talon` → `io.nisfeb.reins`. Strip talon-specific members if any leak in (e.g. Tlon-specific helpers); KEEP: login/cookie jar/tryRestore, channel poke/subscribe/ack/SSE events Flow (UNLIMITED buffer — load-bearing), scry, the synchronized cookie jar. Drop `runThread` if unused (keep it — harmless and may serve later; your call, report it).
- [x] **Step 2:** Copy `FileSessionStore` from lattice desktopMain (config dir `~/.config/reins/sessions.json`, 0600) and `AndroidSessionStore` from lattice androidMain (SharedPreferences `reins-sessions`), package-renamed.
- [x] **Step 3:** Port `Fakes.kt` from lattice desktopTest (`loggedInSession(server)` + FakeSessionStore) and ONE smoke test: login against MockWebServer sets the cookie and `tryRestore` works (model on lattice's tests).
- [x] **Step 4:** `./gradlew :composeApp:desktopTest` green; `:composeApp:assembleDebug` still builds.
- [x] **Step 5:** checkpoint — `feat: urbit session, channel, and session stores ported from talon`

---

### Task 4: Models + wire shapes (TDD — this is where protocol drift would hide)

**Files:** Create `reins/Models.kt`, `reins/WireShapes.kt`; `desktopTest/WireShapesTest.kt`, `UvKeyTest.kt`.

- [x] **Step 1: failing tests.** Pin every JSON shape against the ship's pinned formats (values taken from this plan's "Ship API" section — they ARE the contract):

```kotlin
// WireShapesTest.kt — assert exact serialized JSON (string compare on canonical output)
@Test fun startSessionPoke() {
    val sid = Sid("~zod", "0v3.abcde.fghij")
    val json = reinsDo("~tyr", startSession(sid, "claude-code", "/tmp/x", "{}"))
    assertEquals(
        """{"host":"~tyr","command":{"action":"start-session","sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"agentId":"claude-code","cwd":"/tmp/x","opts":"{}"}}""",
        json.toString())
}
// analogous tests: sendTurn, answerPermission (verdict strings "allow"/"deny"),
// endSession, admin allow/disallow/watch-device
// parsers: parseUpdate (reins-update fact json → SessionUpdate(sid, seq, event)),
//   each event variant incl. unknown-type → Event.Unknown (never throw);
//   parseDevices, parseInventory, parseLogEntries (ascending [{seq,event}]),
//   parseSessions. Use verbatim sample JSON from the plan's Ship API section.
```

```kotlin
// UvKeyTest.kt
@Test fun canonicalForm() {
    val k = UvKey.random()
    // 0v + first group 1-5 chars (no leading 0 unless single '0') + .XXXXX groups
    assertTrue(Regex("""0v[1-9a-v][0-9a-v]{0,4}(\.[0-9a-v]{5})*").matches(k))
}
@Test fun distinct() { assertNotEquals(UvKey.random(), UvKey.random()) }
```

- [x] **Step 2: red.**
- [x] **Step 3: implement.** `Models.kt`: `@Serializable data class Sid(controller, key)`; `Device(ship, online, harness)`; `AgentDesc(id, type, name, meta)`; `sealed interface SessionEvent` (`Output(content: JsonElement)` — pre-parsed from the content string into `Text(text)`/`ToolUse(name, input)`/`Raw`, `PermissionRequest(reqId, tool, input)`, `Status(status, detail)`, `Unknown(raw)`); `SessionUpdate(sid, seq, event)`; `SessionSummary(...)`. `UvKey`: alphabet `"0123456789abcdefghijklmnopqrstuv"`, `random()` = 1 non-zero digit + two dot-separated 5-digit groups from `kotlin.random.Random` (`0vX.YYYYY.ZZZZZ`). `WireShapes.kt`: pure builders (`reinsDo`, `startSession`, `sendTurn`, `answerPermission`, `endSession`, `adminAction`) + total parsers (null/Unknown on malformed — NEVER throw on foreign JSON, per talon's house style with JsonHelpers).
- [x] **Step 4: green** + typecheck/build.
- [x] **Step 5:** checkpoint — `feat: reins models and pinned wire shapes`

---

### Task 5: ReinsApi + ReinsStore (TDD)

**Files:** Create `reins/ReinsApi.kt`, `reins/ReinsStore.kt`; tests `ReinsApiTest.kt`, `ReinsStoreTest.kt`.

- [x] **Step 1: failing API tests** (MockWebServer): scries hit `/~/scry/reins/devices.json` etc. and parse; pokes PUT the right channel envelope (`app:"reins"`, `mark:"reins-do"`/`"reins-admin"`, json payload as built by WireShapes — capture the request and assert).
- [x] **Step 2: implement `ReinsApi`** over `UrbitSession`+`UrbitChannel`: `devices()`, `inventory()`, `sessions()`, `sessionLog(sid, from)` (scries); `do_(host, command)`, `admin(action, ship)` (pokes); `openSession(sid): Flow<SessionUpdate>` = channel.subscribe(`reins`, `/session/<controller>/<key>`) + filter/parse `reins-update` facts from `channel.events()` (match on the subscription id per talon's event routing; ack every event).
- [x] **Step 3: failing store tests:** feed a scripted fact sequence into a `ReinsStore` with a fake api: backlog replay (seqs 0..3 arrive on subscribe) → log in order; duplicate seq ignored; GAP (0,1,4) → store calls `sessionLog(sid, 2)` refetch and heals; `permission-request` surfaces as `pendingPermission` state cleared by `answerPermission`; terminal status flips session state. Devices polling: `refreshDevices()` updates StateFlow.
- [x] **Step 4: implement `ReinsStore`:** StateFlows (`devices`, `inventoryByShip`, `sessions: Map<Sid, SessionUiState>`); `SessionUiState(log: List<SessionUpdate>, status, pendingPermission?)`; subscribe-then-poke ordering for `startSession(host, agentId, cwd)` (subscribe to the local mirror path FIRST, then poke — the ship does the same trick upstream); seq bookkeeping with gap-refetch; a `dispose()` honoring talon's single-use-scope lesson (fresh store per ship login, `key(ship)` in UI).
- [x] **Step 5: green**; kover gate passes (`./gradlew :composeApp:koverVerify` if wired; report coverage).
- [x] **Step 6:** checkpoint — `feat: reins api client and session store`

---

### Task 6: UI

**Files:** Create `ui/App.kt`, `ui/LoginScreen.kt`, `ui/DevicesScreen.kt`, `ui/AgentsScreen.kt`, `ui/SessionScreen.kt`, `ui/theme/ReinsTheme.kt`; wire desktop `Main.kt` + Android `MainActivity`.

UI is excluded from the kover gate; correctness here is compile + the Task 7 smoke tests + live use. Model navigation on lattice's simpler App root (not talon's three-pane shell): a `sealed interface Screen` + back stack in `App.kt`, `key(activeShip)` around the store.

- [x] **Step 1: LoginScreen** — ship URL + `+code` fields, error display; reuse the lattice/talon login flow (`session.login`, save active). Pre-fill nothing.
- [x] **Step 2: DevicesScreen** — list from `store.devices` (ship, online dot, harness badge), pull-to-refresh / refresh button → `refreshDevices()` (poll every 10s while visible), an "add device" affordance → text field for `~ship` → pokes `admin(allow)` + `admin(watch-device)` (both — allowing alone doesn't subscribe), plus a row for "this ship" (local machine, from `/x/inventory`). Tap device → AgentsScreen.
- [x] **Step 3: AgentsScreen** — agents of the selected device (from the device's inventory — for remote ships the controller's mirror only has harness up/down; fetch the agent list from `store` which tracks the last `reins-inventory` fact per watched ship; if absent, show harness status + hint). Tap agent → new-session sheet (cwd text field, default `/tmp`) → `startSession` → SessionScreen.
- [x] **Step 4: SessionScreen** — the core: LazyColumn of events (user turns echoed locally; output text bubbles; toolUse rows rendered as `🔧 name` + collapsed input; status lines as centered captions), composer (TextField + send → `sendTurn`), permission dialog (AlertDialog when `pendingPermission != null`: tool name + pretty-printed input JSON + Allow/Deny → `answerPermission`), top bar with status chip + end-session action. Auto-scroll on new events.
- [x] **Step 5: theme + entries.** Material 3 dark/light from system; desktop `Main.kt` window (title "reins"); Android `MainActivity` setContent. Build both: `./gradlew :composeApp:compileKotlinDesktop :composeApp:assembleDebug`.
- [x] **Step 6:** checkpoint — `feat: login, devices, agents, and session screens`

---

### Task 7: UI smoke tests + live desktop e2e

**Files:** Create `desktopTest/.../UiSmokeTest.kt`, `desktopTest/.../LiveE2eTest.kt`.

- [x] **Step 1: UI smoke** (`compose.desktop.uiTestJUnit4`, per talon's desktopTest dep): with a fake store, assert DevicesScreen renders a device row; SessionScreen renders an output bubble and shows the permission dialog when pendingPermission is set, and clicking Allow invokes the callback. 2–4 focused tests, not a UI suite.
- [x] **Step 2: LiveE2eTest** — `@Test` guarded by `if (System.getenv("REINS_E2E") != "1") return`. Logs into `http://localhost:8081` with ~zod's code (`lidlut-tabwed-pillex-ridrup`), then through ReinsApi/ReinsStore (no UI): devices() contains ~tyr; start an ECHO session on ~tyr (harness must be running — see Step 3), sendTurn "hello from the client", await the echo output via the fact flow, sendTurn "please permit this", await pendingPermission, answerPermission allow, await the confirmation output, endSession, await killed. Generous timeouts (30s per await).
- [x] **Step 3: run it.** Start the harness against ~tyr (`cd harness && REINS_PIER=/home/sneagan/software/tyr REINS_DRIVERS=echo npm start > /tmp/harnessC.log 2>&1 &`). Then `cd client && REINS_E2E=1 ./gradlew :composeApp:desktopTest --tests '*LiveE2eTest*'`. Expected: pass. This proves the WHOLE stack: client → Eyre → controller ship → ames → host ship → lick → harness → echo. Kill the harness after.
- [x] **Step 4:** full suite + `assembleDebug` one last time; note the APK path (`composeApp/build/outputs/apk/debug/`).
- [x] **Step 5:** checkpoint — `test: ui smoke and live cluster e2e through the client stack`

---

### Task 8: Desktop run validation + README

**Files:** Create `client/README.md`. Manual-launch validation.

- [x] **Step 1:** Launch the desktop app for real: `cd client && ./gradlew :composeApp:run > /tmp/reins-desktop.log 2>&1 &` — verify by log + `ps` that a window process is up (an agent cannot click the UI; the user does the visual pass). Leave it running for the user; tell them what to try (login with the fakezod code → devices → echo session on ~tyr — start the harness for them first and SAY SO in the report; do NOT kill the app, do NOT kill the harness in this final state).
- [x] **Step 2:** `client/README.md`: what it is, dev commands (desktopTest / run / assembleDebug / koverVerify, the REINS_E2E gate + harness prerequisite), Android install (`adb install` the debug APK or `installDebug`), login notes (ship URL + +code; fakezod code for dev), pointer to the spec.
- [x] **Step 3:** Update lattice memory `project/reins/impl-status` (Plan C status) if the MCP tool is available; else report for the controller.
- [x] **Step 4:** checkpoint — `docs: client README` (and the umbrella suggestion: `feat: reins client for android and desktop (plan C)`)

---

## Self-review (done at plan-writing time)

- **Spec coverage (client scope):** native Kotlin Compose client ✓ (Android + desktop, talon/lattice lineage per spec); three screens ✓ (Devices/Agents/Session per spec's client section); permission dialogs ✓; session start form with cwd ✓; ship connection config ✓ (login screen + SessionStore); Eyre channels + marks-grow-json consumed ✓; OkHttp+SSE+kotlinx-serialization+MockWebServer per spec's testing conventions ✓; kover gate ✓.
- **Gaps deliberately accepted:** recent-sessions list screen (spec mentions "recent sessions" — folded into DevicesScreen via `/x/sessions` if cheap, else backlog); visual QA is the user's (agents can't click); Android e2e is build-only (no emulator assumption — `assembleDebug` gates compilation and packaging; the user sideloads like talon).
- **Type/name consistency:** Sid/AgentDesc/Device field names match the Hoon en-* functions (Task 1's en-devices defines `ship/online/harness`; en-sid `controller/key`; en-agent-desc `id/type/name/meta`; en-update `sid/seq/event`); WireShapesTest pins the do/command shapes against `de-do`/`de-command` (cwd/opts defaults match); admin shapes against Task 1's `de-admin`.
- **Risks:** @uv canonical form (UvKey) — validated by the live e2e (a bad form nacks the start poke and the e2e times out loudly); gradle/AGP/SDK versions drift from lattice (Task 2 reads lattice's toml as ground truth rather than trusting this plan's numbers); Android SDK path on this machine (local.properties step); Eyre channel quirks (fresh channel IDs per reconnect, PUT-before-GET) — inherited correctly by porting talon's UrbitChannel verbatim.
