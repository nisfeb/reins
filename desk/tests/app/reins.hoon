::  agent tests for the reins task-loop hardening (Task 6, Part A).
::
::    verifies the [%tick ~] wake SKIPS a due task whose assignee.device is THIS
::    ship while the local harness is %down. without the guard the drive path
::    (prompt-task -> handle-do -> handle-command) hits `~| %harness-down !!`,
::    which rolls back the WHOLE wake (state + re-arm) and consumes the fired
::    behn timer -> the loop dies silently forever. the skip leaves the task
::    %open (it retries next tick) and the wake completes + re-arms.
::
::    the contrast test (harness %up) proves the very same task IS otherwise
::    "due" and driven (a lick %spit goes out): so the %down skip is what averts
::    the crash, not an accidentally-undue task.
::
/-  sur=reins
/+  *test-agent
/=  reins-agent  /app/reins
|%
::  state-2-replica: structural copy of app/reins.hoon's state-2 (its mold is
::  internal), built here and fed to +on-load via the soft-cast path.
+$  state-2-replica
  $:  %2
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
  ==
::  one open task assigned to ~zod (== our in the test bowl) / agent echo.
++  a-task
  ^-  task:sur
  :*  id=`@uv`0v1
      project='proj'
      item='do the thing'
      assignee=`assignee:sur`[~zod ~.echo '']
      cwd='/tmp'
      status=%open
      created=`@da`~2024.1.1
      creator=~zod
      last-prompted=~
      session=~
  ==
::  a state-2 value armed as task-host with one open, due, locally-assigned
::  task, parameterized on harness up/down. (the map key is irrelevant to the
::  loop, which scans ~(val by tasks); it matches a-task's id for realism.)
++  state-with
  |=  hs=?(%up %down)
  ^-  state-2-replica
  :*  %2
      ~                                              ::  allow
      hs                                             ::  harness
      ~                                              ::  inventory
      ~                                              ::  hosted
      ~                                              ::  devices
      ~                                              ::  mirrored
      ~                                              ::  pending
      `~zod                                          ::  task-host (== our)
      `~s5                                           ::  tick (armed)
      (~(put by *(map task-id:sur task:sur)) `@uv`0v1 a-task)
      ~                                              ::  tick-timer
  ==
::  a loop-bound sid and the task that points at it.
++  s-sid  ^-  sid:sur  [~zod `@uv`0v2]
++  bound-task
  ^-  task:sur
  =/  t  a-task
  t(session `s-sid)
::  state with one mirrored session (parameterized status) and one task bound to
::  it — the shape fail-mirror sees when a loop-driven start fails vs a live
::  session is transiently kicked.
++  req-key  `@uv`0v3
++  state-with-mirror
  |=  st=sess-status:sur
  ^-  state-2-replica
  =/  ses=session:sur
    :*  s-sid  ~zod  ~.echo  '/tmp'  st  `@da`~2024.1.1  ~  ~  0
    ==
  ::  an outstanding command poke keyed to this session, so a %poke-ack nack on
  ::  /cmd routes into fail-mirror for s-sid.
  =/  pend  (~(put by *(map @uv [ship=ship sid=(unit sid:sur) deadline=@da])) req-key [~zod `s-sid `@da`~2024.1.1])
  :*  %2
      ~                                              ::  allow
      %up                                            ::  harness
      ~                                              ::  inventory
      ~                                              ::  hosted
      ~                                              ::  devices
      (~(put by *(map sid:sur session:sur)) s-sid ses)
      pend                                           ::  pending
      `~zod                                          ::  task-host
      `~s5                                           ::  tick
      (~(put by *(map task-id:sur task:sur)) `@uv`0v1 bound-task)
      ~                                              ::  tick-timer
  ==
::  a state with the bound session in HOSTED (local assignee), parameterized
::  status — the shape prompt-task sees when a local loop session has died
::  (harness restart → %failed) vs is still running.
++  state-with-hosted
  |=  st=sess-status:sur
  ^-  state-2-replica
  =/  ses=session:sur
    :*  s-sid  ~zod  ~.echo  '/tmp'  st  `@da`~2024.1.1  ~  ~  0
    ==
  :*  %2
      ~                                              ::  allow
      %up                                            ::  harness
      ~                                              ::  inventory
      (~(put by *(map sid:sur session:sur)) s-sid ses)
      ~                                              ::  devices
      ~                                              ::  mirrored
      ~                                              ::  pending
      `~zod                                          ::  task-host
      `~s5                                           ::  tick
      (~(put by *(map task-id:sur task:sur)) `@uv`0v1 bound-task)
      ~                                              ::  tick-timer
  ==
::  did a card fact a task-update? fail-mirror facts the unbound task only when
::  it actually clears a binding (never-started session), not on a live kick.
++  faced-task-update
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  =card
  ?=([%give %fact * [%reins-task-update *]] card)
::  did a card fact a %snapshot whose task has session=~? pins the PAYLOAD of
::  the unbind fact, not just that some task-update went out.
++  faced-unbound-snapshot
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  =card
  ?.  ?=([%give %fact *] card)  %.n
  ?.  =(%reins-task-update p.cage.p.card)  %.n
  =/  upd  ((soft task-update:sur) q.q.cage.p.card)
  ?&(?=([~ %snapshot *] upd) =(~ session.task.u.upd))
::  did fail-mirror send the best-effort orphan reap (%end-session on /reap)?
++  reaped
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  =card
  ?=([%pass [%reap ~] %agent * %poke %reins-command *] card)
::  the session sid the saved state's task 0v1 is bound to (~ if unbound).
::  crashes (= test failure) if the state no longer soft-casts.
++  saved-binding
  |=  sav=vase
  ^-  (unit sid:sur)
  =/  st  ((soft state-2-replica) q.sav)
  ?~  st  !!
  session:(~(got by tasks.u.st) `@uv`0v1)
::  did the wake drive the task? a drive emits a lick %spit (start-session).
++  drove
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  =card
  ?=([%pass * %arvo %l %spit *] card)
::  did the wake re-arm? it must always pass a fresh /tick %behn %wait.
++  re-armed
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  =card
  ?=([%pass [%tick ~] %arvo %b %wait *] card)
::  the load-bearing one: a due, locally-assigned task with the harness %down
::  is SKIPPED, not driven — and crucially the wake does not crash (eval-mare
::  surfaces the `~| %harness-down !!` trace as a failure here), and it re-arms.
++  test-tick-skips-down-local-harness
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %down)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(|))
  (ex-equal !>((re-armed caz)) !>(&))
::  contrast: the identical task with the harness %up IS driven (lick %spit),
::  confirming it was genuinely due.
++  test-tick-drives-up-local-harness
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(&))
  (ex-equal !>((re-armed caz)) !>(&))
::  a /tick wake that carries a behn error must NOT kill the loop: it skips this
::  beat's work (no drive) but still re-arms, so the next tick fires. without the
::  fix the error branch returned `this` with no re-arm and the loop died forever.
++  test-tick-wake-error-re-arms
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake `[leaf+"boom"]~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(|))
  (ex-equal !>((re-armed caz)) !>(&))
::  a mirror failure on a task's session that never got past %starting (its
::  start-session never landed) unbinds the task — facting the cleared task — so
::  the next tick re-mints rather than nudging a dead sid.
++  test-fail-mirror-unbinds-never-started
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-mirror %starting)))
  ;<  caz=(list card)  bind:m
    (do-agent [%cmd (scot %uv req-key) ~] [~zod %reins] %poke-ack `[leaf+"nope"]~)
  ::  the fact carries session=~ (not just "some task-update went out") ...
  ;<  ~                bind:m  (ex-equal !>((faced-unbound-snapshot caz)) !>(&))
  ::  ... a best-effort reap chases the possibly-late-landing orphan ...
  ;<  ~                bind:m  (ex-equal !>((reaped caz)) !>(&))
  ::  ... and the STATE itself is unbound (the fact alone isn't enough:
  ::  tick-wake reads state, so a fact-without-unbind would still nudge).
  ;<  sav=vase         bind:m  get-save
  (ex-equal !>((saved-binding sav)) !>(~))
::  the SAME failure on an already-running session keeps the binding (no task
::  fact, no reap): unbinding here would mint a duplicate session next tick.
++  test-fail-mirror-keeps-running-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-mirror %running)))
  ;<  caz=(list card)  bind:m
    (do-agent [%cmd (scot %uv req-key) ~] [~zod %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~                bind:m  (ex-equal !>((faced-task-update caz)) !>(|))
  ;<  ~                bind:m  (ex-equal !>((reaped caz)) !>(|))
  ;<  sav=vase         bind:m  get-save
  (ex-equal !>((saved-binding sav)) !>(`s-sid))
::  a task bound to a LOCAL session that terminally died (harness restart →
::  %failed) is re-driven: the tick re-mints a fresh session instead of
::  nudging the corpse forever. the saved binding must change.
++  test-tick-remints-dead-local-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %failed)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(&))
  ;<  sav=vase         bind:m  get-save
  =/  nb  (saved-binding sav)
  (ex-equal !>(?&(?=(^ nb) !=(`s-sid nb))) !>(&))
::  contrast: bound to a local session that is still %running → same sid kept
::  (nudge, not re-mint).
++  test-tick-keeps-running-local-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(&))
  ;<  sav=vase         bind:m  get-save
  (ex-equal !>((saved-binding sav)) !>(`s-sid))
--
