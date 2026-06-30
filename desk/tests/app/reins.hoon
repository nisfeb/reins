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
--
