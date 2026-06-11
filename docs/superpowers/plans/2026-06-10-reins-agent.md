# reins Gall Agent Implementation Plan (Plan A of 3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

> **HARD RULES (override any skill default):**
> 1. **NEVER run `git commit`.** The user commits everything themselves (GPG-signed). At each commit checkpoint, stop and report a suggested one-line commit message instead.
> 2. **All ship work happens on the fake ships ~zod and ~tyr — NEVER on ~ricsul-bilwyt** or via the `ricsul` MCP server's desk tools (that's the production ship).
> 3. **Never boot, restart, or kill piers.** The fakes run in the user's tmux. If a pier looks wedged, stop and tell the user.

**Goal:** The `%reins` Gall agent: cluster protocol (ames), lick bridge to a host harness, session bookkeeping, plus a Node fake-harness test tool — proven end-to-end on the ~zod/~tyr fakenet.

**Architecture:** One symmetric agent per ship acting as controller (forwards commands, mirrors sessions) and host (owns the lick socket, relays to the harness daemon). Protocol details in `docs/superpowers/specs/2026-06-10-reins-design.md` — read it before starting.

**Tech Stack:** Hoon (zuse 409, Gall), Lick vane, Behn, Node ≥ 20 (test tooling only, zero deps), `-test` thread for Hoon tests.

**Sibling plans (not this document):** Plan B = TS harness daemon with claude-code driver; Plan C = Kotlin Compose client. Both consume the protocol this plan implements.

---

## Environment facts (verified 2026-06-10)

- ~zod pier: `/home/sneagan/software/zod`, HTTP port 8081, dojo in tmux pane `0:2.0`
- ~tyr pier: `/home/sneagan/software/tyr`, HTTP port 8082, dojo in tmux pane `0:8.0`
- Drive dojos with `tmux send-keys -t 0:2.0 '<command>' Enter`, read with `tmux capture-pane -t 0:2.0 -p | tail -20`. Clear a wedged input line with `C-u` then `C-k` (send-keys `C-u` literally).
- Lick socket will appear at `<pier>/.urb/dev/reins/reins.sock` once the agent is installed.
- MCP `commit-desk` (when available) hides build errors — **always read the dojo pane** for the real error after any commit.
- Hoon gotchas that have burned hours before (from project memory): `{` opens interpolation in tapes; `*?` bunts to `&`; wire/path elements are `@ta` (use `+scot`); `en:json:html` already returns `@t`; `?~`/`?=` on a wing pins it — bind a copy first if you need to mutate; build `card`s in the app, not the lib.

## Repo file structure (end state of this plan)

```
reins/
├── desk/
│   ├── sys.kelvin                  [%zuse 409]
│   ├── desk.bill                   ~[%reins]
│   ├── sur/reins.hoon              shared types (cluster + harness protocol)
│   ├── lib/reins.hoon              pure codecs: lick envelope, JSON ↔ types
│   ├── app/reins.hoon              the agent
│   ├── mar/reins/do.hoon           client/local poke mark (json grab)
│   ├── mar/reins/command.hoon      ship↔ship poke mark
│   ├── mar/reins/update.hoon       session-event fact mark (json grow)
│   ├── mar/reins/inventory.hoon    inventory fact mark (json grow)
│   └── tests/lib/reins.hoon        unit tests for the lib
├── tools/
│   ├── jamcue.mjs                  minimal jam/cue + newt framing (BigInt)
│   ├── jamcue.test.mjs             round-trip tests (node --test)
│   └── fake-harness.mjs            scripted echo harness for e2e
├── deploy.sh                       copy desk → pier, commit, install
└── docs/superpowers/{specs,plans}/ (already present)
```

---

### Task 1: Desk scaffold and deploy script

**Files:**
- Create: `desk/sys.kelvin`, `desk/desk.bill`, `deploy.sh`, `.gitignore`

- [ ] **Step 1: Write the desk metadata**

`desk/sys.kelvin` (exactly one line):
```
[%zuse 409]
```

`desk/desk.bill`:
```
~[%reins]
```

`.gitignore`:
```
node_modules/
```

- [ ] **Step 2: Write deploy.sh**

```bash
#!/usr/bin/env bash
# deploy.sh <zod|tyr> [--install]
# Copies desk/ into the named fake ship's mounted %reins desk and commits.
set -euo pipefail
SHIP="${1:?usage: deploy.sh <zod|tyr> [--install]}"
case "$SHIP" in
  zod) PIER=/home/sneagan/software/zod; PANE=0:2.0 ;;
  tyr) PIER=/home/sneagan/software/tyr; PANE=0:8.0 ;;
  *) echo "unknown ship $SHIP"; exit 1 ;;
esac
SRC="$(cd "$(dirname "$0")" && pwd)/desk"

dojo() {
  tmux send-keys -t "$PANE" "$1" Enter
  sleep 3
}

if [ ! -d "$PIER/reins" ]; then
  echo ">> creating and mounting %reins on ~$SHIP"
  dojo '|new-desk %reins'
  dojo '|mount %reins'
  sleep 2
fi

# rsync, never rm -rf the mount (deploy-rsync-safety): exclude nothing, delete
# only files we manage; --delete is safe because the desk is ours entirely.
rsync -a --delete \
  --exclude='.urb' \
  "$SRC"/ "$PIER/reins/"

dojo '|commit %reins'
if [ "${2:-}" = "--install" ]; then
  dojo '|install our %reins'
fi
echo ">> done. Check the dojo pane for build errors:"
tmux capture-pane -t "$PANE" -p | tail -8
```

- [ ] **Step 3: Make it executable and deploy the empty desk to ~zod**

Run: `chmod +x deploy.sh && ./deploy.sh zod`
Expected: dojo pane tail shows `+ /~zod/reins/.../sys/kelvin` (or similar commit output) and **no** `%ford` errors. `|new-desk` seeds the desk with the base marks (`hoon`, `noun`, `txt`, `json`, etc.), which we rely on.

Note: `|new-desk` does not include `lib/default-agent.hoon` or `lib/dbug.hoon`. Copy them once from the base desk:

Run:
```bash
tmux send-keys -t 0:2.0 '|mount %base' Enter && sleep 3
mkdir -p desk/lib
cp /home/sneagan/software/zod/base/lib/default-agent.hoon desk/lib/
cp /home/sneagan/software/zod/base/lib/dbug.hoon desk/lib/
./deploy.sh zod
```
Expected: commit succeeds.

- [ ] **Step 4: Commit checkpoint**

STOP. Suggest to the user: `chore: desk scaffold and fake-ship deploy script`

---

### Task 2: Shared types (`sur/reins.hoon`)

**Files:**
- Create: `desk/sur/reins.hoon`

- [ ] **Step 1: Write the structure file**

```hoon
::  reins: shared types for the cluster + harness protocol
::
|%
::  session id: minted by the controller, unique without coordination
+$  sid  [controller=ship key=@uv]
::  agent descriptor reported by the harness; meta is raw JSON text
+$  agent-desc  [id=@ta typ=@t name=@t meta=@t]
+$  verdict  ?(%allow %deny)
::  ship → ship (controller → host), mark %reins-command
+$  command
  $%  [%start-session =sid agent-id=@ta cwd=@t opts=@t]
      [%send-turn =sid text=@t]
      [%answer-permission =sid req-id=@t =verdict]
      [%end-session =sid]
  ==
::  client/dojo → own ship, mark %reins-do
+$  do  [host=ship cmd=command]
::  local admin, mark %noun
+$  admin
  $%  [%allow =ship]
      [%disallow =ship]
  ==
+$  sess-status
  ?(%starting %running %done %failed %killed %orphaned %unreachable)
::  one entry in a session's event log
+$  event
  $%  [%output content=@t]                          ::  raw JSON block
      [%permission-request req-id=@t tool=@t input=@t]
      [%status status=sess-status detail=@t]
  ==
+$  session
  $:  =sid
      host=ship
      agent-id=@ta
      cwd=@t
      status=sess-status
      created=@da
      finished=(unit @da)
      log=(list [seq=@ud =event])                   ::  newest first
      next-seq=@ud
  ==
::  fact on /session/<controller>/<key>, mark %reins-update
+$  update  [=sid seq=@ud =event]
+$  device  [online=? harness=?(%up %down %unknown)]
::  parsed harness → ship messages (lick payload bodies)
+$  hello
  [version=@ud drivers=(list @t) agents=(list agent-desc) live=(list sid)]
+$  h-event
  $%  [%hello =hello]
      [%inventory agents=(list agent-desc)]
      [%output =sid content=@t]
      [%permission-request =sid req-id=@t tool=@t input=@t]
      [%status =sid status=sess-status detail=@t]
      [%error req-id=@t msg=@t]
  ==
::  fact on /inventory, mark %reins-inventory
+$  inventory-update  [harness=?(%up %down) agents=(list agent-desc)]
--
```

- [ ] **Step 2: Deploy and verify it builds**

Run: `./deploy.sh zod`
Expected: clean commit in the dojo pane. A `%ford` stack trace means a syntax error — fix before proceeding.

- [ ] **Step 3: Commit checkpoint**

STOP. Suggest: `feat: cluster and harness protocol types`

---

### Task 3: Lick envelope codec (`lib/reins.hoon`), TDD

**Files:**
- Create: `desk/lib/reins.hoon`
- Create: `desk/tests/lib/reins.hoon`

- [ ] **Step 1: Write the failing tests**

`desk/tests/lib/reins.hoon`:
```hoon
/+  *test, reins
|%
++  test-env-roundtrip
  =/  body=json  [%o (malt ~[['action' [%s 'kill']]])]
  =/  txt  (en-env:reins 'req-1' 'req' body)
  %+  expect-eq
    !>  `[1 'req-1' 'req' body]
    !>  (de-env:reins txt)
::
++  test-env-rejects-garbage
  ;:  weld
    %+  expect-eq  !>(~)
    !>  (de-env:reins 'not json at all')
  ::
    %+  expect-eq  !>(~)
    !>  (de-env:reins '{"v":1,"id":"x"}')      ::  missing fields
  ==
--
```

- [ ] **Step 2: Write a stub lib so the test compiles but fails**

`desk/lib/reins.hoon`:
```hoon
::  reins: pure codecs for the lick envelope and JSON wire formats
::
/-  reins
|%
++  en-env
  |=  [id=@t kind=@t body=json]
  ^-  @t
  ''
::
++  de-env
  |=  txt=@t
  ^-  (unit [v=@ud id=@t kind=@t body=json])
  ~
--
```

- [ ] **Step 3: Deploy and run the tests — verify they fail**

Run: `./deploy.sh zod` then
`tmux send-keys -t 0:2.0 '-test %/tests/lib ~' Enter && sleep 8 && tmux capture-pane -t 0:2.0 -p | tail -15`
Expected: `FAILED` for `test-env-roundtrip` (the stub returns `~`/`''`). If the test runner wedges with a `read-at-tako` clay error after many rapid commits, that's the known ford-cache degradation — STOP and ask the user to restart the pier; do not do it yourself.

- [ ] **Step 4: Implement the envelope codec**

Replace the two stub arms in `desk/lib/reins.hoon`:
```hoon
++  en-env
  |=  [id=@t kind=@t body=json]
  ^-  @t
  %-  en:json:html
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['v' [%n '1']]
      ['id' [%s id]]
      ['kind' [%s kind]]
      ['body' body]
  ==
::
++  de-env
  |=  txt=@t
  ^-  (unit [v=@ud id=@t kind=@t body=json])
  ?~  jon=(de:json:html txt)  ~
  ?.  ?=([%o *] u.jon)  ~
  =/  m  p.u.jon
  =/  v   (~(get by m) 'v')
  =/  id  (~(get by m) 'id')
  =/  ki  (~(get by m) 'kind')
  =/  bo  (~(get by m) 'body')
  ?.  &(?=([~ %n *] v) ?=([~ %s *] id) ?=([~ %s *] ki) ?=(^ bo))  ~
  ?~  num=(rush p.u.v dem)  ~
  `[u.num p.u.id p.u.ki u.bo]
--
```

- [ ] **Step 5: Deploy, run tests, verify they pass**

Run: `./deploy.sh zod`, then the same `-test` command as Step 3.
Expected: `built   /tests/lib/reins/hoon` then `OK` for both tests.

- [ ] **Step 6: Commit checkpoint**

STOP. Suggest: `feat: lick envelope encode/decode`

---

### Task 4: JSON codecs for the wire types, TDD

**Files:**
- Modify: `desk/lib/reins.hoon` (append arms before the final `--`)
- Modify: `desk/tests/lib/reins.hoon` (append tests before the final `--`)

- [ ] **Step 1: Append the failing tests**

Add to `desk/tests/lib/reins.hoon`:
```hoon
++  test-sid-roundtrip
  =/  s=sid:reins  [~zod 0v3.gg5ad]
  %+  expect-eq
    !>  `s
    !>  (de-sid:reins (en-sid:reins s))
::
++  test-de-h-event-output
  =/  body=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['type' [%s 'output']]
        ['sid' (en-sid:reins [~zod 0v1])]
        ['content' [%s '{"text":"hi"}']]
    ==
  %+  expect-eq
    !>  `(unit h-event:reins)``[%output [~zod 0v1] '{"text":"hi"}']
    !>  (de-h-event:reins body)
::
++  test-de-h-event-hello
  =/  agent=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['id' [%s 'claude-code']]
        ['type' [%s 'claude-code']]
        ['name' [%s 'Claude Code']]
        ['meta' [%s '{}']]
    ==
  =/  body=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['type' [%s 'hello']]
        ['version' [%n '1']]
        ['drivers' [%a [%s 'claude-code'] ~]]
        ['agents' [%a agent ~]]
        ['live' [%a ~]]
    ==
  %+  expect-eq
    !>  ^-  (unit h-event:reins)
        `[%hello 1 ~['claude-code'] ~[[%claude-code 'claude-code' 'Claude Code' '{}']] ~]
    !>  (de-h-event:reins body)
::
++  test-en-harness-req-send
  =/  cmd=command:reins  [%send-turn [~zod 0v1] 'hello there']
  =/  jon  (en-harness-req:reins cmd)
  =/  got  (de-env:reins (en-env:reins 'x' 'req' jon))
  %+  expect-eq
    !>  %.y
    !>  ?=(^ got)
--
```

- [ ] **Step 2: Run tests, verify the new ones fail to build**

Run: `./deploy.sh zod` then the `-test` command.
Expected: build failure (`en-sid` not defined) shown in the dojo pane. That is the expected "red".

- [ ] **Step 3: Implement the codecs**

Append to `desk/lib/reins.hoon` (before the final `--`):
```hoon
::  +en-sid / +de-sid
::
++  en-sid
  |=  s=sid:reins
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['controller' [%s (scot %p controller.s)]]
      ['key' [%s (scot %uv key.s)]]
  ==
::
++  de-sid
  |=  jon=json
  ^-  (unit sid:reins)
  ?.  ?=([%o *] jon)  ~
  =/  c  (~(get by p.jon) 'controller')
  =/  k  (~(get by p.jon) 'key')
  ?.  &(?=([~ %s *] c) ?=([~ %s *] k))  ~
  =/  pc  (slaw %p p.u.c)
  =/  pk  (slaw %uv p.u.k)
  ?:  |(?=(~ pc) ?=(~ pk))  ~
  `[(need pc) (need pk)]
::  +so-at: fetch a string field from an object
::
++  so-at
  |=  [m=(map @t json) key=@t]
  ^-  (unit @t)
  =/  v  (~(get by m) key)
  ?.  ?=([~ %s *] v)  ~
  `p.u.v
::  +de-status: harness-legal statuses only
::
++  de-status
  |=  t=@t
  ^-  (unit sess-status:reins)
  ?+  t  ~
    %'running'  `%running
    %'done'     `%done
    %'failed'   `%failed
    %'killed'   `%killed
  ==
::  +de-agent-desc
::
++  de-agent-desc
  |=  jon=json
  ^-  (unit agent-desc:reins)
  ?.  ?=([%o *] jon)  ~
  =/  id  (so-at p.jon 'id')
  =/  ty  (so-at p.jon 'type')
  =/  nm  (so-at p.jon 'name')
  =/  me  (so-at p.jon 'meta')
  ?:  |(?=(~ id) ?=(~ ty) ?=(~ nm) ?=(~ me))  ~
  `[`@ta`(need id) (need ty) (need nm) (need me)]
::  +de-h-event: parse a harness event body
::
++  de-h-event
  |=  jon=json
  ^-  (unit h-event:reins)
  ?.  ?=([%o *] jon)  ~
  =/  m  p.jon
  =/  typ  (so-at m 'type')
  ?~  typ  ~
  ?+    u.typ  ~
      %'hello'
    =/  ver  (~(get by m) 'version')
    ?.  ?=([~ %n *] ver)  ~
    ?~  num=(rush p.u.ver dem)  ~
    =/  drv  (~(get by m) 'drivers')
    ?.  ?=([~ %a *] drv)  ~
    =/  drivers
      %+  murn  p.u.drv
      |=(j=json ?:(?=([%s *] j) `p.j ~))
    =/  ags  (~(get by m) 'agents')
    ?.  ?=([~ %a *] ags)  ~
    =/  agents  (murn p.u.ags de-agent-desc)
    =/  lv  (~(get by m) 'live')
    ?.  ?=([~ %a *] lv)  ~
    =/  live  (murn p.u.lv de-sid)
    `[%hello u.num drivers agents live]
  ::
      %'inventory'
    =/  ags  (~(get by m) 'agents')
    ?.  ?=([~ %a *] ags)  ~
    `[%inventory (murn p.u.ags de-agent-desc)]
  ::
      %'output'
    =/  s  (de-sid (fall (~(get by m) 'sid') ~))
    =/  ct  (so-at m 'content')
    ?:  |(?=(~ s) ?=(~ ct))  ~
    `[%output (need s) (need ct)]
  ::
      %'permission-request'
    =/  s   (de-sid (fall (~(get by m) 'sid') ~))
    =/  rq  (so-at m 'reqId')
    =/  tl  (so-at m 'tool')
    =/  in  (so-at m 'input')
    ?:  |(?=(~ s) ?=(~ rq) ?=(~ tl) ?=(~ in))  ~
    `[%permission-request (need s) (need rq) (need tl) (need in)]
  ::
      %'status'
    =/  s   (de-sid (fall (~(get by m) 'sid') ~))
    =/  st  (so-at m 'status')
    ?:  |(?=(~ s) ?=(~ st))  ~
    ?~  sta=(de-status (need st))  ~
    `[%status (need s) u.sta (fall (so-at m 'detail') '')]
  ::
      %'error'
    `[%error (fall (so-at m 'reqId') '') (fall (so-at m 'msg') '')]
  ==
::  +en-harness-req: command → req body for the harness
::
++  en-harness-req
  |=  cmd=command:reins
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  ?-    -.cmd
      %start-session
    :~  ['action' [%s 'start']]
        ['sid' (en-sid sid.cmd)]
        ['agentId' [%s `@t`agent-id.cmd]]
        ['cwd' [%s cwd.cmd]]
        ['opts' [%s opts.cmd]]
    ==
  ::
      %send-turn
    :~  ['action' [%s 'send']]
        ['sid' (en-sid sid.cmd)]
        ['text' [%s text.cmd]]
    ==
  ::
      %answer-permission
    :~  ['action' [%s 'permission']]
        ['sid' (en-sid sid.cmd)]
        ['reqId' [%s req-id.cmd]]
        ['verdict' [%s ?:(?=(%allow verdict.cmd) 'allow' 'deny')]]
    ==
  ::
      %end-session
    :~  ['action' [%s 'kill']]
        ['sid' (en-sid sid.cmd)]
    ==
  ==
::  +en-event / +en-update / +en-inventory: outbound JSON (facts + scries)
::
++  en-event
  |=  e=event:reins
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  ?-    -.e
      %output
    ~[['type' [%s 'output']] ['content' [%s content.e]]]
  ::
      %permission-request
    :~  ['type' [%s 'permission-request']]
        ['reqId' [%s req-id.e]]
        ['tool' [%s tool.e]]
        ['input' [%s input.e]]
    ==
  ::
      %status
    :~  ['type' [%s 'status']]
        ['status' [%s `@t`status.e]]
        ['detail' [%s detail.e]]
    ==
  ==
::
++  en-update
  |=  u=update:reins
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['sid' (en-sid sid.u)]
      ['seq' [%n (scot %ud seq.u)]]
      ['event' (en-event event.u)]
  ==
::
++  en-agent-desc
  |=  a=agent-desc:reins
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['id' [%s `@t`id.a]]
      ['type' [%s typ.a]]
      ['name' [%s name.a]]
      ['meta' [%s meta.a]]
  ==
::
++  en-inventory
  |=  i=inventory-update:reins
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['harness' [%s `@t`harness.i]]
      ['agents' [%a (turn agents.i en-agent-desc)]]
  ==
::  +de-do: client poke body {host: "~tyr", command: {…}}
::
++  de-do
  |=  jon=json
  ^-  (unit do:reins)
  ?.  ?=([%o *] jon)  ~
  =/  h  (so-at p.jon 'host')
  ?~  h  ~
  ?~  hs=(slaw %p u.h)  ~
  =/  c  (~(get by p.jon) 'command')
  ?~  c  ~
  ?~  cmd=(de-command u.c)  ~
  `[u.hs u.cmd]
::
++  de-command
  |=  jon=json
  ^-  (unit command:reins)
  ?.  ?=([%o *] jon)  ~
  =/  m  p.jon
  =/  act  (so-at m 'action')
  ?~  act  ~
  =/  s  (de-sid (fall (~(get by m) 'sid') ~))
  ?~  s  ~
  ?+    u.act  ~
      %'start-session'
    =/  ag  (so-at m 'agentId')
    ?~  ag  ~
    :^  ~  %start-session  u.s
    [`@ta`u.ag (fall (so-at m 'cwd') '') (fall (so-at m 'opts') '{}')]
  ::
      %'send-turn'
    =/  tx  (so-at m 'text')
    ?~  tx  ~
    `[%send-turn u.s u.tx]
  ::
      %'answer-permission'
    =/  rq  (so-at m 'reqId')
    =/  vd  (so-at m 'verdict')
    ?:  |(?=(~ rq) ?=(~ vd))  ~
    =/  v=(unit verdict:reins)
      ?+  (need vd)  ~
        %'allow'  `%allow
        %'deny'   `%deny
      ==
    ?~  v  ~
    `[%answer-permission u.s (need rq) u.v]
  ::
      %'end-session'
    `[%end-session u.s]
  ==
```

- [ ] **Step 4: Deploy, run tests, verify all pass**

Run: `./deploy.sh zod` then the `-test` command.
Expected: `OK` for all six tests.

- [ ] **Step 5: Commit checkpoint**

STOP. Suggest: `feat: JSON codecs for cluster and harness wire types`

---

### Task 5: Mark files

**Files:**
- Create: `desk/mar/reins/do.hoon`, `desk/mar/reins/command.hoon`, `desk/mar/reins/update.hoon`, `desk/mar/reins/inventory.hoon`

- [ ] **Step 1: Write the four marks**

`desk/mar/reins/do.hoon` (client pokes arrive as JSON through Eyre):
```hoon
/-  reins
/+  lib=reins
|_  =do:reins
++  grab
  |%
  ++  noun  do:reins
  ++  json  |=(j=^json (need (de-do:lib j)))
  --
++  grow
  |%
  ++  noun  do
  --
++  grad  %noun
--
```

`desk/mar/reins/command.hoon` (ship↔ship, noun only):
```hoon
/-  reins
|_  =command:reins
++  grab
  |%
  ++  noun  command:reins
  --
++  grow
  |%
  ++  noun  command
  --
++  grad  %noun
--
```

`desk/mar/reins/update.hoon` (facts; grows to JSON for Eyre clients):
```hoon
/-  reins
/+  lib=reins
|_  =update:reins
++  grab
  |%
  ++  noun  update:reins
  --
++  grow
  |%
  ++  noun  update
  ++  json  (en-update:lib update)
  --
++  grad  %noun
--
```

`desk/mar/reins/inventory.hoon`:
```hoon
/-  reins
/+  lib=reins
|_  inv=inventory-update:reins
++  grab
  |%
  ++  noun  inventory-update:reins
  --
++  grow
  |%
  ++  noun  inv
  ++  json  (en-inventory:lib inv)
  --
++  grad  %noun
--
```

- [ ] **Step 2: Deploy and verify the marks build**

Run: `./deploy.sh zod`
Expected: clean commit. Mark build errors surface here as `%ford` traces naming the mar file.

- [ ] **Step 3: Commit checkpoint**

STOP. Suggest: `feat: poke and fact marks`

---

### Task 6: Agent skeleton — state, lick socket, admin pokes

**Files:**
- Create: `desk/app/reins.hoon`

- [ ] **Step 1: Write the skeleton agent**

```hoon
::  reins: command AI agents across a cluster of urbit-bearing machines
::
::    symmetric agent: controller role (forwards commands over ames,
::    mirrors sessions) + host role (owns the lick socket, relays to
::    the local harness daemon). protocol: sur/reins.hoon, spec in repo.
::
/-  reins
/+  lib=reins, default-agent, dbug
|%
+$  versioned-state  $%(state-0)
+$  state-0
  $:  %0
      allow=(set ship)
      harness=?(%up %down)
      inventory=(list agent-desc:reins)
      hosted=(map sid:reins session:reins)
      devices=(map ship device:reins)
      mirrored=(map sid:reins session:reins)
      pending=(map @uv [=ship sid=(unit sid:reins) deadline=@da])
  ==
+$  card  card:agent:gall
--
%-  agent:dbug
=|  state-0
=*  state  -
^-  agent:gall
|_  =bowl:gall
+*  this  .
    def   ~(. (default-agent this %|) bowl)
::
++  on-init
  ^-  (quip card _this)
  :_  this
  [%pass /lick %arvo %l %spin /'reins.sock']~
::
++  on-save  !>(state)
::
++  on-load
  |=  old-vase=vase
  ^-  (quip card _this)
  =/  old  ((soft versioned-state) q.old-vase)
  ?~  old  on-init
  ?-  -.u.old
    %0  [[%pass /lick %arvo %l %spin /'reins.sock']~ this(state u.old)]
  ==
::
++  on-poke
  |=  [=mark =vase]
  ^-  (quip card _this)
  ?+    mark  (on-poke:def mark vase)
      %noun
    ?>  =(our.bowl src.bowl)
    =/  act  ;;(admin:reins q.vase)
    ?-    -.act
        %allow
      `this(allow (~(put in allow) ship.act))
    ::
        %disallow
      :_  %_  this
            allow    (~(del in allow) ship.act)
            devices  (~(del by devices) ship.act)
          ==
      %+  murn  ~(tap by sup.bowl)
      |=  [=duct [=ship =path]]
      ^-  (unit card)
      ?.  =(ship ship.act)  ~
      `[%give %kick ~[path] `ship]
    ==
  ==
::
++  on-watch  on-watch:def
++  on-leave  on-leave:def
++  on-peek   on-peek:def
++  on-agent  on-agent:def
::
++  on-arvo
  |=  [=wire sign=sign-arvo]
  ^-  (quip card _this)
  ?:  ?=([%lick %soak *] sign)
    =/  pay  [mark noun]:sign
    ?+    pay  `this
      [%connect ~]     ((slog 'reins: harness connected' ~) `this(harness %up))
      [%disconnect ~]  ((slog 'reins: harness disconnected' ~) `this(harness %down))
      [%error *]       ((slog leaf+"reins: lick {(trip ;;(@t +.pay))}" ~) `this)
    ==
  (on-arvo:def wire sign)
::
++  on-fail   on-fail:def
--
```

- [ ] **Step 2: Deploy with install and verify the socket exists**

Run: `./deploy.sh zod --install && sleep 5 && ls -la /home/sneagan/software/zod/.urb/dev/reins/`
Expected: `reins.sock` listed. If install failed, read the dojo pane.

- [ ] **Step 3: Verify admin pokes from the dojo**

Run: `tmux send-keys -t 0:2.0 ':reins [%allow ~tyr]' Enter && sleep 2 && tmux send-keys -t 0:2.0 ':reins +dbug [%state %allow]' Enter && sleep 2 && tmux capture-pane -t 0:2.0 -p | tail -6`
Expected: dbug output showing `{~tyr}` in `allow`.

- [ ] **Step 4: Commit checkpoint**

STOP. Suggest: `feat: agent skeleton with lick socket and allowlist`

---

### Task 7: jam/cue + newt framing in Node (test tooling), TDD

**Files:**
- Create: `tools/jamcue.mjs`, `tools/jamcue.test.mjs`

No npm dependencies: ~120 lines of BigInt bit-twiddling. (`@urbit/nockjs@1.6.0` exists as a fallback if this proves buggy — but zero-dep keeps the tool hermetic.)

- [ ] **Step 1: Write the failing round-trip tests**

`tools/jamcue.test.mjs`:
```js
import test from 'node:test';
import assert from 'node:assert/strict';
import { jam, cue, cordToString, stringToCord, frame, deframe } from './jamcue.mjs';

test('atom round-trip', () => {
  for (const n of [0n, 1n, 2n, 19n, 581949843n, 2n ** 200n + 7n]) {
    assert.equal(cue(jam(n)), n);
  }
});

test('cell round-trip', () => {
  const noun = [1n, [2n, 3n]];
  assert.deepEqual(cue(jam(noun)), noun);
});

test('known vector: jam(0) is 2', () => {
  // jam of atom 0 = bits "1" then "1" → 0b10? canonical: jam(0) == 2
  assert.equal(jam(0n), 2n);
});

test('known vector: jam([0 0]) is 0b1100_1', () => {
  // cell tag "01" + mat(0)="1" twice → bits 1,0,1,1 LSB-first → 0b1101 = 13?
  // Authoritative check: in dojo, `(jam [0 0])` → 817? No: verify live below.
  // This test pins OUR implementation against the dojo (Step 4).
  assert.equal(typeof jam([0n, 0n]), 'bigint');
});

test('cord conversion', () => {
  assert.equal(cordToString(stringToCord('reins')), 'reins');
});

test('newt frame round-trip', () => {
  const noun = [stringToCord('reins'), stringToCord('{"v":1}')];
  const { noun: out, rest } = deframe(frame(noun));
  assert.deepEqual(out, noun);
  assert.equal(rest.length, 0);
});
```

- [ ] **Step 2: Run tests, verify they fail**

Run: `node --test tools/`
Expected: failures — module doesn't exist.

- [ ] **Step 3: Implement jamcue.mjs**

```js
// Minimal jam/cue (urbit noun serialization) + lick newt framing.
// Nouns: bigint (atom) | [noun, noun] (cell).

class BitWriter {
  constructor() { this.bits = []; }
  bit(b) { this.bits.push(b ? 1 : 0); }
  // write `len` low bits of bigint n, LSB first
  num(n, len) { for (let i = 0n; i < len; i++) this.bit((n >> i) & 1n); }
  toBigInt() {
    let out = 0n;
    for (let i = this.bits.length - 1; i >= 0; i--) out = (out << 1n) | BigInt(this.bits[i]);
    return out;
  }
}
class BitReader {
  constructor(n) { this.n = n; this.pos = 0n; }
  bit() { const b = (this.n >> this.pos) & 1n; this.pos++; return b; }
  num(len) {
    let out = 0n;
    for (let i = 0n; i < len; i++) out |= this.bit() << i;
    return out;
  }
}

const bitLength = (n) => (n === 0n ? 0n : BigInt(n.toString(2).length));

// mat: length-prefixed atom encoding
function mat(w, a) {
  if (a === 0n) { w.bit(1); return; }
  const b = bitLength(a);
  const c = bitLength(b);
  for (let i = 0n; i < c; i++) w.bit(0);
  w.bit(1);
  w.num(b & ((1n << (c - 1n)) - 1n), c - 1n); // b minus its leading 1 bit
  w.num(a, b);
}
function rub(r) {
  let c = 0n;
  while (r.bit() === 0n) c++;
  if (c === 0n) return 0n;
  const lowers = r.num(c - 1n);
  const b = lowers | (1n << (c - 1n));
  return r.num(b);
}

export function jam(noun) {
  const w = new BitWriter();
  const go = (n) => {
    if (typeof n === 'bigint') { w.bit(0); mat(w, n); }
    else { w.bit(1); w.bit(0); go(n[0]); go(n[1]); }
  };
  go(noun);
  return w.toBigInt();
}

export function cue(n) {
  const r = new BitReader(n);
  const refs = new Map();
  const go = () => {
    const start = r.pos;
    if (r.bit() === 0n) {                 // atom
      const a = rub(r);
      refs.set(start, a);
      return a;
    }
    if (r.bit() === 0n) {                 // cell
      const head = go(); const tail = go();
      const cell = [head, tail];
      refs.set(start, cell);
      return cell;
    }
    const at = rub(r);                    // backref
    if (!refs.has(at)) throw new Error(`cue: bad backref ${at}`);
    return refs.get(at);
  };
  return go();
}

// cords: utf-8 bytes as a little-endian bigint
export function stringToCord(s) {
  const bytes = new TextEncoder().encode(s);
  let n = 0n;
  for (let i = bytes.length - 1; i >= 0; i--) n = (n << 8n) | BigInt(bytes[i]);
  return n;
}
export function cordToString(n) {
  const bytes = [];
  while (n > 0n) { bytes.push(Number(n & 0xffn)); n >>= 8n; }
  return new TextDecoder().decode(Uint8Array.from(bytes));
}

// lick newt framing: [1B version=0][4B LE byte-length][jam bytes LE]
function bigintToBytesLE(n) {
  const bytes = [];
  while (n > 0n) { bytes.push(Number(n & 0xffn)); n >>= 8n; }
  return Uint8Array.from(bytes);
}
function bytesLEToBigint(bytes) {
  let n = 0n;
  for (let i = bytes.length - 1; i >= 0; i--) n = (n << 8n) | BigInt(bytes[i]);
  return n;
}

export function frame(noun) {
  const body = bigintToBytesLE(jam(noun));
  const out = new Uint8Array(5 + body.length);
  out[0] = 0;
  new DataView(out.buffer).setUint32(1, body.length, true);
  out.set(body, 5);
  return out;
}
// returns { noun, rest } — rest is unconsumed bytes (next frame), or null
// if the buffer doesn't yet hold a whole frame.
export function deframe(buf) {
  if (buf.length < 5) return null;
  const len = new DataView(buf.buffer, buf.byteOffset).getUint32(1, true);
  if (buf.length < 5 + len) return null;
  const noun = cue(bytesLEToBigint(buf.subarray(5, 5 + len)));
  return { noun, rest: buf.subarray(5 + len) };
}
```

- [ ] **Step 4: Run tests, verify pass, then pin against the dojo**

Run: `node --test tools/`
Expected: all pass.

Then verify our jam agrees with the real one. In the dojo:
`tmux send-keys -t 0:2.0 '(jam [%reins \'hello\'])' Enter && sleep 2 && tmux capture-pane -t 0:2.0 -p | tail -3`
and compare with: `node -e "import('./tools/jamcue.mjs').then(m => console.log(m.jam([m.stringToCord('reins'), m.stringToCord('hello')])))"`.
Expected: the same number (dojo prints with dot separators every 3 digits — strip them). **If they disagree, the JS is wrong — fix before proceeding.** Add the agreed value as a constant assertion in `jamcue.test.mjs`, replacing the placeholder `known vector: jam([0 0])` test body.

- [ ] **Step 5: Commit checkpoint**

STOP. Suggest: `feat: zero-dep jam/cue and newt framing for test tooling`

---

### Task 8: Fake harness tool

**Files:**
- Create: `tools/fake-harness.mjs`

- [ ] **Step 1: Write the fake harness**

Scripted echo agent: says hello, acks session starts, echoes turns; a turn containing `permit` triggers a permission request whose answer produces a final output.

```js
// fake-harness.mjs <pier-path>
// Connects to <pier>/.urb/dev/reins/reins.sock and plays a scripted
// echo agent for end-to-end tests. Zero tokens, deterministic.
import net from 'node:net';
import { jam, cue, frame, deframe, stringToCord, cordToString } from './jamcue.mjs';

const pier = process.argv[2];
if (!pier) { console.error('usage: fake-harness.mjs <pier-path>'); process.exit(1); }
const sockPath = `${pier}/.urb/dev/reins/reins.sock`;

const sock = net.connect(sockPath, () => {
  console.log(`connected to ${sockPath}`);
  sendEvent({
    type: 'hello', version: 1, drivers: ['echo'],
    agents: [{ id: 'echo', type: 'echo', name: 'Echo Agent', meta: '{}' }],
    live: [],
  });
});

let inbuf = new Uint8Array(0);
let evId = 0;

function sendEvent(body) {
  const env = JSON.stringify({ v: 1, id: `ev-${evId++}`, kind: 'event', body });
  sock.write(frame([stringToCord('reins'), stringToCord(env)]));
  console.log('>>', env);
}

sock.on('data', (chunk) => {
  const merged = new Uint8Array(inbuf.length + chunk.length);
  merged.set(inbuf); merged.set(chunk, inbuf.length);
  inbuf = merged;
  for (;;) {
    const got = deframe(inbuf);
    if (!got) break;
    inbuf = got.rest;
    handle(got.noun);
  }
});

function handle(noun) {
  // expect cell [mark-cord envelope-cord]
  if (typeof noun === 'bigint') return console.log('<< unexpected atom');
  const env = JSON.parse(cordToString(noun[1]));
  console.log('<<', JSON.stringify(env));
  if (env.kind !== 'req') return;
  const b = env.body;
  switch (b.action) {
    case 'start':
      sendEvent({ type: 'status', sid: b.sid, status: 'running', detail: '' });
      break;
    case 'send':
      if (b.text.includes('permit')) {
        sendEvent({ type: 'permission-request', sid: b.sid, reqId: 'perm-1',
                    tool: 'dangerous-tool', input: '{"arg":1}' });
      } else {
        sendEvent({ type: 'output', sid: b.sid,
                    content: JSON.stringify({ text: `echo: ${b.text}` }) });
        sendEvent({ type: 'status', sid: b.sid, status: 'running', detail: 'turn done' });
      }
      break;
    case 'permission':
      sendEvent({ type: 'output', sid: b.sid,
                  content: JSON.stringify({ text: `permission ${b.verdict} received` }) });
      break;
    case 'kill':
      sendEvent({ type: 'status', sid: b.sid, status: 'killed', detail: '' });
      break;
  }
}

sock.on('error', (e) => { console.error('socket error:', e.message); process.exit(1); });
sock.on('close', () => { console.log('socket closed'); process.exit(0); });
```

- [ ] **Step 2: Run it against ~zod, verify the connect signal**

Run (background it): `node tools/fake-harness.mjs /home/sneagan/software/zod &`
Expected stdout: `connected to …reins.sock` then `>> {"v":1,…"hello"…}`.
Then: `tmux capture-pane -t 0:2.0 -p | tail -4`
Expected: `reins: harness connected` in the dojo. (The hello event is not yet parsed by the agent — that's Task 9.) Kill the background process when done; expect `reins: harness disconnected` in the dojo.

- [ ] **Step 3: Commit checkpoint**

STOP. Suggest: `feat: scripted fake harness for end-to-end tests`

---

### Task 9: Host role — harness events, sessions, subscriptions, scries

**Files:**
- Modify: `desk/app/reins.hoon`

- [ ] **Step 1: Add helper arms**

Add a helper section at the bottom of the agent door (after `++ on-fail`, before the final `--`). These run in the agent (need `bowl`), so they live here, not in the lib:

```hoon
::  +allowed: cluster auth
::
++  allowed
  |=  who=ship
  ^-  ?
  |(=(our.bowl who) (~(has in allow) who))
::  +sess-path: subscription path for a session
::
++  sess-path
  |=  s=sid:reins
  ^-  path
  /session/(scot %p controller.s)/(scot %uv key.s)
::  +spit-req: send one envelope to the harness
::
++  spit-req
  |=  body=json
  ^-  card
  =/  env  (en-env:lib (scot %da now.bowl) 'req' body)
  [%pass /spit %arvo %l %spit /'reins.sock' %reins env]
::  +emit-event: append to a hosted session's log + fact to watchers
::
++  emit-event
  |=  [s=sid:reins e=event:reins]
  ^-  (quip card _this)
  =/  cur  (~(get by hosted) s)
  ?~  cur  `this
  =/  seq  next-seq.u.cur
  =/  upd=update:reins  [s seq e]
  =/  fin=(unit @da)
    ?:  ?&  ?=(%status -.e)
            ?=(?(%done %failed %killed) status.e)
        ==
      `now.bowl
    finished.u.cur
  =/  new=session:reins
    %_  u.cur
      log       [[seq e] log.u.cur]
      next-seq  +(seq)
      finished  fin
      status    ?:(?=(%status -.e) status.e status.u.cur)
    ==
  :_  this(hosted (~(put by hosted) s new))
  [%give %fact ~[(sess-path s)] %reins-update !>(upd)]~
::  +fact-inventory: push inventory to /inventory watchers
::
++  fact-inventory
  ^-  card
  =/  inv=inventory-update:reins  [harness inventory]
  [%give %fact ~[/inventory] %reins-inventory !>(inv)]
```

- [ ] **Step 2: Replace `++on-arvo` with full soak handling**

```hoon
++  on-arvo
  |=  [=wire sign=sign-arvo]
  ^-  (quip card _this)
  ?:  ?=([%lick %soak *] sign)
    =/  pay  [mark noun]:sign
    ?+    pay  `this
        [%connect ~]
      `this(harness %up)
    ::
        [%disconnect ~]
      =^  cards  this  orphan-live
      [[fact-inventory cards] this(harness %down)]
    ::
        [%error *]
      ((slog leaf+"reins: lick {(trip ;;(@t +.pay))}" ~) `this)
    ::
        [%reins *]
      =/  txt  ((soft @t) +.pay)
      ?~  txt  ((slog 'reins: non-cord lick payload' ~) `this)
      (handle-harness u.txt)
    ==
  (on-arvo:def wire sign)
```

- [ ] **Step 3: Add the harness-event handlers (helper section)**

```hoon
::  +orphan-live: harness gone — mark live hosted sessions orphaned
::
++  orphan-live
  ^-  (quip card _this)
  =/  live
    %+  skim  ~(tap by hosted)
    |=  [* s=session:reins]
    ?=(?(%starting %running) status.s)
  =|  cards=(list card)
  |-
  ?~  live  [cards this]
  =^  caz  this  (emit-event sid.q.i.live [%status %orphaned 'harness disconnected'])
  $(live t.live, cards (weld cards caz))
::  +handle-harness: parse + dispatch one harness envelope
::
++  handle-harness
  |=  txt=@t
  ^-  (quip card _this)
  =/  env  (de-env:lib txt)
  ?~  env  ((slog 'reins: bad harness envelope' ~) `this)
  ?.  =('event' kind.u.env)  `this
  =/  hev  (de-h-event:lib body.u.env)
  ?~  hev  ((slog 'reins: bad harness event' ~) `this)
  ?-    -.u.hev
      %hello
    =.  harness    %up
    =.  inventory  agents.hello.u.hev
    =/  live-set  (~(gas in *(set sid:reins)) live.hello.u.hev)
    ::  reconcile: the daemon is the source of truth for live processes
    =/  all  ~(tap by hosted)
    =|  cards=(list card)
    |-
    ?~  all  [[fact-inventory cards] this]
    =/  s  q.i.all
    =/  was-live  ?=(?(%starting %running %orphaned) status.s)
    =/  is-live   (~(has in live-set) sid.s)
    ?:  &(was-live !is-live)
      =^  caz  this  (emit-event sid.s [%status %failed 'lost on harness restart'])
      $(all t.all, cards (weld cards caz))
    ?:  &(?=(%orphaned status.s) is-live)
      =^  caz  this  (emit-event sid.s [%status %running 're-attached'])
      $(all t.all, cards (weld cards caz))
    $(all t.all)
  ::
      %inventory
    =.  inventory  agents.u.hev
    [[fact-inventory ~] this]
  ::
      %output
    (emit-event sid.u.hev [%output content.u.hev])
  ::
      %permission-request
    (emit-event sid.u.hev [%permission-request [req-id tool input]:u.hev])
  ::
      %status
    (emit-event sid.u.hev [%status [status detail]:u.hev])
  ::
      %error
    ((slog leaf+"reins: harness error {(trip msg.u.hev)}" ~) `this)
  ==
::  +handle-command: host role — a command for a session we host
::
++  handle-command
  |=  [from=ship cmd=command:reins]
  ^-  (quip card _this)
  ?>  =(controller.sid.cmd from)          ::  only your own sessions
  ?-    -.cmd
      %start-session
    ?<  (~(has by hosted) sid.cmd)
    ?.  ?=(%up harness)
      ~|  %harness-down  !!                ::  nack → controller sees failure
    =/  new=session:reins
      [sid.cmd our.bowl agent-id.cmd cwd.cmd %starting now.bowl ~ ~ 0]
    :_  this(hosted (~(put by hosted) sid.cmd new))
    [(spit-req (en-harness-req:lib cmd))]~
  ::
      *
    ?.  (~(has by hosted) sid.cmd)
      ~|  %no-such-session  !!
    ?.  ?=(%up harness)
      ~|  %harness-down  !!
    :_  this
    [(spit-req (en-harness-req:lib cmd))]~
  ==
```

- [ ] **Step 4: Wire host pokes + watches + scries into the agent arms**

Replace the `%noun`-only `++on-poke` `?+` body by adding a `%reins-command` branch, and replace `++on-watch` / `++on-peek`:

```hoon
::  inside on-poke's ?+ :
      %reins-command
    ?>  (allowed src.bowl)
    (handle-command src.bowl !<(command:reins vase))
```

```hoon
++  on-watch
  |=  =path
  ^-  (quip card _this)
  ?+    path  (on-watch:def path)
      [%inventory ~]
    ?>  (allowed src.bowl)
    :_  this
    =/  inv=inventory-update:reins  [harness inventory]
    [%give %fact ~ %reins-inventory !>(inv)]~
  ::
      [%session @ @ ~]
    =/  who  (slaw %p i.t.path)
    =/  key  (slaw %uv i.t.t.path)
    ?>  &(?=(^ who) ?=(^ key))
    ?>  |(=(src.bowl u.who) =(src.bowl our.bowl))
    `this
  ==
::
++  on-peek
  |=  =(pole knot)
  ^-  (unit (unit cage))
  ?+    pole  (on-peek:def pole)
      [%x %inventory ~]
    =/  inv=inventory-update:reins  [harness inventory]
    ``json+!>((en-inventory:lib inv))
  ::
      [%x %sessions ~]
    =/  all  (weld ~(tap by hosted) ~(tap by mirrored))
    :^  ~  ~  %json
    !>  ^-  json
    :-  %a
    %+  turn  all
    |=  [* s=session:reins]
    ^-  json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['sid' (en-sid:lib sid.s)]
        ['host' [%s (scot %p host.s)]]
        ['agentId' [%s `@t`agent-id.s]]
        ['cwd' [%s cwd.s]]
        ['status' [%s `@t`status.s]]
        ['events' [%n (scot %ud next-seq.s)]]
    ==
  ::
      [%x %session who=@ key=@ %log from=@ rest=~]
    =/  who  (slaw %p who.pole)
    =/  key  (slaw %uv key.pole)
    =/  from  (slaw %ud from.pole)
    ?:  |(?=(~ who) ?=(~ key) ?=(~ from))  [~ ~]
    =/  s=sid:reins  [(need who) (need key)]
    =/  ses  (~(get by hosted) s)
    =/  ses  ?^(ses ses (~(get by mirrored) s))
    ?~  ses  [~ ~]
    :^  ~  ~  %json
    !>  ^-  json
    :-  %a
    %+  turn
      %+  skim  (flop log.u.ses)            ::  ascending
      |=([seq=@ud *] (gte seq (need from)))
    |=  [seq=@ud e=event:reins]
    ^-  json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    ~[['seq' [%n (scot %ud seq)]] ['event' (en-event:lib e)]]
  ==
```

- [ ] **Step 5: Deploy, run the full host-role check with the fake harness**

```bash
./deploy.sh zod
sleep 3
node tools/fake-harness.mjs /home/sneagan/software/zod &
sleep 3
curl -s "http://localhost:8081/~/scry/gx/reins/inventory.json" || true
```
The unauthenticated scry URL will 403; instead verify via dojo:
`tmux send-keys -t 0:2.0 '.^(json %gx /=reins=/inventory/json)' Enter && sleep 2 && tmux capture-pane -t 0:2.0 -p | tail -6`
Expected: JSON noun showing `harness` `'up'` and the `echo` agent descriptor.

Then start a hosted session locally (host == our works once Task 10 lands; for now poke the host path directly):
`tmux send-keys -t 0:2.0 ':reins &reins-command [%start-session [~zod 0v1] %echo \'/tmp\' \'{}\']' Enter`
then check the fake-harness stdout for `<< …"action":"start"…` and `>> …"status"…"running"`, and the log scry:
`tmux send-keys -t 0:2.0 '.^(json %gx /=reins=/session/~zod/0v1/log/0/json)' Enter && sleep 2 && tmux capture-pane -t 0:2.0 -p | tail -6`
Expected: one event, `status running`.

- [ ] **Step 6: Commit checkpoint**

STOP. Suggest: `feat: host role — harness relay, sessions, facts, scries`

---

### Task 10: Controller role — forwarding, mirroring, timeouts

**Files:**
- Modify: `desk/app/reins.hoon`

- [ ] **Step 1: Add controller helpers**

Append to the helper section:

```hoon
::  +handle-do: local poke (client/dojo) — controller role
::
++  handle-do
  |=  d=do:reins
  ^-  (quip card _this)
  ?:  =(host.d our.bowl)
    (handle-command our.bowl cmd.d)        ::  local machine: host directly
  ::  remote: mirror bookkeeping + subscribe-then-poke + timeout
  =/  s  sid.cmd.d
  =/  req-key  key.s                        ::  reuse sid key for pending id
  =/  deadline  (add now.bowl ~s30)
  =/  cards=(list card)
    :~  :*  %pass  [%cmd (scot %uv req-key) ~]  %agent  [host.d %reins]
            %poke  %reins-command  !>(cmd.d)
        ==
        [%pass [%timeout (scot %uv req-key) ~] %arvo %b %wait deadline]
    ==
  =?  cards  ?=(%start-session -.cmd.d)
    :_  cards
    :*  %pass  [%sess (scot %p controller.s) (scot %uv key.s) ~]
        %agent  [host.d %reins]
        %watch  (sess-path s)
    ==
  =?  mirrored  ?=(%start-session -.cmd.d)
    %+  ~(put by mirrored)  s
    [s host.d agent-id.cmd.d cwd.cmd.d %starting now.bowl ~ ~ 0]
  [cards this(pending (~(put by pending) req-key [host.d `s deadline]))]
::  +mirror-event: controller side — apply a remote update + re-fact locally
::
++  mirror-event
  |=  upd=update:reins
  ^-  (quip card _this)
  =/  cur  (~(get by mirrored) sid.upd)
  ?~  cur  `this
  =/  new=session:reins
    %_  u.cur
      log       [[seq.upd event.upd] log.u.cur]
      next-seq  +(seq.upd)
      status    ?:(?=(%status -.event.upd) status.event.upd status.u.cur)
    ==
  :_  this(mirrored (~(put by mirrored) sid.upd new))
  [%give %fact ~[(sess-path sid.upd)] %reins-update !>(upd)]~
::  +fail-mirror: mark a mirrored session unreachable/failed locally
::
++  fail-mirror
  |=  [s=sid:reins why=@t]
  ^-  (quip card _this)
  =/  cur  (~(get by mirrored) s)
  ?~  cur  `this
  =/  seq  next-seq.u.cur
  =/  upd=update:reins  [s seq [%status %unreachable why]]
  =/  new=session:reins
    %_  u.cur
      log       [[seq [%status %unreachable why]] log.u.cur]
      next-seq  +(seq)
      status    %unreachable
    ==
  :_  this(mirrored (~(put by mirrored) s new))
  [%give %fact ~[(sess-path s)] %reins-update !>(upd)]~
```

- [ ] **Step 2: Add the `%reins-do` poke branch**

Inside `++on-poke`'s `?+`:
```hoon
      %reins-do
    ?>  =(our.bowl src.bowl)
    (handle-do !<(do:reins vase))
```

- [ ] **Step 3: Replace `++on-agent` and extend `++on-arvo` for behn**

```hoon
++  on-agent
  |=  [=wire =sign:agent:gall]
  ^-  (quip card _this)
  ?+    wire  (on-agent:def wire sign)
      [%cmd @ ~]
    =/  req-key  (slaw %uv i.t.wire)
    ?~  req-key  `this
    ?+    -.sign  `this
        %poke-ack
      =/  pend  (~(get by pending) u.req-key)
      =.  pending  (~(del by pending) u.req-key)
      ?~  p.sign  `this                     ::  ack: all good
      ?~  pend  `this
      ?~  sid.u.pend  `this
      (fail-mirror u.sid.u.pend 'command rejected by host')
    ==
  ::
      [%sess @ @ ~]
    =/  who  (slaw %p i.t.wire)
    =/  key  (slaw %uv i.t.t.wire)
    ?:  |(?=(~ who) ?=(~ key))  `this
    =/  s=sid:reins  [(need who) (need key)]
    ?-    -.sign
        %watch-ack
      ?~  p.sign  `this
      (fail-mirror s 'host refused subscription')
    ::
        %kick
      (fail-mirror s 'subscription kicked')
    ::
        %fact
      ?.  =(%reins-update p.cage.sign)  `this
      (mirror-event !<(update:reins q.cage.sign))
    ::
        %poke-ack  `this
    ==
  ::
      [%inv @ ~]
    ?+    -.sign  `this
        %fact
      ?.  =(%reins-inventory p.cage.sign)  `this
      =/  inv  !<(inventory-update:reins q.cage.sign)
      =/  who  (slav %p i.t.wire)
      =/  dev=device:reins  [%.y harness.inv]
      `this(devices (~(put by devices) who dev))
    ::
        %kick
      =/  who  (slav %p i.t.wire)
      `this(devices (~(put by devices) who [%.n %unknown]))
    ::
        %watch-ack
      ?~  p.sign  `this
      =/  who  (slav %p i.t.wire)
      `this(devices (~(put by devices) who [%.n %unknown]))
    ==
  ==
```

Extend `++on-arvo` — add before the final fallback line:
```hoon
  ?:  ?=([%timeout @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  req-key  (slaw %uv i.t.wire)
    ?~  req-key  `this
    =/  pend  (~(get by pending) u.req-key)
    ?~  pend  `this                          ::  already acked
    =.  pending  (~(del by pending) u.req-key)
    =.  devices  (~(put by devices) ship.u.pend [%.n %unknown])
    ?~  sid.u.pend  `this
    (fail-mirror u.sid.u.pend 'host unreachable (timeout)')
```

Also add a device-watch admin action so the controller can follow a host's inventory. Extend `+$ admin` in `sur/reins.hoon`:
```hoon
+$  admin
  $%  [%allow =ship]
      [%disallow =ship]
      [%watch-device =ship]
  ==
```
and add the branch in the `%noun` poke handler:
```hoon
        %watch-device
      :_  this(devices (~(put by devices) ship.act [%.n %unknown]))
      :~  :*  %pass  [%inv (scot %p ship.act) ~]  %agent  [ship.act %reins]
              %watch  /inventory
          ==
      ==
```

- [ ] **Step 4: Deploy, verify it still builds and Task 9's local flow still works**

Run: `./deploy.sh zod` then repeat Task 9 Step 5's local session check (use a fresh key, e.g. `0v2`).
Expected: same behavior — local `%reins-do` path: `:reins &reins-do [~zod [%start-session [~zod 0v2] %echo '/tmp' '{}']]`.

- [ ] **Step 5: Commit checkpoint**

STOP. Suggest: `feat: controller role — forwarding, session mirror, behn timeouts`

---

### Task 11: End-to-end on the fakenet (~zod controller → ~tyr host)

**Files:** none (verification only; fixes as needed)

- [ ] **Step 1: Deploy to ~tyr and install**

Run: `./deploy.sh tyr --install && sleep 5 && ls /home/sneagan/software/tyr/.urb/dev/reins/`
Expected: `reins.sock` exists.

- [ ] **Step 2: Configure the cluster**

On ~tyr (host) allow ~zod, on ~zod watch ~tyr:
```bash
tmux send-keys -t 0:8.0 ':reins [%allow ~zod]' Enter && sleep 2
tmux send-keys -t 0:2.0 ':reins [%watch-device ~tyr]' Enter && sleep 4
tmux send-keys -t 0:2.0 '.^(json %gx /=reins=/inventory/json)' Enter
```
Wait — that scries ~zod's own inventory. Check the devices map instead via dbug:
`tmux send-keys -t 0:2.0 ':reins +dbug [%state %devices]' Enter && sleep 2 && tmux capture-pane -t 0:2.0 -p | tail -5`
Expected: `~tyr` present with `online=%.y` once the fake harness is up (next step) — `harness=%down`/`%unknown` until then is fine.

- [ ] **Step 3: Start the fake harness on ~tyr**

Run: `node tools/fake-harness.mjs /home/sneagan/software/tyr &`
Expected: hello sent; ~tyr dojo logs nothing fatal; on ~zod, dbug devices now shows `harness=%up` (inventory fact propagated over ames).

- [ ] **Step 4: Drive a full session from ~zod**

```bash
tmux send-keys -t 0:2.0 ':reins &reins-do [~tyr [%start-session [~zod 0v11] %echo \'/tmp\' \'{}\']]' Enter && sleep 5
tmux send-keys -t 0:2.0 ':reins &reins-do [~tyr [%send-turn [~zod 0v11] \'hello cluster\']]' Enter && sleep 5
tmux send-keys -t 0:2.0 '.^(json %gx /=reins=/session/~zod/0v11/log/0/json)' Enter && sleep 2
tmux capture-pane -t 0:2.0 -p | tail -10
```
Expected (mirrored log on ~zod, ascending): `status running`, `output "echo: hello cluster"`, `status running "turn done"`.

- [ ] **Step 5: Permission round-trip**

```bash
tmux send-keys -t 0:2.0 ':reins &reins-do [~tyr [%send-turn [~zod 0v11] \'please permit this\']]' Enter && sleep 5
tmux send-keys -t 0:2.0 '.^(json %gx /=reins=/session/~zod/0v11/log/3/json)' Enter && sleep 2 && tmux capture-pane -t 0:2.0 -p | tail -6
```
Expected: a `permission-request` event with `reqId perm-1`. Then answer:
```bash
tmux send-keys -t 0:2.0 ':reins &reins-do [~tyr [%answer-permission [~zod 0v11] \'perm-1\' %allow]]' Enter && sleep 5
tmux send-keys -t 0:2.0 '.^(json %gx /=reins=/session/~zod/0v11/log/4/json)' Enter && sleep 2 && tmux capture-pane -t 0:2.0 -p | tail -6
```
Expected: `output "permission allow received"`.

- [ ] **Step 6: Failure paths**

1. Kill the fake harness (`kill %1` or Ctrl-C its job). Expected on ~zod (after the inventory fact): dbug devices shows `harness=%down`; the session log gains `status orphaned`.
2. Restart it: `node tools/fake-harness.mjs /home/sneagan/software/tyr &`. Expected: hello with `live: []` → session marked `failed "lost on harness restart"` on both ships' logs.
3. End it cleanly: start a fresh session (`0v12`), then `%end-session`; expect `status killed`.

- [ ] **Step 7: Commit checkpoint + memory**

STOP. Suggest: `test: end-to-end cluster session on zod/tyr fakenet`.
Also save a lattice memory (`project/reins/impl-status`) recording what works and any deviations discovered during execution.

---

## Self-review (done at plan-writing time)

- **Spec coverage:** types/protocol (T2–T5), lick socket + envelope (T3, T6), host role + reconcile + scries (T9), controller mirror + subscribe-then-poke + behn timeout + device tracking (T10), allowlist auth (T6, T9), e2e incl. permission relay + failure paths (T11). Eyre client API needs no agent work beyond marks (Eyre channels use them directly). Not covered here by design: harness daemon (Plan B), Kotlin client (Plan C), log pruning (deferred — logs are small until real agents land; revisit in Plan B integration).
- **Known risks for the executor:** exact `|new-desk` mark contents may vary by base version — if `%json` mark is missing, copy `mar/json.hoon` from `%base` like the libs in Task 1. Dojo literal escaping inside `tmux send-keys` is fiddly — prefer single quotes around the whole command and `\'` inside, and verify each send with `capture-pane` before assuming it ran.
- **Type consistency check:** `sid`, `command`, `update`, `h-event`, `inventory-update` names match across sur/lib/app/marks; `en-harness-req` consumed in T9 matches T4's definition; `spit-req`/`sess-path`/`allowed`/`emit-event` defined in T9 before first use; `handle-do` (T10) references `handle-command` (T9). `+$ admin` gains `%watch-device` in T10 — sur change is included there.
