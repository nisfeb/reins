::  reins: command AI agents across a cluster of urbit-bearing machines
::
::    symmetric agent: controller role (forwards commands over ames,
::    mirrors sessions) + host role (owns the lick socket, relays to
::    the local harness daemon). protocol: sur/reins.hoon.
::
/-  reins
/+  lib=reins, default-agent, dbug
|%
+$  versioned-state  $%(state-0 state-1)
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
+$  state-1
  $:  %1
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
  ==
+$  card  card:agent:gall
--
%-  agent:dbug
=|  state-1
=*  state  -
^-  agent:gall
=<
|_  =bowl:gall
+*  this  .
    def   ~(. (default-agent this %|) bowl)
    hc    ~(. +> bowl)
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
  ?~  old
    %-  (slog 'reins: state migration failed, reinitializing' ~)
    on-init
  =/  spin=(list card)  [%pass /lick %arvo %l %spin /'reins.sock']~
  ?-    -.u.old
      %1  [spin this(state u.old)]
  ::
      %0
    =/  new=state-1
      :*  %1
          allow.u.old
          harness.u.old
          inventory.u.old
          hosted.u.old
          devices.u.old
          mirrored.u.old
          pending.u.old
          ~                                 ::  task-host
          ~                                 ::  tick
          ~                                 ::  tasks
      ==
    [spin this(state new)]
  ==
::
++  on-poke
  |=  [=mark =vase]
  ^-  (quip card _this)
  ?+    mark  (on-poke:def mark vase)
      %noun
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-admin:hc ;;(admin:reins q.vase))
    [cards this]
  ::
      %reins-admin
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-admin:hc !<(admin:reins vase))
    [cards this]
  ::
      %reins-command
    ?>  (allowed:hc src.bowl)
    =^  cards  state  (handle-command:hc src.bowl !<(command:reins vase))
    [cards this]
  ::
      %reins-do
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-do:hc !<(do:reins vase))
    [cards this]
  ::
      %reins-task-do
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (route-task-do:hc !<(task-do:reins vase))
    [cards this]
  ::
      %reins-task
    ?>  (allowed:hc src.bowl)
    =^  cards  state  (handle-task-do:hc src.bowl !<(task-do:reins vase))
    [cards this]
  ==
::
++  on-watch
  |=  =path
  ^-  (quip card _this)
  ?+    path  (on-watch:def path)
      [%inventory ~]
    ?>  (allowed:hc src.bowl)
    :_  this
    =/  inv=inventory-update:reins  [harness inventory]
    [%give %fact ~ %reins-inventory !>(inv)]~
  ::
      [%session @ @ ~]
    =/  who  (slaw %p i.t.path)
    =/  key  (slaw %uv i.t.t.path)
    ?>  &(?=(^ who) ?=(^ key))
    ?>  |((allowed:hc src.bowl) =(our.bowl src.bowl))
    ?>  |(=(src.bowl u.who) =(src.bowl our.bowl))
    =/  s=sid:reins  [u.who u.key]
    =/  ses  (~(get by hosted) s)
    =/  ses  ?^(ses ses (~(get by mirrored) s))
    ?~  ses  `this                  ::  start poke may still be in flight
    :_  this
    %+  turn  (flop log.u.ses)      ::  replay backlog, ascending
    |=  [seq=@ud e=event:reins]
    ^-  card
    [%give %fact ~ %reins-update !>(`update:reins`[s seq e])]
  ::
      [%tasks ~]
    ?>  (allowed:hc src.bowl)
    :_  this                        ::  replay every task as a snapshot
    %+  turn  ~(val by tasks)
    |=  t=task:reins
    ^-  card
    [%give %fact ~ %reins-task-update !>(`task-update:reins`[%snapshot t])]
  ==
++  on-leave  on-leave:def
++  on-peek
  |=  =(pole knot)
  ^-  (unit (unit cage))
  ?+    pole  (on-peek:def pole)
      [%x %inventory ~]
    =/  inv=inventory-update:reins  [harness inventory]
    ``json+!>((en-inventory:lib inv))
  ::
      [%x %devices ~]
    :^  ~  ~  %json
    !>  %-  en-devices:lib
        %+  turn  ~(tap by devices)
        |=  [s=ship d=device:reins]
        [s online.d harness.d]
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
        ['events' (numb:enjs:format next-seq.s)]
    ==
  ::
      [%x %tasks ~]
    :^  ~  ~  %json
    !>  ^-  json
    :-  %a
    %+  turn  ~(val by tasks)
    |=(t=task:reins (en-task:lib t))
  ::
      [%x %task-host ~]
    :^  ~  ~  %json
    !>  ^-  json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['host' ?~(task-host ~ [%s (scot %p u.task-host)])]
        ['tick' ?~(tick ~ [%s (scot %dr u.tick)])]
    ==
  ::
      [%x %session who=@ key=@ %log from=@ ~]
    =/  who  (slaw %p who.pole)
    =/  key  (slaw %uv key.pole)
    =/  fro  (slaw %ud from.pole)
    ?:  |(?=(~ who) ?=(~ key) ?=(~ fro))  [~ ~]
    =/  s=sid:reins  [(need who) (need key)]
    =/  ses  (~(get by hosted) s)
    =/  ses  ?^(ses ses (~(get by mirrored) s))
    ?~  ses  [~ ~]
    :^  ~  ~  %json
    !>  ^-  json
    :-  %a
    %+  turn
      %+  skim  (flop log.u.ses)            ::  ascending
      |=([seq=@ud *] (gte seq (need fro)))
    |=  [seq=@ud e=event:reins]
    ^-  json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    ~[['seq' (numb:enjs:format seq)] ['event' (en-event:lib e)]]
  ==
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
      ?~  pend  `this                       ::  already timed out
      =/  rest=card
        [%pass [%timeout (scot %uv u.req-key) ~] %arvo %b %rest deadline.u.pend]
      ?~  p.sign  [[rest]~ this]            ::  ack: all good
      ?~  sid.u.pend  [[rest]~ this]
      =^  cards  state  (fail-mirror:hc u.sid.u.pend 'command rejected by host')
      [[rest cards] this]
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
      =^  cards  state  (fail-mirror:hc s 'host refused subscription')
      [cards this]
    ::
        %kick
      =^  cards  state  (fail-mirror:hc s 'subscription kicked')
      [cards this]
    ::
        %fact
      ?.  =(%reins-update p.cage.sign)  `this
      =^  cards  state  (mirror-event:hc !<(update:reins q.cage.sign))
      [cards this]
    ::
        %poke-ack  `this
    ==
  ::
      [%tasks ~]
    ?-    -.sign
        %watch-ack
      ?~  p.sign  `this
      ::  task-host refused: clear the mirror
      %-  (slog 'reins: task-host refused subscription' ~)
      `this(tasks ~)
    ::
        %kick
      `this(tasks ~)                        ::  lost the host: clear mirror
    ::
        %fact
      ?.  =(%reins-task-update p.cage.sign)  `this
      =^  cards  state  (mirror-task:hc !<(task-update:reins q.cage.sign))
      [cards this]
    ::
        %poke-ack  `this
    ==
  ::
      [%inv @ ~]
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?+    -.sign  `this
        %fact
      ?.  =(%reins-inventory p.cage.sign)  `this
      ?.  (~(has by devices) u.who)  `this  ::  in-flight fact after disallow
      =/  inv  !<(inventory-update:reins q.cage.sign)
      `this(devices (~(put by devices) u.who [%.y harness.inv]))
    ::
        %kick
      `this(devices (~(put by devices) u.who [%.n %unknown]))
    ::
        %watch-ack
      ?~  p.sign  `this
      `this(devices (~(put by devices) u.who [%.n %unknown]))
    ==
  ==
::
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
      =.  harness  %down
      =^  cards  state  orphan-live:hc
      [[fact-inventory:hc cards] this]
    ::
        [%error *]
      =/  txt  ((soft @t) +.pay)
      ?~  txt  ((slog 'reins: lick error (non-cord payload)' ~) `this)
      ((slog leaf+"reins: lick {(trip u.txt)}" ~) `this)
    ::
        [%reins *]
      =/  txt  ((soft @t) +.pay)
      ?~  txt  ((slog 'reins: non-cord lick payload' ~) `this)
      =^  cards  state  (handle-harness:hc u.txt)
      [cards this]
    ==
  ?:  ?=([%timeout @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    ?^  error.sign
      ((slog 'reins: behn wake error' ~) `this)
    =/  req-key  (slaw %uv i.t.wire)
    ?~  req-key  `this
    =/  pend  (~(get by pending) u.req-key)
    ?~  pend  `this                          ::  already acked
    =.  pending  (~(del by pending) u.req-key)
    =.  devices  (~(put by devices) ship.u.pend [%.n %unknown])
    ?~  sid.u.pend  `this
    =^  cards  state  (fail-mirror:hc u.sid.u.pend 'host unreachable (timeout)')
    [cards this]
  (on-arvo:def wire sign)
::
++  on-fail   on-fail:def
--
::  helper core: host-role logic over [bowl state]
::
|_  =bowl:gall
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
  ^-  (quip card _state)
  =/  cur  (~(get by hosted) s)
  ?~  cur  `state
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
  :_  state(hosted (~(put by hosted) s new))
  [%give %fact ~[(sess-path s)] %reins-update !>(upd)]~
::  +fact-inventory: push inventory to /inventory watchers
::
++  fact-inventory
  ^-  card
  =/  inv=inventory-update:reins  [harness inventory]
  [%give %fact ~[/inventory] %reins-inventory !>(inv)]
::  +orphan-live: harness gone — mark live hosted sessions orphaned
::
++  orphan-live
  ^-  (quip card _state)
  =/  live
    %+  skim  ~(tap by hosted)
    |=  [* s=session:reins]
    ?=(?(%starting %running) status.s)
  =|  cards=(list card)
  |-
  ?~  live  [cards state]
  =^  caz  state
    (emit-event sid.q.i.live [%status %orphaned 'harness disconnected'])
  $(live t.live, cards (weld cards caz))
::  +handle-harness: parse + dispatch one harness envelope
::
++  handle-harness
  |=  txt=@t
  ^-  (quip card _state)
  =/  env  (de-env:lib txt)
  ?~  env  ((slog 'reins: bad harness envelope' ~) `state)
  ?.  =(1 v.u.env)
    ((slog 'reins: unsupported envelope version' ~) `state)
  ?.  =('event' kind.u.env)  `state
  =/  hev  (de-h-event:lib body.u.env)
  ?~  hev  ((slog 'reins: bad harness event' ~) `state)
  ?-    -.u.hev
      %hello
    =.  harness    %up
    =.  inventory  agents.hello.u.hev
    =/  live-set  (~(gas in *(set sid:reins)) live.hello.u.hev)
    ::  reconcile: the daemon is the source of truth for live processes
    =/  all  ~(tap by hosted)
    =|  cards=(list card)
    |-
    ?~  all  [[fact-inventory cards] state]
    =/  s  q.i.all
    =/  was-live  ?=(?(%starting %running %orphaned) status.s)
    =/  is-live   (~(has in live-set) sid.s)
    ?:  &(was-live !is-live)
      =^  caz  state  (emit-event sid.s [%status %failed 'lost on harness restart'])
      $(all t.all, cards (weld cards caz))
    ?:  &(?=(%orphaned status.s) is-live)
      =^  caz  state  (emit-event sid.s [%status %running 're-attached'])
      $(all t.all, cards (weld cards caz))
    $(all t.all)
  ::
      %inventory
    =.  inventory  agents.u.hev
    [[fact-inventory ~] state]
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
    ((slog leaf+"reins: harness error {(trip msg.u.hev)}" ~) `state)
  ==
::  +handle-admin: local admin poke — controller-side cluster management
::
++  handle-admin
  |=  act=admin:reins
  ^-  (quip card _state)
  ?-    -.act
      %allow
    `state(allow (~(put in allow) ship.act))
  ::
      %disallow
    =/  leave=(list card)
      ?.  (~(has by devices) ship.act)  ~
      :_  ~
      [%pass [%inv (scot %p ship.act) ~] %agent [ship.act %reins] %leave ~]
    :_  %_  state
          allow    (~(del in allow) ship.act)
          devices  (~(del by devices) ship.act)
        ==
    %+  weld  leave
    ^-  (list card)
    %+  murn  ~(tap by sup.bowl)
    |=  [=duct [=ship =path]]
    ^-  (unit card)
    ?.  =(ship ship.act)  ~
    `[%give %kick ~[path] `ship]
  ::
      %watch-device
    ?:  (~(has by devices) ship.act)  `state
    :_  state(devices (~(put by devices) ship.act [%.n %unknown]))
    :~  :*  %pass  [%inv (scot %p ship.act) ~]  %agent  [ship.act %reins]
            %watch  /inventory
        ==
    ==
  ::
  ::  task-manager admin: designate who owns the synced task list.
  ::  remote host → subscribe to its /tasks; cleared/changed → leave the
  ::  old one + reset the mirror. (loop arming / %set-tick is Task 3.)
      %set-task-host
    ?:  =(task-host host.act)  `state       ::  no-op
    =/  leave=(list card)
      ?~  task-host  ~
      ?:  =(u.task-host our.bowl)  ~         ::  we were host: nothing to leave
      [%pass [%tasks ~] %agent [u.task-host %reins] %leave ~]~
    =/  watch=(list card)
      ?~  host.act  ~
      ?:  =(u.host.act our.bowl)  ~          ::  we are host: no subscription
      [%pass [%tasks ~] %agent [u.host.act %reins] %watch /tasks]~
    =/  new-tasks=(map task-id:reins task:reins)
      ?~  host.act               ~          ::  cleared
      ?:  =(u.host.act our.bowl)  tasks      ::  we are host: keep our list
      ~                                      ::  remote host: reset the mirror
    [(weld leave watch) state(task-host host.act, tasks new-tasks)]
  ::
      %set-tick  `state
  ==
::  +handle-command: host role — a command for a session we host
::
++  handle-command
  |=  [from=ship cmd=command:reins]
  ^-  (quip card _state)
  =/  s=sid:reins
    ?-  -.cmd
      %start-session      sid.cmd
      %send-turn          sid.cmd
      %answer-permission  sid.cmd
      %end-session        sid.cmd
    ==
  ?>  =(controller.s from)                ::  only your own sessions
  ?-    -.cmd
      %start-session
    ?<  (~(has by hosted) sid.cmd)
    ?.  ?=(%up harness)
      ~|  %harness-down  !!                ::  nack → controller sees failure
    =/  new=session:reins
      [sid.cmd our.bowl agent-id.cmd cwd.cmd %starting now.bowl ~ ~ 0]
    :_  state(hosted (~(put by hosted) sid.cmd new))
    [(spit-req (en-harness-req:lib cmd))]~
  ::
      *
    ?.  (~(has by hosted) s)
      ~|  %no-such-session  !!
    ?.  ?=(%up harness)
      ~|  %harness-down  !!
    :_  state
    [(spit-req (en-harness-req:lib cmd))]~
  ==
::  +handle-do: local poke (client/dojo) — controller role
::
++  handle-do
  |=  d=do:reins
  ^-  (quip card _state)
  ?:  =(host.d our.bowl)
    (handle-command our.bowl cmd.d)        ::  local machine: host directly
  ::  remote: mirror bookkeeping + subscribe-then-poke + timeout
  =/  cmd  cmd.d
  =/  s=sid:reins
    ?-  -.cmd
      %start-session      sid.cmd
      %send-turn          sid.cmd
      %answer-permission  sid.cmd
      %end-session        sid.cmd
    ==
  =/  req-key=@uv  (sham [eny.bowl now.bowl key.s])
  =/  deadline  (add now.bowl ~s30)
  =/  cards=(list card)
    :~  :*  %pass  [%cmd (scot %uv req-key) ~]  %agent  [host.d %reins]
            %poke  %reins-command  !>(cmd)
        ==
        [%pass [%timeout (scot %uv req-key) ~] %arvo %b %wait deadline]
    ==
  =.  pending  (~(put by pending) req-key [host.d `s deadline])
  ?.  ?=(%start-session -.cmd)
    [cards state]
  =.  mirrored
    %+  ~(put by mirrored)  s
    [s host.d agent-id.cmd cwd.cmd %starting now.bowl ~ ~ 0]
  :_  state
  :_  cards
  :*  %pass  [%sess (scot %p controller.s) (scot %uv key.s) ~]
      %agent  [host.d %reins]
      %watch  (sess-path s)
  ==
::  +mirror-event: controller side — apply a remote update + re-fact locally
::
++  mirror-event
  |=  upd=update:reins
  ^-  (quip card _state)
  =/  cur  (~(get by mirrored) sid.upd)
  ?~  cur  `state
  ?:  (lth seq.upd next-seq.u.cur)  `state  ::  replay: already have it
  %-  ?.  (gth seq.upd next-seq.u.cur)  same
      (slog 'reins: seq gap on mirror' ~)
  =/  new=session:reins
    %_  u.cur
      log       [[seq.upd event.upd] log.u.cur]
      next-seq  +(seq.upd)
      status    ?:(?=(%status -.event.upd) status.event.upd status.u.cur)
    ==
  :_  state(mirrored (~(put by mirrored) sid.upd new))
  [%give %fact ~[(sess-path sid.upd)] %reins-update !>(upd)]~
::  +fail-mirror: mark a mirrored session unreachable locally
::
++  fail-mirror
  |=  [s=sid:reins why=@t]
  ^-  (quip card _state)
  =/  cur  (~(get by mirrored) s)
  ?~  cur  `state
  =/  seq  next-seq.u.cur
  =/  upd=update:reins  [s seq [%status %unreachable why]]
  =/  new=session:reins
    %_  u.cur
      log       [[seq [%status %unreachable why]] log.u.cur]
      next-seq  +(seq)
      status    %unreachable
    ==
  :_  state(mirrored (~(put by mirrored) s new))
  [%give %fact ~[(sess-path s)] %reins-update !>(upd)]~
::  +emit-task: fact a task-update to /tasks subscribers
::
++  emit-task
  |=  upd=task-update:reins
  ^-  card
  [%give %fact ~[/tasks] %reins-task-update !>(upd)]
::  +handle-task-do: host role — apply a mutation to the authoritative list
::
++  handle-task-do
  |=  [from=ship act=task-do:reins]
  ^-  (quip card _state)
  ?-    -.act
      %add
    =/  id=task-id:reins  (sham [eny.bowl now.bowl project.act item.act])
    =/  new=task:reins
      :*  id
          project.act
          item.act
          assignee.act
          cwd.act
          %open
          now.bowl
          from                              ::  creator
          ~                                 ::  last-prompted
          ~                                 ::  session
      ==
    :_  state(tasks (~(put by tasks) id new))
    [(emit-task [%snapshot new])]~
  ::
      %set-status
    =/  cur  (~(get by tasks) id.act)
    ?~  cur  ~|('reins: no such task' !!)    ::  unknown id → nack
    =/  new=task:reins  u.cur(status status.act)
    :_  state(tasks (~(put by tasks) id.act new))
    [(emit-task [%snapshot new])]~
  ::
      %delete
    ?.  (~(has by tasks) id.act)  ~|('reins: no such task' !!)
    :_  state(tasks (~(del by tasks) id.act))
    [(emit-task [%removed id.act])]~
  ==
::  +route-task-do: controller role — apply locally if host, else forward
::
++  route-task-do
  |=  act=task-do:reins
  ^-  (quip card _state)
  ?~  task-host  ~|('reins: no task-host set' !!)
  ?:  =(u.task-host our.bowl)
    (handle-task-do our.bowl act)           ::  we own the list
  :_  state                                 ::  forward to the host, allow-gated
  :~  :*  %pass  /task  %agent  [u.task-host %reins]
          %poke  %reins-task  !>(act)
      ==
  ==
::  +mirror-task: controller side — apply a remote snapshot/removed + re-fact
::
++  mirror-task
  |=  upd=task-update:reins
  ^-  (quip card _state)
  =/  new-tasks=(map task-id:reins task:reins)
    ?-  -.upd
      %snapshot  (~(put by tasks) id.task.upd task.upd)
      %removed   (~(del by tasks) id.upd)
    ==
  :_  state(tasks new-tasks)
  [(emit-task upd)]~                         ::  re-fact to local /tasks watchers
--
