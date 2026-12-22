::  reins: shared types for the cluster + harness protocol
::
|%
::  session id: minted by the controller, unique without coordination
+$  sid  [controller=ship key=@uv]
::  agent descriptor reported by the harness; meta is raw JSON text
+$  agent-desc  [id=@ta typ=@t name=@t meta=@t]
+$  verdict  ?(%allow %deny)
::  an image riding a turn; data is base64, never decoded on the ship
+$  image  [mime=@t data=@t]
::  ship → ship (controller → host), mark %reins-command
+$  command
  $%  [%start-session =sid agent-id=@ta cwd=@t opts=@t]
      [%send-turn =sid text=@t images=(list image)]
      [%answer-permission =sid req-id=@t =verdict]
      [%end-session =sid]
      [%set-mode =sid mode=@t]               ::  permission mode, see +modes
      ::  switch a live session's model (protocol 13): forwarded to the
      ::  harness like %set-mode, so the switch logs no user turn. model is
      ::  an alias or claude-* id, see +model-ok. an older desk nacks it
      [%set-model =sid model=@t]
      ::  rename a session (v0.2.27): sets sess-meta.title, desk-only (never
      ::  reaches the harness). an older desk nacks it cleanly
      [%set-title =sid title=@t]
      ::  drop a finished session's record (v0.2.4); refused while it runs.
      ::  never reaches the harness: the session's process is already gone
      [%forget-session =sid]
      ::  a turn pushed into the running one, not queued behind it (v0.2.16,
      ::  "send now"); an older desk nacks it
      [%inject-turn =sid text=@t images=(list image)]
      ::  stop the current turn and its subagents (v0.2.24); the session stays
      [%interrupt =sid]
      ::  store a Claude setup-token for an account and verify it (v0.2.34):
      ::  carries no sid. the token is a secret: forwarded straight to the
      ::  local harness, never kept in agent state or any scry. an older desk
      ::  nacks it cleanly
      [%login account=@t token=@t]
      ::  a service connection's secret, kept by this machine's harness
      ::  (protocol 20). as %login: owner only, forwarded straight to the
      ::  harness, never kept in state, a scry or a log. fields is the
      ::  kind's JSON (an app password, or a Gmail refresh token)
      [%connection-put id=@uv kind=conn-kind fields=@t]
      [%connection-check id=@uv]
      [%connection-remove id=@uv]
      ::  watch a mail connection's inbox, or stop: the controller asks
      ::  for each one a schedule waits on new mail in. owner only
      [%connection-watch id=@uv on=?]
  ==
::  client/dojo → own ship, mark %reins-do
+$  do  [host=ship cmd=command]
::  a message waiting on the controller for its session's turn (v0.2.16)
::  cid: the sending client's own id for it, so it knows its own send
+$  queued  [id=@uv text=@t images=(list image) at=@da cid=@t]
::  client → own ship, mark %reins-queue: send (or queue while the
::  session works), and edit the queue; now sends into the running turn
+$  queue-do
  $%  [%send =sid text=@t images=(list image) now=? cid=@t]
      [%edit =sid id=@uv text=@t]
      [%delete =sid id=@uv]
      [%move =sid id=@uv to=@ud]
      [%now =sid id=@uv]
      [%adopt from=sid to=sid]              ::  a restarted session takes the old one's
  ==
::  client → own ship, mark %reins-seen (state-22, v0.2.96): a device
::  showed a session up to its activity at active (unix seconds). the
::  newest mark wins, so a session read on one device is read on all
+$  seen-do  [=sid active=@ud]
::  a device's harness asks its controller to start or drive a session
::  (protocol 19, the reins CLI): h-event %do, forwarded as mark
::  %reins-device-do. a start goes to the machine's owner, which mints
::  the sid with itself as controller and the device as host; the rest
::  go to the session's controller. the device is always src: a poke
::  names no host
+$  device-do
  $%  ::  parent (protocol 21): the session the CLI ran in, from its
      ::  REINS_SID. the start goes to that session's controller
      [%start agent-id=@ta cwd=@t opts=@t parent=(unit sid)]
      [%send =sid text=@t]
      [%interrupt =sid]
      [%end =sid]
  ==
::  a change to a machine's owners (protocol 21). as a local admin it
::  applies to this ship, as a %reins-owners poke it is the machine's
::  owner changing the machine's owners. owner is also an allowed ship:
::  %own allows it, and %disallow takes it out of the owners
+$  owner-act
  $%  [%own =ship]
      [%disown =ship]
  ==
::  who owns a machine and who only runs sessions on it (protocol 21),
::  as the machine last said on its /health feed
+$  owner-view  [owners=(set ship) members=(set ship)]
::  what a sending ship copies to a receiving one (protocol 21, mark
::  %reins-copy): its project backlogs, schedules and connection records.
::  never a secret: those stay in the harness's connections.json by id
+$  copy
  $:  requests=(list request)
      schedules=(list schedule)
      connections=(list connection)
  ==
::  local admin, mark %noun
+$  admin
  $%  [%allow =ship]
      [%disallow =ship]
      [%own =ship]                          ::  protocol 21
      [%disown =ship]
      ::  as %own or %disown, on a machine we control: applied here when
      ::  host is us, else poked to the host (we must be its owner)
      [%owners-on host=ship act=owner-act]
      ::  arm a one-shot, expiring (~h1) acceptance of a copy from a ship
      ::  (the receiving side); and send our copy to a ship (the sending
      ::  side), both local acts. copied schedules arrive turned off
      [%accept-copy from=ship]
      [%copy-to =ship]
      [%watch-device =ship]
      [%set-task-host host=(unit ship)]
      [%set-tick interval=(unit @dr)]
      ::  pull a machine's harness forward and restart it (v0.2.0): an
      ::  update-harness session [our key] on [ship]; force ends running
      ::  sessions
      [%update-harness =ship key=@uv force=?]
      ::  forget every finished session we control, or only those idle
      ::  longer than older (v0.2.4)
      [%forget-finished older=(unit @dr)]
      ::  put back a state from /x/export: data is its jam, taken in as
      ::  an upgrade takes a saved state; a bad one crashes, state kept
      [%restore-state data=@]
      ::  pause, drain or resume a machine (state-17): a device we watch,
      ::  or ourselves. refused for a ship that is neither
      [%set-device-state =ship state=device-state]
      ::  retire a machine: unwatch and disallow it, and forget its
      ::  reports and our mirrors of its sessions. refused while it has a
      ::  live session mirrored here or an open task, unless force (an
      ::  unreachable machine), which cancels those tasks. its schedules
      ::  are turned off and its requests stopped. refused, forced or
      ::  not, for the task host
      [%forget-device =ship force=?]
      ::  star or unstar a session (state-25): pinned in the app and kept
      ::  out of forget-finished / 30-day sweeps
      [%set-starred =sid starred=?]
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
::  what a session was started with, and when it last moved (state-5).
::  kept beside session so its shape, and every older state, stay as is.
::  opts is the raw start JSON; project, account and mode come out of it.
::  title is the first logged user turn, cut to 80 characters, stored when
::  that turn is logged so the session list never walks a log.
+$  sess-meta  [project=@t account=@t mode=@t opts=@t active=@da title=@t]
::  fact on /session/<controller>/<key>, mark %reins-update
+$  update  [=sid seq=@ud =event]
+$  device  [online=? harness=?(%up %down %unknown)]
::  whether new work may land on a machine (state-17), kept on its
::  controller beside the device. paused: no new session or task run
::  starts there, what runs carries on. draining: paused, on its way to
::  being retired. a retired machine is forgotten (%forget-device)
+$  device-state  ?(%active %paused %draining)
::  parsed harness → ship messages (lick payload bodies)
::  harness=~ from a harness older than v0.2.0
+$  hello
  $:  version=@ud  drivers=(list @t)  agents=(list agent-desc)  live=(list sid)
      harness=(unit harness-ver)
  ==
::  version handshake (v0.2.0): what a harness says of itself: its
::  package version, its checkout's short sha, and the desk protocol it
::  expects (lib/reins +protocol)
+$  harness-ver  [version=@t sha=@t protocol=@ud]
::  a ship's desk protocol and its harness's version (~ until its harness
::  says hello). fact on /version, mark %reins-version
+$  version-info  [protocol=@ud harness=(unit harness-ver)]
::  a session's cwd git state (F2, read-only): branch, commits ahead of and
::  behind the upstream (0 when none), the count of dirty working-tree
::  entries, and commits made during this session. carried transiently; the
::  harness re-reports it each turn, so it need not survive a reload. omitted
::  when the harness is too old or the cwd is not a git work tree.
+$  git-state  [branch=@t ahead=@ud behind=@ud dirty=@ud commits=@ud]
+$  h-event
  $%  [%hello =hello]
      [%inventory agents=(list agent-desc)]
      [%output =sid content=@t]
      [%permission-request =sid req-id=@t tool=@t input=@t]
      [%status =sid status=sess-status detail=@t git=(unit git-state) attention=(unit @t)]
      ::  sid (optional): the session the error is about, as a refused
      ::  start; an older harness never sends it
      [%error req-id=@t msg=@t sid=(unit sid)]
      [%report =report]
      [%do =device-do]                      ::  protocol 19
  ==
::  fact on /inventory, mark %reins-inventory
+$  inventory-update  [harness=?(%up %down) agents=(list agent-desc)]
::  fleet dispatch: typed harness reports (2026-10-12 spec)
::
::  load1 is the 1-minute load average x100; sizes are MB
+$  machine-report
  $:  cores=@ud  load1=@ud  mem-total=@ud  mem-free=@ud
      disk-free=@ud  live=@ud  accounts=(list @t)
  ==
::  last: time of the HEAD commit (*@da when unknown)
+$  project-info
  [name=@t path=@t branch=@t dirty=? ahead=@ud behind=@ud last=@da]
::  seven-day-overage-included (v0.2.54) never rides a %reins-report: an
::  older desk's mark could not read it (+report-for-old:lib)
+$  window
  $?  %five-hour  %seven-day  %seven-day-opus  %seven-day-sonnet
      %seven-day-overage-included
  ==
+$  rate-status  ?(%allowed %allowed-warning %rejected)
+$  usage-window  [=window util=@ud resets=@da status=rate-status]
+$  account-usage  [account=@t windows=(list usage-window) at=@da]
::  money in cents
+$  spend  [today=@ud cap=@ud remaining=(unit @ud)]
::  a session's cumulative spend (F1): usd in micro-dollars (no floats on
::  the ship), tokens the input+output+cacheRead its turns have shown.
::  omitted or zero when a harness is too old to report it.
+$  sess-spend  [usd=@ud tokens=@ud]
::  a login verification result (v0.2.34): whether the stored setup-token
::  logged the account in, with a short detail. secret-free: carries no token.
+$  login-result  [account=@t ok=? detail=@t at=@da]
+$  report
  $%  [%machine machine-report]
      [%projects projects=(list project-info)]
      [%usage account-usage]
      [%spend spend]
      [%login login-result]
      [%connection conn-result]                 ::  protocol 20
      [%conn-audit conn-audit]                  ::  protocol 20
      [%conn-mail conn-mail]                    ::  protocol 20
      [%watchdog watchdog-report]               ::  protocol 22
  ==
::  project-info and host-report before last (state-3, older desks)
+$  project-info-3  [name=@t path=@t branch=@t dirty=? ahead=@ud behind=@ud]
+$  host-report-3
  $:  agents=(list agent-desc)
      machine=(unit machine-report)
      projects=(list project-info-3)
      usage=(map @t account-usage)
      spend=(unit spend)
      at=@da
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
::  fleet health (v0.2.0): what a harness reports of its machine beside
::  the machine report. sizes MB, load1 x100, uptime the harness's in
::  seconds, comet what `systemctl --user is-active reins-comet` printed
::  ('' when that is unavailable). fact on /health, mark %reins-health
+$  health
  $:  disk-free=@ud  load1=@ud  mem-free=@ud  mem-total=@ud
      pier=@ud  uptime=@ud  comet=@t  at=@da
  ==
::  health history (c2): a machine's disk and memory free (MB) and its
::  Claude usage (its accounts' highest five-hour percent, ~ if none),
::  sampled on the controller from health facts, 5 minutes apart, 24 h
+$  sample  [at=@da disk-free=@ud mem-free=@ud usage=(unit @ud)]
::  scoring results, best first
+$  machine-rank
  [=ship path=@t branch=@t dirty=? ahead=@ud behind=@ud reasons=(list @t)]
+$  account-rank  [account=@t worst=@ud limited=? reasons=(list @t)]
::  task manager: synced to-do list across the cluster
::
::  task id: minted by the creator, unique without coordination (like sid.key)
+$  task-id  @uv
::  who a task targets: a device, an agent on it, and a model
+$  assignee  [device=ship agent=@ta model=@t]
::  %parked (protocol 15): set aside by hand. the loop leaves it alone
::  until it is %open again; an older desk does not know it
+$  task-status  ?(%open %parked %done %cancelled)
+$  task
  $:  id=task-id
      project=@t
      item=@t
      =assignee
      cwd=@t
      status=task-status
      created=@da
      creator=ship
      last-prompted=(unit @da)
      session=(unit sid)
  ==
::  client/dojo → own ship, mark %reins-task-do
+$  task-do
  $%  [%add project=@t item=@t =assignee cwd=@t]
      [%add-card project=@t title=@t item=@t =assignee cwd=@t opts=@t ready=?]
      [%edit id=task-id project=@t title=@t item=@t =assignee cwd=@t opts=@t]
      [%set-status id=task-id status=task-status]
      [%set-ready id=task-id ready=?]
      [%set-priority id=task-id priority=@ud]
      [%delete id=task-id]
      ::  prompt it now, as a tick would, without moving the tick (v0.2.8)
      [%prompt-now id=task-id]
      ::  a task moving here from the old host on a host change (v0.2.14):
      ::  controller → new host, mark %reins-task; only to a task host
      [%move =task]
  ==
::  controller → the ship it designates task host, mark %reins-designate
::  (v0.2.14); an older desk has no such mark and nacks
+$  designate
  $%  [%be-host tick=(unit @dr)]               ::  be your own task host
      [%stand-down ~]                          ::  stop, if I made you host
      [%set-tick interval=(unit @dr)]          ::  the tick, as %set-tick
  ==
::  a task on its way from the old host to the new one (state-8): from ~
::  is us; why is set once it failed
+$  task-move  [to=ship from=(unit ship) =task why=(unit @t)]
::  how a task's session last ended (state-10): its outcome (done or
::  cancelled when the task was finished while it ran) and its last
::  agent text, cut. kept on the task host beside the task, whose shape
::  stays as is; it reaches controllers and clients as a %json fact on
::  /tasks, {"type":"result","id":..,"result":..}, which an older desk
::  or client ignores
+$  task-result  [=sid status=?(%done %failed %killed %cancelled) text=@t at=@da]
::  scheduled runs (protocol 13): a saved prompt fired into a project on a
::  cadence, each fire a fresh session. kept on the ship the client talks
::  to (its controller), which fires them itself on its own behn timer.
::
::  a cadence, in the schedule's own time zone ([tz]): every hour at :mm,
::  every day at hh:mm, every n hours (from the last run, or the save), or
::  weekly on a day (0 Sunday .. 6 Saturday) at hh:mm
+$  cadence
  $%  [%hourly minute=@ud]
      [%daily hour=@ud minute=@ud]
      [%every hours=@ud]
      [%weekly day=@ud hour=@ud minute=@ud]
      ::  events (protocol 20), never on the timer: new mail in a
      ::  connection's inbox, or a POST to the schedule's webhook
      [%mail id=@uv]
      [%hook ~]
  ==
::  a time zone as an offset from UTC, east or west (UTC-4 is [| 240])
+$  tz  [east=? mins=@ud]
::  what a schedule starts: an agent in a project's cwd on a host, with
::  start opts (the client's JSON: account, model, mode, project) and the
::  first turn's text
+$  sched-target  [host=ship agent=@ta cwd=@t opts=@t prompt=@t]
+$  schedule
  $:  id=@uv
      name=@t
      enabled=?
      target=sched-target
      =cadence
      =tz
      next=@da                                  ::  when it fires next
      last=(unit [at=@da =sid result=@t])       ::  its last fire, if any
  ==
::  client → own ship, mark %reins-schedule. add mints the id and computes
::  next; edit keeps id and last; run-now fires it at once, next unmoved
+$  schedule-do
  $%  [%add name=@t target=sched-target =cadence =tz]
      [%edit id=@uv name=@t target=sched-target =cadence =tz]
      [%remove id=@uv]
      [%toggle id=@uv enabled=?]
      [%run-now id=@uv]
      [%quiet id=@uv quiet=?]                   ::  protocol 18
      [%rotate-hook id=@uv]                     ::  protocol 20: a new URL
  ==
::  run outcomes (protocol 18). a run is over at its session's first idle
::  (or unknown) turn mark after its prompt began working, or when the
::  session ends: reported (it had something to say), quiet (it said
::  only the silent marker), failed (its session failed or was killed,
::  or it could not start) or skipped (it did not start: the machine or
::  harness was not there, or the last run was still going)
+$  run-outcome  ?(%reported %quiet %failed %skipped)
+$  sched-run  [at=@da =sid outcome=run-outcome text=@t]
::  what a schedule keeps of its runs, beside it (keyed by its id):
::  whether it asks for quiet runs, the run in flight, its newest runs
::  (newest first, 20 at most), its failures in a row, the runs that
::  stand as the session's needs-attention reason until the session's
::  next turn begins, and the quiet runs' sessions being ended to be
::  cleared
+$  sched-book
  $:  quiet=?
      live=(unit [=sid at=@da worked=?])
      runs=(list sched-run)
      streak=@ud
      flags=(set sid)
      ending=(set sid)
  ==
::  feature requests (protocol 14): written now, run later. one is kept
::  held (never run) until Start puts it in its app's queue; each app runs
::  its queued requests one at a time, oldest Start first, each in a fresh
::  session, the next starting when the one before finishes (it prints the
::  done token, or its session ends). kept on the ship the client talks
::  to, beside the schedules.
::
::    held     written, not started; editable
::    queued   started, waiting for its app to be free; editable
::    running  its session works on it
::    done     it said it was done
::    stopped  its session ended without saying so (failed, killed, stopped)
+$  request-status  ?(%held %queued %running %done %stopped)
::  where a started request runs: as a task's assignee, in [cwd] there,
::  with start opts (the client's JSON: account, model, mode, project)
+$  request-run  [host=ship agent=@ta cwd=@t opts=@t]
+$  request
  $:  id=@uv
      app=@t                                    ::  the project it is for
      text=@t                                   ::  the feature request
      status=request-status
      created=@da
      queued=(unit @da)                         ::  its place in the app's queue
      run=(unit request-run)                    ::  where, from Start
      sid=(unit sid)                            ::  its session, once running
      note=@t                                   ::  how its last run went
  ==
::  client → own ship, mark %reins-request
+$  request-do
  $%  [%add app=@t text=@t]
      [%edit id=@uv app=@t text=@t]             ::  any but running
      [%remove id=@uv]                          ::  not while running
      [%start id=@uv run=request-run]           ::  held, stopped or done → queued
      [%unqueue id=@uv]                         ::  queued → held
      [%move id=@uv up=?]                       ::  swap places in its app's queue
      [%stop id=@uv]                            ::  end a running one's session
  ==
::  service connections (protocol 20): a mail account a machine's
::  harness holds the secret for. the ship keeps only what is here,
::  on the controller beside the schedules. grants are by project, ''
::  for chats with no project; a session gets a connection's tools
::  only on its host. confirm: the scopes that ask the user first.
::  allow: who a send may reach (an address, an @domain, or *)
::
+$  conn-kind  ?(%imap %gmail %secret)
::  use: a plain secret, set in a session's environment
+$  conn-scope  ?(%read %organize %draft %send %use)
::  unknown: not checked yet. gone: its host does not hold it
+$  conn-status  ?(%ok %failing %reauth %unknown %gone)
+$  connection
  $:  id=@uv
      name=@t
      kind=conn-kind
      host=ship
      address=@t
      grants=(map @t (set conn-scope))
      confirm=(set conn-scope)
      allow=(set @t)
      status=conn-status
      detail=@t
      checked=@da
  ==
::  a harness's check of one connection, secret-free (address '' when
::  it learned none)
+$  conn-result  [id=@uv status=conn-status detail=@t address=@t]
::  a connection's activity (protocol 20): each mail call a session made
::  with it and each time a secret was given, from its host's harness.
::  the note says what was touched (a query, a message id, recipients),
::  never mail text or a secret
+$  conn-outcome  ?(%ok %refused %denied %failed)
+$  conn-audit  [id=@uv =sid tool=@t outcome=conn-outcome note=@t]
::  as kept on the controller: when, and who (a schedule's name or the
::  session's label, '' when it has neither)
+$  conn-event
  $:  at=@da
      =sid
      who=@t
      tool=@t
      outcome=conn-outcome
      note=@t
  ==
::  a watched inbox's new mark: a decimal that grows with new mail
+$  conn-mail  [id=@uv mark=@t]
::  what the controller keeps for connection events (protocol 20)
+$  conn-side
  $:  log=(map @uv (list conn-event))           ::  newest first, max-log
      marks=(map @uv @t)                        ::  a watched inbox's last mark
      seen=(map @uv @t)                         ::  schedule → mark it last ran on
      hooks=(map @uv @uv)                       ::  schedule → its webhook token
      hook-wait=(map @uv @t)                    ::  schedule → a call held for its run
      watched=(set @uv)                         ::  connections asked watched
  ==
::  client → own ship, mark %reins-connection. put adds one, or gives
::  one already kept a new secret (a new password, a new sign-in) on
::  the same host; a grant with no scopes takes the project's away
+$  connection-do
  $%  [%put id=@uv host=ship kind=conn-kind name=@t fields=@t]
      [%grant id=@uv project=@t scopes=(set conn-scope)]
      [%confirm id=@uv scopes=(set conn-scope)]
      [%allow id=@uv allow=(set @t)]
      [%rename id=@uv name=@t]
      [%check id=@uv]
      [%remove id=@uv]
  ==
::  fact on /tasks, mark %reins-task-update
+$  task-update
  $%  [%snapshot =task]
      [%removed id=task-id]
  ==
::  fleet watchdog (protocol 22): host dead-man's switch + local service
::  health checks. watcher-only hosts never receive interactive sessions.
::  operational metadata only: no secrets ever cross the wire or live here.
+$  host-role     ?(%host %watcher)
+$  check-status  ?(%ok %warn %fail)
+$  check-sev     ?(%warn %critical)
+$  check-result
  $:  id=@t
      name=@t
      severity=check-sev
      status=check-status
      detail=@t
      latency=(unit @ud)                        ::  milliseconds
  ==
::  a single check's alert tracking on the controller
+$  check-alert
  $:  streak=@ud                                ::  consecutive non-ok ticks
      since=(unit @da)                          ::  when current non-ok run began
      alerted=?                                 ::  whether down/warn alert fired
      alert-sev=(unit check-sev)                ::  severity of last fired alert
      last-alert=(unit @da)                     ::  last alert or reminder time
  ==
::  per-host watchdog config, latest checks, alert state and mutes
+$  watch-host
  $:  name=@t                                   ::  friendly name ('' -> short ship)
      role=host-role                            ::  %host or %watcher (non-dispatchable)
      enabled=?                                 ::  whether alerts fire for this host
      interval=@dr                              ::  expected heartbeat cadence (default ~m1)
      miss-after=@dr                            ::  silence before host-down alert (default ~m3)
      remind=@dr                                ::  critical reminder cadence (default ~h1)
      last-beat=(unit @da)                      ::  controller now when last beat landed
      host-down=?                               ::  currently marked silent/down
      down-since=(unit @da)                     ::  when silence began (last-beat)
      host-alerted=?                            ::  whether host-down alert fired
      host-last-alert=(unit @da)                ::  last host-down alert or reminder
      checks=(list check-result)                ::  latest reported checks
      alerts=(map @t check-alert)               ::  per-check debounce/alert state
      host-mute=(unit (unit @da))               ::  ~: unmuted; [~ ~]: indefinite; [~ `t]: until t
      check-mutes=(map @t (unit @da))           ::  check id -> ~ (indefinite) or `until
  ==
::  local probe report from harness or watcher daemon over lick
+$  watchdog-report
  $:  name=@t
      role=host-role
      interval=@ud                              ::  seconds (0 = keep default 60)
      checks=(list check-result)
  ==
::  client/dojo -> own ship, mark %reins-watchdog
+$  watchdog-do
  $%  $:  %configure
          =ship
          name=(unit @t)
          role=(unit host-role)
          enabled=(unit ?)
          interval=(unit @dr)
          miss-after=(unit @dr)
          remind=(unit @dr)
      ==
      [%mute =ship check=(unit @t) duration=(unit @dr)]
      [%unmute =ship check=(unit @t)]
  ==
::  cleared-session snapshots (state-24): trimmed turns + metadata kept
::  briefly after +forget on the controller so external readers (orrery)
::  never miss work from sessions cleared between polling passes
+$  cleared-turn  [seq=@ud role=?(%user %assistant) text=@t]
+$  cleared-sess
  $:  =sid
      host=ship
      agent-id=@ta
      cwd=@t
      status=sess-status
      project=@t
      title=@t
      opts=@t
      created=@da
      active=@da
      cleared=@da
      events=@ud
      git=(unit git-state)
      turns=(list cleared-turn)
  ==
::  unified kanban board & collaborative lattice sheets (protocol 23)
+$  sheet-id  @uv
+$  sheet-status  ?(%creating %active %error %archived)
+$  sheet-defaults
  $:  project=(unit @t)
      host=(unit ship)
      agent=@ta
      model=@t
      mode=@t
      account=(unit @t)
  ==
+$  sheet
  $:  id=sheet-id
      name=@t
      page=@t
      status=sheet-status
      concurrency=@ud
      defaults=sheet-defaults
      rev=@ud
      created=@da
      last-sync=(unit @da)
      last-error=@t
      archived=(unit @da)
      deleted-ids=(set @t)
  ==
+$  task-source  ?(%manual %request %sheet)
+$  task-meta
  $:  source=task-source
      sheet=(unit sheet-id)
      short-id=@t
      title=@t
      priority=@ud
      row-order=@ud
      draft=?
      ready=?
      started=?
      frozen-spec=(unit @t)
      sheet-spec=(unit @t)
      spec-edited=?
      spec-edit-acked=?
      removed-from-sheet=?
      hidden=?
      opts=@t
      queued-at=(unit @da)
      note=@t
      id-confirmed=?
      row-project=@t
      owner-parked=?
  ==
+$  sheet-do
  $%  [%create name=@t concurrency=@ud defaults=sheet-defaults]
      [%update id=sheet-id name=@t concurrency=@ud defaults=sheet-defaults]
      [%sync id=sheet-id]
      [%archive id=sheet-id]
      [%ack-spec-edit task=task-id spawn=?]
  ==
+$  sheet-row
  $:  row=@ud
      id=@t
      ready=@t
      status=@t
      project=@t
      title=@t
      spec=@t
      priority=@t
      notes=@t
  ==
+$  sheet-bridge
  $%  [%created id=sheet-id page=@t rev=@ud]
      [%error id=sheet-id detail=@t]
      [%rows id=sheet-id rev=@ud rows=(list sheet-row)]
      [%patched id=sheet-id rev=@ud]
      [%stale id=sheet-id rev=@ud rows=(list sheet-row)]
  ==
--
