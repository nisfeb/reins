# reins fleet dispatch Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Pick a project in the native client and have reins suggest a machine by free resources and a Claude account by usage left, with Hermes on OpenRouter as a guarded third option and hoon-development fleet sets claimed per session.

**Architecture:** Each harness sends typed `report` events (machine, projects, usage, spend) over lick. `%reins` parses them in Hoon, keeps its own and every watched device's latest report, and scores them in pure `lib/reins.hoon` arms served at `/x/dispatch`. The harness also gains account slots (`CLAUDE_CONFIG_DIR` per session), fleet claims, session resume and a Hermes ACP driver with a spend cap. The Kotlin client gets a project-first New Session screen.

**Tech Stack:** Hoon (Gall, lick, ames), Node 20 + TypeScript (tsx, node:test), Claude Agent SDK 0.3.173, Agent Client Protocol over stdio (`hermes acp`), Kotlin Compose Multiplatform.

**Spec:** `docs/superpowers/specs/2026-10-12-reins-fleet-dispatch-design.md`

## Deviations from the spec

These are deliberate simplifications. Each one keeps the spec's behavior.

- The three scries `/x/reports`, `/x/suggest/<project>` and `/x/projects` become one scry, `/x/dispatch`. It returns every project with its ranked machines, the ranked accounts and the Hermes spend per device. This avoids squeezing project names (which contain `/` and capitals) into a path knot.
- The client reads `/x/dispatch` when the New Session screen opens and on its refresh button, instead of holding a live subscription. Reports change every minute or so, so a read on open is current enough.
- A project's name is `<basename of its root>/<path under the root>`, e.g. `personal/reins` for root `~/software/personal`. That matches the spec's example and keeps two roots from colliding.

## Global Constraints

- Commits: author `nisfeb <business@nisfeb.com>` (check `git config user.email` before the first commit). No `Co-Authored-By` or "Generated with" lines. Never `--no-verify`.
- Commit subjects carry a Doom type (`feat`, `fix`, `test`, `docs`, `refactor`, `bump`, ...), no scope, at most 72 characters. Body lines at most 72 characters. No `/` before an `@word` in the body.
- Prose (docs, comments, commit bodies): no em-dashes, simple sentences, never hard-wrap markdown.
- No real Claude tokens or OpenRouter money in any automated test. The echo driver and fakes stand in.
- Never run `fleet --force`. Never write to `~ricsul-bilwyt` without the user's explicit go at that moment, after a pier backup.
- The harness never searches the filesystem for keys. Config files are created with empty secret fields for the user to fill in.
- Hoon numbers on the wire are non-negative integers (`load1` is ×100, money is cents).
- `desk/sys.kelvin` must list `[%zuse 408]`.
- Run the Hoon suites with `export VERE=~/software/vere-v4.6-linux-x86_64; scripts/offline-tests.sh` (about 10 s). Run the harness tests with `(cd harness && npm test && npm run typecheck)`. Run the client tests with `JAVA_HOME=~/jdk-install/jdk-17.0.12+7 xvfb-run -a ./gradlew :composeApp:desktopTest` in `client/`.

## Review Focus

1. A report from a ship that was disallowed while the fact was in flight. Expected: it is dropped and does not recreate the device's entry. (Task 3 test `test-report-fact-unknown-device-ignored`.)
2. An account whose window says `rejected` but whose `resetsAt` has passed. Expected: it is not marked limited, and the expired window doesn't count toward worst utilization. (Task 2 test `test-rank-accounts-expired-reject`.)
3. The harness dies while a session holds a fleet claim. Expected: the next harness start releases claims whose holder starts with `reins-`, and leaves claims held by anyone else alone. (Task 6 test `releases stale reins claims on startup`.)
4. Hermes enabled with an empty `openrouterKey`, or OpenRouter down. Expected: Hermes starts fail with a status naming the reason, and Claude sessions are unaffected. (Task 7 tests `refuses start with no key` and `stale read refuses`.)
5. The same repo name under two roots (`personal/x` and `groundwire/x`). Expected: two distinct projects. (Task 4 test `names projects by root basename`.)

---

## File structure

| File | Responsibility |
|---|---|
| `desk/sur/reins.hoon` | adds report, host-report and rank types; `%report` in `h-event` |
| `desk/lib/reins.hoon` | report parsers, `+apply-report`, scoring arms, `+en-dispatch` |
| `desk/app/reins.hoon` | state 3, `/report` path, device report watch, `/x/dispatch` |
| `desk/mar/reins/report.hoon` | `%reins-report` mark (noun) |
| `desk/sys.kelvin` | adds `[%zuse 408]` |
| `harness/src/config.ts` | loads `~/.config/reins/harness.json`, expands `~` |
| `harness/src/reports.ts` | machine and project report builders |
| `harness/src/reporter.ts` | timers, usage merge, sends `report` events |
| `harness/src/fleet.ts` | fleet set claim, reset, release, `sets.conf` lookup |
| `harness/src/deferred.ts` | `DeferredSession`: buffers calls until an async start finishes |
| `harness/src/spend.ts` | OpenRouter spend tracker with a midnight baseline |
| `harness/src/drivers/hermes.ts` | ACP client driver for `hermes acp` |
| `harness/src/drivers/claude-code.ts` | account env, usage events, session id, resume, preamble |
| `harness/src/drivers/echo.ts` | optional fake usage for e2e |
| `harness/src/harness.ts`, `index.ts`, `envelope.ts`, `driver.ts` | wiring |
| `client/.../reins/Models.kt`, `WireShapes.kt`, `ReinsApi.kt`, `ReinsStore.kt` | dispatch models, parser, scry, start |
| `client/.../ui/NewSessionScreen.kt`, `App.kt`, `DevicesScreen.kt`, `SessionScreen.kt` | UI |

`client/...` means `client/composeApp/src/commonMain/kotlin/io/nisfeb/reins`.

---

### Task 1: Report types and parsers (Hoon)

**Files:**
- Modify: `desk/sur/reins.hoon` (append after `inventory-update`; extend `h-event`)
- Modify: `desk/lib/reins.hoon` (add helpers after `+so-at`, a `%'report'` branch in `+de-h-event`, new arms before `+done-token`)
- Test: `desk/tests/lib/reins.hoon`

**Interfaces:**
- Produces: types `machine-report`, `project-info`, `window`, `rate-status`, `usage-window`, `account-usage`, `spend`, `report`, `host-report`, `machine-rank`, `account-rank` in `sur/reins`; `h-event` case `[%report =report]`; lib arms `+nu-at`, `+bo-at`, `+unix-da`, `+de-report [kind=@t body=json] -> (unit report)`, `+apply-report [hr=host-report r=report now=@da] -> host-report`.

- [ ] **Step 1: Write the failing tests**

Append to `desk/tests/lib/reins.hoon`, before the final `--`:

```hoon
::  fleet dispatch: report parsers
::
++  machine-json
  ^-  json
  %-  pairs:enjs:format
  :~  ['cores' (numb:enjs:format 8)]
      ['load1' (numb:enjs:format 210)]
      ['memTotalMb' (numb:enjs:format 32.000)]
      ['memFreeMb' (numb:enjs:format 16.000)]
      ['diskFreeMb' (numb:enjs:format 100.000)]
      ['liveSessions' (numb:enjs:format 1)]
      ['accounts' [%a ~[[%s 'personal'] [%s 'work']]]]
  ==
++  test-de-report-machine
  %+  expect-eq
    !>  `[%machine 8 210 32.000 16.000 100.000 1 ~['personal' 'work']]
    !>  (de-report:reins 'machine' machine-json)
::
++  test-de-report-machine-missing-field
  =/  bad=json
    ?>  ?=([%o *] machine-json)
    [%o (~(del by p.machine-json) 'cores')]
  %+  expect-eq
    !>  ~
    !>  (de-report:reins 'machine' bad)
::
++  test-de-report-projects-drops-bad-entries
  =/  good=json
    %-  pairs:enjs:format
    :~  ['name' s+'personal/reins']  ['path' s+'/home/u/software/personal/reins']
        ['branch' s+'master']  ['dirty' b+|]
        ['ahead' (numb:enjs:format 0)]  ['behind' (numb:enjs:format 2)]
    ==
  =/  bad=json  (pairs:enjs:format ~[['name' s+'x']])
  %+  expect-eq
    !>  `[%projects ~[['personal/reins' '/home/u/software/personal/reins' 'master' | 0 2]]]
    !>  (de-report:reins 'projects' [%a ~[good bad]])
::
++  test-de-report-usage
  =/  w=json
    %-  pairs:enjs:format
    :~  ['window' s+'five_hour']  ['utilization' (numb:enjs:format 40)]
        ['resetsAt' (numb:enjs:format 86.400)]  ['status' s+'allowed_warning']
    ==
  =/  body=json
    %-  pairs:enjs:format
    :~  ['account' s+'work']  ['at' (numb:enjs:format 60)]
        ['windows' [%a ~[w]]]
    ==
  %+  expect-eq
    !>  `[%usage 'work' ~[[%five-hour 40 (add ~1970.1.1 ~d1) %allowed-warning]] (add ~1970.1.1 ~m1)]
    !>  (de-report:reins 'usage' body)
::
++  test-de-report-spend-null-remaining
  =/  body=json
    %-  pairs:enjs:format
    :~  ['todayUsd' (numb:enjs:format 120)]  ['capUsd' (numb:enjs:format 500)]
        ['limitRemainingUsd' ~]
    ==
  %+  expect-eq
    !>  `[%spend 120 500 ~]
    !>  (de-report:reins 'spend' body)
::
++  test-de-report-unknown-kind
  %+  expect-eq
    !>  ~
    !>  (de-report:reins 'weather' machine-json)
::
++  test-de-h-event-report
  =/  ev=json
    %-  pairs:enjs:format
    :~  ['type' s+'report']  ['kind' s+'machine']  ['body' machine-json]
    ==
  %+  expect-eq
    !>  `[%report %machine 8 210 32.000 16.000 100.000 1 ~['personal' 'work']]
    !>  (de-h-event:reins ev)
::
++  test-apply-report-usage-per-account
  =/  a=account-usage:sur  ['a' ~ ~2026.1.1]
  =/  b=account-usage:sur  ['b' ~ ~2026.1.2]
  =/  hr  (apply-report:reins *host-report:sur [%usage a] ~2026.1.1)
  =/  hr  (apply-report:reins hr [%usage b] ~2026.1.2)
  ;:  weld
    (expect-eq !>(2) !>(~(wyt by usage.hr)))
    (expect-eq !>(~2026.1.2) !>(at.hr))
  ==
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `scripts/offline-tests.sh desk/tests/lib/reins.hoon`
Expected: FAIL to build, with `-find.de-report` (or a missing type such as `account-usage`).

- [ ] **Step 3: Add the types to `desk/sur/reins.hoon`**

In `+$  h-event`, add one line after `[%error req-id=@t msg=@t]`:

```hoon
      [%report =report]
```

Append before the task-manager section (after `+$  inventory-update`):

```hoon
::  fleet dispatch: typed harness reports (2026-10-12 spec)
::
::  load1 is the 1-minute load average x100; sizes are MB
+$  machine-report
  $:  cores=@ud  load1=@ud  mem-total=@ud  mem-free=@ud
      disk-free=@ud  live=@ud  accounts=(list @t)
  ==
+$  project-info
  [name=@t path=@t branch=@t dirty=? ahead=@ud behind=@ud]
+$  window  ?(%five-hour %seven-day %seven-day-opus %seven-day-sonnet)
+$  rate-status  ?(%allowed %allowed-warning %rejected)
+$  usage-window  [=window util=@ud resets=@da status=rate-status]
+$  account-usage  [account=@t windows=(list usage-window) at=@da]
::  money in cents
+$  spend  [today=@ud cap=@ud remaining=(unit @ud)]
+$  report
  $%  [%machine machine-report]
      [%projects projects=(list project-info)]
      [%usage account-usage]
      [%spend spend]
  ==
::  everything one host has reported, newest value per kind
+$  host-report
  $:  agents=(list agent-desc)
      machine=(unit machine-report)
      projects=(list project-info)
      usage=(map @t account-usage)
      spend=(unit spend)
      at=@da
  ==
::  scoring results, best first
+$  machine-rank
  [=ship path=@t branch=@t dirty=? ahead=@ud behind=@ud reasons=(list @t)]
+$  account-rank  [account=@t worst=@ud limited=? reasons=(list @t)]
```

- [ ] **Step 4: Add the parsers to `desk/lib/reins.hoon`**

After `+so-at`, add:

```hoon
::  +nu-at: fetch a non-negative integer field
::
++  nu-at
  |=  [m=(map @t json) key=@t]
  ^-  (unit @ud)
  =/  v  (~(get by m) key)
  ?.  ?=([~ %n *] v)  ~
  (rush p.u.v dem)
::  +bo-at: fetch a boolean field
::
++  bo-at
  |=  [m=(map @t json) key=@t]
  ^-  (unit ?)
  =/  v  (~(get by m) key)
  ?.  ?=([~ %b *] v)  ~
  `p.u.v
::  +unix-da: unix seconds to @da
::
++  unix-da
  |=  s=@ud
  ^-  @da
  (add ~1970.1.1 (mul s ~s1))
```

In `+de-h-event`, add a branch after `%'error'`:

```hoon
  ::
      %'report'
    =/  ki  (so-at m 'kind')
    =/  bo  (~(get by m) 'body')
    ?:  |(?=(~ ki) ?=(~ bo))  ~
    %+  bind  (de-report (need ki) (need bo))
    |=(r=report:reins [%report r])
```

Before `+done-token`, add:

```hoon
::  fleet dispatch: report parsers. each is total: a bad field gives ~.
::
++  de-window
  |=  t=@t
  ^-  (unit window:reins)
  ?+  t  ~
    %'five_hour'         `%five-hour
    %'seven_day'         `%seven-day
    %'seven_day_opus'    `%seven-day-opus
    %'seven_day_sonnet'  `%seven-day-sonnet
  ==
::
++  de-rate-status
  |=  t=@t
  ^-  (unit rate-status:reins)
  ?+  t  ~
    %'allowed'          `%allowed
    %'allowed_warning'  `%allowed-warning
    %'rejected'         `%rejected
  ==
::
++  de-usage-window
  |=  jon=json
  ^-  (unit usage-window:reins)
  ?.  ?=([%o *] jon)  ~
  =/  w  (biff (so-at p.jon 'window') de-window)
  =/  u  (nu-at p.jon 'utilization')
  =/  r  (nu-at p.jon 'resetsAt')
  =/  s  (biff (so-at p.jon 'status') de-rate-status)
  ?:  |(?=(~ w) ?=(~ u) ?=(~ r) ?=(~ s))  ~
  `[(need w) (min 100 (need u)) (unix-da (need r)) (need s)]
::
++  de-machine
  |=  jon=json
  ^-  (unit machine-report:reins)
  ?.  ?=([%o *] jon)  ~
  =/  m  p.jon
  =/  co  (nu-at m 'cores')
  =/  lo  (nu-at m 'load1')
  =/  mt  (nu-at m 'memTotalMb')
  =/  mf  (nu-at m 'memFreeMb')
  =/  df  (nu-at m 'diskFreeMb')
  =/  lv  (nu-at m 'liveSessions')
  =/  ac  (~(get by m) 'accounts')
  ?:  |(?=(~ co) ?=(~ lo) ?=(~ mt) ?=(~ mf) ?=(~ df) ?=(~ lv))  ~
  ?.  ?=([~ %a *] ac)  ~
  =/  accounts  (murn p.u.ac |=(j=json ?:(?=([%s *] j) `p.j ~)))
  `[(need co) (need lo) (need mt) (need mf) (need df) (need lv) accounts]
::
++  de-project-info
  |=  jon=json
  ^-  (unit project-info:reins)
  ?.  ?=([%o *] jon)  ~
  =/  m  p.jon
  =/  nm  (so-at m 'name')
  =/  pa  (so-at m 'path')
  =/  br  (so-at m 'branch')
  =/  di  (bo-at m 'dirty')
  =/  ah  (nu-at m 'ahead')
  =/  be  (nu-at m 'behind')
  ?:  |(?=(~ nm) ?=(~ pa) ?=(~ br) ?=(~ di) ?=(~ ah) ?=(~ be))  ~
  `[(need nm) (need pa) (need br) (need di) (need ah) (need be)]
::
++  de-usage
  |=  jon=json
  ^-  (unit account-usage:reins)
  ?.  ?=([%o *] jon)  ~
  =/  ac  (so-at p.jon 'account')
  =/  at  (nu-at p.jon 'at')
  =/  ws  (~(get by p.jon) 'windows')
  ?:  |(?=(~ ac) ?=(~ at))  ~
  ?.  ?=([~ %a *] ws)  ~
  `[(need ac) (murn p.u.ws de-usage-window) (unix-da (need at))]
::
++  de-spend
  |=  jon=json
  ^-  (unit spend:reins)
  ?.  ?=([%o *] jon)  ~
  =/  td  (nu-at p.jon 'todayUsd')
  =/  cp  (nu-at p.jon 'capUsd')
  ?:  |(?=(~ td) ?=(~ cp))  ~
  `[(need td) (need cp) (nu-at p.jon 'limitRemainingUsd')]
::  +de-report: one harness report body, by kind
::
++  de-report
  |=  [kind=@t body=json]
  ^-  (unit report:reins)
  ?+    kind  ~
      %'machine'
    (bind (de-machine body) |=(r=machine-report:reins [%machine r]))
  ::
      %'projects'
    ?.  ?=([%a *] body)  ~
    `[%projects (murn p.body de-project-info)]
  ::
      %'usage'
    (bind (de-usage body) |=(u=account-usage:reins [%usage u]))
  ::
      %'spend'
    (bind (de-spend body) |=(s=spend:reins [%spend s]))
  ==
::  +apply-report: fold one report into a host's latest
::
++  apply-report
  |=  [hr=host-report:reins r=report:reins now=@da]
  ^-  host-report:reins
  =.  at.hr  now
  ?-  -.r
    %machine   hr(machine `+.r)
    %projects  hr(projects projects.r)
    %usage     hr(usage (~(put by usage.hr) account.r +.r))
    %spend     hr(spend `+.r)
  ==
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `scripts/offline-tests.sh desk/tests/lib/reins.hoon`
Expected: PASS, all lib tests including the 8 new ones.

If `hr(machine `+.r)` fails to nest, write the tail out: `hr(machine `[cores load1 mem-total mem-free disk-free live accounts]:r)`. Do the same for `%spend` and `%usage`.

- [ ] **Step 6: Commit**

```bash
git add desk/sur/reins.hoon desk/lib/reins.hoon desk/tests/lib/reins.hoon
git commit -m "feat: typed harness reports and their parsers" -m "Machine, projects, usage and spend reports parse into Hoon types.
A bad field drops the report rather than crashing."
```

---

### Task 2: Scoring and the dispatch encoder (Hoon)

**Files:**
- Modify: `desk/lib/reins.hoon` (append before `+done-token`)
- Test: `desk/tests/lib/reins.hoon`

**Interfaces:**
- Consumes: Task 1 types and `+apply-report`.
- Produces: `+merge-usage (list host-report) -> (map @t account-usage)`, `+rank-machines [name=@t hosts=(list [=ship hr=host-report])] -> (list machine-rank)`, `+rank-accounts [now=@da known=(list @t) usage=(map @t account-usage)] -> (list account-rank)`, `+en-dispatch [now=@da hosts=(list [=ship hr=host-report])] -> json`.

`/x/dispatch` JSON shape (the client parses exactly this):

```json
{"projects": [{"name": "personal/reins", "machines": [{"ship": "~fus", "path": "...", "branch": "master", "dirty": false, "ahead": 0, "behind": 0, "reasons": ["mem 50% free", "load 26% per core"]}]}],
 "accounts": [{"account": "work", "worst": 12, "limited": false, "reasons": ["12% used"]}],
 "hermes": [{"ship": "~fus", "todayCents": 120, "capCents": 500, "remainingCents": null}]}
```

- [ ] **Step 1: Write the failing tests**

Append to `desk/tests/lib/reins.hoon`:

```hoon
::  fleet dispatch: scoring
::
++  proj
  |=  [dirty=? behind=@ud]
  ^-  project-info:sur
  ['personal/reins' '/p/reins' 'master' dirty 0 behind]
++  host
  |=  [p=(list project-info:sur) free=@ud load1=@ud]
  ^-  host-report:sur
  %*  .  *host-report:sur
    projects  p
    machine   `[4 load1 100 free 1.000 0 ~['work']]
  ==
++  test-rank-machines-clean-beats-free-memory
  =/  dirty-roomy  [~nec (host ~[(proj & 0)] 90 0)]
  =/  clean-tight  [~bud (host ~[(proj | 0)] 10 0)]
  %+  expect-eq
    !>  ~[~bud ~nec]
    !>  (turn (rank-machines:reins 'personal/reins' ~[dirty-roomy clean-tight]) |=(r=machine-rank:sur ship.r))
::
++  test-rank-machines-memory-then-load
  =/  a  [~nec (host ~[(proj | 0)] 50 400)]
  =/  b  [~bud (host ~[(proj | 0)] 50 100)]
  =/  c  [~wes (host ~[(proj | 0)] 80 900)]
  %+  expect-eq
    !>  ~[~wes ~bud ~nec]
    !>  (turn (rank-machines:reins 'personal/reins' ~[a b c]) |=(r=machine-rank:sur ship.r))
::
++  test-rank-machines-skips-missing-project
  =/  a  [~nec (host ~ 50 0)]
  %+  expect-eq
    !>  ~
    !>  (rank-machines:reins 'personal/reins' ~[a])
::
++  test-rank-machines-reasons
  =/  a  [~nec (host ~[['personal/reins' '/p' 'master' & 3 2]] 50 100)]
  %+  expect-eq
    !>  ~['dirty' '3 unpushed' '2 behind' 'mem 50% free' 'load 25% per core']
    !>  reasons:(snag 0 (rank-machines:reins 'personal/reins' ~[a]))
::
++  now  ~2026.10.12
++  uw
  |=  [u=@ud s=rate-status:sur r=@da]
  ^-  usage-window:sur
  [%five-hour u r s]
++  test-rank-accounts-lowest-worst-first
  =/  us=(map @t account-usage:sur)
    %-  malt
    :~  ['a' ['a' ~[(uw 60 %allowed (add now ~h1))] now]]
        ['b' ['b' ~[(uw 20 %allowed (add now ~h1))] now]]
    ==
  %+  expect-eq
    !>  ~['b' 'a']
    !>  (turn (rank-accounts:reins now ~ us) |=(r=account-rank:sur account.r))
::
++  test-rank-accounts-limited-last
  =/  us=(map @t account-usage:sur)
    %-  malt
    :~  ['a' ['a' ~[(uw 10 %rejected (add now ~h1))] now]]
        ['b' ['b' ~[(uw 95 %allowed (add now ~h1))] now]]
    ==
  =/  r  (rank-accounts:reins now ~ us)
  ;:  weld
    (expect-eq !>(~['b' 'a']) !>((turn r |=(r=account-rank:sur account.r))))
    (expect-eq !>(&) !>(limited:(snag 1 r)))
  ==
::
++  test-rank-accounts-expired-reject
  =/  us=(map @t account-usage:sur)
    (malt ~[['a' ['a' ~[(uw 100 %rejected (sub now ~h1))] now]]])
  =/  r  (snag 0 (rank-accounts:reins now ~ us))
  ;:  weld
    (expect-eq !>(|) !>(limited.r))
    (expect-eq !>(0) !>(worst.r))
  ==
::
++  test-rank-accounts-stale-and-no-data
  =/  us=(map @t account-usage:sur)
    %-  malt
    :~  ['old' ['old' ~[(uw 10 %allowed (add now ~d2))] (sub now ~h7)]]
        ['hot' ['hot' ~[(uw 85 %allowed (add now ~h1))] now]]
    ==
  =/  r  (rank-accounts:reins now ~['new'] us)
  ;:  weld
    (expect-eq !>(~['new' 'old' 'hot']) !>((turn r |=(r=account-rank:sur account.r))))
    (expect-eq !>(~['no data']) !>(reasons:(snag 0 r)))
    (expect-eq !>(&) !>(?=(^ (find ~['stale'] reasons:(snag 1 r)))))
  ==
::
++  test-merge-usage-newest-wins
  =/  old=host-report:sur  %*(. *host-report:sur usage (malt ~[['a' ['a' ~ ~2026.1.1]]]))
  =/  new=host-report:sur  %*(. *host-report:sur usage (malt ~[['a' ['a' ~ ~2026.1.5]]]))
  %+  expect-eq
    !>  `~2026.1.5
    !>  (bind (~(get by (merge-usage:reins ~[new old])) 'a') |=(u=account-usage:sur at.u))
::
++  test-en-dispatch-shape
  =/  hr=host-report:sur
    %*  .  (host ~[(proj | 0)] 50 100)
      agents  ~[[~.hermes 'hermes' 'Hermes' '{}']]
      spend   `[120 500 ~]
    ==
  =/  j  (en-dispatch:reins now ~[[~nec hr]])
  ?>  ?=([%o *] j)
  ;:  weld
    (expect-eq !>(&) !>((~(has by p.j) 'projects')))
    (expect-eq !>(&) !>((~(has by p.j) 'accounts')))
    %+  expect-eq
      !>  `[%a ~[(pairs:enjs:format ~[['ship' s+'~nec'] ['todayCents' (numb:enjs:format 120)] ['capCents' (numb:enjs:format 500)] ['remainingCents' ~]])]]
      !>  (~(get by p.j) 'hermes')
  ==
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `scripts/offline-tests.sh desk/tests/lib/reins.hoon`
Expected: FAIL to build with `-find.rank-machines`.

- [ ] **Step 3: Implement the scoring arms**

Append to `desk/lib/reins.hoon` before `+done-token`:

```hoon
::  fleet dispatch: scoring. pure; the agent passes hosts whose harness is up.
::
::  +merge-usage: per account, the newest report across every host
::
++  merge-usage
  |=  hrs=(list host-report:reins)
  ^-  (map @t account-usage:reins)
  %+  roll  (zing (turn hrs |=(hr=host-report:reins ~(val by usage.hr))))
  |=  [u=account-usage:reins out=(map @t account-usage:reins)]
  =/  old  (~(get by out) account.u)
  ?:  ?~(old | (gte at.u.old at.u))  out
  (~(put by out) account.u u)
::  +rank-machines: hosts that have project [name], best first.
::    sort key, in order: clean and not behind; most free memory (percent);
::    lowest load per core; fewest live sessions.
::
++  rank-machines
  |=  [name=@t hosts=(list [=ship hr=host-report:reins])]
  ^-  (list machine-rank:reins)
  =/  cands=(list [k=[c=? f=@ud l=@ud v=@ud] r=machine-rank:reins])
    %+  murn  hosts
    |=  [=ship hr=host-report:reins]
    ^-  (unit [[? @ud @ud @ud] machine-rank:reins])
    =/  ps  (skim projects.hr |=(p=project-info:reins =(name.p name)))
    ?~  ps  ~
    =/  p  i.ps
    =/  clean  &(!dirty.p =(0 behind.p))
    =/  mr  machine.hr
    =/  free=@ud
      ?~  mr  0
      ?:  =(0 mem-total.u.mr)  0
      (div (mul 100 mem-free.u.mr) mem-total.u.mr)
    ::  load1 is x100, so this is percent per core
    =/  lpc=@ud  ?~(mr 1.000.000 (div load1.u.mr (max 1 cores.u.mr)))
    =/  live=@ud  ?~(mr 0 live.u.mr)
    =/  reasons=(list @t)
      %-  zing
      :~  ?:(dirty.p ~['dirty'] ~)
          ?:(=(0 ahead.p) ~ ~[(crip "{(a-co:co ahead.p)} unpushed")])
          ?:(=(0 behind.p) ~ ~[(crip "{(a-co:co behind.p)} behind")])
          ?~  mr  ~['no machine report']
          :~  (crip "mem {(a-co:co free)}% free")
              (crip "load {(a-co:co lpc)}% per core")
          ==
      ==
    `[[clean free lpc live] ship path.p branch.p dirty.p ahead.p behind.p reasons]
  %+  turn
    %+  sort  cands
    |=  [a=[k=[c=? f=@ud l=@ud v=@ud] *] b=[k=[c=? f=@ud l=@ud v=@ud] *]]
    ?.  =(c.k.a c.k.b)  c.k.a
    ?.  =(f.k.a f.k.b)  (gth f.k.a f.k.b)
    ?.  =(l.k.a l.k.b)  (lth l.k.a l.k.b)
    (lth v.k.a v.k.b)
  |=([* r=machine-rank:reins] r)
::  +rank-accounts: accounts best first.
::    windows whose reset has passed are ignored. tiers: fresh under 80% or
::    no data (0), stale over 6h (1), fresh at 80% or more (2), limited (3).
::    within a tier, lowest worst-window utilization first.
::
++  rank-accounts
  |=  [now=@da known=(list @t) usage=(map @t account-usage:reins)]
  ^-  (list account-rank:reins)
  =/  names=(list @t)  ~(tap in (~(gas in ~(key by usage)) known))
  =/  rows=(list [tier=@ud r=account-rank:reins])
    %+  turn  names
    |=  n=@t
    ^-  [@ud account-rank:reins]
    =/  u  (~(get by usage) n)
    ?~  u  [0 n 0 | ~['no data']]
    =/  live  (skim windows.u.u |=(w=usage-window:reins (gth resets.w now)))
    =/  worst=@ud  (roll (turn live |=(w=usage-window:reins util.w)) max)
    =/  rejected  (skim live |=(w=usage-window:reins ?=(%rejected status.w)))
    =/  limited  ?=(^ rejected)
    =/  stale  (gth (sub now (min now at.u.u)) ~h6)
    =/  until=@da  `@da`(roll (turn rejected |=(w=usage-window:reins resets.w)) max)
    =/  reasons=(list @t)
      %-  zing
      :~  ?.(limited ~ ~[(cat 3 'limited until ' (scot %da until))])
          ?.(stale ~ ~['stale'])
          ~[(crip "{(a-co:co worst)}% used")]
      ==
    =/  tier=@ud
      ?:  limited  3
      ?:  stale  1
      ?:((lth worst 80) 0 2)
    [tier n worst limited reasons]
  %+  turn
    %+  sort  rows
    |=  [a=[tier=@ud r=account-rank:reins] b=[tier=@ud r=account-rank:reins]]
    ?.  =(tier.a tier.b)  (lth tier.a tier.b)
    ?.  =(worst.r.a worst.r.b)  (lth worst.r.a worst.r.b)
    (aor account.r.a account.r.b)
  |=([* r=account-rank:reins] r)
::
++  en-machine-rank
  |=  r=machine-rank:reins
  ^-  json
  %-  pairs:enjs:format
  :~  ['ship' s+(scot %p ship.r)]
      ['path' s+path.r]
      ['branch' s+branch.r]
      ['dirty' b+dirty.r]
      ['ahead' (numb:enjs:format ahead.r)]
      ['behind' (numb:enjs:format behind.r)]
      ['reasons' a+(turn reasons.r |=(t=@t s+t))]
  ==
::
++  en-account-rank
  |=  r=account-rank:reins
  ^-  json
  %-  pairs:enjs:format
  :~  ['account' s+account.r]
      ['worst' (numb:enjs:format worst.r)]
      ['limited' b+limited.r]
      ['reasons' a+(turn reasons.r |=(t=@t s+t))]
  ==
::  +en-dispatch: /x/dispatch body. every project, its ranked machines,
::  the ranked accounts, and spend for each host that offers hermes.
::
++  en-dispatch
  |=  [now=@da hosts=(list [=ship hr=host-report:reins])]
  ^-  json
  =/  names=(list @t)
    %-  sort  :_  aor
    %~  tap  in
    %-  silt
    %-  zing
    %+  turn  hosts
    |=([* hr=host-report:reins] (turn projects.hr |=(p=project-info:reins name.p)))
  =/  known=(list @t)
    %-  zing
    %+  turn  hosts
    |=([* hr=host-report:reins] ?~(machine.hr ~ accounts.u.machine.hr))
  =/  usage  (merge-usage (turn hosts |=([* hr=host-report:reins] hr)))
  %-  pairs:enjs:format
  :~  :-  'projects'
      :-  %a
      %+  turn  names
      |=  n=@t
      %-  pairs:enjs:format
      :~  ['name' s+n]
          ['machines' a+(turn (rank-machines n hosts) en-machine-rank)]
      ==
    ::
      ['accounts' a+(turn (rank-accounts now known usage) en-account-rank)]
    ::
      :-  'hermes'
      :-  %a
      %+  murn  hosts
      |=  [=ship hr=host-report:reins]
      ^-  (unit json)
      ?.  (lien agents.hr |=(a=agent-desc:reins =(%hermes id.a)))  ~
      =/  sp  spend.hr
      :-  ~
      %-  pairs:enjs:format
      :~  ['ship' s+(scot %p ship)]
          ['todayCents' ?~(sp ~ (numb:enjs:format today.u.sp))]
          ['capCents' ?~(sp ~ (numb:enjs:format cap.u.sp))]
          :-  'remainingCents'
          ?~(sp ~ ?~(remaining.u.sp ~ (numb:enjs:format u.remaining.u.sp)))
      ==
  ==
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `scripts/offline-tests.sh desk/tests/lib/reins.hoon`
Expected: PASS. If `(roll ... max)` gives a type error, replace it with `(roll list |=([a=@ b=@] (max a b)))`.

- [ ] **Step 5: Commit**

```bash
git add desk/lib/reins.hoon desk/tests/lib/reins.hoon
git commit -m "feat: rank machines and accounts for a project" -m "Pure scoring arms in lib/reins.hoon and the /x/dispatch encoder.
Expired windows are ignored, limited accounts sort last."
```

---

### Task 3: Agent state 3, report feeds and `/x/dispatch`

**Files:**
- Modify: `desk/app/reins.hoon`
- Create: `desk/mar/reins/report.hoon`
- Modify: `desk/sys.kelvin`
- Test: `desk/tests/app/reins.hoon`

**Interfaces:**
- Consumes: Task 1 and Task 2 arms.
- Produces: watch path `/report` (allowed ships) giving `%reins-report` facts of `host-report`; controller wire `[%rep <ship> ~]`; scry `/x/dispatch` (JSON from `+en-dispatch`).

- [ ] **Step 1: Write the failing agent tests**

In `desk/tests/app/reins.hoon`, add a `state-3-replica` beside `state-2-replica` (same fields as state-2 plus two), and helpers and tests before the final `--`:

```hoon
+$  state-3-replica
  $:  %3
      allow=(set ship)
      harness=?(%up %down)
      inventory=(list agent-desc:sur)
      hosted=(map sid:sur session:sur)
      devices=(map ship device:sur)
      mirrored=(map sid:sur session:sur)
      pending=(map @uv [ship=ship sid=(unit sid:sur) deadline=@da])
      task-host=(unit ship)
      tick=(unit @dr)
      tasks=(map task-id:sur task:sur)
      tick-timer=(unit @da)
      own=host-report:sur
      reports=(map ship host-report:sur)
  ==
::  a harness envelope carrying a report event
++  report-env
  |=  [kind=@t body=json]
  ^-  @t
  %-  en:json:html
  %-  pairs:enjs:format
  :~  ['v' [%n '1']]  ['id' s+'r1']  ['kind' s+'event']
      :-  'body'
      (pairs:enjs:format ~[['type' s+'report'] ['kind' s+kind] ['body' body]])
  ==
++  a-project
  ^-  json
  %-  pairs:enjs:format
  :~  ['name' s+'personal/reins']  ['path' s+'/p/reins']  ['branch' s+'master']
      ['dirty' b+|]  ['ahead' (numb:enjs:format 0)]  ['behind' (numb:enjs:format 0)]
  ==
++  a-host-report
  ^-  host-report:sur
  %*  .  *host-report:sur
    projects  ~[['personal/reins' '/p/reins' 'master' | 0 0]]
    at        ~2026.1.1
  ==
::  the dispatch scry's project names
++  dispatch-names
  |=  res=(unit (unit cage))
  ^-  (list @t)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  =/  ps  (~(got by p.j) 'projects')
  ?>  ?=([%a *] ps)
  %+  turn  p.ps
  |=  p=json
  ?>  ?=([%o *] p)
  =/  n  (~(got by p.p) 'name')
  ?>(?=([%s *] n) p.n)
::  a harness report updates own state and facts /report
++  test-harness-report-facts-and-stores
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (report-env 'projects' [%a ~[a-project]])])
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=(c=card ?=([%give %fact [[%report ~] ~] %reins-report *] c))
  ;<  sav=vase  bind:m  get-save
  =/  st  !<(state-3-replica sav)
  (ex-equal !>(1) !>((lent projects.own.st)))
::  an allowed ship watching /report gets the current report at once
++  test-report-watch-replays
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-watch /report))
  (ex-equal !>(&) !>(?=([[%give %fact ~ %reins-report *] ~] caz)))
::  a known device's report fact lands in /x/dispatch
++  test-report-fact-reaches-dispatch
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-agent /inv/~nec [~nec %reins] %fact %reins-inventory !>(`inventory-update:sur`[%up ~]))
  ;<  *  bind:m
    (do-agent /rep/~nec [~nec %reins] %fact %reins-report !>(a-host-report))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/dispatch)
  (ex-equal !>(~['personal/reins']) !>((dispatch-names res)))
::  a fact from a ship we no longer watch is dropped
++  test-report-fact-unknown-device-ignored
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *          bind:m  (do-init %reins reins-agent)
  ;<  *          bind:m
    (do-agent /rep/~nec [~nec %reins] %fact %reins-report !>(a-host-report))
  ;<  sav=vase   bind:m  get-save
  (ex-equal !>(~) !>(reports:!<(state-3-replica sav)))
::  watch-device subscribes to the device's /report too
++  test-watch-device-watches-report
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      |=(c=card ?=([%pass [%rep %~nec ~] %agent [%~nec %reins] %watch [%report ~]] c))
::  upgrading from state 2 re-watches /report on every known device
++  test-load-2-watches-reports
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  =/  old  (state-with %up)
  =.  devices.old  (malt ~[[~nec [& %up]]])
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>(old))
  %+  ex-equal  !>(&)
  !>  (lien caz |=(c=card ?=([%pass [%rep %~nec ~] %agent * %watch [%report ~]] c)))
```

`[%rep %~nec ~]` in a `?=` pattern: the wire holds the cord `'~nec'`, which is the atom `%~nec`. If the pattern does not compile, compare with `=([%rep '~nec' ~] -.+.c)` style checks instead.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `scripts/offline-tests.sh desk/tests/app/reins.hoon`
Expected: FAIL (build error on `state-3-replica` vs the agent's state, or the new tests fail).

- [ ] **Step 3: Add the mark `desk/mar/reins/report.hoon`**

```hoon
/-  reins
|_  rep=host-report:reins
++  grab
  |%
  ++  noun  host-report:reins
  --
++  grow
  |%
  ++  noun  rep
  --
++  grad  %noun
--
```

- [ ] **Step 4: Add state 3 to `desk/app/reins.hoon`**

1. `+$  versioned-state  $%(state-0 state-1 state-2 state-3)`.
2. After `+$  state-2`, add:

```hoon
::  state-3 adds fleet dispatch: own is what this ship's harness has
::  reported; reports is the latest from each watched device.
+$  state-3
  $:  %3
      allow=(set ship)
      harness=?(%up %down)
      inventory=(list agent-desc:reins)
      hosted=(map sid:reins session:reins)
      devices=(map ship device:reins)
      mirrored=(map sid:reins session:reins)
      pending=(map @uv [=ship sid=(unit sid:reins) deadline=@da])
      task-host=(unit ship)
      tick=(unit @dr)
      tasks=(map task-id:reins task:reins)
      tick-timer=(unit @da)
      own=host-report:reins
      reports=(map ship host-report:reins)
  ==
```

3. `=|  state-3` instead of `=|  state-2`.
4. In `+on-load`, convert every old state to `%3`. Replace the `=.  state  ?-  -.u.old ... ==` block with:

```hoon
  =.  state
    ?-    -.u.old
        %3  u.old
        %2
      :*  %3
          allow.u.old  harness.u.old  inventory.u.old  hosted.u.old
          devices.u.old  mirrored.u.old  pending.u.old
          task-host.u.old  tick.u.old  tasks.u.old  tick-timer.u.old
          *host-report:reins  ~
      ==
    ::
        %1
      :*  %3
          allow.u.old  harness.u.old  inventory.u.old  hosted.u.old
          devices.u.old  mirrored.u.old  pending.u.old
          task-host.u.old  tick.u.old  tasks.u.old
          ~  *host-report:reins  ~
      ==
    ::
        %0
      :*  %3
          allow.u.old  harness.u.old  inventory.u.old  hosted.u.old
          devices.u.old  mirrored.u.old  pending.u.old
          ~  ~  ~  ~  *host-report:reins  ~
      ==
    ==
  ::  older states never watched /report: subscribe on every known device
  =/  rewatch=(list card)
    ?:  ?=(%3 -.u.old)  ~
    (turn ~(tap in ~(key by devices)) watch-report:hc)
```

and change the last line of `+on-load` to `[:(weld spin rewatch tcards) this]`.

5. In `+on-watch`, add:

```hoon
      [%report ~]
    ?>  (allowed:hc src.bowl)
    :_  this
    [%give %fact ~ %reins-report !>(own-report:hc)]~
```

6. In `+on-peek`, add:

```hoon
      [%x %dispatch ~]
    =/  remote=(list [ship host-report:reins])
      %+  murn  ~(tap by reports)
      |=  [s=ship hr=host-report:reins]
      =/  d  (~(get by devices) s)
      ?.  ?&(?=(^ d) online.u.d ?=(%up harness.u.d))  ~
      `[s hr]
    =/  hosts  ?.(?=(%up harness) remote [[our.bowl own-report:hc] remote])
    ``json+!>((en-dispatch:lib now.bowl hosts))
```

7. In `+on-agent`, add a wire after `[%inv @ ~]`:

```hoon
      [%rep @ ~]
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?+    -.sign  `this
        %fact
      ?.  =(%reins-report p.cage.sign)  `this
      ?.  (~(has by devices) u.who)  `this  ::  in-flight fact after disallow
      `this(reports (~(put by reports) u.who !<(host-report:reins q.cage.sign)))
    ::
        %kick
      ?.  (~(has by devices) u.who)  `this
      [[(watch-report:hc u.who)]~ this]
    ::
        %watch-ack
      ?~  p.sign  `this
      ((slog leaf+"reins: {(scow %p u.who)} has no /report (old desk?)" ~) `this)
    ==
```

8. In the helper core, add:

```hoon
::  +own-report: this ship's report, with its current agent list
::
++  own-report
  ^-  host-report:reins
  own(agents inventory)
::  +watch-report: subscribe to a device's /report
::
++  watch-report
  |=  who=ship
  ^-  card
  [%pass [%rep (scot %p who) ~] %agent [who %reins] %watch /report]
```

9. In `+handle-harness`, add a branch to the `?-  -.u.hev`:

```hoon
      %report
    =.  own  (apply-report:lib own report.u.hev now.bowl)
    :_  state
    [%give %fact ~[/report] %reins-report !>(own-report)]~
```

10. In `+handle-admin` `%watch-device`, add `(watch-report ship.act)` to the card list. In `%disallow`, add the leave card `[%pass [%rep (scot %p ship.act) ~] %agent [ship.act %reins] %leave ~]` next to the `/inv` leave, and `reports  (~(del by reports) ship.act)` in the state update.

- [ ] **Step 5: Fix the kelvin**

`desk/sys.kelvin` becomes:

```
[%zuse 409]
[%zuse 408]
```

Then delete the kelvin patch in `scripts/fleet-deploy.sh` (the lines that append the ship's kelvin to the copied `sys.kelvin`), and the TESTING.md paragraph that explains it.

- [ ] **Step 6: Run both Hoon suites**

Run: `scripts/offline-tests.sh`
Expected: PASS, every old test and the 6 new agent tests.

- [ ] **Step 7: Run on the fleet ship**

```bash
F=~/software/personal/hoon-development/fleet/fleet
$F up reins
scripts/hoon-test-kit/hoon-test.sh ~/fleet/piers/fus
scripts/fleet-deploy.sh ~/fleet/piers/fus
scripts/fleet-deploy.sh ~/fleet/piers/dux
```
Expected: all tests pass on the ship, both deploys commit cleanly and the lick socket comes back. Then `$F snap reins compiled`.

- [ ] **Step 8: Commit**

```bash
git add desk scripts/fleet-deploy.sh TESTING.md
git commit -m "feat: report feeds between ships and the dispatch scry" -m "State 3 keeps this ship's reports and each device's. Devices are
watched on /report, and /x/dispatch serves the ranked choices. The
desk now lists kelvin 408."
```

---

### Task 4: Harness config, machine and project reports

**Files:**
- Create: `harness/src/config.ts`, `harness/src/reports.ts`, `harness/src/reporter.ts`
- Modify: `harness/src/envelope.ts` (add the `report` event), `harness/src/harness.ts`, `harness/src/index.ts`
- Test: `harness/test/config.test.ts`, `harness/test/reports.test.ts`, `harness/test/reporter.test.ts`

**Interfaces:**
- Produces:
  - `config.ts`: `interface Account { id: string; configDir: string }`, `interface Config { pier?: string; accounts: Account[]; projectRoots: string[]; fleet: { bin: string; sets: Record<string,string> } | null; hermes: { enabled: boolean; bin: string; dailyCapUsd: number; openrouterKey: string } }`, `loadConfig(path?: string): Config`, `expandHome(p: string): string`.
  - `reports.ts`: `interface MachineReport { cores; load1; memTotalMb; memFreeMb; diskFreeMb; liveSessions: number; accounts: string[] }`, `machineReport(accounts: string[], live: number, read?: (p: string) => string): MachineReport`, `interface ProjectInfo { name; path; branch: string; dirty: boolean; ahead; behind: number }`, `scanProjects(roots: string[]): ProjectInfo[]`, `parseGitStatus(out: string): { branch: string; dirty: boolean; ahead: number; behind: number }`.
  - `reporter.ts`: `interface UsageWindow { window: string; utilization: number; resetsAt: number; status: string }`, `class Reporter { constructor(send: (kind: string, body: unknown) => void, cfg: Config, live: () => number, opts?: { machineMs?: number; projectsMs?: number }); start(): void; stop(): void; sendAll(): void; sendProjects(): void; recordUsage(account: string, info: RateLimitInfo): void; setSpend(body: unknown | null): void }` where `RateLimitInfo = { status: string; resetsAt?: number; rateLimitType?: string; utilization?: number }`.
  - `envelope.ts` `HarnessEvent` gains `| { type: 'report'; kind: 'machine' | 'projects' | 'usage' | 'spend'; body: unknown }`.
  - Session event `'usage'` (`{ account: string; info: RateLimitInfo }`), documented in `driver.ts`.

- [ ] **Step 1: Write the failing tests**

`harness/test/config.test.ts`:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import { join } from 'node:path';
import { loadConfig } from '../src/config.js';

test('missing file gives defaults with one account at ~/.claude', () => {
  const cfg = loadConfig(join(tmpdir(), 'nope-reins.json'));
  assert.deepEqual(cfg.accounts, [{ id: 'default', configDir: join(homedir(), '.claude') }]);
  assert.equal(cfg.hermes.enabled, false);
  assert.equal(cfg.fleet, null);
});

test('reads accounts, roots, fleet and hermes, expanding ~', () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-cfg-'));
  const p = join(dir, 'harness.json');
  writeFileSync(p, JSON.stringify({
    accounts: [{ id: 'work', configDir: '~/.claude-work' }],
    projectRoots: ['~/software/personal'],
    fleet: { bin: '~/f/fleet', sets: { 'personal/reins': 'reins' } },
    hermes: { enabled: true, dailyCapUsd: 5, openrouterKey: '' },
  }));
  const cfg = loadConfig(p);
  assert.equal(cfg.accounts[0].configDir, join(homedir(), '.claude-work'));
  assert.equal(cfg.projectRoots[0], join(homedir(), 'software/personal'));
  assert.equal(cfg.fleet?.bin, join(homedir(), 'f/fleet'));
  assert.equal(cfg.hermes.bin, 'hermes');
  assert.equal(cfg.hermes.dailyCapUsd, 5);
});
```

`harness/test/reports.test.ts`:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { machineReport, parseGitStatus, scanProjects } from '../src/reports.js';

test('machineReport reads MemAvailable and scales load', () => {
  const meminfo = 'MemTotal: 32000000 kB\nMemFree: 1000 kB\nMemAvailable: 16000000 kB\n';
  const r = machineReport(['work'], 2, () => meminfo);
  assert.equal(r.memTotalMb, 31250);
  assert.equal(r.memFreeMb, 15625);
  assert.ok(Number.isInteger(r.load1) && r.load1 >= 0);
  assert.equal(r.liveSessions, 2);
  assert.deepEqual(r.accounts, ['work']);
});

test('parseGitStatus: branch, ahead/behind, dirty', () => {
  const out = '# branch.oid abc\n# branch.head main\n# branch.upstream origin/main\n# branch.ab +3 -2\n1 .M N... 100644 100644 100644 a b file.ts\n';
  assert.deepEqual(parseGitStatus(out), { branch: 'main', dirty: true, ahead: 3, behind: 2 });
  assert.deepEqual(parseGitStatus('# branch.head dev\n'), { branch: 'dev', dirty: false, ahead: 0, behind: 0 });
});

function gitInit(dir: string) {
  mkdirSync(dir, { recursive: true });
  execFileSync('git', ['init', '-q', '-b', 'main', dir]);
}

test('names projects by root basename', () => {
  const base = mkdtempSync(join(tmpdir(), 'reins-roots-'));
  gitInit(join(base, 'personal', 'x'));
  gitInit(join(base, 'groundwire', 'x'));
  gitInit(join(base, 'groundwire', 'nest', 'deep'));
  writeFileSync(join(base, 'personal', 'x', 'f'), 'dirty');
  const ps = scanProjects([join(base, 'personal'), join(base, 'groundwire'), join(base, 'missing')]);
  const names = ps.map(p => p.name).sort();
  assert.deepEqual(names, ['groundwire/nest/deep', 'groundwire/x', 'personal/x']);
  assert.equal(ps.find(p => p.name === 'personal/x')!.dirty, true);
});
```

`harness/test/reporter.test.ts`:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { Reporter } from '../src/reporter.js';
import { loadConfig } from '../src/config.js';

const cfg = { ...loadConfig('/nonexistent'), projectRoots: [] };

test('sendAll sends machine and projects; usage merges per window', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.sendAll();
  assert.deepEqual(sent.map(s => s[0]), ['machine', 'projects']);
  r.recordUsage('work', { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.4, resetsAt: 100 });
  r.recordUsage('work', { status: 'allowed_warning', rateLimitType: 'seven_day', utilization: 0.8, resetsAt: 200 });
  const last = sent.at(-1)!;
  assert.equal(last[0], 'usage');
  assert.equal(last[1].account, 'work');
  assert.deepEqual(last[1].windows.map((w: any) => [w.window, w.utilization]), [['five_hour', 40], ['seven_day', 80]]);
  sent.length = 0;
  r.sendAll();
  assert.ok(sent.some(s => s[0] === 'usage' && s[1].account === 'work'));
});

test('usage without a window type is ignored', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsage('work', { status: 'allowed' });
  assert.equal(sent.length, 0);
});
```

The SDK's `utilization` is a fraction (0 to 1) in `SDKRateLimitInfo`. The reporter turns it into a percent. If a live check in Task 11 shows the SDK sends percent, change `toPercent` in `reporter.ts` and this test together.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd harness && npm test`
Expected: FAIL with `Cannot find module '../src/config.js'`.

- [ ] **Step 3: Implement `harness/src/config.ts`**

```ts
// Harness config: ~/.config/reins/harness.json (mode 600). Missing file or
// fields fall back to defaults; env vars in index.ts still win over it.
import { readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

export interface Account { id: string; configDir: string }
export interface Config {
  pier?: string;
  accounts: Account[];
  projectRoots: string[];
  fleet: { bin: string; sets: Record<string, string> } | null;
  hermes: { enabled: boolean; bin: string; dailyCapUsd: number; openrouterKey: string };
}

export const DEFAULT_PATH = join(homedir(), '.config', 'reins', 'harness.json');

export function expandHome(p: string): string {
  return p === '~' ? homedir() : p.startsWith('~/') ? join(homedir(), p.slice(2)) : p;
}

export function loadConfig(path: string = DEFAULT_PATH): Config {
  let raw: any = {};
  try { raw = JSON.parse(readFileSync(path, 'utf8')); } catch { /* defaults */ }
  const accounts: Account[] = Array.isArray(raw.accounts) && raw.accounts.length
    ? raw.accounts.filter((a: any) => typeof a?.id === 'string' && typeof a?.configDir === 'string')
        .map((a: any) => ({ id: a.id, configDir: expandHome(a.configDir) }))
    : [{ id: 'default', configDir: join(homedir(), '.claude') }];
  const h = raw.hermes ?? {};
  return {
    pier: typeof raw.pier === 'string' ? expandHome(raw.pier) : undefined,
    accounts,
    projectRoots: Array.isArray(raw.projectRoots) ? raw.projectRoots.map(expandHome) : [],
    fleet: raw.fleet && typeof raw.fleet.bin === 'string'
      ? { bin: expandHome(raw.fleet.bin), sets: raw.fleet.sets ?? {} } : null,
    hermes: {
      enabled: h.enabled === true,
      bin: typeof h.bin === 'string' ? expandHome(h.bin) : 'hermes',
      dailyCapUsd: typeof h.dailyCapUsd === 'number' ? h.dailyCapUsd : 5,
      openrouterKey: typeof h.openrouterKey === 'string' ? h.openrouterKey : '',
    },
  };
}
```

- [ ] **Step 4: Implement `harness/src/reports.ts`**

```ts
// Report builders: what this machine has free, and which git projects it holds.
import { cpus, loadavg, totalmem, freemem, homedir } from 'node:os';
import { readFileSync, readdirSync, statfsSync, existsSync } from 'node:fs';
import { basename, join, relative } from 'node:path';
import { execFileSync } from 'node:child_process';

export interface MachineReport {
  cores: number; load1: number; memTotalMb: number; memFreeMb: number;
  diskFreeMb: number; liveSessions: number; accounts: string[];
}
export interface ProjectInfo {
  name: string; path: string; branch: string; dirty: boolean; ahead: number; behind: number;
}

function meminfoKb(text: string, key: string): number | null {
  const m = text.match(new RegExp(`^${key}:\\s+(\\d+) kB`, 'm'));
  return m ? Number(m[1]) : null;
}

export function machineReport(accounts: string[], live: number,
                              read: (p: string) => string = p => readFileSync(p, 'utf8')): MachineReport {
  let total = Math.floor(totalmem() / 1024), avail = Math.floor(freemem() / 1024);
  try {
    const mi = read('/proc/meminfo');
    total = meminfoKb(mi, 'MemTotal') ?? total;
    avail = meminfoKb(mi, 'MemAvailable') ?? avail;
  } catch { /* not linux: os values */ }
  let diskFreeMb = 0;
  try { const s = statfsSync(homedir()); diskFreeMb = Math.floor(s.bavail * s.bsize / 1048576); } catch { /* 0 */ }
  return {
    cores: cpus().length,
    load1: Math.round(loadavg()[0] * 100),
    memTotalMb: Math.floor(total / 1024),
    memFreeMb: Math.floor(avail / 1024),
    diskFreeMb,
    liveSessions: live,
    accounts,
  };
}

export function parseGitStatus(out: string) {
  let branch = '', ahead = 0, behind = 0, dirty = false;
  for (const line of out.split('\n')) {
    if (line.startsWith('# branch.head ')) branch = line.slice(14);
    else if (line.startsWith('# branch.ab ')) {
      const m = line.match(/\+(\d+) -(\d+)/);
      if (m) { ahead = Number(m[1]); behind = Number(m[2]); }
    } else if (line && !line.startsWith('#')) dirty = true;
  }
  return { branch, dirty, ahead, behind };
}

// ponytail: walks at most 3 levels and stops at the first .git; nested repos
// inside a repo are not reported.
function findRepos(dir: string, depth: number, out: string[]): void {
  if (existsSync(join(dir, '.git'))) { out.push(dir); return; }
  if (depth === 0) return;
  let ents;
  try { ents = readdirSync(dir, { withFileTypes: true }); } catch { return; }
  for (const e of ents) {
    if (e.isDirectory() && !e.name.startsWith('.') && e.name !== 'node_modules')
      findRepos(join(dir, e.name), depth - 1, out);
  }
}

export function scanProjects(roots: string[]): ProjectInfo[] {
  const out: ProjectInfo[] = [];
  for (const root of roots) {
    if (!existsSync(root)) continue;
    const repos: string[] = [];
    findRepos(root, 3, repos);
    for (const path of repos) {
      let st = { branch: '', dirty: false, ahead: 0, behind: 0 };
      try {
        st = parseGitStatus(execFileSync('git', ['-C', path, 'status', '--porcelain=v2', '--branch'],
          { encoding: 'utf8', timeout: 10_000 }));
      } catch { /* report the repo with blank status */ }
      out.push({ name: `${basename(root)}/${relative(root, path)}`, path, ...st });
    }
  }
  return out;
}
```

- [ ] **Step 5: Implement `harness/src/reporter.ts`**

```ts
// Sends report events: machine every 60 s, projects every 5 min, usage as
// sessions see rate-limit events, spend when the spend tracker says so.
import type { Config } from './config.js';
import { machineReport, scanProjects } from './reports.js';

export interface RateLimitInfo { status: string; resetsAt?: number; rateLimitType?: string; utilization?: number }
export interface UsageWindow { window: string; utilization: number; resetsAt: number; status: string }

const toPercent = (u: number) => Math.max(0, Math.min(100, Math.round(u * 100)));

export class Reporter {
  private usage = new Map<string, Map<string, UsageWindow>>();
  private at = new Map<string, number>();
  private spend: unknown | null = null;
  private timers: NodeJS.Timeout[] = [];

  constructor(private send: (kind: string, body: unknown) => void, private cfg: Config,
              private live: () => number,
              private opts: { machineMs?: number; projectsMs?: number } = {}) {}

  start(): void {
    this.timers.push(setInterval(() => this.sendMachine(), this.opts.machineMs ?? 60_000));
    this.timers.push(setInterval(() => this.sendProjects(), this.opts.projectsMs ?? 300_000));
    for (const t of this.timers) t.unref();
  }
  stop(): void { for (const t of this.timers) clearInterval(t); this.timers = []; }

  sendMachine(): void {
    this.send('machine', machineReport(this.cfg.accounts.map(a => a.id), this.live()));
  }
  sendProjects(): void { this.send('projects', scanProjects(this.cfg.projectRoots)); }

  sendAll(): void {
    this.sendMachine();
    this.sendProjects();
    for (const account of this.usage.keys()) this.sendUsage(account);
    if (this.spend) this.send('spend', this.spend);
  }

  recordUsage(account: string, info: RateLimitInfo): void {
    if (!info.rateLimitType || info.rateLimitType === 'overage') return;
    const ws = this.usage.get(account) ?? new Map<string, UsageWindow>();
    ws.set(info.rateLimitType, {
      window: info.rateLimitType,
      utilization: toPercent(info.utilization ?? 0),
      resetsAt: Math.floor(info.resetsAt ?? 0),
      status: info.status,
    });
    this.usage.set(account, ws);
    this.at.set(account, Math.floor(Date.now() / 1000));
    this.sendUsage(account);
  }

  setSpend(body: unknown | null): void { this.spend = body; if (body) this.send('spend', body); }

  private sendUsage(account: string): void {
    this.send('usage', { account, at: this.at.get(account) ?? 0,
                         windows: [...(this.usage.get(account)?.values() ?? [])] });
  }
}
```

- [ ] **Step 6: Wire it into the harness**

`harness/src/envelope.ts`, add to `HarnessEvent`:

```ts
  | { type: 'report'; kind: 'machine' | 'projects' | 'usage' | 'spend'; body: unknown }
```

`harness/src/driver.ts`, add to the event comment block:

```ts
//   'usage'              ({ account, info })           a rate-limit event (RateLimitInfo)
```

`harness/src/harness.ts`:
- Import `Reporter` and `Config`. Add an optional `cfg?: Config` to the constructor's `opts`, and build `this.reporter = new Reporter((kind, body) => this.client.sendEvent({ type: 'report', kind: kind as any, body }), opts.cfg ?? loadConfig('/nonexistent'), () => this.sessions.size)` in the constructor.
- In `start()`, call `this.reporter.start()` before `await this.client.start()`.
- At the end of `sendHello()`, call `this.reporter.sendAll()`.
- In `attach()`, add `session.events.on('usage', ({ account, info }) => this.reporter.recordUsage(account, info));`, and in the terminal-status branch call `this.reporter.sendProjects()` after deleting the session.
- In `stop()`, call `this.reporter.stop()`.
- Expose `readonly reporter: Reporter` (public) so Task 7 can call `setSpend`.

`harness/src/index.ts`: load `const cfg = loadConfig()`, let `REINS_PIER` fall back to `cfg.pier`, and pass `{ cfg }` to `new Harness(...)`.

Add one assertion to the first test in `harness/test/harness.test.ts`:

```ts
  assert.ok(events(ship).some(e => e.type === 'report' && e.kind === 'machine'));
```

- [ ] **Step 7: Run the tests and typecheck**

Run: `cd harness && npm test && npm run typecheck`
Expected: PASS, no type errors.

- [ ] **Step 8: Commit**

```bash
git add harness
git commit -m "feat: harness config and machine, project, usage reports" -m "The harness reads ~/.config/reins/harness.json, reports free
resources and git projects on a timer, and forwards rate-limit
events as per-account usage."
```

---

### Task 5: Claude driver accounts, usage, session id and resume

**Files:**
- Modify: `harness/src/drivers/claude-code.ts`, `harness/src/drivers/echo.ts`, `harness/src/index.ts`
- Test: `harness/test/claude-code.test.ts`, `harness/test/echo-driver.test.ts`

**Interfaces:**
- Consumes: `Account` from Task 4, session event `'usage'`.
- Produces: `new ClaudeCodeDriver(accounts: Account[], queryFn = query)`. Session opts read: `account`, `model`, `resume`, `preamble` (text prepended to the first turn), `env` (object merged into the process env). Output block `{"claudeSession": "<id>"}` emitted once.

- [ ] **Step 1: Write the failing test** `harness/test/claude-code.test.ts`

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';

const sid = { controller: '~zod', key: '0v1' };
const accounts = [{ id: 'personal', configDir: '/c/p' }, { id: 'work', configDir: '/c/w' }];

function fakeQuery(seen: any[]) {
  return ({ prompt, options }: any) => {
    seen.push(options);
    return (async function* () {
      yield { type: 'system', subtype: 'init', session_id: 'sess-123' };
      yield { type: 'rate_limit_event', rate_limit_info: { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.3, resetsAt: 9 } };
      for await (const m of prompt) {
        yield { type: 'assistant', message: { content: [{ type: 'text', text: `got ${m.message.content[0].text}` }] } };
        return;
      }
    })();
  };
}

function collect(s: any) {
  const ev: any[] = [];
  for (const k of ['output', 'status', 'usage']) s.events.on(k, (e: any) => ev.push([k, e]));
  return ev;
}

test('account picks CLAUDE_CONFIG_DIR; usage and session id are emitted', async () => {
  const seen: any[] = [];
  const d = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any);
  const s = d.start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'work', preamble: 'PRE' }));
  const ev = collect(s);
  s.send('hi');
  await sleep(50);
  assert.equal(seen[0].env.CLAUDE_CONFIG_DIR, '/c/w');
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content === JSON.stringify({ claudeSession: 'sess-123' })));
  assert.ok(ev.some(([k, e]) => k === 'usage' && e.account === 'work' && e.info.rateLimitType === 'five_hour'));
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('got PRE\\n\\nhi')));
});

test('no account means the first; resume is passed through', async () => {
  const seen: any[] = [];
  const d = new ClaudeCodeDriver(accounts, fakeQuery(seen) as any);
  d.start(sid, 'claude-code', '/tmp', JSON.stringify({ resume: 'sess-9' }));
  await sleep(20);
  assert.equal(seen[0].env.CLAUDE_CONFIG_DIR, '/c/p');
  assert.equal(seen[0].resume, 'sess-9');
});

test('unknown account fails the session', async () => {
  const d = new ClaudeCodeDriver(accounts, fakeQuery([]) as any);
  const s = d.start(sid, 'claude-code', '/tmp', JSON.stringify({ account: 'nope' }));
  const ev = collect(s);
  await sleep(20);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.status === 'failed' && e.detail.includes('nope')));
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `cd harness && npm test`
Expected: FAIL. The constructor takes no accounts, so `seen[0]` is undefined and the real SDK is never called.

- [ ] **Step 3: Implement the driver changes**

In `harness/src/drivers/claude-code.ts`:

```ts
import type { Account } from '../config.js';

type QueryFn = typeof query;
```

Change `ClaudeCodeSession`'s constructor to `constructor(cwd: string, opts: string, private accounts: Account[], private queryFn: QueryFn)`. Add `private preamble = ''` and `private firstSent = false`. In `run()`, before `query`:

```ts
    const accountId = typeof opts.account === 'string' ? opts.account : this.accounts[0]?.id;
    const account = this.accounts.find(a => a.id === accountId);
    if (!account) {
      this.events.emit('status', { status: 'failed', detail: `unknown account ${accountId}` });
      return;
    }
    this.preamble = typeof opts.preamble === 'string' ? opts.preamble : '';
    const extraEnv = (opts.env && typeof opts.env === 'object') ? opts.env as Record<string, string> : {};
```

Call `this.queryFn({ ... })` instead of `query`, adding to `options`:

```ts
          env: { ...process.env, ...extraEnv, CLAUDE_CONFIG_DIR: account.configDir },
          ...(typeof opts.resume === 'string' ? { resume: opts.resume } : {}),
```

In the `for await` loop, add before the `assistant` branch:

```ts
        if (message.type === 'system' && (message as any).subtype === 'init') {
          this.events.emit('output', { content: JSON.stringify({ claudeSession: (message as any).session_id }) });
          continue;
        }
        if (message.type === 'rate_limit_event') {
          this.events.emit('usage', { account: account.id, info: (message as any).rate_limit_info });
          continue;
        }
```

The early `return` on an unknown account sits inside the `try`. The `finally` still clears pending permissions, and the status is already `failed`.

In `send(text)`, prepend the preamble once:

```ts
    const body = !this.firstSent && this.preamble ? `${this.preamble}\n\n${text}` : text;
    this.firstSent = true;
```

and push `body` instead of `text`.

`ClaudeCodeDriver`:

```ts
export class ClaudeCodeDriver implements Driver {
  readonly type = 'claude-code';
  constructor(private accounts: Account[], private queryFn: QueryFn = query) {}
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: 'claude-code', type: 'claude-code', name: 'Claude Code',
      meta: JSON.stringify({ accounts: this.accounts.map(a => a.id) }) }]);
  }
  start(_sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    return new ClaudeCodeSession(cwd, opts, this.accounts, this.queryFn);
  }
}
```

In `index.ts`: `drivers.push(new ClaudeCodeDriver(cfg.accounts))`.

- [ ] **Step 4: Add fake usage to the echo driver**

In `harness/src/drivers/echo.ts`, give `EchoSession` a constructor parameter `opts: string`. Inside the existing `queueMicrotask` in the constructor, after the `running` status:

```ts
      if (process.env.REINS_ECHO_USAGE === '1') {
        let account = 'echo';
        try { const o = JSON.parse(opts); if (typeof o.account === 'string') account = o.account; } catch { /* echo */ }
        this.events.emit('usage', { account,
          info: { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.25,
                  resetsAt: Math.floor(Date.now() / 1000) + 3600 } });
      }
```

and pass `opts` from `EchoDriver.start`. Add to `harness/test/echo-driver.test.ts`:

```ts
test('REINS_ECHO_USAGE=1 emits a fixed usage event for opts.account', async () => {
  process.env.REINS_ECHO_USAGE = '1';
  try {
    const s = new EchoDriver().start({ controller: '~zod', key: '0v1' }, 'echo', '/tmp', '{"account":"work"}');
    const got: any[] = [];
    s.events.on('usage', e => got.push(e));
    await new Promise(r => setTimeout(r, 10));
    assert.equal(got[0].account, 'work');
    assert.equal(got[0].info.utilization, 0.25);
  } finally { delete process.env.REINS_ECHO_USAGE; }
});
```

(Match that file's existing imports. Add `import { EchoDriver } from '../src/drivers/echo.js'` if it is not there.)

- [ ] **Step 5: Run the tests and typecheck**

Run: `cd harness && npm test && npm run typecheck`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add harness
git commit -m "feat: per-session Claude account, usage and resume" -m "opts.account picks the account's config dir, rate-limit events
become usage reports, and the Claude session id is logged so a
session can be resumed."
```

---

### Task 6: Fleet set claims per session

**Files:**
- Create: `harness/src/fleet.ts`, `harness/src/deferred.ts`
- Modify: `harness/src/harness.ts`
- Test: `harness/test/fleet.test.ts`, `harness/test/deferred.test.ts`

**Interfaces:**
- Consumes: `Config.fleet` from Task 4. Driver opts `preamble` and `env` from Task 5.
- Produces:
  - `deferred.ts`: `class DeferredSession implements DriverSession { constructor(ready: Promise<() => DriverSession>) }`. When `ready` resolves it calls the factory and attaches to the real session in the same tick, so the driver's microtask-deferred first events are not lost. It buffers `send` and `answerPermission` until then, forwards `kill`, and re-emits every event. If `ready` rejects, it emits `status failed` with the error.
  - `fleet.ts`: `interface FleetSet { set: string; ships: Array<{ ship: string; port: number }> }`, `class Fleet { constructor(bin: string, sets: Record<string,string>, home?: string); setFor(project: string): string | null; describe(set: string): FleetSet; prepare(set: string, who: string): Promise<{ note: string; ok: boolean }>; release(set: string): Promise<void>; releaseStale(): Promise<string[]> }`.

`prepare` runs `fleet --as <who> claim <set> <who>` and then `fleet --as <who> reset <set> compiled`, falling back to `reset <set>` when there's no `compiled` snapshot. If the claim fails because someone else holds the set, it resolves `{ ok: false, note: 'fleet set <set> is busy: <stderr>' }` and resets nothing. `who` is `reins-<key>` with the `0v` prefix and dots removed.

- [ ] **Step 1: Write the failing tests**

`harness/test/deferred.test.ts`:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { DeferredSession } from '../src/deferred.js';

function fake() {
  const calls: string[] = [];
  return { calls, s: { events: new EventEmitter(), send: (t: string) => calls.push(`send ${t}`),
    answerPermission: (r: string, v: string) => calls.push(`perm ${r} ${v}`), kill: () => calls.push('kill') } };
}

test('buffers calls until ready, then replays in order and forwards events', async () => {
  const f = fake();
  let resolve!: (s: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  const out: any[] = [];
  d.events.on('output', e => out.push(e));
  d.send('a'); d.answerPermission('p1', 'allow');
  assert.deepEqual(f.calls, []);
  resolve(() => { queueMicrotask(() => f.s.events.emit('output', { content: 'first' })); return f.s; });
  await new Promise(r => setImmediate(r));
  assert.deepEqual(f.calls, ['send a', 'perm p1 allow']);
  f.s.events.emit('output', { content: 'x' });
  assert.deepEqual(out, [{ content: 'first' }, { content: 'x' }]);
});

test('a rejected start becomes a failed status', async () => {
  const d = new DeferredSession(Promise.reject(new Error('boom')));
  const st: any[] = [];
  d.events.on('status', e => st.push(e));
  await new Promise(r => setImmediate(r));
  assert.equal(st[0].status, 'failed');
  assert.match(st[0].detail, /boom/);
});

test('kill before ready kills on arrival', async () => {
  const f = fake();
  let resolve!: (s: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  d.kill();
  resolve(() => f.s);
  await new Promise(r => setImmediate(r));
  assert.deepEqual(f.calls, ['kill']);
});
```

`harness/test/fleet.test.ts` uses a stub `fleet` script that logs its arguments and keeps claims in a temp dir:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync, readFileSync, mkdirSync, chmodSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Fleet } from '../src/fleet.js';

function stub(opts: { busy?: boolean; noCompiled?: boolean } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'reins-fleet-'));
  const home = join(dir, 'home'); mkdirSync(join(home, 'claims'), { recursive: true });
  writeFileSync(join(dir, 'sets.conf'), '# set kernel port ships\nreins  stock  8131  fus dux\n');
  const log = join(dir, 'log');
  const bin = join(dir, 'fleet');
  writeFileSync(bin, `#!/bin/bash
echo "$*" >> ${log}
[[ $1 == --as ]] && shift 2
case $1 in
  claim) ${opts.busy ? 'echo "set $2 is claimed by someone" >&2; exit 1' : `echo "$3" > ${home}/claims/$2`} ;;
  release) rm -f ${home}/claims/$2 ;;
  reset) ${opts.noCompiled ? '[[ -n $3 ]] && { echo "no snapshot" >&2; exit 1; }' : 'true'} ;;
esac
`);
  chmodSync(bin, 0o755);
  return { bin, home, log: () => readFileSync(log, 'utf8').trim().split('\n') };
}

test('describe reads ships and ports from sets.conf', () => {
  const s = stub();
  const f = new Fleet(s.bin, { 'personal/reins': 'reins' }, s.home);
  assert.equal(f.setFor('personal/reins'), 'reins');
  assert.equal(f.setFor('personal/other'), null);
  assert.deepEqual(f.describe('reins').ships, [{ ship: '~fus', port: 8131 }, { ship: '~dux', port: 8132 }]);
});

test('prepare claims then resets to compiled', async () => {
  const s = stub();
  const r = await new Fleet(s.bin, {}, s.home).prepare('reins', 'reins-abc');
  assert.equal(r.ok, true);
  assert.deepEqual(s.log(), ['--as reins-abc claim reins reins-abc', '--as reins-abc reset reins compiled']);
});

test('prepare falls back to the golden snapshot', async () => {
  const s = stub({ noCompiled: true });
  const r = await new Fleet(s.bin, {}, s.home).prepare('reins', 'reins-abc');
  assert.equal(r.ok, true);
  assert.equal(s.log().at(-1), '--as reins-abc reset reins');
});

test('a busy set is reported and never reset or forced', async () => {
  const s = stub({ busy: true });
  const r = await new Fleet(s.bin, {}, s.home).prepare('reins', 'reins-abc');
  assert.equal(r.ok, false);
  assert.match(r.note, /busy/);
  assert.deepEqual(s.log(), ['--as reins-abc claim reins reins-abc']);
  assert.ok(!s.log().some(l => l.includes('--force')));
});

test('releases stale reins claims on startup', async () => {
  const s = stub();
  writeFileSync(join(s.home, 'claims', 'reins'), 'reins-old\n');
  writeFileSync(join(s.home, 'claims', 'other'), 'orrery-3\n');
  const f = new Fleet(s.bin, { a: 'reins', b: 'other' }, s.home);
  assert.deepEqual(await f.releaseStale(), ['reins']);
  assert.ok(!existsSync(join(s.home, 'claims', 'reins')));
  assert.ok(existsSync(join(s.home, 'claims', 'other')));
});
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd harness && npm test`
Expected: FAIL with `Cannot find module '../src/deferred.js'`.

- [ ] **Step 3: Implement `harness/src/deferred.ts`**

```ts
// A session whose real driver session arrives later (after fleet setup).
// Calls made before then are replayed in order.
import { EventEmitter } from 'node:events';
import type { DriverSession } from './driver.js';

const EVENTS = ['output', 'permission-request', 'status', 'usage'] as const;

export class DeferredSession implements DriverSession {
  readonly events = new EventEmitter();
  private real: DriverSession | null = null;
  private queue: Array<(s: DriverSession) => void> = [];
  private killed = false;

  constructor(ready: Promise<() => DriverSession>) {
    ready.then(make => {
      const s = make();
      this.real = s;
      for (const e of EVENTS) s.events.on(e, (x: unknown) => this.events.emit(e, x));
      if (this.killed) { s.kill(); return; }
      for (const f of this.queue.splice(0)) f(s);
    }, err => {
      this.events.emit('status', { status: 'failed', detail: `start failed: ${String(err)}` });
    });
  }
  private call(f: (s: DriverSession) => void) { if (this.real) f(this.real); else this.queue.push(f); }
  send(text: string): void { this.call(s => s.send(text)); }
  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void { this.call(s => s.answerPermission(reqId, verdict)); }
  kill(): void {
    if (this.real) this.real.kill();
    else { this.killed = true; this.queue = []; this.events.emit('status', { status: 'killed', detail: '' }); }
  }
}
```

When `kill` arrives before `ready`, the session reports `killed` at once and the real session is killed when it arrives. The harness has already dropped the session by then, so the late real session's `killed` status reaches no listeners.

- [ ] **Step 4: Implement `harness/src/fleet.ts`**

```ts
// hoon-development fleet sets: claim and reset a project's set for a
// session, release it after. Never passes --force.
import { execFile } from 'node:child_process';
import { readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { homedir } from 'node:os';
import { promisify } from 'node:util';

const run = promisify(execFile);
export interface FleetSet { set: string; ships: Array<{ ship: string; port: number }> }

export class Fleet {
  constructor(private bin: string, private sets: Record<string, string>,
              private home: string = process.env.FLEET_HOME ?? join(homedir(), 'fleet')) {}

  setFor(project: string): string | null { return this.sets[project] ?? null; }

  describe(set: string): FleetSet {
    const conf = readFileSync(join(dirname(this.bin), 'sets.conf'), 'utf8');
    for (const line of conf.split('\n')) {
      const f = line.replace(/#.*/, '').trim().split(/\s+/);
      if (f[0] !== set) continue;
      const port = Number(f[2]);
      const ships = f.slice(3).filter(x => !x.includes('='));
      return { set, ships: ships.map((s, i) => ({ ship: `~${s}`, port: port + i })) };
    }
    return { set, ships: [] };
  }

  private fleet(args: string[]) { return run(this.bin, args, { timeout: 15 * 60_000 }); }

  async prepare(set: string, who: string): Promise<{ note: string; ok: boolean }> {
    try { await this.fleet(['--as', who, 'claim', set, who]); }
    catch (e: any) { return { ok: false, note: `fleet set ${set} is busy: ${String(e.stderr ?? e).trim()}` }; }
    try { await this.fleet(['--as', who, 'reset', set, 'compiled']); }
    catch {
      try { await this.fleet(['--as', who, 'reset', set]); }
      catch (e: any) { return { ok: false, note: `fleet reset ${set} failed: ${String(e.stderr ?? e).trim()}` }; }
    }
    const d = this.describe(set);
    return { ok: true, note: `fleet set ${set}: ${d.ships.map(s => `${s.ship} http://localhost:${s.port}`).join(', ')}` };
  }

  async release(set: string): Promise<void> {
    try { await this.fleet(['release', set]); } catch (e) { console.error(`[harness] fleet release ${set}: ${e}`); }
  }

  async releaseStale(): Promise<string[]> {
    const out: string[] = [];
    let files: string[] = [];
    try { files = readdirSync(join(this.home, 'claims')); } catch { return out; }
    const ours = new Set(Object.values(this.sets));
    for (const set of files) {
      if (!ours.has(set)) continue;
      const holder = readFileSync(join(this.home, 'claims', set), 'utf8').trim();
      if (holder.startsWith('reins-')) { await this.release(set); out.push(set); }
    }
    return out;
  }
}
```

- [ ] **Step 5: Use it in the harness start path**

In `harness/src/harness.ts`:
- Construct `this.fleet = cfg.fleet ? new Fleet(cfg.fleet.bin, cfg.fleet.sets) : null`.
- In `start()`, before `client.start()`: `if (this.fleet) for (const s of await this.fleet.releaseStale()) console.log(`[harness] released stale claim on ${s}`);`.
- Replace the `case 'start'` body's `driver.start(...)` line with:

```ts
          let opts: Record<string, unknown> = {};
          try { opts = JSON.parse(req.opts); } catch { /* opaque */ }
          const set = this.fleet && typeof opts.project === 'string' ? this.fleet.setFor(opts.project) : null;
          let session: DriverSession;
          if (set && this.fleet) {
            const who = `reins-${req.sid.key.replace(/^0v/, '').replace(/\./g, '')}`;
            const fleet = this.fleet;
            session = new DeferredSession(fleet.prepare(set, who).then(({ note, ok }) => () => {
              const env = ok ? { FLEET_WHO: who } : {};
              const s = driver.start(req.sid, req.agentId, req.cwd,
                JSON.stringify({ ...opts, preamble: note, env }));
              queueMicrotask(() => s.events.emit('output', { content: JSON.stringify({ text: note }) }));
              if (ok) s.events.on('status', ({ status }: { status: string }) => {
                if (status === 'done' || status === 'failed' || status === 'killed') void fleet.release(set);
              });
              return s;
            }));
          } else {
            session = driver.start(req.sid, req.agentId, req.cwd, req.opts);
          }
```

The rest of the case stays the same: register, then attach.

Move the `stub` helper from `fleet.test.ts` into `harness/test/fleet-stub.ts` (exported), import it in both files, and add to `harness/test/harness.test.ts`:

```ts
import { stub } from './fleet-stub.js';
import { loadConfig } from '../src/config.js';

test('a project with a fleet set gets a claim, a note, and a release', async () => {
  const s = stub();
  const cfg = { ...loadConfig('/nonexistent'), fleet: { bin: s.bin, sets: { 'personal/reins': 'reins' } } };
  process.env.FLEET_HOME = s.home;
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg });
  await harness.start();
  await sleep(150);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{"project":"personal/reins"}' });
  ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
  await sleep(300);
  const outs = events(ship).filter(e => e.type === 'output').map(e => e.content);
  const note = outs.findIndex(c => c.includes('fleet set reins:'));
  const echo = outs.findIndex(c => c.includes('echo: yo'));
  assert.ok(note >= 0 && echo > note);
  ship.sendReq('r3', { action: 'kill', sid });
  await sleep(150);
  assert.equal(s.log().at(-1), 'release reins');
  delete process.env.FLEET_HOME;
  await harness.stop(); await ship.close();
});
```

`Fleet` reads `FLEET_HOME` in its constructor, and the harness builds its `Fleet` in the constructor, so the env var is set before `new Harness`.

- [ ] **Step 6: Run the tests and typecheck**

Run: `cd harness && npm test && npm run typecheck`
Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add harness
git commit -m "feat: claim and reset a project's fleet set per session" -m "Sessions on a project mapped to a hoon-development fleet set claim
it, reset it to compiled and release it when they end. Stale reins
claims are released at startup. Busy sets are never forced."
```

---

### Task 7: OpenRouter spend tracker and the Hermes ACP driver

**Files:**
- Create: `harness/src/spend.ts`, `harness/src/drivers/hermes.ts`, `harness/test/fake-acp.mjs`
- Modify: `harness/src/index.ts`, `harness/src/harness.ts` (call spend refresh)
- Test: `harness/test/spend.test.ts`, `harness/test/hermes.test.ts`

**Interfaces:**
- Consumes: `Config.hermes`, `Reporter.setSpend` from Task 4.
- Produces:
  - `spend.ts`: `class SpendTracker { constructor(key: string, capUsd: number, opts?: { baseUrl?: string; stateFile?: string; maxAgeMs?: number; now?: () => Date }); refresh(): Promise<void>; body(): { todayUsd: number; capUsd: number; limitRemainingUsd: number | null } | null; check(): string | null }`. `check()` returns `null` when a start is allowed, else the refusal reason.
  - `drivers/hermes.ts`: `class HermesDriver implements Driver { constructor(bin: string, spend: { check(): string | null; refresh(): Promise<void> }, args?: string[]) }`. Agent id `hermes`, meta `{"cost":"openrouter"}`.

OpenRouter's `GET /api/v1/key` answers `{"data": {"usage": <USD>, "limit": <USD|null>, "limit_remaining": <USD|null>}}`. Verify this shape once by hand in Task 11 before trusting it. The tracker records `usage` at the first read after local midnight in `~/.config/reins/spend.json` as `{"day": "YYYY-MM-DD", "base": <USD>}`, and today's spend is `usage - base`.

- [ ] **Step 1: Write the failing tests**

`harness/test/spend.test.ts`:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { SpendTracker } from '../src/spend.js';

async function server(usage: () => number, fail = () => false) {
  const srv = createServer((req, res) => {
    if (fail()) { res.statusCode = 500; return res.end(); }
    assert.equal(req.headers.authorization, 'Bearer k');
    res.end(JSON.stringify({ data: { usage: usage(), limit: 20, limit_remaining: 20 - usage() } }));
  });
  await new Promise<void>(r => srv.listen(0, r));
  return { srv, url: `http://127.0.0.1:${(srv.address() as any).port}` };
}

test('today is usage minus the midnight base; cap refuses', async () => {
  let u = 10;
  const { srv, url } = await server(() => u);
  const t = new SpendTracker('k', 5, { baseUrl: url, stateFile: join(mkdtempSync(join(tmpdir(), 'sp-')), 's.json') });
  await t.refresh();
  assert.deepEqual(t.body(), { todayUsd: 0, capUsd: 500, limitRemainingUsd: 1000 });
  assert.equal(t.check(), null);
  u = 15.5;
  await t.refresh();
  assert.equal(t.body()!.todayUsd, 550);
  assert.match(t.check()!, /cap/);
  srv.close();
});

test('refuses start with no key', async () => {
  const t = new SpendTracker('', 5);
  await t.refresh();
  assert.match(t.check()!, /openrouterKey/);
});

test('stale read refuses', async () => {
  let down = false;
  const { srv, url } = await server(() => 1, () => down);
  let now = new Date('2026-10-12T10:00:00');
  const t = new SpendTracker('k', 5, { baseUrl: url, maxAgeMs: 60_000, now: () => now,
    stateFile: join(mkdtempSync(join(tmpdir(), 'sp-')), 's.json') });
  await t.refresh();
  assert.equal(t.check(), null);
  down = true;
  now = new Date('2026-10-12T10:05:00');
  await t.refresh();
  assert.match(t.check()!, /stale/);
  srv.close();
});
```

`harness/test/fake-acp.mjs` is a fake `hermes acp`: newline-delimited JSON-RPC on stdio.

```js
// Fake ACP agent for tests: answers initialize and session/new, and on each
// prompt streams two chunks, asks one permission if the text says "permit",
// then ends the turn.
import { createInterface } from 'node:readline';
const out = m => process.stdout.write(JSON.stringify(m) + '\n');
let nextId = 1000;
const waiting = new Map();
const rl = createInterface({ input: process.stdin });
rl.on('line', async line => {
  const m = JSON.parse(line);
  if (m.id !== undefined && !m.method) { waiting.get(m.id)?.(m.result); return; }
  if (m.method === 'initialize') return out({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: 1, agentCapabilities: {} } });
  if (m.method === 'session/new') return out({ jsonrpc: '2.0', id: m.id, result: { sessionId: 's1' } });
  if (m.method === 'session/cancel') process.exit(0);
  if (m.method === 'session/prompt') {
    const text = m.params.prompt[0].text;
    const chunk = t => out({ jsonrpc: '2.0', method: 'session/update',
      params: { sessionId: 's1', update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: t } } } });
    chunk('hel'); chunk(`lo ${text}`);
    if (text.includes('permit')) {
      const id = nextId++;
      const answer = new Promise(r => waiting.set(id, r));
      out({ jsonrpc: '2.0', id, method: 'session/request_permission', params: { sessionId: 's1',
        toolCall: { toolCallId: 't1', title: 'rm -rf /tmp/x' },
        options: [{ optionId: 'ok', name: 'Allow', kind: 'allow_once' }, { optionId: 'no', name: 'Deny', kind: 'reject_once' }] } });
      const r = await answer;
      chunk(`perm ${r.outcome.optionId}`);
    }
    out({ jsonrpc: '2.0', id: m.id, result: { stopReason: 'end_turn' } });
  }
});
```

`harness/test/hermes.test.ts`:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { HermesDriver } from '../src/drivers/hermes.js';

const fake = fileURLToPath(new URL('./fake-acp.mjs', import.meta.url));
const sid = { controller: '~zod', key: '0v1' };
const ok = { check: () => null, refresh: async () => {} };

function collect(s: any) {
  const ev: any[] = [];
  for (const k of ['output', 'status', 'permission-request']) s.events.on(k, (e: any) => ev.push([k, e]));
  return ev;
}

test('a turn coalesces chunks into one output and ends with turn done', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  s.send('there');
  await sleep(400);
  const outs = ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content).text);
  assert.deepEqual(outs, ['hello there']);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.detail === 'turn done'));
  s.kill();
});

test('permission requests map to reins verdicts', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  s.send('permit me');
  await sleep(300);
  const req = ev.find(([k]) => k === 'permission-request')![1];
  assert.equal(req.tool, 'rm -rf /tmp/x');
  s.answerPermission(req.reqId, 'allow');
  await sleep(300);
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('perm ok')));
  s.kill();
});

test('cap refusal fails the start without spawning', async () => {
  const capped = { check: () => 'over daily cap ($5.00)', refresh: async () => {} };
  const s = new HermesDriver('/nonexistent/hermes', capped).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  await sleep(20);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.status === 'failed' && e.detail.includes('cap')));
});
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd harness && npm test`
Expected: FAIL with `Cannot find module '../src/spend.js'`.

- [ ] **Step 3: Implement `harness/src/spend.ts`**

```ts
// OpenRouter spend for today, from GET /api/v1/key. Money leaves the harness
// as integer cents. A start is refused over the cap, with no key, or when
// the last good read is older than maxAgeMs.
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { homedir } from 'node:os';

const cents = (usd: number) => Math.max(0, Math.round(usd * 100));

export class SpendTracker {
  private today: number | null = null;
  private remaining: number | null = null;
  private readAt = 0;
  private baseUrl: string; private stateFile: string; private maxAgeMs: number; private now: () => Date;

  constructor(private key: string, private capUsd: number,
              opts: { baseUrl?: string; stateFile?: string; maxAgeMs?: number; now?: () => Date } = {}) {
    this.baseUrl = opts.baseUrl ?? 'https://openrouter.ai';
    this.stateFile = opts.stateFile ?? join(homedir(), '.config', 'reins', 'spend.json');
    this.maxAgeMs = opts.maxAgeMs ?? 15 * 60_000;
    this.now = opts.now ?? (() => new Date());
  }

  private day(): string {
    const d = this.now();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  }

  async refresh(): Promise<void> {
    if (!this.key) return;
    try {
      const res = await fetch(`${this.baseUrl}/api/v1/key`, { headers: { authorization: `Bearer ${this.key}` } });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const data = (await res.json() as any).data;
      const usage = Number(data.usage);
      if (!Number.isFinite(usage)) throw new Error('no usage field');
      let st: { day?: string; base?: number } = {};
      try { st = JSON.parse(readFileSync(this.stateFile, 'utf8')); } catch { /* first read */ }
      if (st.day !== this.day() || typeof st.base !== 'number') {
        st = { day: this.day(), base: usage };
        mkdirSync(dirname(this.stateFile), { recursive: true });
        writeFileSync(this.stateFile, JSON.stringify(st), { mode: 0o600 });
      }
      this.today = usage - st.base!;
      this.remaining = typeof data.limit_remaining === 'number' ? data.limit_remaining : null;
      this.readAt = this.now().getTime();
    } catch (e) {
      console.error(`[harness] openrouter spend read failed: ${e}`);
    }
  }

  body() {
    if (this.today === null) return null;
    return { todayUsd: cents(this.today), capUsd: cents(this.capUsd),
             limitRemainingUsd: this.remaining === null ? null : cents(this.remaining) };
  }

  check(): string | null {
    if (!this.key) return 'set hermes.openrouterKey in ~/.config/reins/harness.json';
    if (this.today === null || this.now().getTime() - this.readAt > this.maxAgeMs)
      return 'OpenRouter spend is stale (last read failed); not starting';
    if (this.today >= this.capUsd) return `over daily cap ($${this.capUsd.toFixed(2)})`;
    return null;
  }
}
```

- [ ] **Step 4: Implement `harness/src/drivers/hermes.ts`**

```ts
// Hermes driver: runs `hermes acp` and speaks the Agent Client Protocol
// (newline-delimited JSON-RPC 2.0 over stdio). Message chunks are coalesced
// into one output per turn.
import { EventEmitter } from 'node:events';
import { spawn, type ChildProcess } from 'node:child_process';
import { createInterface } from 'node:readline';
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Sid } from '../envelope.js';

interface Spend { check(): string | null; refresh(): Promise<void> }

class HermesSession implements DriverSession {
  readonly events = new EventEmitter();
  private child: ChildProcess | null = null;
  private nextId = 1;
  private pending = new Map<number, (r: any) => void>();
  private perms = new Map<string, { id: number; options: any[] }>();
  private permSeq = 0;
  private sessionId: Promise<string> | null = null;
  private chunk = '';
  private preamble = '';
  private firstSent = false;
  private dead = false;

  constructor(bin: string, args: string[], cwd: string, opts: string, spend: Spend) {
    let o: Record<string, unknown> = {};
    try { o = JSON.parse(opts); } catch { /* opaque */ }
    this.preamble = typeof o.preamble === 'string' ? o.preamble : '';
    queueMicrotask(() => {
      const refusal = spend.check();
      if (refusal) { this.dead = true; return this.events.emit('status', { status: 'failed', detail: refusal }); }
      const env = { ...process.env, ...((o.env && typeof o.env === 'object') ? o.env as Record<string, string> : {}) };
      const child = spawn(bin, args, { cwd: cwd || process.cwd(), env, stdio: ['pipe', 'pipe', 'inherit'] });
      this.child = child;
      child.on('error', e => this.finish('failed', String(e)));
      child.on('exit', code => this.finish(code === 0 || this.dead ? 'done' : 'failed', `hermes exited ${code}`));
      createInterface({ input: child.stdout! }).on('line', l => this.onLine(l));
      this.events.emit('status', { status: 'running', detail: '' });
      this.sessionId = this.rpc('initialize', { protocolVersion: 1, clientCapabilities: {} })
        .then(() => this.rpc('session/new', { cwd: cwd || process.cwd(), mcpServers: [] }))
        .then(r => r.sessionId as string);
      this.sessionId.catch(e => this.finish('failed', `acp setup: ${e}`));
    });
    this.spend = spend;
  }
  private spend: Spend;

  private write(m: unknown) { this.child?.stdin?.write(JSON.stringify(m) + '\n'); }
  private rpc(method: string, params: unknown): Promise<any> {
    const id = this.nextId++;
    this.write({ jsonrpc: '2.0', id, method, params });
    return new Promise((res, rej) => this.pending.set(id, r => r.error ? rej(new Error(r.error.message)) : res(r.result)));
  }

  private onLine(line: string) {
    let m: any;
    try { m = JSON.parse(line); } catch { return; }
    if (m.id !== undefined && !m.method) { this.pending.get(m.id)?.(m); this.pending.delete(m.id); return; }
    if (m.method === 'session/update') {
      const u = m.params?.update;
      if (u?.sessionUpdate === 'agent_message_chunk' && u.content?.type === 'text') this.chunk += u.content.text;
      else if (u?.sessionUpdate === 'tool_call')
        this.events.emit('output', { content: JSON.stringify({ toolUse: { name: String(u.title ?? 'tool'), input: '' } }) });
      return;
    }
    if (m.method === 'session/request_permission') {
      const reqId = `perm-${++this.permSeq}`;
      this.perms.set(reqId, { id: m.id, options: m.params?.options ?? [] });
      this.events.emit('permission-request', { reqId, tool: String(m.params?.toolCall?.title ?? 'tool'),
        input: JSON.stringify(m.params?.toolCall ?? {}) });
      return;
    }
    if (m.id !== undefined && m.method) this.write({ jsonrpc: '2.0', id: m.id, error: { code: -32601, message: 'not supported' } });
  }

  private flush() {
    if (this.chunk) this.events.emit('output', { content: JSON.stringify({ text: this.chunk }) });
    this.chunk = '';
  }

  send(text: string): void {
    if (this.dead || !this.sessionId) return;
    const body = !this.firstSent && this.preamble ? `${this.preamble}\n\n${text}` : text;
    this.firstSent = true;
    this.sessionId
      .then(sessionId => this.rpc('session/prompt', { sessionId, prompt: [{ type: 'text', text: body }] }))
      .then(r => {
        this.flush();
        this.events.emit('status', { status: 'running', detail: r?.stopReason === 'end_turn' ? 'turn done' : `turn ended: ${r?.stopReason}` });
        void this.spend.refresh();
      }, e => { this.flush(); this.events.emit('status', { status: 'running', detail: `turn failed: ${e}` }); });
  }

  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void {
    const p = this.perms.get(reqId);
    if (!p) return;
    this.perms.delete(reqId);
    const want = verdict === 'allow' ? /^allow/ : /^reject/;
    const opt = p.options.find((o: any) => want.test(String(o.kind)));
    this.write({ jsonrpc: '2.0', id: p.id,
      result: { outcome: opt ? { outcome: 'selected', optionId: opt.optionId } : { outcome: 'cancelled' } } });
  }

  kill(): void {
    if (this.dead) return;
    this.dead = true;
    void this.sessionId?.then(sessionId => this.write({ jsonrpc: '2.0', method: 'session/cancel', params: { sessionId } }));
    this.child?.stdin?.end();
    setTimeout(() => this.child?.kill('SIGTERM'), 2000).unref();
    this.finish('killed', '');
  }

  private finished = false;
  private finish(status: 'done' | 'failed' | 'killed', detail: string) {
    if (this.finished) return;
    this.finished = true;
    this.flush();
    this.events.emit('status', { status, detail });
  }
}

export class HermesDriver implements Driver {
  readonly type = 'hermes';
  constructor(private bin: string, private spend: Spend, private args: string[] = ['acp']) {}
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: 'hermes', type: 'hermes', name: 'Hermes (OpenRouter)', meta: JSON.stringify({ cost: 'openrouter' }) }]);
  }
  start(_sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    return new HermesSession(this.bin, this.args, cwd, opts, this.spend);
  }
}
```

Tidy-up while implementing: move the `private spend: Spend;` field declaration above the constructor. It is placed after it here only so the listing reads in call order.

- [ ] **Step 5: Wire Hermes and spend into `index.ts`**

```ts
if (cfg.hermes.enabled) {
  const { SpendTracker } = await import('./spend.js');
  const { HermesDriver } = await import('./drivers/hermes.js');
  const spend = new SpendTracker(cfg.hermes.openrouterKey, cfg.hermes.dailyCapUsd);
  const refreshSpend = async () => { await spend.refresh(); harness.reporter.setSpend(spend.body()); };
  drivers.push(new HermesDriver(cfg.hermes.bin, { check: () => spend.check(), refresh: refreshSpend }));
  await refreshSpend();
  setInterval(() => void refreshSpend(), 5 * 60_000).unref();
}
```

`harness` must exist before `refreshSpend` runs. So build the `drivers` array, create the `Harness`, push the Hermes driver into the same array before `harness.start()` (the harness reads `drivers` in `start()`), then call `refreshSpend()`.

- [ ] **Step 6: Run the tests and typecheck**

Run: `cd harness && npm test && npm run typecheck`
Expected: PASS. The Hermes tests spawn `node test/fake-acp.mjs` and cost nothing.

- [ ] **Step 7: Commit**

```bash
git add harness
git commit -m "feat: Hermes driver over ACP with an OpenRouter daily cap" -m "Hermes runs as an ACP agent. Every start checks today's OpenRouter
spend against the cap and refuses when over it, with no key, or on
a stale read. Spend is reported to the ship."
```

---

### Task 8: Client dispatch models, parser, scry and start

**Files:**
- Modify: `client/.../reins/Models.kt`, `client/.../reins/WireShapes.kt`, `client/.../reins/ReinsApi.kt`, `client/.../reins/ReinsStore.kt`
- Test: `client/composeApp/src/desktopTest/kotlin/io/nisfeb/reins/WireShapesTest.kt`, `.../ReinsStoreTest.kt`

**Interfaces:**
- Consumes: the `/x/dispatch` JSON from Task 2.
- Produces:
  - `data class MachineRank(ship, path, branch: String, dirty: Boolean, ahead: Long, behind: Long, reasons: List<String>)`, `data class ProjectChoice(name: String, machines: List<MachineRank>)`, `data class AccountRank(account: String, worst: Long, limited: Boolean, reasons: List<String>)`, `data class HermesSpend(ship: String, todayCents: Long?, capCents: Long?, remainingCents: Long?)`, `data class Dispatch(projects: List<ProjectChoice>, accounts: List<AccountRank>, hermes: List<HermesSpend>)`.
  - `fun parseDispatch(el: JsonElement?): Dispatch` (total). `fun startOpts(account: String?, project: String?, model: String?, resume: String?): String`. `fun claudeSessionId(log: List<Pair<Long, SessionEvent>>): String?`.
  - `SessionFeed.dispatch(): Dispatch` (default `Dispatch(emptyList(), emptyList(), emptyList())`). `ReinsStore.dispatch: StateFlow<Dispatch?>`, `ReinsStore.refreshDispatch()`, `ReinsStore.startSession(host, agentId, cwd, opts: String = "")`.

- [ ] **Step 1: Write the failing tests**

Add to `WireShapesTest.kt`:

```kotlin
@Test fun parseDispatchReadsAllThreeLists() {
    val j = Json.parseToJsonElement("""
      {"projects":[{"name":"personal/reins","machines":[{"ship":"~fus","path":"/p","branch":"master",
        "dirty":true,"ahead":2,"behind":0,"reasons":["dirty","2 unpushed"]}]}],
       "accounts":[{"account":"work","worst":12,"limited":false,"reasons":["12% used"]}],
       "hermes":[{"ship":"~fus","todayCents":120,"capCents":500,"remainingCents":null}]}""")
    val d = parseDispatch(j)
    assertEquals("personal/reins", d.projects[0].name)
    assertEquals(MachineRank("~fus", "/p", "master", true, 2, 0, listOf("dirty", "2 unpushed")), d.projects[0].machines[0])
    assertEquals(AccountRank("work", 12, false, listOf("12% used")), d.accounts[0])
    assertEquals(HermesSpend("~fus", 120, 500, null), d.hermes[0])
}

@Test fun parseDispatchDegradesOnGarbage() {
    val d = parseDispatch(Json.parseToJsonElement("""{"projects":[{"name":1}],"accounts":"x"}"""))
    assertEquals(Dispatch(emptyList(), emptyList(), emptyList()), d)
}

@Test fun startOptsOmitsNulls() {
    assertEquals("""{"account":"work","project":"personal/reins"}""", startOpts("work", "personal/reins", null, null))
    assertEquals("""{"resume":"s1"}""", startOpts(null, null, null, "s1"))
}

@Test fun claudeSessionIdFindsTheLoggedId() {
    val log = listOf(0L to SessionEvent.Output(OutputContent.Raw("""{"claudeSession":"sess-1"}""")),
                     1L to SessionEvent.Output(OutputContent.Text("hi")))
    assertEquals("sess-1", claudeSessionId(log))
    assertEquals(null, claudeSessionId(emptyList()))
}
```

The existing `parseOutputContent` puts unknown JSON content in `OutputContent.Raw(json)`, so `claudeSessionId` reads `Raw.json`. Check this against `WireShapes.kt` and adjust the fixture if the parser names the variant differently.

Add to `ReinsStoreTest.kt` (use the file's existing fake feed and test dispatcher pattern):

```kotlin
@Test fun refreshDispatchLoadsFromFeed() = runTest {
    val want = Dispatch(listOf(ProjectChoice("p", emptyList())), emptyList(), emptyList())
    val feed = object : FakeFeed() { override suspend fun dispatch() = want }
    val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
    store.refreshDispatch(); advanceUntilIdle()
    assertEquals(want, store.dispatch.value)
}

@Test fun startSessionPassesOpts() = runTest {
    val feed = FakeFeed()
    val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
    store.startSession("~fus", "claude-code", "/p", """{"account":"work"}"""); advanceUntilIdle()
    assertEquals("""{"account":"work"}""", feed.pokes.last()["command"]!!.jsonObject["opts"]!!.jsonPrimitive.content)
}
```

`FakeFeed` stands for the fake `SessionFeed` already in `ReinsStoreTest.kt`. Use its real name and its record of `do_` pokes. If it is not `open`, add `open` to it.

- [ ] **Step 2: Run them to verify they fail**

Run: `cd client && JAVA_HOME=~/jdk-install/jdk-17.0.12+7 xvfb-run -a ./gradlew :composeApp:desktopTest`
Expected: FAIL to compile with `Unresolved reference: parseDispatch`.

- [ ] **Step 3: Implement**

`Models.kt`, append:

```kotlin
/** One machine that holds a project, best first. From `/x/dispatch`. */
data class MachineRank(
    val ship: String, val path: String, val branch: String,
    val dirty: Boolean, val ahead: Long, val behind: Long, val reasons: List<String>,
)
data class ProjectChoice(val name: String, val machines: List<MachineRank>)
data class AccountRank(val account: String, val worst: Long, val limited: Boolean, val reasons: List<String>)
/** OpenRouter spend on a host that offers Hermes, in cents. Nulls mean no read yet. */
data class HermesSpend(val ship: String, val todayCents: Long?, val capCents: Long?, val remainingCents: Long?)
data class Dispatch(val projects: List<ProjectChoice>, val accounts: List<AccountRank>, val hermes: List<HermesSpend>)
```

`WireShapes.kt`, append (add `asBool` to the `io.nisfeb.reins.urbit` imports):

```kotlin
// ---------------------------------------------------------------------------
// Fleet dispatch
// ---------------------------------------------------------------------------

private fun strings(el: JsonElement?): List<String> =
    (el as? JsonArray)?.mapNotNull { it.asStr() } ?: emptyList()

fun parseDispatch(el: JsonElement?): Dispatch {
    val o = el as? JsonObject ?: return Dispatch(emptyList(), emptyList(), emptyList())
    val projects = (o["projects"] as? JsonArray)?.mapNotNull { p ->
        val po = p as? JsonObject ?: return@mapNotNull null
        val name = po["name"].asStr() ?: return@mapNotNull null
        val machines = (po["machines"] as? JsonArray)?.mapNotNull { m ->
            val mo = m as? JsonObject ?: return@mapNotNull null
            MachineRank(
                ship = mo["ship"].asStr() ?: return@mapNotNull null,
                path = mo["path"].asStr() ?: return@mapNotNull null,
                branch = mo["branch"].asStr() ?: "",
                dirty = mo["dirty"].asBool() ?: false,
                ahead = mo["ahead"].asLong() ?: 0, behind = mo["behind"].asLong() ?: 0,
                reasons = strings(mo["reasons"]),
            )
        } ?: emptyList()
        ProjectChoice(name, machines)
    } ?: emptyList()
    val accounts = (o["accounts"] as? JsonArray)?.mapNotNull { a ->
        val ao = a as? JsonObject ?: return@mapNotNull null
        AccountRank(ao["account"].asStr() ?: return@mapNotNull null, ao["worst"].asLong() ?: 0,
                    ao["limited"].asBool() ?: false, strings(ao["reasons"]))
    } ?: emptyList()
    val hermes = (o["hermes"] as? JsonArray)?.mapNotNull { h ->
        val ho = h as? JsonObject ?: return@mapNotNull null
        HermesSpend(ho["ship"].asStr() ?: return@mapNotNull null,
                    ho["todayCents"].asLong(), ho["capCents"].asLong(), ho["remainingCents"].asLong())
    } ?: emptyList()
    return Dispatch(projects, accounts, hermes)
}

/** Session opts for a dispatched start. Null fields are left out. */
fun startOpts(account: String?, project: String?, model: String?, resume: String?): String = buildJsonObject {
    account?.let { put("account", it) }
    project?.let { put("project", it) }
    model?.let { put("model", it) }
    resume?.let { put("resume", it) }
}.toString()

/** The Claude session id the harness logged, if any (for Resume). */
fun claudeSessionId(log: List<Pair<Long, SessionEvent>>): String? =
    log.firstNotNullOfOrNull { (_, e) ->
        val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: return@firstNotNullOfOrNull null
        runCatching { (Json.parseToJsonElement(raw) as? JsonObject)?.get("claudeSession").asStr() }.getOrNull()
    }
```

`ReinsStore.kt`:
- In `SessionFeed`, add `suspend fun dispatch(): Dispatch = Dispatch(emptyList(), emptyList(), emptyList())`.
- Add `private val _dispatch = MutableStateFlow<Dispatch?>(null); val dispatch: StateFlow<Dispatch?> = _dispatch.asStateFlow()` and `fun refreshDispatch() { scope.launch { runCatching { feed.dispatch() }.onSuccess { _dispatch.value = it } } }`.
- Change `fun startSession(host: String, agentId: String, cwd: String, opts: String = ""): Sid` and pass `opts` to `startSession(sid, agentId, cwd, opts)` inside it.

`ReinsApi.kt`: `override suspend fun dispatch(): Dispatch = parseDispatch(channel.scry("reins", "/dispatch"))`.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd client && JAVA_HOME=~/jdk-install/jdk-17.0.12+7 xvfb-run -a ./gradlew :composeApp:desktopTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add client/composeApp/src
git commit -m "feat: client reads /x/dispatch and starts with opts" -m "Dispatch models and a total parser, start options for account,
project and resume, and the logged Claude session id for resume."
```

---

### Task 9: New Session screen, Hermes confirmation and Resume

**Files:**
- Create: `client/.../ui/NewSessionScreen.kt`
- Modify: `client/.../ui/App.kt`, `client/.../ui/DevicesScreen.kt`, `client/.../ui/SessionScreen.kt`
- Test: `client/composeApp/src/desktopTest/kotlin/io/nisfeb/reins/UiSmokeTest.kt`

**Interfaces:**
- Consumes: Task 8 models and store calls.
- Produces: `@Composable fun NewSessionScreen(dispatch: Dispatch?, onRefresh: () -> Unit, onStart: (host: String, agentId: String, cwd: String, opts: String) -> Unit, onBack: () -> Unit)`, `Screen.NewSession`, `DevicesScreen(onNewSession: () -> Unit, ...)`, `SessionScreen(onResume: (() -> Unit)?, ...)`, and a pure `fun hermesPrompt(s: HermesSpend): Pair<String, Boolean>` (message, start allowed).

- [ ] **Step 1: Write the failing UI tests**

Add to `UiSmokeTest.kt` (follow its `runComposeUiTest` pattern):

```kotlin
private val sample = Dispatch(
    projects = listOf(ProjectChoice("personal/reins", listOf(
        MachineRank("~fus", "/a/reins", "master", false, 0, 0, listOf("mem 50% free")),
        MachineRank("~dux", "/b/reins", "master", true, 2, 0, listOf("dirty", "2 unpushed"))))),
    accounts = listOf(AccountRank("work", 10, false, listOf("10% used")), AccountRank("personal", 70, false, listOf("70% used"))),
    hermes = listOf(HermesSpend("~fus", 120, 500, null)),
)

@Test fun newSessionPreselectsTopMachineAndAccount() = runComposeUiTest {
    var started: List<String>? = null
    setContent { NewSessionScreen(sample, {}, { h, a, c, o -> started = listOf(h, a, c, o) }, {}) }
    onNodeWithText("personal/reins").performClick()
    onNodeWithText("~dux: dirty, 2 unpushed").assertExists()
    onNodeWithText("Start").performClick()
    assertEquals(listOf("~fus", "claude-code", "/a/reins", """{"account":"work","project":"personal/reins"}"""), started)
}

@Test fun hermesPromptShowsSpendAndBlocksOverCap() {
    assertEquals("OpenRouter today: \$1.20 of \$5.00 cap. Start?" to true, hermesPrompt(HermesSpend("~fus", 120, 500, null)))
    assertEquals(false, hermesPrompt(HermesSpend("~fus", 500, 500, null)).second)
    assertEquals(false, hermesPrompt(HermesSpend("~fus", null, null, null)).second)
}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd client && JAVA_HOME=~/jdk-install/jdk-17.0.12+7 xvfb-run -a ./gradlew :composeApp:desktopTest`
Expected: FAIL to compile with `Unresolved reference: NewSessionScreen`.

- [ ] **Step 3: Implement `NewSessionScreen.kt`**

```kotlin
package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.*

private fun dollars(c: Long) = "$" + (c / 100) + "." + (c % 100).toString().padStart(2, '0')

/** The Hermes confirmation text, and whether a start is allowed. */
fun hermesPrompt(s: HermesSpend): Pair<String, Boolean> {
    val today = s.todayCents ?: return "OpenRouter spend unknown on ${s.ship}; not starting." to false
    val cap = s.capCents ?: return "OpenRouter cap unknown on ${s.ship}; not starting." to false
    if (today >= cap) return "OpenRouter today: ${dollars(today)}, at or over the ${dollars(cap)} cap." to false
    return "OpenRouter today: ${dollars(today)} of ${dollars(cap)} cap. Start?" to true
}

/**
 * Project first: pick a project, then the client preselects the ship's top
 * machine and account from `/x/dispatch`. Either can be changed. Hermes asks
 * for confirmation and is refused over the cap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewSessionScreen(
    dispatch: Dispatch?,
    onRefresh: () -> Unit,
    onStart: (host: String, agentId: String, cwd: String, opts: String) -> Unit,
    onBack: () -> Unit,
) {
    LaunchedEffect(Unit) { onRefresh() }
    var project by remember { mutableStateOf<ProjectChoice?>(null) }
    var machine by remember { mutableStateOf<MachineRank?>(null) }
    var account by remember { mutableStateOf<String?>(null) }
    var hermes by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<HermesSpend?>(null) }

    Scaffold(topBar = {
        TopAppBar(title = { Text(project?.name ?: "New session") },
            navigationIcon = { TextButton(onClick = { if (project != null) project = null else onBack() }) { Text("Back") } },
            actions = { TextButton(onClick = onRefresh) { Text("Refresh") } })
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize()) {
            if (dispatch == null) { Text("Loading…"); return@Column }
            val p = project
            if (p == null) {
                LazyColumn { items(dispatch.projects) { pc ->
                    Text(pc.name, Modifier.fillMaxWidth().clickable {
                        project = pc; machine = pc.machines.firstOrNull()
                        account = dispatch.accounts.firstOrNull()?.account; hermes = false
                    }.padding(vertical = 8.dp))
                } }
                return@Column
            }
            Text("Machine", style = MaterialTheme.typography.titleSmall)
            p.machines.forEach { m ->
                Row(Modifier.fillMaxWidth().clickable { machine = m }.padding(vertical = 4.dp)) {
                    RadioButton(selected = machine == m, onClick = { machine = m })
                    Text("${m.ship}: ${m.reasons.joinToString(", ")}")
                }
            }
            p.machines.filter { it != machine && (it.dirty || it.ahead > 0 || it.behind > 0) }.forEach {
                Text("Warning: ${it.ship} copy is ${it.reasons.filter { r -> r == "dirty" || r.endsWith("unpushed") || r.endsWith("behind") }.joinToString(", ")}",
                     color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(12.dp))
            Text("Agent", style = MaterialTheme.typography.titleSmall)
            Row { RadioButton(selected = !hermes, onClick = { hermes = false }); Text("Claude Code") }
            val spend = dispatch.hermes.firstOrNull { it.ship == machine?.ship }
            if (spend != null) Row { RadioButton(selected = hermes, onClick = { hermes = true }); Text("Hermes (OpenRouter, costs money)") }
            if (!hermes) {
                Spacer(Modifier.height(12.dp))
                Text("Account", style = MaterialTheme.typography.titleSmall)
                dispatch.accounts.forEach { a ->
                    Row(Modifier.fillMaxWidth().clickable { account = a.account }.padding(vertical = 4.dp)) {
                        RadioButton(selected = account == a.account, onClick = { account = a.account })
                        Text("${a.account}: ${a.reasons.joinToString(", ")}")
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            val m = machine
            Button(enabled = m != null, onClick = {
                if (m == null) return@Button
                if (hermes && spend != null) confirm = spend
                else onStart(m.ship, "claude-code", m.path, startOpts(account, p.name, null, null))
            }) { Text("Start") }
        }
    }
    confirm?.let { s ->
        val (msg, ok) = hermesPrompt(s)
        AlertDialog(onDismissRequest = { confirm = null }, text = { Text(msg) },
            confirmButton = { TextButton(enabled = ok, onClick = {
                confirm = null
                machine?.let { onStart(it.ship, "hermes", it.path, startOpts(null, project?.name, null, null)) }
            }) { Text("Start Hermes") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}
```

The warning line in the test reads `~dux: dirty, 2 unpushed`, which is the machine row's own text. That row is always shown, so the test passes whatever the warning wording is.

- [ ] **Step 4: Wire navigation, the entry button and Resume**

`App.kt`:
- Add `data object NewSession : Screen`.
- Add `val dispatch by store.dispatch.collectAsState()`.
- Add the branch:

```kotlin
        is Screen.NewSession -> NewSessionScreen(
            dispatch = dispatch,
            onRefresh = { store.refreshDispatch() },
            onStart = { host, agentId, cwd, opts ->
                val sid = store.startSession(host, agentId, cwd, opts)
                pop(); push(Screen.Session(sid, host, "$agentId @ $host"))
            },
            onBack = { pop() },
        )
```

- Pass `onNewSession = { push(Screen.NewSession) }` to `DevicesScreen`.
- In the `Screen.Session` branch, compute `val st = sessions[s.sid]` and `val resumeId = st?.let { claudeSessionId(it.log) }`. Pass `onResume = if (resumeId != null && st.status in setOf("orphaned", "failed")) { { val sid = store.startSession(s.host, "claude-code", "", startOpts(null, null, null, resumeId)); push(Screen.Session(sid, s.host, "resume @ ${s.host}")) } } else null`.

`DevicesScreen.kt`: add the parameter `onNewSession: () -> Unit` and a `TextButton(onClick = onNewSession) { Text("New session") }` in the top bar actions, beside the Tasks button. Update every `DevicesScreen(` call in `UiSmokeTest.kt` to pass `onNewSession = {}`.

`SessionScreen.kt`: add the parameter `onResume: (() -> Unit)? = null` and, in the top bar actions, `onResume?.let { TextButton(onClick = it) { Text("Resume") } }`.

Resume starts with cwd `""`, which the Claude driver turns into the harness's working directory. Session summaries carry `cwd`, so when the session list is at hand, pass the old session's cwd instead.

- [ ] **Step 5: Run the client tests**

Run: `cd client && JAVA_HOME=~/jdk-install/jdk-17.0.12+7 xvfb-run -a ./gradlew :composeApp:desktopTest`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add client/composeApp/src
git commit -m "feat: project-first New Session screen with Hermes confirm" -m "Pick a project and the top machine and account are preselected
from /x/dispatch. Hermes shows today's spend and is refused over the
cap. Orphaned or failed Claude sessions can be resumed."
```

---

### Task 10: End-to-end on the fleet set, and docs

**Files:**
- Modify: `scripts/fleet-e2e.sh`, `client/composeApp/src/desktopTest/kotlin/io/nisfeb/reins/LiveE2eTest.kt`
- Modify: `README.md`, `harness/README.md`, `TESTING.md`
- Create: `harness/harness.example.json`

**Interfaces:**
- Consumes: everything above.

- [ ] **Step 1: Add the e2e test**

In `LiveE2eTest.kt`, add a test `dispatchSuggestsAndStarts` gated like the others on `REINS_E2E=1`. Logged in to the controller (`REINS_CONTROLLER`), it polls `api.dispatch()` for up to 60 s until a project named `REINS_E2E_PROJECT` appears with `REINS_HOST` as its top machine and account `e2e` in `accounts`. Then it starts an `echo` session through `store.startSession(host, "echo", machine.path, startOpts("e2e", project, null, null))`, sends `yo`, and asserts an output containing `echo: yo`.

- [ ] **Step 2: Extend `scripts/fleet-e2e.sh`**

Before the harness starts on `~dux`:
- Write a temp harness config with `accounts: [{"id":"e2e","configDir":"/tmp/reins-e2e-claude"}]` and `projectRoots: [<a temp dir holding one `git init` repo named `e2e`>]`.
- Start the echo harness with `REINS_DRIVERS=echo REINS_ECHO_USAGE=1` and that config. `index.ts` needs a `REINS_CONFIG` env var that overrides the config path, so add it there (one line: `loadConfig(process.env.REINS_CONFIG)`).
- Pass `REINS_E2E_PROJECT=<basename of temp root>/e2e` to the gradle run.

The script already has `~fus` watch `~dux`. With the Task 3 desk, that also watches `/report`.

- [ ] **Step 3: Run the e2e**

```bash
F=~/software/personal/hoon-development/fleet/fleet
$F reset reins compiled
scripts/fleet-e2e.sh
$F reset reins compiled
```
Expected: every `LiveE2eTest` case passes, including `dispatchSuggestsAndStarts`.

- [ ] **Step 4: Write the docs**

- `harness/harness.example.json`: the config from the spec, with `"openrouterKey": ""`.
- `harness/README.md`: a "Config" section (path, mode 600, every field, `REINS_CONFIG`), an "Accounts" section (`CLAUDE_CONFIG_DIR=~/.claude-work claude /login` once per machine), a "Hermes" section (enable, key, cap, what is refused), and a "Fleet sets" section (claim, reset, release, stale release, never forced).
- `README.md`: a "Fleet dispatch" section under "Task manager" with one paragraph on the New Session flow and how machines and accounts are ranked. Link the 2026-10-12 spec in "Docs".
- `TESTING.md`: new test counts, `REINS_ECHO_USAGE`, the `dispatchSuggestsAndStarts` e2e, and "manual only: a real session on each account, a real Hermes turn". Remove the kelvin paragraph if Task 3 did not already.

Follow the prose rules: no em-dashes, no hard wrap.

- [ ] **Step 5: Run every suite once more**

```bash
scripts/offline-tests.sh
(cd harness && npm test && npm run typecheck)
(cd client && JAVA_HOME=~/jdk-install/jdk-17.0.12+7 xvfb-run -a ./gradlew :composeApp:desktopTest)
```
Expected: all pass.

- [ ] **Step 6: Commit**

```bash
git add scripts harness client README.md TESTING.md
git commit -m "test: e2e dispatch on the reins fleet set, and docs" -m "The live e2e reads a suggestion from the controller and starts an
echo session on the suggested machine and account. Docs cover the
harness config, accounts, Hermes and fleet sets."
```

---

### Task 11: Rollout (manual, gated)

No code. Each step says who acts. **Every step that touches `~ricsul-bilwyt` needs the user's explicit go at that moment.** Announce any step over 30 s before starting it, and report its result before the next one.

- [ ] **Step 1: Live checks of the two outside assumptions (the user, with Claude watching)**

1. On foundation, start one real Claude session through the harness with the echo session swapped for `claude-code` and account `personal`. In the session log, confirm a `{"claudeSession": ...}` block and a `usage` report. Check whether `utilization` arrived as a fraction or a percent (Task 4 assumes a fraction).
2. With the user's OpenRouter key in the config, run `curl -s -H "Authorization: Bearer $KEY" https://openrouter.ai/api/v1/key` and confirm `data.usage` and `data.limit_remaining`. The user runs this, so the key never passes through Claude.

Fix `toPercent` or `SpendTracker.refresh` if either differs, with a test change, before going on.

- [ ] **Step 2: Comet on foundation**

1. Boot a Groundwire comet with `curl -fsSL https://groundwire.io/install.sh | bash -s -- --skip-attestation`. The user runs this, because it is an outside install script.
2. In its dojo: `|hi ~tyr`, then `|hi ~daplyd`, then `|hi ~ricsul-bilwyt`. Each must answer before the next.
3. Install `%reins` with the README's manual flow.
4. Write `~/.config/reins/harness.json` (mode 600) from `harness/harness.example.json`, with `pier` set to the comet's pier. The user fills `openrouterKey`.
5. Log in the second account: `CLAUDE_CONFIG_DIR=~/.claude-work claude /login`.
6. Install the harness systemd user unit and start it. Check `:reins +dbug` shows `harness %up` and a filled `own`.

- [ ] **Step 3: Second machine**

Repeat Step 2 on the second machine. The user gives its name and does the logins.

- [ ] **Step 4: `~ricsul-bilwyt` (each sub-step needs an explicit go)**

1. Back up ricsul's pier. Confirm the backup's size and location with the user.
2. Install `%reins` on ricsul.
   Devices (the comets) get the new desk before the controller (ricsul), so every device has `/report` when ricsul first watches it. An inventory fact also re-tries a nacked `/report` watch.
3. On ricsul: `:reins &reins-admin [%allow ~<comet-1>]`, `[%watch-device ~<comet-1>]`, and the same for comet 2. On each comet: `:reins &reins-admin [%allow ~ricsul-bilwyt]`.
4. Log the client in to ricsul, open New Session, and start a Claude session on a small project from the suggestion.

Fleet claims: the real `fleet claim` takes over any holder, so the harness checks the claim file itself and only releases claims it holds (see `harness/src/fleet.ts`).

- [ ] **Step 5: Record**

Update the lattice entry `project/reins/fleet-dispatch` with what shipped, the comets' names and anything that differed from this plan.
