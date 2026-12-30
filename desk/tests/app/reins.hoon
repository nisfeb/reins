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
/+  *test-agent, lib=reins, test
/=  reins-agent  /app/reins
/=  report-mark  /mar/reins/report
/=  command-mark  /mar/reins/command
/=  do-mark  /mar/reins/do
/=  health-mark  /mar/reins/health
/=  version-mark  /mar/reins/version
/=  task-do-mark  /mar/reins/task-do
/=  task-mark  /mar/reins/task
/=  device-do-mark  /mar/reins/device-do
/=  admin-mark  /mar/reins/admin
/=  inventory-mark  /mar/reins/inventory
/=  task-update-mark  /mar/reins/task-update
/=  update-mark  /mar/reins/update
/=  designate-mark  /mar/reins/designate
/=  queue-mark  /mar/reins/queue
/=  schedule-mark  /mar/reins/schedule
/=  request-mark  /mar/reins/request
/=  connection-mark  /mar/reins/connection
/=  owners-mark  /mar/reins/owners
/=  seen-mark  /mar/reins/seen
/=  copy-mark  /mar/reins/copy
/=  watchdog-mark  /mar/reins/watchdog
/=  sheet-mark  /mar/reins/sheet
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
::  the project-info and host-report shapes state-3 stored, before last
+$  project-info-3  [name=@t path=@t branch=@t dirty=? ahead=@ud behind=@ud]
+$  host-report-3
  $:  agents=(list agent-desc:sur)
      machine=(unit machine-report:sur)
      projects=(list project-info-3)
      usage=(map @t account-usage:sur)
      spend=(unit spend:sur)
      at=@da
  ==
::  state-4-replica: the same for state-4 (projects carry their last commit).
+$  state-4-replica
  $:  %4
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
::  state-5-replica: state-5 adds each session's start options and last
::  activity, as meta right after the tag (the rest is state-4's tail).
+$  state-5-replica
  $:  %5
      meta=(map sid:sur sess-meta:sur)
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
::  state-6-replica: state-6 adds each machine's health (v0.2.0), right
::  after the tag (the rest is state-5's tail).
+$  state-6-replica
  $:  %6
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-7-replica: state-7 adds each ship's protocol and harness version
+$  state-7-replica
  $:  %7
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-8-replica: state-8 adds who designated us task host, tasks on
::  their way to a new host, and task-host problems (v0.2.14)
+$  state-8-replica
  $:  %8
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  the agent's current state
::  state-9-replica: state-9 adds each session's queued messages and the
::  one being delivered (v0.2.16)
+$  state-9-replica
  $:  %9
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-10-replica: state-10 adds each task's result (v0.2.18)
+$  state-10-replica
  $:  %10
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-11-replica: state-11 adds each machine's health history (c2)
+$  state-11-replica
  $:  %11
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-12-replica: state-12 adds each session's cumulative spend (F1)
+$  state-12-replica
  $:  %12
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-13-replica: state-13 adds scheduled runs and their timer, right
::  after the tag (protocol 13)
+$  state-13-replica
  $:  %13
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-14-replica: state-14 adds feature requests, right after the tag
+$  state-14-replica
  $:  %14
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-15-replica: state-15 adds each mirror's skew, right after the tag
+$  state-15-replica
  $:  %15
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-16-replica: state-16 adds each entry's time, right after the tag
+$  state-16-replica
  $:  %16
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-17-replica: state-17 adds the sessions renamed by hand
+$  state-17-replica
  $:  %17
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      $=  rest
      $:  stamps=(map sid:sur (map @ud @da))
          skew=(map sid:sur @ud)
          requests=(map @uv request:sur)
          schedules=(map @uv schedule:sur)
          sched-timer=(unit @da)
          spend=(map sid:sur sess-spend:sur)
          history=(map ship (list sample:sur))
          results=(map task-id:sur task-result:sur)
          queues=(map sid:sur (list queued:sur))
          delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
          injecting=(map sid:sur (list queued:sur))
          turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
          designated-by=(unit ship)
          moves=(map task-id:sur task-move:sur)
          task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
          outbox=(map ship (list @ta))
          waiting=(unit [host=ship dos=(list task-do:sur)])
          versions=(map ship version-info:sur)
          health=(map ship health:sur)
          meta=(map sid:sur sess-meta:sur)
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
  ==
::  state-18-replica: state-18 adds each machine's state, right after the tag
+$  state-18-replica
  $:  %18
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-19-replica: state-19 adds each schedule's book, right after the tag
+$  state-19-replica
  $:  %19
      books=(map @uv sched-book:sur)
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-20-replica: state-20 adds service connections, right after the tag
+$  state-20-replica
  $:  %20
      connections=(map @uv connection:sur)
      cx=conn-side:sur
      books=(map @uv sched-book:sur)
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-21-replica: state-21 adds the owners, what machines say of theirs and the
::  copy acceptance, right after the tag
+$  state-21-replica
  $:  %21
      owners=(set ship)
      peers=(map ship owner-view:sur)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:sur)
      cx=conn-side:sur
      books=(map @uv sched-book:sur)
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-22-replica: state-22 adds the read marks, right after the tag
+$  state-22-replica
  $:  %22
      seen=(map sid:sur @ud)
      owners=(set ship)
      peers=(map ship owner-view:sur)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:sur)
      cx=conn-side:sur
      books=(map @uv sched-book:sur)
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-23-replica: state-23 adds fleet watchdog hosts, timer and grace
+$  state-23-replica
  $:  %23
      watch-hosts=(map ship watch-host:sur)
      watch-timer=(unit @da)
      watch-grace=(unit @da)
      seen=(map sid:sur @ud)
      owners=(set ship)
      peers=(map ship owner-view:sur)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:sur)
      cx=conn-side:sur
      books=(map @uv sched-book:sur)
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-24-replica: state-24 adds cleared-session snapshots
+$  state-24-replica
  $:  %24
      cleared=(list cleared-sess:sur)
      watch-hosts=(map ship watch-host:sur)
      watch-timer=(unit @da)
      watch-grace=(unit @da)
      seen=(map sid:sur @ud)
      owners=(set ship)
      peers=(map ship owner-view:sur)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:sur)
      cx=conn-side:sur
      books=(map @uv sched-book:sur)
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  state-25-replica: state-25 adds starred sessions
+$  state-25-replica
  $:  %25
      starred=(set sid:sur)
      cleared=(list cleared-sess:sur)
      watch-hosts=(map ship watch-host:sur)
      watch-timer=(unit @da)
      watch-grace=(unit @da)
      seen=(map sid:sur @ud)
      owners=(set ship)
      peers=(map ship owner-view:sur)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:sur)
      cx=conn-side:sur
      books=(map @uv sched-book:sur)
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
+$  state-26-replica
  $:  %26
      sheets=(map sheet-id:sur sheet:sur)
      task-meta=(map task-id:sur task-meta:sur)
      sheet-timer=(unit @da)
      sheet-dirty=(set sheet-id:sur)
      sheet-patch-timer=(unit @da)
      starred=(set sid:sur)
      cleared=(list cleared-sess:sur)
      watch-hosts=(map ship watch-host:sur)
      watch-timer=(unit @da)
      watch-grace=(unit @da)
      seen=(map sid:sur @ud)
      owners=(set ship)
      peers=(map ship owner-view:sur)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:sur)
      cx=conn-side:sur
      books=(map @uv sched-book:sur)
      dev-states=(map ship device-state:sur)
      labels=(map sid:sur @t)
      titled=(set sid:sur)
      stamps=(map sid:sur (map @ud @da))
      skew=(map sid:sur @ud)
      requests=(map @uv request:sur)
      schedules=(map @uv schedule:sur)
      sched-timer=(unit @da)
      spend=(map sid:sur sess-spend:sur)
      history=(map ship (list sample:sur))
      results=(map task-id:sur task-result:sur)
      queues=(map sid:sur (list queued:sur))
      delivering=(map sid:sur [=queued:sur acked=? worked=? lost=?])
      injecting=(map sid:sur (list queued:sur))
      turns=(map sid:sur [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:sur task-move:sur)
      task-notes=(list [at=@da id=(unit task-id:sur) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:sur)])
      versions=(map ship version-info:sur)
      health=(map ship health:sur)
      meta=(map sid:sur sess-meta:sur)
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
::  the agent's current state
+$  state-now  state-26-replica
::  state-3-replica: state-3 as it was stored, with the old project shape.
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
      own=host-report-3
      reports=(map ship host-report-3)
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
::  status and task-host — the shape prompt-task sees when a local loop
::  session has died (harness restart → %failed) vs is still running, and the
::  shape check-task-done must IGNORE when we aren't the host.
++  state-with-hosted
  |=  [st=sess-status:sur host=ship]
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
      `host                                          ::  task-host
      `~s5                                           ::  tick
      (~(put by *(map task-id:sur task:sur)) `@uv`0v1 bound-task)
      ~                                              ::  tick-timer
  ==
::  a state armed as host with one open UNBOUND task assigned to a REMOTE
::  device (~tyr) — the shape the tick sees before minting a remote session.
++  state-with-remote-task
  ^-  state-2-replica
  =/  t  a-task
  =/  rt  t(assignee [~tyr ~.echo ''])
  :*  %2
      ~                                              ::  allow
      %up                                             ::  harness
      ~                                              ::  inventory
      ~                                              ::  hosted
      ~                                              ::  devices
      ~                                              ::  mirrored
      ~                                              ::  pending
      `~zod                                          ::  task-host
      `~s5                                           ::  tick
      (~(put by *(map task-id:sur task:sur)) `@uv`0v1 rt)
      ~                                              ::  tick-timer
  ==
::  is a card the /rep/~nec watch of ~nec's /report? (a ?= pattern cannot
::  hold the wire's '~nec' cord, so the wire is compared by value)
++  watches-rep-nec
  |=  c=card
  ^-  ?
  ?.  ?=([%pass * %agent [@ %reins] %watch [%report ~]] c)  |
  &(=([%rep '~nec' ~] p.c) =(~nec ship.q.c))
::  a harness envelope carrying an %output h-event for [sid] — what the lick
::  socket delivers when a local agent prints something.
++  output-env
  |=  [s=sid:sur content=@t]
  ^-  @t
  %-  en:json:html
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['v' [%n '1']]
      ['id' [%s 't1']]
      ['kind' [%s 'event']]
      :-  'body'
      :-  %o
      %-  malt
      ^-  (list [@t json])
      :~  ['type' [%s 'output']]
          ['sid' (en-sid:lib s)]
          ['content' [%s content]]
      ==
  ==
::  the saved state's task 0v1 status. crashes if the state no longer casts.
++  saved-status
  |=  sav=vase
  ^-  task-status:sur
  =/  st  ((soft state-now) q.sav)
  ?~  st  !!
  status:(~(got by tasks.u.st) `@uv`0v1)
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
  =/  st  ((soft state-now) q.sav)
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
::  a parked task is left alone: the tick does not drive it and run now
::  is refused, until it is opened again
++  test-parked-task-is-not-driven
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *                bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status `@uv`0v1 %parked]))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>(|) !>((drove caz)))
  ;<  ~                bind:m  (ex-equal !>(&) !>((re-armed caz)))
  ;<  ~                bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1])))
  ;<  *                bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status `@uv`0v1 %open]))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  (ex-equal !>(&) !>((drove caz)))
::  parking a task whose session runs interrupts its turn (a lick %spit)
::  and keeps the session bound for later
++  test-parking-interrupts-and-keeps-the-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status `@uv`0v1 %parked]))
  ;<  ~                bind:m  (ex-equal !>(&) !>((drove caz)))
  ;<  sav=vase         bind:m  get-save
  ;<  ~                bind:m  (ex-equal !>(`task-status:sur`%parked) !>((saved-status sav)))
  ;<  ~                bind:m  (ex-equal !>(`(unit sid:sur)``s-sid) !>((saved-binding sav)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  (ex-equal !>(|) !>((drove caz)))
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
::  a kick on a live mirror's feed is the host dropping our subscription
::  (a clogged queue, a restart), not the session ending: the mirror keeps
::  its status and watches again from what it holds, after a pause
++  test-mirror-kick-rewatches-not-unreachable
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-mirror %running)))
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(put by wex.b) [/sess/~zod/0v2 ~zod %reins] [& /session/~zod/0v2]))
  ;<  caz=(list card)  bind:m  (do-agent /sess/~zod/0v2 [~zod %reins] %kick ~)
  ;<  sav=vase         bind:m  get-save
  =/  st  ((soft state-now) q.sav)
  ?~  st  !!
  ;<  ~  bind:m
    (ex-equal !>(`sess-status:sur`%running) !>(status:(~(got by mirrored.u.st) s-sid)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%pass * %arvo %b %wait *] c)  |
        =(/sess-retry/~zod/0v2 p.c)
  ;<  caz2=(list card)  bind:m  (do-arvo /sess-retry/~zod/0v2 [%behn %wake ~])
  %+  ex-equal  !>(&)
  !>  %+  lien  caz2
      |=  c=card
      =(c [%pass /sess/~zod/0v2 %agent [~zod %reins] %watch /session/~zod/0v2])
::  a reload watches an unreachable mirror again, and a granted watch
::  brings it back to running with a logged "feed restored"
++  test-unreachable-mirror-restored-on-reload
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>((state-with-mirror %unreachable)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        =(c [%pass /sess/~zod/0v2 %agent [~zod %reins] %watch /session/~zod/0v2])
  ;<  *  bind:m  (do-agent /sess/~zod/0v2 [~zod %reins] %watch-ack ~)
  ;<  sav=vase  bind:m  get-save
  =/  st  ((soft state-now) q.sav)
  ?~  st  !!
  (ex-equal !>(`sess-status:sur`%running) !>(status:(~(got by mirrored.u.st) s-sid)))
::  a mirror whose host ended it, then failed by a timeout, comes back
::  ended on a re-watch, not running: the host has nothing new to send
++  test-restored-mirror-keeps-its-ended-status
  =/  ended=state-2-replica
    =/  st  (state-with-mirror %unreachable)
    =/  ses  (~(got by mirrored.st) s-sid)
    =.  log.ses
      :~  [1 %status %unreachable 'host unreachable (timeout)']
          [0 %status %done 'done']
      ==
    =.  next-seq.ses  2
    st(mirrored (~(put by mirrored.st) s-sid ses))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(ended))
  ;<  *  bind:m  (do-agent /sess/~zod/0v2 [~zod %reins] %watch-ack ~)
  ;<  sav=vase  bind:m  get-save
  =/  st  ((soft state-now) q.sav)
  ?~  st  !!
  (ex-equal !>(`sess-status:sur`%done) !>(status:(~(got by mirrored.u.st) s-sid)))
::  a task bound to a LOCAL session that terminally died (harness restart →
::  %failed) is re-driven: the tick re-mints a fresh session instead of
::  nudging the corpse forever. the saved binding must change.
++  test-tick-remints-dead-local-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %failed ~zod)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(&))
  ;<  sav=vase         bind:m  get-save
  =/  nb  (saved-binding sav)
  (ex-equal !>(?&(?=(^ nb) !=(`s-sid nb))) !>(&))
::  a task bound to a LOCAL session that is gone from `hosted` entirely (the
::  operator forgot it) must re-mint, not crash. before the fix this sent a
::  turn to the missing sid → %no-such-session, rolling back the tick-wake and
::  dropping the recurring timer (all scheduling silently died).
++  test-tick-remints-forgotten-local-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  =/  s  (state-with %up)                       ::  hosted empty, task-host ~zod
  =/  s  s(tasks (~(put by tasks.s) `@uv`0v1 bound-task))  ::  bound to absent s-sid
  ;<  *                bind:m  (do-load reins-agent `!>(s))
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
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(&))
  ;<  sav=vase         bind:m  get-save
  (ex-equal !>((saved-binding sav)) !>(`s-sid))
::  completion contract, local path: a hosted loop session's output carrying
::  +done-token flips the bound task %done — unbound, snapshot facted.
++  test-token-completes-local-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m
    %+  do-arvo  /lick
    [%lick %soak /'reins.sock' %reins (output-env s-sid (said-text (cat 3 'all wrapped up ' (done-token-for:lib `@uv`0v1))))]
  ;<  ~                bind:m  (ex-equal !>((faced-task-update caz)) !>(&))
  ;<  sav=vase         bind:m  get-save
  ;<  ~                bind:m  (ex-equal !>((saved-status sav)) !>(%done))
  (ex-equal !>((saved-binding sav)) !>(~))
::  ordinary output without the token leaves the task untouched.
++  test-output-without-token-no-op
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid 'still working on it')])
  ;<  ~                bind:m  (ex-equal !>((faced-task-update caz)) !>(|))
  ;<  sav=vase         bind:m  get-save
  ;<  ~                bind:m  (ex-equal !>((saved-status sav)) !>(%open))
  (ex-equal !>((saved-binding sav)) !>(`s-sid))
::  host guard: a ship that is NOT the task-host sees the same output for
::  sessions it hosts but must never mutate its (mirrored) task list.
++  test-token-ignored-on-non-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~tyr)))
  ;<  caz=(list card)  bind:m
    %+  do-arvo  /lick
    [%lick %soak /'reins.sock' %reins (output-env s-sid (said-text (cat 3 'done: ' (done-token-for:lib `@uv`0v1))))]
  ;<  sav=vase         bind:m  get-save
  ;<  ~                bind:m  (ex-equal !>((saved-status sav)) !>(%open))
  (ex-equal !>((saved-binding sav)) !>(`s-sid))
::  a token from a session no task is bound to is ignored (and doesn't crash).
++  test-token-unknown-session-no-op
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m
    %+  do-arvo  /lick
    [%lick %soak /'reins.sock' %reins (output-env [~zod `@uv`0v9] (said-text (cat 3 'noise ' (done-token-for:lib `@uv`0v1))))]
  ;<  sav=vase         bind:m  get-save
  (ex-equal !>((saved-status sav)) !>(%open))
::  completion contract, REMOTE path: the tick mints + binds a session on a
::  remote assignee; its output arrives as a %reins-update fact on the host's
::  mirror, and a token there completes the task identically.
++  test-token-completes-remote-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>(state-with-remote-task))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~tyr]))
  ;<  *                bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  sav=vase         bind:m  get-save
  =/  s  (saved-binding sav)
  ?>  ?=(^ s)                                 ::  tick bound a fresh remote sid
  =/  wir=wire  [%sess (scot %p controller.u.s) (scot %uv key.u.s) ~]
  =/  upd=update:sur  [u.s 0 [%output (said-text (cat 3 'shipped ' (done-token-for:lib `@uv`0v1)))]]
  ;<  caz=(list card)  bind:m
    (do-agent wir [~tyr %reins] %fact %reins-update !>(upd))
  ;<  ~                bind:m  (ex-equal !>((faced-task-update caz)) !>(&))
  ;<  sav2=vase        bind:m  get-save
  ;<  ~                bind:m  (ex-equal !>((saved-status sav2)) !>(%done))
  (ex-equal !>((saved-binding sav2)) !>(~))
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
    projects  ~[['personal/reins' '/p/reins' 'master' | 0 0 *@da]]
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
  =/  st  !<(state-now sav)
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
  (ex-equal !>(`(list @t)`~['personal/reins']) !>((dispatch-names res)))
::  a fact from a ship we no longer watch is dropped
++  test-report-fact-unknown-device-ignored
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *          bind:m  (do-init %reins reins-agent)
  ;<  *          bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  sav0=vase  bind:m  get-save
  =/  st0  !<(state-now sav0)
  ;<  *          bind:m  (do-load reins-agent `!>(st0(devices ~)))
  ;<  *          bind:m
    (do-agent /rep/~nec [~nec %reins] %fact %reins-report !>(a-host-report))
  ;<  sav=vase   bind:m  get-save
  (ex-equal !>(*(map ship host-report:sur)) !>(reports:!<(state-now sav)))
::  watch-device subscribes to the device's /report too
++  test-watch-device-watches-report
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      watches-rep-nec
::  upgrading from state 2 re-watches /report on every known device
++  test-load-2-watches-reports
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  =/  old  (state-with %up)
  =.  devices.old  (malt ~[[~nec [& %up]]])
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>(old))
  %+  ex-equal  !>(&)
  !>  (lien caz watches-rep-nec)
::  a nacked /rep watch is retried on the next inventory fact
++  test-inv-fact-rewatches-nacked-rep
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %watch-ack `[leaf+"no report"]~)
  ;<  caz=(list card)  bind:m
    (do-agent /inv/~nec [~nec %reins] %fact %reins-inventory !>(`inventory-update:sur`[%up ~]))
  %+  ex-equal  !>(&)
  !>  (lien caz watches-rep-nec)
::  with the /rep subscription live, an inventory fact does not watch again
++  test-inv-fact-keeps-live-rep
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %watch-ack ~)
  ;<  caz=(list card)  bind:m
    (do-agent /inv/~nec [~nec %reins] %fact %reins-inventory !>(`inventory-update:sur`[%up ~]))
  %+  ex-equal  !>(&)
  !>  =(~ (skim caz watches-rep-nec))
::  a %set-mode command for a hosted session spits a "mode" req to the
::  harness and changes no state.
++  spits-mode
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  =card
  ?.  ?=([%pass * %arvo %l %spit *] card)  |
  =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
  =/  env  (de-env:lib +>+>+>+.n)
  ?~  env  |
  ?.  ?=([%o *] body.u.env)  |
  =(`[%s 'mode'] (~(get by p.body.u.env) 'action'))
++  test-set-mode-spits-to-harness
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-command !>(`command:sur`[%set-mode s-sid 'auto']))
  (ex-equal !>((spits-mode caz)) !>(&))
::  %set-model (protocol 13) goes to the harness the same way, as action
::  model, and logs nothing: no user turn for the switch
++  spits-model
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  =card
  ?.  ?=([%pass * %arvo %l %spit *] card)  |
  =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
  =/  env  (de-env:lib +>+>+>+.n)
  ?~  env  |
  ?.  ?=([%o *] body.u.env)  |
  =(`[%s 'model'] (~(get by p.body.u.env) 'action'))
++  test-set-model-spits-to-harness
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-command !>(`command:sur`[%set-model s-sid 'opus']))
  ;<  ~                bind:m  (ex-equal !>((spits-model caz)) !>(&))
  ::  and no fact: nothing was logged to the session
  %+  ex-equal  !>(|)
  !>  %+  lien  caz
      |=(=card ?=([%give %fact *] card))
::  only the session's controller may switch its model
++  test-set-model-from-a-stranger-fails
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  (ex-fail ((do-as ~nec) (do-poke %reins-command !>(`command:sur`[%set-model s-sid 'opus']))))
::  the controller path (handle-do, local host) forwards it the same way
++  test-set-mode-do-local-spits
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %set-mode s-sid 'plan']))
  (ex-equal !>((spits-mode caz)) !>(&))
::  logged user turns (terminal brief part A)
::
::  the first %reins-update fact in caz, and its position in the list
++  first-update
  |=  caz=(list card)
  ^-  (unit [idx=@ud upd=update:sur])
  =/  i  0
  |-
  ?~  caz  ~
  =*  c  i.caz
  ?:  ?&  ?=([%give %fact * *] c)
          =(%reins-update p.cage.p.c)
      ==
    `[i ;;(update:sur q.q.cage.p.c)]
  $(caz t.caz, i +(i))
::  the position of the first lick %spit in caz
++  spit-idx
  |=  caz=(list card)
  ^-  (unit @ud)
  =/  i  0
  |-
  ?~  caz  ~
  ?:  ?=([%pass * %arvo %l %spit *] i.caz)  `i
  $(caz t.caz, i +(i))
++  test-send-turn-logs-user-before-spit
  =/  txt=@t  (rap 3 ~['say "hi"' `@t`10 '<now>'])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-command !>(`command:sur`[%send-turn s-sid txt ~]))
  =/  fu  (first-update caz)
  =/  sp  (spit-idx caz)
  ?>  ?=(^ fu)
  ?>  ?=(^ sp)
  ;<  ~  bind:m  (ex-equal !>((lth idx.u.fu u.sp)) !>(&))
  ;<  ~  bind:m  (ex-equal !>(seq.upd.u.fu) !>(0))
  ?>  ?=(%output -.event.upd.u.fu)
  ;<  ~  bind:m
    %+  ex-equal  !>((de:json:html content.event.upd.u.fu))
    !>(`(unit json)``[%o (malt `(list [@t json])`~[['user' [%s txt]] ['images' [%n '0']]])])
  ::  the agent's reply lands after the logged turn
  ;<  caz2=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"hello"}')])
  =/  fu2  (first-update caz2)
  ?>  ?=(^ fu2)
  (ex-equal !>(seq.upd.u.fu2) !>(1))
::  a logged user turn quoting the done token (the loop's own prompt does)
::  must not complete the task on the task-host's mirror.
++  test-logged-user-turn-never-completes-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>(state-with-remote-task))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~tyr]))
  ;<  *                bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  sav=vase         bind:m  get-save
  =/  s  (saved-binding sav)
  ?>  ?=(^ s)
  =/  wir=wire  [%sess (scot %p controller.u.s) (scot %uv key.u.s) ~]
  =/  turn=@t  (en:json:html [%o (malt ~[['user' [%s (cat 3 'when done output ' (done-token-for:lib `@uv`0v1))]]])])
  =/  upd=update:sur  [u.s 0 [%output turn]]
  ;<  caz=(list card)  bind:m
    (do-agent wir [~tyr %reins] %fact %reins-update !>(upd))
  ;<  ~                bind:m  (ex-equal !>((faced-task-update caz)) !>(|))
  ;<  sav2=vase        bind:m  get-save
  (ex-equal !>((saved-status sav2)) !>(%open))
::  state-3 -> state-4: stored projects keep their fields and gain last=*@da
++  test-load-3-keeps-projects
  =/  old-p=project-info-3  ['personal/reins' '/p' 'master' | 1 0]
  =/  hr=host-report-3  [~ ~ ~[old-p] ~ ~ ~2026.1.1]
  =/  st3=state-3-replica
    :*  %3  ~  %up  ~  ~  ~  ~  ~  ~  ~  ~  ~
        hr  (malt ~[[~nec hr]])
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *          bind:m  (do-init %reins reins-agent)
  ;<  *          bind:m  (do-load reins-agent `!>(st3))
  ;<  sav=vase   bind:m  get-save
  =/  st  !<(state-now sav)
  =/  want=(list project-info:sur)  ~[['personal/reins' '/p' 'master' | 1 0 *@da]]
  ;<  ~  bind:m  (ex-equal !>(want) !>(projects.own.st))
  (ex-equal !>(want) !>(projects:(~(got by reports.st) ~nec)))
::  mixed desk versions: a lagging ship's old-shape report (projects
::  without last) still converts, with last=*@da
++  test-report-mark-accepts-old-shape
  =/  old=host-report-3  [~ ~ ~[['p' '/p' 'm' | 1 0]] ~ ~ ~2026.1.1]
  =/  new=host-report:sur  [~ ~ ~[['p' '/p' 'm' | 1 0 ~2026.2.2]] ~ ~ ~2026.1.1]
  =/  grab  ~(grab report-mark *host-report:sur)
  ;:  weld
    %+  expect-eq:test
      !>  `host-report:sur`[~ ~ ~[['p' '/p' 'm' | 1 0 *@da]] ~ ~ ~2026.1.1]
      !>  (noun:grab old)
    (expect-eq:test !>(new) !>((noun:grab new)))
  ==
::  a kicked /rep watch retries on a timer, not with an instant re-watch
++  test-rep-kick-retries-on-a-timer
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  caz=(list card)  bind:m  (do-agent /rep/~nec [~nec %reins] %kick ~)
  ;<  ~  bind:m  (ex-equal !>(&) !>(=(~ (skim caz watches-rep-nec))))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%pass * %arvo %b %wait *] c)  |
        =([%rep-retry '~nec' ~] p.c)
  ;<  caz2=(list card)  bind:m  (do-arvo /rep-retry/~nec [%behn %wake ~])
  (ex-equal !>(&) !>((lien caz2 watches-rep-nec)))
::  clay builds a mark's dais by running grab:noun on its default sample
::  (*vale). a gate that crashes there makes every received report fail
::  to validate: the fact is nacked, the publisher kicks, /rep never holds.
++  test-report-mark-default-sample-validates
  =/  vale  noun:~(grab report-mark *host-report:sur)
  %+  expect-eq:test
    !>  *host-report:sur
    !>  $:vale
::  garbage still fails validation
++  test-report-mark-rejects-garbage
  =/  vale  noun:~(grab report-mark *host-report:sur)
  %+  expect-eq:test
    !>  %.n
    !>  -:(mule |.((vale 42)))
::  %watch-device on a known device re-issues only the missing watches
++  test-watch-device-resyncs-missing-watches
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %kick ~)
  ;<  ~  bind:m  (set-src ~zod)               ::  the kick made src ~nec
  ;<  caz=(list card)  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz watches-rep-nec)))
  ::  /inv is still live: not watched twice
  %+  ex-equal  !>(|)
  !>  %+  lien  caz
      |=  c=card
      ?=([%pass * %agent [@ %reins] %watch [%inventory ~]] c)
:::  turn images: the logged turn counts them, the spit carries them
++  spit-body
  |=  caz=(list card)
  ^-  (unit (map @t json))
  ?~  caz  ~
  ?.  ?=([%pass * %arvo %l %spit *] i.caz)  $(caz t.caz)
  =/  n  ;;([%pass * %arvo %l %spit * * @t] i.caz)
  =/  env  (de-env:lib +>+>+>+.n)
  ?~  env  ~
  ?.  ?=([%o *] body.u.env)  ~
  `p.body.u.env
++  test-send-turn-images-logged-as-count
  =/  imgs=(list image:sur)  ~[['image/png' 'AAAA'] ['image/jpeg' 'BBBB']]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-command !>(`command:sur`[%send-turn s-sid 'see' imgs]))
  =/  fu  (first-update caz)
  ?>  ?=(^ fu)
  ?>  ?=(%output -.event.upd.u.fu)
  ;<  ~  bind:m
    %+  ex-equal  !>((de:json:html content.event.upd.u.fu))
    !>(`(unit json)``[%o (malt `(list [@t json])`~[['user' [%s 'see']] ['images' [%n '2']]])])
  =/  bod  (spit-body caz)
  ?>  ?=(^ bod)
  =/  im  (~(get by u.bod) 'images')
  ?>  ?=([~ %a *] im)
  (ex-equal !>((lent p.u.im)) !>(2))
::  the task loop's prompts carry no images
++  test-tick-drive-sends-no-images
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  =/  sends=(list (map @t json))
    %+  murn  caz
    |=  c=card
    =/  b  (spit-body ~[c])
    ?~  b  ~
    ?.  =(`[%s 'send'] (~(get by u.b) 'action'))  ~
    b
  ;<  ~  bind:m  (ex-equal !>(=(~ sends)) !>(|))
  %+  ex-equal  !>(|)
  !>  (lien sends |=(b=(map @t json) (~(has by b) 'images')))
::  mixed desk versions: clay builds the command dais from the default
::  sample, so it must normalize; an old controller's three-field
::  send-turn still lands, with no images
++  test-command-mark-default-sample-validates
  =/  vale  noun:~(grab command-mark *command:sur)
  (expect-eq:test !>(*command:sur) !>($:vale))
++  test-command-mark-accepts-old-send-turn
  =/  vale  noun:~(grab command-mark *command:sur)
  ;:  weld
    %+  expect-eq:test
      !>  `command:sur`[%send-turn s-sid 'hi' ~]
      !>  (vale [%send-turn s-sid 'hi'])
    %+  expect-eq:test
      !>  `command:sur`[%send-turn s-sid 'hi' ~[['image/png' 'Q']]]
      !>  (vale [%send-turn s-sid 'hi' ~[['image/png' 'Q']]])
    %+  expect-eq:test
      !>  `command:sur`[%end-session s-sid]
      !>  (vale [%end-session s-sid])
    ::  login (v0.2.34): a sidless command the mark accepts
    %+  expect-eq:test
      !>  `command:sur`[%login 'work' 'sk-ant-oat-xyz']
      !>  (vale [%login 'work' 'sk-ant-oat-xyz'])
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
++  test-do-mark-default-sample-validates
  =/  vale  noun:~(grab do-mark *do:sur)
  ;:  weld
    (expect-eq:test !>(*do:sur) !>($:vale))
    %+  expect-eq:test
      !>  `do:sur`[~nec %send-turn s-sid 'hi' ~]
      !>  (vale [~nec %send-turn s-sid 'hi'])
  ==
:::  a remote send-turn's poke deadline grows ~s15 per image over ~s30
++  timeout-at
  |=  caz=(list card)
  ^-  (unit @da)
  ?~  caz  ~
  ?:  ?=([%pass [%timeout *] %arvo %b %wait @] i.caz)
    `;;(@da +>+>+.i.caz)
  $(caz t.caz)
++  test-send-turn-deadline-grows-with-images
  =/  img=image:sur  ['image/png' 'AAAA']
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  =bowl            bind:m  get-bowl
  ;<  caz=(list card)  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %send-turn s-sid 'see' ~[img img img img]]))
  ;<  ~  bind:m  (ex-equal !>((timeout-at caz)) !>(`(unit @da)``(add now.bowl ~s90)))
  ;<  caz2=(list card)  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %send-turn s-sid 'plain' ~]))
  (ex-equal !>((timeout-at caz2)) !>(`(unit @da)``(add now.bowl ~s30)))
::  session list (v018 part 1)
::
++  opts-a  '{"project":"personal/reins","account":"work","permissionMode":"plan"}'
::  the saved state as the current state; crashes (= failure) if it no longer casts
++  saved
  |=  sav=vase
  ^-  state-now
  =/  st  ((soft state-now) q.sav)
  ?~  st  !!
  u.st
::  the /x/sessions row for a sid, as a json object map
++  session-row
  |=  [res=(unit (unit cage)) s=sid:sur]
  ^-  (map @t json)
  ?>  ?=([~ ~ *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%a *] j)
  |-
  ?~  p.j  !!
  ?>  ?=([%o *] i.p.j)
  ?:  =(`(en-sid:lib s) (~(get by p.i.p.j) 'sid'))  p.i.p.j
  $(p.j t.p.j)
::  state-4 -> state-5: sessions are kept and meta starts empty
++  test-load-4-adds-empty-meta
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~ 0]
  =/  st4=state-4-replica
    :*  %4  ~  %up  ~  (malt ~[[s-sid ses]])  ~  ~  ~  ~  ~  ~  ~
        *host-report:sur  ~
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>(st4))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map sid:sur sess-meta:sur)) !>(meta.st))
  (ex-equal !>(`(unit session:sur)``ses) !>((~(get by hosted.st) s-sid)))
::  state-11 -> state-12 (F1): spend starts empty, the rest is kept as is
++  test-load-11-adds-empty-spend
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~ 0]
  =/  st11=state-11-replica  *state-11-replica
  =.  harness.st11  %up
  =.  hosted.st11  (malt ~[[s-sid ses]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>(st11))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map sid:sur sess-spend:sur)) !>(spend.st))
  (ex-equal !>(`(unit session:sur)``ses) !>((~(get by hosted.st) s-sid)))
::  state-16 -> state-17: every device we watch is active, the rest kept
::  as is
++  test-load-16-sets-every-device-active
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~ 0]
  =/  st16=state-16-replica  *state-16-replica
  =.  harness.st16  %up
  =.  hosted.st16  (malt ~[[s-sid ses]])
  =.  devices.st16  (my ~[[~nec [& %up]] [~bud [| %unknown]]])
  =.  allow.st16  (sy ~[~nec ~bud])
  =.  skew.st16  (my ~[[s-sid 1]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>(st16))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m
    %+  ex-equal
      !>(`(map ship device-state:sur)`(my ~[[~nec %active] [~bud %active]]))
    !>(dev-states.st)
  ;<  ~  bind:m  (ex-equal !>(devices.st16) !>(devices.st))
  ;<  ~  bind:m  (ex-equal !>(`(unit session:sur)``ses) !>((~(get by hosted.st) s-sid)))
  ;<  ~  bind:m  (ex-equal !>(`(map sid:sur @ud)`(my ~[[s-sid 1]])) !>(skew.st))
  ;<  ~  bind:m  (ex-equal !>(`*`+.st16) !>(`*`+>+>+>+>+>+>+>+>+>+>+.st))
  ::  and /x/devices says so
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  =/  ds  (~(got by p.j) 'devices')
  ?>  ?=([%a *] ds)
  %+  ex-equal  !>(`(list json)`~[s+'active' s+'active'])
  !>  %+  turn  p.ds
      |=  d=json
      ?>  ?=([%o *] d)
      (~(got by p.d) 'state')
::  state-15 -> state-16: no stamps, the rest kept as is
++  test-load-15-adds-no-stamps
  =/  st15=state-15-replica  *state-15-replica
  =.  harness.st15  %up
  =.  skew.st15  (my ~[[s-sid 1]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>(st15))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map sid:sur (map @ud @da))) !>(stamps.st))
  ;<  ~  bind:m  (ex-equal !>(`(map sid:sur @ud)`(my ~[[s-sid 1]])) !>(skew.st))
  (ex-equal !>(`?(%up %down)`%up) !>(harness.st))
::  state-14 -> state-15: no skew, the rest kept as is
++  test-load-14-adds-no-skew
  =/  st14=state-14-replica  *state-14-replica
  =.  harness.st14  %up
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>(st14))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map sid:sur @ud)) !>(skew.st))
  (ex-equal !>(`?(%up %down)`%up) !>(harness.st))
::  state-13 -> state-14: no requests, the rest (schedules too) kept as is
++  test-load-13-adds-no-requests
  =/  st13=state-13-replica  *state-13-replica
  =.  harness.st13  %up
  =.  sched-timer.st13  `~2026.10.17
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>(st13))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map @uv request:sur)) !>(requests.st))
  (ex-equal !>(`?(%up %down)`%up) !>(harness.st))
::  state-12 -> state-13: no schedules and no timer, the rest kept as is
++  test-load-12-adds-no-schedules
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~ 0]
  =/  st12=state-12-replica  *state-12-replica
  =.  harness.st12  %up
  =.  hosted.st12  (malt ~[[s-sid ses]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>(st12))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map @uv schedule:sur)) !>(schedules.st))
  ;<  ~  bind:m  (ex-equal !>(`(unit @da)`~) !>(sched-timer.st))
  ::  and no schedule timer is armed for no schedules
  ;<  ~  bind:m
    %+  ex-equal  !>(|)
    !>((lien caz |=(c=card ?=([%pass [%schedule ~] %arvo %b %wait *] c))))
  (ex-equal !>(`(unit session:sur)``ses) !>((~(get by hosted.st) s-sid)))
::  mixed-version: an output WITHOUT sessionSpend leaves spend zero; one
::  carrying it records the session's cumulative spend. an older harness
::  (no field) never nacks: the output is logged, spend simply untouched.
++  test-output-spend-mixed-version
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ::  older harness: a plain text output, no spend field
  ;<  *                bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"hi"}')])
  ;<  sav0=vase        bind:m  get-save
  ::  newer harness: a sessionSpend block sets the cumulative spend
  ;<  *                bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"sessionSpend":{"usd":250000,"tokens":6200}}')])
  ;<  sav1=vase        bind:m  get-save
  ::  before: no spend field left it empty; after: the block was recorded
  =/  before  (~(get by spend:(saved sav0)) s-sid)
  =/  after   (~(get by spend:(saved sav1)) s-sid)
  =/  want=(unit sess-spend:sur)  `[usd=250.000 tokens=6.200]
  (ex-equal !>([before after]) !>([`(unit sess-spend:sur)`~ want]))
::  a local start (we host it) stores the start options
++  test-start-local-stores-meta
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  =bowl     bind:m  get-bowl
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  sav=vase  bind:m  get-save
  %+  ex-equal
    !>  `(unit sess-meta:sur)``['personal/reins' 'work' 'plan' opts-a now.bowl *@t]
  !>  (~(get by meta:(saved sav)) s-sid)
::  a remote start (mirrored here) stores them on the controller too
++  test-start-remote-stores-meta
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  =bowl     bind:m  get-bowl
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  sav=vase  bind:m  get-save
  %+  ex-equal
    !>  `(unit sess-meta:sur)``['personal/reins' 'work' 'plan' opts-a now.bowl *@t]
  !>  (~(get by meta:(saved sav)) s-sid)
::  an event moves last activity, on the host and on a mirror
++  test-events-touch-active
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  =/  r=sid:sur  [~zod `@uv`0v9]
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  ~         bind:m  (wait ~m5)
  ;<  =bowl     bind:m  get-bowl
  ;<  *         bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"hi"}')])
  ;<  *         bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %output '{"text":"yo"}']))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(now.bowl) !>(active:(~(got by meta.st) s-sid)))
  (ex-equal !>(now.bowl) !>(active:(~(got by meta.st) r)))
::  a mode change is remembered as the session's mode
++  test-set-mode-updates-meta
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *         bind:m  (do-poke %reins-do !>(`do:sur`[~zod %set-mode s-sid 'auto']))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>('auto') !>(mode:(~(got by meta:(saved sav)) s-sid)))
::  a %set-title command renames a session: its meta.title changes and the
::  command never reaches the harness (title is desk-only)
++  test-set-title-updates-meta
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *                bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %set-title s-sid 'the build']))
  ;<  sav=vase         bind:m  get-save
  ::  the title is remembered
  ;<  ~                bind:m
    (ex-equal !>('the build') !>(title:(~(got by meta:(saved sav)) s-sid)))
  ::  and nothing was spat to the harness for it
  (ex-equal !>(`(unit @ud)`~) !>((spit-idx caz)))
::  a run that goes on with another account is that account's from then on
++  test-an-account-switch-is-the-sessions-account
  =/  out
    |=  t=@t
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid t)])
  =/  account-of
    |=  sav=vase
    account:(~(got by meta:(saved sav)) s-sid)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *         bind:m  (out '{"account":"second"}')
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('second') !>((account-of sav)))
  ::  one that names none changes nothing
  ;<  *         bind:m  (out '{"account":""}')
  ;<  *         bind:m  (out '{"text":"on account of {\\"account\\":1}"}')
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>('second') !>((account-of sav)))
::  the harness's label replaces the first-turn title and follows the
::  session as it changes, but never a name given by hand; renaming to
::  nothing lets the labels back
++  test-harness-label-titles-a-session
  =/  label
    |=  t=@t
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid t)])
  =/  title-of
    |=  sav=vase
    title:(~(got by meta:(saved sav)) s-sid)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'please fix the build, it broke' ~]))
  ;<  *         bind:m  (label '{"sessionTitle":"build fix"}')
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('build fix') !>((title-of sav)))
  ;<  *         bind:m  (label '{"sessionTitle":"release notes"}')
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('release notes') !>((title-of sav)))
  ::  an empty label changes nothing
  ;<  *         bind:m  (label '{"sessionTitle":""}')
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('release notes') !>((title-of sav)))
  ::  a name given by hand stays
  ;<  *         bind:m  (do-poke %reins-do !>(`do:sur`[~zod %set-title s-sid 'mine']))
  ;<  *         bind:m  (label '{"sessionTitle":"something else"}')
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('mine') !>((title-of sav)))
  ;<  ~         bind:m  (ex-equal !>(&) !>((~(has in titled:(saved sav)) s-sid)))
  ::  a reload keeps the name, the label under it and who was renamed
  ;<  *         bind:m  (do-load reins-agent `sav)
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('mine') !>((title-of sav)))
  ;<  ~         bind:m  (ex-equal !>(&) !>((~(has in titled:(saved sav)) s-sid)))
  ;<  ~         bind:m
    (ex-equal !>(`(unit @t)``'something else') !>((~(get by labels:(saved sav)) s-sid)))
  ::  renamed to nothing, it has the label it missed meanwhile, and takes
  ::  the next
  ;<  *         bind:m  (do-poke %reins-do !>(`do:sur`[~zod %set-title s-sid '']))
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('something else') !>((title-of sav)))
  ;<  ~         bind:m  (ex-equal !>(|) !>((~(has in titled:(saved sav)) s-sid)))
  ;<  *         bind:m  (label '{"sessionTitle":"a third thing"}')
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('a third thing') !>((title-of sav)))
  ::  a rename of a session we do not know lists nothing
  ;<  *         bind:m  (do-poke %reins-do !>(`do:sur`[~zod %set-title [~zod `@uv`0v77] 'ghost']))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has in titled:(saved sav)) [~zod `@uv`0v77])))
::  a state from before labels: a session renamed by hand keeps its name
::  through the upgrade, one still titled by its first turn takes labels
++  test-load-16-keeps-hand-names
  =/  s2=sid:sur  [~zod `@uv`0v3]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *         bind:m  (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'fix the build' ~]))
  ;<  *         bind:m  (do-poke %reins-do !>(`do:sur`[~zod %set-title s-sid 'prod incident']))
  ;<  *         bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s2 ~.echo '/tmp' opts-a]))
  ;<  *         bind:m  (do-poke %reins-do !>(`do:sur`[~zod %send-turn s2 'write the docs' ~]))
  ;<  sav=vase  bind:m  get-save
  ::  as a state-16 had it: no labels, no record of who was renamed
  =/  st16=state-16-replica  [%16 +>+>+>+>+>+>+>+>+>+>+:(saved sav)]
  ;<  *         bind:m  (do-load reins-agent `!>(st16))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~         bind:m  (ex-equal !>(`(set sid:sur)`(sy ~[s-sid])) !>(titled.st))
  ;<  ~         bind:m  (ex-equal !>('prod incident') !>(title:(~(got by meta.st) s-sid)))
  ;<  *         bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"sessionTitle":"build fix"}')])
  ;<  *         bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s2 '{"sessionTitle":"docs"}')])
  ;<  sav=vase  bind:m  get-save
  ;<  ~         bind:m  (ex-equal !>('prod incident') !>(title:(~(got by meta:(saved sav)) s-sid)))
  (ex-equal !>('docs') !>(title:(~(got by meta:(saved sav)) s2)))
::  /x/sessions rows carry the options and the first user turn as title
++  test-sessions-scry-has-meta-and-title
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *    bind:m  (do-init %reins reins-agent)
  ;<  *    bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *    bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *    bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'fix the build' ~]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  row  (session-row res s-sid)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%s 'fix the build']) !>((~(get by row) 'title')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%s 'personal/reins']) !>((~(get by row) 'project')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%s 'plan']) !>((~(get by row) 'mode')))
  (ex-equal !>(`(unit json)``[%s opts-a]) !>((~(get by row) 'opts')))
::  F2: a %status event carrying git state makes the /x/sessions row include
::  a git object; a row without one carries JSON null
++  test-sessions-scry-git-state
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *    bind:m  (do-init %reins reins-agent)
  ;<  *    bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *    bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ::  before any git report the row carries JSON null for git
  ;<  res0=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  row0  (session-row res0 s-sid)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by row0) 'git')))
  ::  the harness soaks a git status event for the hosted session
  =/  g=git-state:sur  [branch='main' ahead=2 behind=1 dirty=3 commits=4]
  ;<  *    bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (git-status-env s-sid g)])
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  row  (session-row res s-sid)
  =/  gi  (~(get by row) 'git')
  ?>  ?=([~ %o *] gi)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%s 'main']) !>((~(get by p.u.gi) 'branch')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%n '2']) !>((~(get by p.u.gi) 'ahead')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%n '1']) !>((~(get by p.u.gi) 'behind')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%n '3']) !>((~(get by p.u.gi) 'dirty')))
  (ex-equal !>(`(unit json)``[%n '4']) !>((~(get by p.u.gi) 'commits')))
::  F3: a running session needs no attention — the row carries JSON null
++  test-sessions-scry-needs-attention-null
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~ 0]
  =/  st=state-now  *state-now
  =.  harness.st  %up
  =.  hosted.st  (~(put by hosted.st) s-sid ses)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  (ex-equal !>(`(unit json)``~) !>((~(get by (session-row res s-sid)) 'needsAttention')))
::  F3 derived: a session whose last turn failed needs attention; the row
::  carries a {reason: "turn failed"} object (killed derives the same way)
++  test-sessions-scry-needs-attention-failed
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %failed `@da`~2024.1.1 ~ ~ 0]
  =/  st=state-now  *state-now
  =.  harness.st  %up
  =.  hosted.st  (~(put by hosted.st) s-sid ses)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  na  (~(get by (session-row res s-sid)) 'needsAttention')
  ?>  ?=([~ %o *] na)
  (ex-equal !>(`(unit json)``[%s 'turn failed']) !>((~(get by p.u.na) 'reason')))
::  F3 derived: an idle session with a queued message its host got no answer
::  for (delivering, lost) needs attention: {reason: "queued message undelivered"}
++  test-sessions-scry-needs-attention-undelivered
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~ 0]
  =/  q=queued:sur  [`@uv`0v7 'do the thing' ~ `@da`~2024.1.1 'c1']
  =/  st=state-now  *state-now
  =.  harness.st  %up
  =.  hosted.st  (~(put by hosted.st) s-sid ses)
  =.  delivering.st  (~(put by delivering.st) s-sid [q acked=| worked=| lost=&])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  na  (~(get by (session-row res s-sid)) 'needsAttention')
  ?>  ?=([~ %o *] na)
  (ex-equal !>(`(unit json)``[%s 'queued message undelivered']) !>((~(get by p.u.na) 'reason')))
::  F3 explicit: the agent raises its hand via a %status event carrying a
::  reason; the row shows it. a later turn start ('' clears it) drops the marker
++  test-sessions-scry-needs-attention-explicit
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ::  the harness soaks a needs-attention status for the hosted session
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (attention-status-env s-sid 'please review')])
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  na  (~(get by (session-row res s-sid)) 'needsAttention')
  ?>  ?=([~ %o *] na)
  ;<  ~  bind:m
    (ex-equal !>(`(unit json)``[%s 'please review']) !>((~(get by p.u.na) 'reason')))
  ::  the next turn start clears it: an empty-reason status drops the marker
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (attention-status-env s-sid '')])
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  (ex-equal !>(`(unit json)``~) !>((~(get by (session-row res2 s-sid)) 'needsAttention')))
::  the title is stored once, when the first user turn is logged, on
::  the host and on a mirror; later turns do not change it
++  test-first-user-turn-sets-title
  =/  r=sid:sur  [~zod `@uv`0v9]
  =/  turn  |=(t=@t (user-turn:lib t 0))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'first' ~]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'second' ~]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %output '{"text":"x"}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 1 %output (turn 'remote')]))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>('first') !>(title:(~(got by meta.st) s-sid)))
  (ex-equal !>('remote') !>(title:(~(got by meta.st) r)))
::  /x/sessions never walks the log: a session with a logged user turn
::  but no meta (from before state 5) has no title
++  test-sessions-scry-title-from-meta-only
  =/  ses=session:sur
    [s-sid ~zod ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~[[0 %output (user-turn:lib 'old' 0)]] 1]
  =/  st4=state-4-replica
    :*  %4  ~  %up  ~  (malt ~[[s-sid ses]])  ~  ~  ~  ~  ~  ~  ~
        *host-report:sur  ~
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st4))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  (ex-equal !>(`(unit json)``[%s '']) !>((~(get by (session-row res s-sid)) 'title')))
::  a watch with a from seq replays only the log from there on
++  test-session-watch-from-replays-the-tail
  =/  ses=session:sur
    :*  s-sid  ~zod  ~.echo  '/tmp'  %running  `@da`~2024.1.1  ~
        ~[[2 %output 'c'] [1 %output 'b'] [0 %output 'a']]  3
    ==
  =/  st4=state-4-replica
    :*  %4  ~  %up  ~  (malt ~[[s-sid ses]])  ~  ~  ~  ~  ~  ~  ~
        *host-report:sur  ~
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st4))
  ;<  caz=(list card)  bind:m  (do-watch /session/~zod/0v2/2)
  ;<  ~  bind:m
    %+  ex-equal  !>(`(list @ud)`~[2])
    !>  (turn caz |=(c=card ?>(?=([%give %fact * *] c) seq:;;(update:sur q.q.cage.p.c))))
  ;<  caz2=(list card)  bind:m  (do-watch /session/~zod/0v2)
  (ex-equal !>(3) !>((lent caz2)))
::  a seq without Hoon's dots, as a client up to v0.2.16 writes one past
::  999 ("1001"), is read too, by the watch and by the log scry
++  test-an-undotted-seq-is-read
  =/  ses=session:sur
    :*  s-sid  ~zod  ~.echo  '/tmp'  %running  `@da`~2024.1.1  ~
        ~[[1.002 %output 'c'] [1.001 %output 'b'] [1.000 %output 'a']]  1.003
    ==
  =/  st4=state-4-replica
    :*  %4  ~  %up  ~  (malt ~[[s-sid ses]])  ~  ~  ~  ~  ~  ~  ~
        *host-report:sur  ~
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st4))
  ;<  caz=(list card)  bind:m  (do-watch `path`~[%session ~.~zod ~.0v2 ~.1001])
  ;<  ~  bind:m
    %+  ex-equal  !>(`(list @ud)`~[1.001 1.002])
    !>  (turn caz |=(c=card ?>(?=([%give %fact * *] c) seq:;;(update:sur q.q.cage.p.c))))
  ;<  res=(unit (unit cage))  bind:m  (get-peek `path`~[%x %session ~.~zod ~.0v2 %log ~.1001])
  ?>  ?=([~ ~ *] res)
  =/  j  !<(json q.u.u.res)
  (ex-equal !>(2) !>(?>(?=([%a *] j) (lent p.j))))
::  live facts reach a /from subscriber too, on the host and on a mirror
::  (gall delivers a fact only to the exact paths it names)
++  fact-paths
  |=  caz=(list card)
  ^-  (list path)
  %-  zing
  %+  murn  caz
  |=  c=card
  ?.  ?=([%give %fact * %reins-update *] c)  ~
  `paths.p.c
++  test-live-facts-reach-from-subscribers
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-watch /session/~zod/0v2/5)
  ;<  *  bind:m  (do-watch /session/~zod/0v2)
  ;<  *  bind:m  (do-watch /session/~zod/0v22/3)
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"hi"}')])
  =/  ps  (fact-paths caz)
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ (find ~[/session/~zod/0v2/5] ps))))
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ (find ~[/session/~zod/0v2] ps))))
  ;<  ~  bind:m  (ex-equal !>(|) !>(?=(^ (find ~[/session/~zod/0v22/3] ps))))
  ::  a mirror's re-fact
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m  (do-watch /session/~zod/0v9/0)
  ;<  caz2=(list card)  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %output '{"text":"yo"}']))
  (ex-equal !>(&) !>(?=(^ (find ~[/session/~zod/0v9/0] (fact-paths caz2)))))
::  fleet health (v0.2.0)
::
::  a machine report body from a v0.2.0 harness: health fields beside it
++  health-body
  ^-  json
  %-  pairs:enjs:format
  :~  ['cores' (numb:enjs:format 4)]  ['load1' (numb:enjs:format 50)]
      ['memTotalMb' (numb:enjs:format 8.000)]  ['memFreeMb' (numb:enjs:format 900)]
      ['diskFreeMb' (numb:enjs:format 2.000)]  ['liveSessions' (numb:enjs:format 0)]
      ['accounts' [%a ~]]  ['pierMb' (numb:enjs:format 1.200)]
      ['uptimeS' (numb:enjs:format 60)]  ['comet' s+'active']
  ==
++  a-health
  ^-  health:sur
  [2.000 50 900 8.000 1.200 60 'active' ~2026.1.1]
::  the /x/devices body
++  devices-json
  |=  res=(unit (unit cage))
  ^-  (map @t json)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  p.j
::  is a card the /hel/~nec watch of ~nec's /health?
++  watches-hel-nec
  |=  c=card
  ^-  ?
  ?.  ?=([%pass * %agent [@ %reins] %watch [%health ~]] c)  |
  &(=([%hel '~nec' ~] p.c) =(~nec ship.q.c))
::  state-5 -> state-6: everything kept, health empty, /health watched
++  test-load-5-adds-health
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~ 0]
  =/  st5=state-5-replica
    :*  %5  ~  ~  %up  ~  (malt ~[[s-sid ses]])  (malt ~[[~nec [& %up]]])
        ~  ~  ~  ~  ~  ~  *host-report:sur  ~
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>(st5))
  ;<  sav=vase         bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map ship health:sur)) !>(health.st))
  ;<  ~  bind:m  (ex-equal !>(`(unit session:sur)``ses) !>((~(get by hosted.st) s-sid)))
  ;<  ~  bind:m  (ex-equal !>(|) !>((lien caz watches-rep-nec)))
  (ex-equal !>(&) !>((lien caz watches-hel-nec)))
::  our harness's machine report stores our health and facts /health
++  test-harness-machine-report-stores-health
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (report-env 'machine' health-body)])
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=(c=card ?=([%give %fact [[%health ~] ~] %reins-health *] c))
  ;<  sav=vase  bind:m  get-save
  =/  h  (~(get by health:(saved sav)) ~zod)
  ?>  ?=(^ h)
  ;<  ~  bind:m  (ex-equal !>(2.000) !>(disk-free.u.h))
  (ex-equal !>('active') !>(comet.u.h))
::  an older harness's machine report has no health: none stored or facted
++  test-old-machine-report-no-health
  =/  old=json
    %-  pairs:enjs:format
    :~  ['cores' (numb:enjs:format 4)]  ['load1' (numb:enjs:format 50)]
        ['memTotalMb' (numb:enjs:format 8.000)]  ['memFreeMb' (numb:enjs:format 900)]
        ['diskFreeMb' (numb:enjs:format 2.000)]  ['liveSessions' (numb:enjs:format 0)]
        ['accounts' [%a ~]]
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (report-env 'machine' old)])
  ;<  ~  bind:m
    %+  ex-equal  !>(|)
    !>  %+  lien  caz
        |=(c=card ?=([%give %fact * %reins-health *] c))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(*(map ship health:sur)) !>(health:(saved sav)))
::  an allowed ship watching /health gets ours once known, and who owns
::  us (a json fact) always
++  test-health-watch-replays-when-known
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                 bind:m  (do-init %reins reins-agent)
  ;<  *                 bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz0=(list card)  bind:m  ((do-as ~nec) (do-watch /health))
  ;<  ~                 bind:m  (ex-equal !>(&) !>(?=([[%give %fact ~ %json *] ~] caz0)))
  ;<  *                 bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (report-env 'machine' health-body)])
  ;<  caz=(list card)   bind:m  (do-watch /health)
  (ex-equal !>(&) !>(?=([[%give %fact ~ %reins-health *] [%give %fact ~ %json *] ~] caz)))
::  a stranger may not watch /health
++  test-health-watch-refuses-stranger
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  (ex-fail ((do-as ~bus) (do-watch /health)))
::  watch-device subscribes to the device's /health; its facts show in
::  /x/devices, and our own health is self
++  test-device-health-in-devices-scry
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  ~                bind:m  (ex-equal !>(&) !>((lien caz watches-hel-nec)))
  ;<  *  bind:m
    (do-agent /hel/~nec [~nec %reins] %fact %reins-health !>(a-health))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (report-env 'machine' health-body)])
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  =/  d  (devices-json res)
  =/  ds  (~(got by d) 'devices')
  ?>  ?=([%a [%o *] ~] ds)
  =/  dh  (~(got by p.i.p.ds) 'health')
  ?>  ?=([%o *] dh)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%s 'active']) !>((~(get by p.dh) 'comet')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%n '1200']) !>((~(get by p.dh) 'pierMb')))
  =/  self  (~(got by d) 'self')
  ?>  ?=([%o *] self)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%s '~zod']) !>((~(get by p.self) 'ship')))
  =/  sh  (~(got by p.self) 'health')
  (ex-equal !>(&) !>(?=([%o *] sh)))
::  a device without health shows null
++  test-devices-scry-null-health
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  =/  ds  (~(got by (devices-json res)) 'devices')
  ?>  ?=([%a [%o *] ~] ds)
  (ex-equal !>(`(unit json)``~) !>((~(get by p.i.p.ds) 'health')))
::  disallow forgets a device's health
++  test-disallow-forgets-health
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  sav0=vase  bind:m  get-save
  =/  st0  (saved sav0)
  ;<  *  bind:m  (do-load reins-agent `!>(st0(health (malt ~[[~nec a-health]]))))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(*(map ship health:sur)) !>(health:(saved sav)))
::  a health fact in flight from a device no longer known is dropped
++  test-health-fact-unknown-device-ignored
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *          bind:m  (do-init %reins reins-agent)
  ;<  *          bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  sav0=vase  bind:m  get-save
  =/  st0  (saved sav0)
  ;<  *          bind:m  (do-load reins-agent `!>(st0(devices ~)))
  ;<  *          bind:m
    (do-agent /hel/~nec [~nec %reins] %fact %reins-health !>(a-health))
  ;<  sav=vase   bind:m  get-save
  (ex-equal !>(*(map ship health:sur)) !>(health:(saved sav)))
::  a kicked /health watch retries on a timer; a nacked one (an old desk)
::  is retried on the next inventory fact
++  test-health-kick-and-nack-retry
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  caz=(list card)  bind:m  (do-agent /hel/~nec [~nec %reins] %kick ~)
  ;<  ~  bind:m  (ex-equal !>(|) !>((lien caz watches-hel-nec)))
  ;<  caz2=(list card)  bind:m  (do-arvo /hel-retry/~nec [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz2 watches-hel-nec)))
  ;<  *  bind:m  (do-agent /hel/~nec [~nec %reins] %watch-ack `[leaf+"no health"]~)
  ;<  caz3=(list card)  bind:m
    (do-agent /inv/~nec [~nec %reins] %fact %reins-inventory !>(`inventory-update:sur`[%up ~]))
  (ex-equal !>(&) !>((lien caz3 watches-hel-nec)))
::  the health mark's default sample validates, and garbage does not
++  test-health-mark-default-sample-validates
  =/  vale  noun:~(grab health-mark *health:sur)
  ;:  weld
    (expect-eq:test !>(*health:sur) !>($:vale))
    (expect-eq:test !>(a-health) !>((vale a-health)))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  version handshake (v0.2.0)
::
++  hello-env
  |=  harness=(unit json)
  ^-  @t
  %-  en:json:html
  %-  pairs:enjs:format
  :~  ['v' [%n '1']]  ['id' s+'h1']  ['kind' s+'event']
      :-  'body'
      %-  pairs:enjs:format
      %+  weld
        ^-  (list [@t json])
        :~  ['type' s+'hello']  ['version' (numb:enjs:format 1)]
            ['drivers' [%a ~]]  ['agents' [%a ~]]  ['live' [%a ~]]
        ==
      ?~(harness ~ ~[['harness' u.harness]])
  ==
++  a-harness-json
  ^-  json
  %-  pairs:enjs:format
  :~  ['version' s+'0.2.0']  ['sha' s+'abc1234']  ['protocol' (numb:enjs:format 9)]
  ==
++  watches-ver-nec
  |=  c=card
  ^-  ?
  ?.  ?=([%pass * %agent [@ %reins] %watch [%version ~]] c)  |
  &(=([%ver '~nec' ~] p.c) =(~nec ship.q.c))
::  state-6 -> state-7: everything kept, versions empty, /version watched
++  test-load-6-adds-versions
  =/  st6=state-6-replica
    :*  %6  (malt ~[[~nec a-health]])  ~  ~  %up  ~  ~  (malt ~[[~nec [& %up]]])
        ~  ~  ~  ~  ~  ~  *host-report:sur  ~
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>(st6))
  ;<  sav=vase         bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map ship version-info:sur)) !>(versions.st))
  ;<  ~  bind:m  (ex-equal !>((malt ~[[~nec a-health]])) !>(health.st))
  (ex-equal !>(&) !>((lien caz watches-ver-nec)))
::  a hello records our harness's version and facts /version
++  test-hello-records-harness-version
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-env `a-harness-json)])
  =/  want=version-info:sur  [protocol:lib `['0.2.0' 'abc1234' 9]]
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%give %fact [[%version ~] ~] %reins-version *] c)  |
        =(want !<(version-info:sur q.cage.p.c))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`(unit version-info:sur)``want) !>((~(get by versions:(saved sav)) ~zod)))
  ::  an older harness's hello clears it
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-env ~)])
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(`(unit version-info:sur)``[protocol:lib ~]) !>((~(get by versions:(saved sav2)) ~zod)))
::  a reload tells /version watchers the new protocol at once, with
::  the harness version the last hello gave
++  test-load-facts-version
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-env `a-harness-json)])
  ;<  sav=vase  bind:m  get-save
  ;<  caz=(list card)  bind:m  (do-load reins-agent `sav)
  =/  want=version-info:sur  [protocol:lib `['0.2.0' 'abc1234' 9]]
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      |=  c=card
      ?.  ?=([%give %fact [[%version ~] ~] %reins-version *] c)  |
      =(want !<(version-info:sur q.cage.p.c))
::  an allowed ship watching /version gets our protocol at once
++  test-version-watch-replays
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-watch /version))
  ?>  ?=([[%give %fact ~ %reins-version *] ~] caz)
  (ex-equal !>(`version-info:sur`[protocol:lib ~]) !>(!<(version-info:sur q.cage.p.i.caz)))
++  test-version-watch-refuses-stranger
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  (ex-fail ((do-as ~bus) (do-watch /version)))
::  /x/devices: our protocol on top and in self, each device's protocol
::  and harness version once its /version facts
++  test-devices-scry-versions
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  ~                bind:m  (ex-equal !>(&) !>((lien caz watches-ver-nec)))
  ;<  *  bind:m
    (do-agent /ver/~nec [~nec %reins] %fact %reins-version !>(`version-info:sur`[8 `['0.1.9' 'def5678' 8]]))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-env `a-harness-json)])
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  =/  d  (devices-json res)
  =/  pn  (numb:enjs:format protocol:lib)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``pn) !>((~(get by d) 'protocol')))
  =/  ds  (~(got by d) 'devices')
  ?>  ?=([%a [%o *] ~] ds)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%n '8']) !>((~(get by p.i.p.ds) 'protocol')))
  =/  dv  (~(got by p.i.p.ds) 'harnessVersion')
  ?>  ?=([%o *] dv)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%s 'def5678']) !>((~(get by p.dv) 'sha')))
  =/  self  (~(got by d) 'self')
  ?>  ?=([%o *] self)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``pn) !>((~(get by p.self) 'protocol')))
  =/  sv  (~(got by p.self) 'harnessVersion')
  ?>  ?=([%o *] sv)
  (ex-equal !>(`(unit json)``[%s '0.2.0']) !>((~(get by p.sv) 'version')))
::  a device not yet heard from has null protocol and harness version
++  test-devices-scry-null-versions
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  =/  ds  (~(got by (devices-json res)) 'devices')
  ?>  ?=([%a [%o *] ~] ds)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by p.i.p.ds) 'protocol')))
  (ex-equal !>(`(unit json)``~) !>((~(get by p.i.p.ds) 'harnessVersion')))
::  a nacked /version (an old desk) retries on the next inventory fact; a
::  kick retries on a timer; disallow forgets the device's versions
++  test-version-retries-and-disallow
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  caz=(list card)  bind:m  (do-agent /ver/~nec [~nec %reins] %kick ~)
  ;<  ~  bind:m  (ex-equal !>(|) !>((lien caz watches-ver-nec)))
  ;<  caz2=(list card)  bind:m  (do-arvo /ver-retry/~nec [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz2 watches-ver-nec)))
  ;<  *  bind:m  (do-agent /ver/~nec [~nec %reins] %watch-ack `[leaf+"no version"]~)
  ;<  caz3=(list card)  bind:m
    (do-agent /inv/~nec [~nec %reins] %fact %reins-inventory !>(`inventory-update:sur`[%up ~]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz3 watches-ver-nec)))
  ;<  sav0=vase  bind:m  get-save
  =/  st0  (saved sav0)
  ;<  *  bind:m  (do-load reins-agent `!>(st0(versions (malt ~[[~nec [8 ~]]]))))
  ;<  *  bind:m  (jab-bowl |=(b=bowl:gall b(src ~zod)))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(*(map ship version-info:sur)) !>(versions:(saved sav)))
++  test-version-mark-default-sample-validates
  =/  vale  noun:~(grab version-mark *version-info:sur)
  ;:  weld
    (expect-eq:test !>(*version-info:sur) !>($:vale))
    (expect-eq:test !>(`version-info:sur`[9 `['a' 'b' 9]]) !>((vale [9 `['a' 'b' 9]])))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  remote harness update (v0.2.0)
::
::  the opts a spat start-session request carried, if any card is one
++  spat-start
  |=  caz=(list card)
  ^-  (unit [agent=@t opts=@t])
  |-
  ?~  caz  ~
  =/  c  i.caz
  ?.  ?=([%pass * %arvo %l %spit * %reins @] c)  $(caz t.caz)
  =/  env  (de-env:lib ;;(@t +>+>+>+.c))
  ?~  env  $(caz t.caz)
  ?.  ?=([%o *] body.u.env)  $(caz t.caz)
  =/  m  p.body.u.env
  ?.  =(`'start' (so-at:lib m 'action'))  $(caz t.caz)
  `[(fall (so-at:lib m 'agentId') '') (fall (so-at:lib m 'opts') '')]
::  updating our own harness starts an update-harness session on it
++  test-update-harness-local
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-admin !>(`admin:sur`[%update-harness ~zod 0v7 &]))
  ;<  ~  bind:m  (ex-equal !>(`(unit [@t @t])``['update-harness' '{"force":true}']) !>((spat-start caz)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(&) !>((~(has by hosted:(saved sav)) [~zod 0v7])))
::  a device's update goes as an ordinary start-session command to it
++  test-update-harness-remote
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-admin !>(`admin:sur`[%update-harness ~nec 0v7 |]))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%pass * %agent [@ %reins] %poke %reins-command *] c)  |
        =/  cmd  !<(command:sur q.cage.task.q.c)
        ?&  =(~nec ship.q.c)
            ?=(%start-session -.cmd)
            =(%update-harness agent-id.cmd)
            =('{"force":false}' opts.cmd)
            =([~zod 0v7] sid.cmd)
        ==
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(&) !>((~(has by mirrored:(saved sav)) [~zod 0v7])))
::  only our own ship may ask for an update
++  test-update-harness-only-ours
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  (ex-fail ((do-as ~nec) (do-poke %reins-admin !>(`admin:sur`[%update-harness ~zod 0v7 &]))))
::  a forced update ends every controller's sessions on the host: only the
::  host itself, or the host's only allowed ship, may force one
++  forced-start
  |=  [who=ship force=?]
  ^-  command:sur
  =/  opts=@t  ?:(force '{"force":true}' '{"force":false}')
  [%start-session [who 0v7] %update-harness '' opts]
::  two allowed ships and no owners set: nobody remote owns the machine
++  two-allowed
  ^-  state-2-replica
  =/  st  (state-with %up)
  st(allow (sy ~[~nec ~bus]))
++  two-allowed-now
  ^-  state-now
  =/  st=state-now  *state-now
  st(allow (sy ~[~nec ~bus]))
++  test-update-force-refused-from-one-of-many
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(two-allowed))
  (ex-fail ((do-as ~nec) (do-poke %reins-command !>((forced-start ~nec &)))))
++  test-update-unforced-from-any-allowed
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-command !>((forced-start ~nec |))))
  (ex-equal !>(`(unit [@t @t])``['update-harness' '{"force":false}']) !>((spat-start caz)))
++  test-update-force-from-the-only-allowed
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-command !>((forced-start ~nec &))))
  (ex-equal !>(`(unit [@t @t])``['update-harness' '{"force":true}']) !>((spat-start caz)))
::  harness settings (harness-config): only the machine's owner, its own
::  ship or its only allowed ship, may start one, and the desk tells the
::  harness so with "owner": true, worked out from src.bowl alone
::
::  the 'owner' field of a spat start request: ~ when there is none
++  spat-owner
  |=  caz=(list card)
  ^-  (unit (unit ?))
  |-
  ?~  caz  ~
  =/  c  i.caz
  ?.  ?=([%pass * %arvo %l %spit * %reins @] c)  $(caz t.caz)
  =/  env  (de-env:lib ;;(@t +>+>+>+.c))
  ?~  env  $(caz t.caz)
  ?.  ?=([%o *] body.u.env)  $(caz t.caz)
  ?.  =(`'start' (so-at:lib p.body.u.env 'action'))  $(caz t.caz)
  `(bo-at:lib p.body.u.env 'owner')
++  config-start
  |=  [who=ship agent=@ta]
  ^-  command:sur
  [%start-session [who 0v9] agent '' '{"action":"get","owner":true}']
++  test-harness-config-from-the-only-allowed-is-the-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-command !>((config-start ~nec %harness-config))))
  (ex-equal !>(`(unit (unit ?))``[~ &]) !>((spat-owner caz)))
++  test-harness-config-from-ourselves-is-the-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod (config-start ~zod %harness-config)]))
  (ex-equal !>(`(unit (unit ?))``[~ &]) !>((spat-owner caz)))
++  test-harness-config-refused-from-one-of-two
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(two-allowed))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-command !>((config-start ~nec %harness-config)))))
  (ex-fail ((do-as ~bus) (do-poke %reins-command !>((config-start ~bus %harness-config)))))
++  test-harness-config-refused-from-a-non-owner-allowed-ship
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~wes]))
  (ex-fail ((do-as ~wes) (do-poke %reins-command !>((config-start ~wes %harness-config)))))
::  another agent never carries owner, even from the owner, and even when
::  its opts ask for it
++  test-owner-never-set-for-other-agents
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-command !>((config-start ~nec %echo))))
  ;<  ~  bind:m  (ex-equal !>(`(unit (unit ?))`[~ ~]) !>((spat-owner caz)))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod (config-start ~zod %echo)]))
  (ex-equal !>(`(unit (unit ?))`[~ ~]) !>((spat-owner caz)))
::  any reload re-watches a device's missing /health and /version, so
::  health shows after an upgrade without waiting for a hello
++  test-load-7-rewatches-missing
  =/  st7=state-7-replica
    :*  %7  ~  ~  ~  ~  %up  ~  ~  (malt ~[[~nec [& %up]]])
        ~  ~  ~  ~  ~  ~  *host-report:sur  ~
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>(st7))
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz watches-hel-nec)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz watches-ver-nec)))
  ::  held watches are not doubled
  ;<  caz2=(list card)  bind:m  (do-load reins-agent `!>(st7))
  ;<  ~  bind:m  (ex-equal !>(|) !>((lien caz2 watches-hel-nec)))
  (ex-equal !>(|) !>((lien caz2 watches-ver-nec)))
::  sessions across a harness restart (v0.2.3)
::
::  a hello whose live list holds the given sids
++  hello-live-env
  |=  live=(list sid:sur)
  ^-  @t
  %-  en:json:html
  %-  pairs:enjs:format
  :~  ['v' [%n '1']]  ['id' s+'h2']  ['kind' s+'event']
      :-  'body'
      %-  pairs:enjs:format
      :~  ['type' s+'hello']  ['version' (numb:enjs:format 1)]
          ['drivers' [%a ~]]  ['agents' [%a ~]]  ['live' [%a (turn live en-sid:lib)]]
      ==
  ==
::  a harness status event for a sid
++  status-env
  |=  [s=sid:sur st=@t detail=@t]
  ^-  @t
  %-  en:json:html
  %-  pairs:enjs:format
  :~  ['v' [%n '1']]  ['id' s+'st']  ['kind' s+'event']
      :-  'body'
      %-  pairs:enjs:format
      :~  ['type' s+'status']  ['sid' (en-sid:lib s)]  ['status' s+st]  ['detail' s+detail]
      ==
  ==
::  F2: a %status event carrying a git object (branch/ahead/behind/dirty/commits)
++  git-status-env
  |=  [s=sid:sur g=git-state:sur]
  ^-  @t
  %-  en:json:html
  %-  pairs:enjs:format
  :~  ['v' [%n '1']]  ['id' s+'gi']  ['kind' s+'event']
      :-  'body'
      %-  pairs:enjs:format
      :~  ['type' s+'status']  ['sid' (en-sid:lib s)]  ['status' s+'running']
          ['detail' s+'git']  ['git' (en-git-state:lib g)]
      ==
  ==
::  F3: a %status event carrying an explicit needs-attention reason (the
::  agent's hand-raise); '' clears it on a turn start
++  attention-status-env
  |=  [s=sid:sur reason=@t]
  ^-  @t
  %-  en:json:html
  %-  pairs:enjs:format
  :~  ['v' [%n '1']]  ['id' s+'na']  ['kind' s+'event']
      :-  'body'
      %-  pairs:enjs:format
      :~  ['type' s+'status']  ['sid' (en-sid:lib s)]  ['status' s+'running']
          ['detail' s+'needs-attention']  ['attention' s+reason]
      ==
  ==
++  hosted-of
  |=  sav=vase
  ^-  session:sur
  (~(got by hosted:(saved sav)) s-sid)
::  a session the restarted harness lists as live (it resumes it) stays
::  running: re-attached, not lost
++  test-hello-live-keeps-a-session-running
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %orphaned ~zod)))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-live-env ~[s-sid])])
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%running) !>(status:(hosted-of sav)))
  (ex-equal !>(`(unit @da)`~) !>(finished:(hosted-of sav)))
::  one it does not list is lost, as before (an older harness lists none)
++  test-hello-without-the-session-loses-it
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %orphaned ~zod)))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-live-env ~)])
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`sess-status:sur`%failed) !>(status:(hosted-of sav)))
::  a running status for a session already marked failed revives it, on
::  every subscribed path, and it is no longer finished
++  test-running-status-revives-a-failed-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-live-env ~)])
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%failed) !>(status:(hosted-of sav)))
  =/  fin  finished:(hosted-of sav)
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ fin)))
  ;<  *  bind:m  (do-watch /session/~zod/0v2/3)
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'running' '')])
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%running) !>(status:(hosted-of sav2)))
  ;<  ~  bind:m  (ex-equal !>(`(unit @da)`~) !>(finished:(hosted-of sav2)))
  (ex-equal !>(&) !>(?=(^ (find ~[/session/~zod/0v2/3] (fact-paths caz)))))
::  the controller's mirror follows the host back to running
++  test-mirror-revives-after-failed
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %status %failed 'lost on harness restart']))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%failed) !>(status:(~(got by mirrored:(saved sav)) r)))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 1 %status %running '']))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(`sess-status:sur`%running) !>(status:(~(got by mirrored:(saved sav2)) r)))
::  clearing finished sessions (v0.2.4)
::
::  did the cards kick these session paths, and fact the forgotten sid on /sessions?
++  kicked
  |=  [caz=(list card) p=path]
  ^-  ?
  %+  lien  caz
  |=  c=card
  ?.  ?=([%give %kick * *] c)  |
  ?=(^ (find ~[p] paths.p.c))
++  forgot-fact
  |=  [caz=(list card) s=sid:sur]
  ^-  ?
  %+  lien  caz
  |=  c=card
  ?.  ?=([%give %fact [[%sessions ~] ~] %json *] c)  |
  =/  j  !<(json q.cage.p.c)
  =(j (pairs:enjs:format ~[['forgotten' [%a ~[(en-sid:lib s)]]]]))
++  test-forget-a-finished-hosted-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %failed ~zod)))
  ;<  *  bind:m  (do-watch /sessions)
  ;<  caz=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-sid]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by hosted:(saved sav)) s-sid)))
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by meta:(saved sav)) s-sid)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((kicked caz /session/~zod/0v2)))
  (ex-equal !>(&) !>((forgot-fact caz s-sid)))
::  a live session is refused
++  test-forget-refuses-a-running-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-sid])))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-do !>(`do:sur`[~zod %forget-session [~zod `@uv`0v7]])))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(&) !>((~(has by hosted:(saved sav)) s-sid)))
::  forgetting a session we control on another host drops our mirror, leaves
::  its feed and asks the host to drop its copy
++  test-forget-a-remote-mirror-asks-the-host
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %status %done '']))
  ;<  *  bind:m  (set-src ~zod)     ::  the fact left src at ~nec
  ;<  caz=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %forget-session r]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by mirrored:(saved sav)) r)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%pass [%forget *] %agent [%~nec %reins] %poke %reins-command *] c)  |
        =/  cg=cage  +>+>+.c
        =(`command:sur`[%forget-session r] !<(command:sur q.cg))
  (ex-equal !>(&) !>((lien caz |=(c=card ?=([%pass [%sess *] %agent [%~nec %reins] %leave ~] c)))))
::  the host drops its copy when the controller asks; another ship may not
++  test-host-forgets-on-the-controllers-word
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %done ~zod)))
  ;<  *  bind:m  (set-src ~nec)
  ;<  ~  bind:m  (ex-fail (do-poke %reins-command !>(`command:sur`[%forget-session s-sid])))
  ;<  *  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-command !>(`command:sur`[%forget-session s-sid]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by hosted:(saved sav)) s-sid)))
::  clear all finished: our own finished sessions go, live ones stay
++  test-forget-finished-clears-only-finished
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %killed ~zod)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m  (do-watch /sessions)
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%forget-finished ~]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by hosted:(saved sav)) s-sid)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by mirrored:(saved sav)) r)))   ::  still starting
  (ex-equal !>(&) !>((forgot-fact caz s-sid)))
::  older-than spares recent ones
++  test-forget-finished-older-than
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %done ~zod)))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"hi"}')])
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%forget-finished `~d1]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by hosted:(saved sav)) s-sid)))   ::  active just now
  ;<  ~  bind:m  (wait ~d2)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%forget-finished `~d1]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by hosted:(saved sav2)) s-sid)))
::  the daily sweep: a /sweep timer at the next midnight, rested first so
::  reloads never stack them
++  sweeps
  |=  [caz=(list card) d=@da]
  ?&  (lien caz |=(c=card =(c [%pass /sweep %arvo %b %rest d])))
      (lien caz |=(c=card =(c [%pass /sweep %arvo %b %wait d])))
  ==
++  test-sweep-armed-on-load
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  caz=(list card)  bind:m  (do-init %reins reins-agent)
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz |=(c=card ?=([%pass [%sweep ~] %arvo %b %wait *] c)))))
  ;<  ~  bind:m  at-ten
  ;<  caz2=(list card)  bind:m  (do-load reins-agent `!>((state-with-hosted %done ~zod)))
  (ex-equal !>(&) !>((sweeps caz2 ~2026.10.17)))
::  at its wake it forgets finished sessions idle 30 days, and waits a day
++  test-sweep-forgets-old-finished-and-rearms
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %done ~zod)))
  ;<  ~  bind:m  (at ~2026.10.17)
  ;<  caz=(list card)  bind:m  (do-arvo /sweep [%behn %wake ~])
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by hosted:(saved sav)) s-sid)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((forgot-fact caz s-sid)))
  (ex-equal !>(&) !>((sweeps caz ~2026.10.18)))
::  one active within the 30 days stays, and so does a live one
++  test-sweep-spares-recent-and-live
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %done ~zod)))
  ;<  ~  bind:m  (at ~2026.10.1)
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"hi"}')])
  ;<  ~  bind:m  (at ~2026.10.17)
  ;<  *  bind:m  (do-arvo /sweep [%behn %wake ~])
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by hosted:(saved sav)) s-sid)))
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  ~  bind:m  (at ~2027.1.1)
  ;<  *  bind:m  (do-arvo /sweep [%behn %wake ~])
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(&) !>((~(has by hosted:(saved sav2)) s-sid)))
++  test-command-mark-takes-forget-session
  =/  vale  noun:~(grab command-mark *command:sur)
  %+  expect-eq:test
    !>  `command:sur`[%forget-session s-sid]
    !>  (vale [%forget-session s-sid])
::  review fixes (v0.2.4)
::
::  orphaned or unreachable may be coming back: never forgotten
++  test-forget-refuses-orphaned-and-unreachable
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %orphaned ~zod)))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-sid])))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%forget-finished ~]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by hosted:(saved sav)) s-sid)))
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %unreachable ~zod)))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-sid])))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%forget-finished ~]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(&) !>((~(has by hosted:(saved sav2)) s-sid)))
::  but a controller drops its MIRROR of an unreachable remote session even
::  though it is not finished (its host may never come back), and still asks
::  the host to forget its copy and leaves the feed
++  test-forget-removes-an-unreachable-remote-mirror
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %status %unreachable 'gone']))
  ;<  *  bind:m  (set-src ~zod)     ::  the fact left src at ~nec
  ;<  caz=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %forget-session r]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by mirrored:(saved sav)) r)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%pass [%forget *] %agent [%~nec %reins] %poke %reins-command *] c)  |
        =/  cg=cage  +>+>+.c
        =(`command:sur`[%forget-session r] !<(command:sur q.cg))
  (ex-equal !>(&) !>((lien caz |=(c=card ?=([%pass [%sess *] %agent [%~nec %reins] %leave ~] c)))))
::  a session the harness says is live but we do not host is ended there
++  spits-kill-for
  |=  [caz=(list card) s=sid:sur]
  ^-  ?
  %+  lien  caz
  |=  =card
  ?.  ?=([%pass * %arvo %l %spit *] card)  |
  =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
  =/  env  (de-env:lib +>+>+>+.n)
  ?~  env  |
  ?.  ?=([%o *] body.u.env)  |
  ?&  =(`[%s 'kill'] (~(get by p.body.u.env) 'action'))
      =(`(en-sid:lib s) (~(get by p.body.u.env) 'sid'))
  ==
++  test-hello-ends-a-live-session-we-do-not-host
  =/  r=sid:sur  [~zod `@uv`0v77]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %orphaned ~zod)))
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-live-env ~[s-sid r])])
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-kill-for caz r)))
  (ex-equal !>(|) !>((spits-kill-for caz s-sid)))
::  a killed or done session stays finished whatever its harness says
++  test-running-status-never-revives-killed-or-done
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %killed ~zod)))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'running' '')])
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%killed) !>(status:(hosted-of sav)))
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %done ~zod)))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'running' '')])
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(`sess-status:sur`%done) !>(status:(hosted-of sav2)))
++  test-admin-mark-takes-forget-finished
  =/  vale  noun:~(grab admin-mark *admin:sur)
  ;:  weld
    (expect-eq:test !>(*admin:sur) !>((vale *admin:sur)))
    (expect-eq:test !>(`admin:sur`[%forget-finished `~d1]) !>((vale [%forget-finished `~d1])))
  ==
::  a device's agents (v0.2.7)
::
::  the /x/inventory body: harness status and agent ids
++  inventory-of
  |=  res=(unit (unit cage))
  ^-  [@t (list @t)]
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  =/  h  (~(got by p.j) 'harness')
  =/  as  (~(got by p.j) 'agents')
  ?>  &(?=([%s *] h) ?=([%a *] as))
  :-  p.h
  %+  turn  p.as
  |=  a=json
  ?>  ?=([%o *] a)
  =/  i  (~(got by p.a) 'id')
  ?>(?=([%s *] i) p.i)
++  test-inventory-of-a-device-comes-from-its-report
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-agent /inv/~nec [~nec %reins] %fact %reins-inventory !>(`inventory-update:sur`[%up ~]))
  =/  rep=host-report:sur  a-host-report
  =.  agents.rep  ~[[~.claude-code 'claude-code' 'Claude Code' '{}']]
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %fact %reins-report !>(rep))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/inventory/~nec)
  (ex-equal !>(`[@t (list @t)]`['up' ~['claude-code']]) !>((inventory-of res)))
::  an unknown ship: harness down, no agents, no crash
++  test-inventory-of-an-unknown-ship
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/inventory/~bus)
  ;<  ~  bind:m  (ex-equal !>(`[@t (list @t)]`['down' ~]) !>((inventory-of res)))
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/inventory/not-a-ship)
  (ex-equal !>(`[@t (list @t)]`['down' ~]) !>((inventory-of res2)))
::  our own path is unchanged, and naming ourselves gives the same
++  test-inventory-of-ourselves
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/inventory)
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/inventory/~zod)
  ;<  ~  bind:m  (ex-equal !>(`[@t (list @t)]`['up' ~]) !>((inventory-of res)))
  (ex-equal !>((inventory-of res)) !>((inventory-of res2)))
::  task status and run now (v0.2.8)
::
++  json-obj
  |=  res=(unit (unit cage))
  ^-  (map @t json)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  p.j
++  first-task
  |=  res=(unit (unit cage))
  ^-  (map @t json)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%a [%o *] *] j)
  p.i.p.j
::  the host tells when its tick next fires
++  test-task-host-shows-the-next-tick
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  =bowl  bind:m  get-bowl
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  =/  o  (json-obj res)
  (ex-equal !>(`(unit json)``(numb:enjs:format (da-unix:lib (add now.bowl ~s5)))) !>((~(get by o) 'nextTick')))
::  a ship that is not the host has no tick: null
++  test-task-host-next-tick-null-off-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(`(unit json)``~) !>((~(get by (json-obj res)) 'nextTick')))
::  each task carries its last and next run and its session's state
++  test-tasks-scry-has-run-times-and-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  =bowl  bind:m  get-bowl
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  =/  t  (first-task res)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by t) 'lastRun')))
  ;<  ~  bind:m
    (ex-equal !>(`(unit json)``(numb:enjs:format (da-unix:lib (add now.bowl ~s5)))) !>((~(get by t) 'nextRun')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'running') !>((~(get by t) 'sessionStatus')))
  (ex-equal !>(&) !>((~(has by t) 'sessionActive')))
::  run now prompts the task at once, without moving the schedule
++  test-prompt-now-drives-the-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  ~  bind:m  (wait ~s1)
  ;<  =bowl  bind:m  get-bowl
  ;<  caz=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((drove caz)))
  ;<  ~  bind:m  (ex-equal !>(|) !>((re-armed caz)))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(`(unit @da)``now.bowl) !>(last-prompted:(~(got by tasks.st) `@uv`0v1)))
  (ex-equal !>(`(unit @da)``(sub (add now.bowl ~s5) ~s1)) !>(tick-timer.st))
::  only the host runs a task; an unknown or finished one is refused
++  test-prompt-now-refusals
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%prompt-now `@uv`0v1]))))
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v9])))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status `@uv`0v1 %done]))
  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1])))
++  test-task-do-marks-take-prompt-now
  ;:  weld
    (expect-eq:test !>(*task-do:sur) !>((noun:~(grab task-do-mark *task-do:sur) *task-do:sur)))
    (expect-eq:test !>(*task-do:sur) !>((noun:~(grab task-mark *task-do:sur) *task-do:sur)))
    %+  expect-eq:test  !>(`task-do:sur`[%prompt-now `@uv`0v1])
    !>((noun:~(grab task-do-mark *task-do:sur) [%prompt-now `@uv`0v1]))
    %+  expect-eq:test  !>(`task-do:sur`[%prompt-now `@uv`0v1])
    !>((noun:~(grab task-mark *task-do:sur) [%prompt-now `@uv`0v1]))
  ==
::  run now is debounced: a second within 30 s is refused
++  test-prompt-now-debounce
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1]))
  ;<  ~  bind:m  (wait ~s10)
  ;<  ~  bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1])))
  ;<  ~  bind:m  (wait ~s25)
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1]))
  ::  the session still starts, its first prompt in flight: the nudge
  ::  waits in its queue (v0.2.16), so the two never run at once
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(1) !>(~(wyt by queues:(saved sav))))
::  a handoff helper carries a transcript in its turns: never its title
++  test-handoff-helpers-get-no-title
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.handoff-import '/tmp' '{}']))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'eyJzZWNyZXQiOiJ5ZXMifQ' ~]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.handoff-export '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %output (user-turn:lib 'c2VjcmV0' 0)]))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>('') !>(title:(~(got by meta.st) s-sid)))
  (ex-equal !>('') !>(title:(~(got by meta.st) r)))
++  test-helper-agent
  ;:  weld
    (expect-eq:test !>(&) !>((helper-agent:lib ~.handoff-import)))
    (expect-eq:test !>(&) !>((helper-agent:lib ~.update-harness)))
    (expect-eq:test !>(|) !>((helper-agent:lib ~.claude-code)))
  ==
::  per-project defaults (v0.2.9)
::
::  /x/dispatch's defaults for a project, as a json object map (~ if none)
++  defaults-for
  |=  [res=(unit (unit cage)) project=@t]
  ^-  (unit (map @t json))
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  =/  d  (~(get by p.j) 'defaults')
  ?.  ?=([~ %o *] d)  ~
  =/  e  (~(get by p.u.d) project)
  ?.  ?=([~ %o *] e)  ~
  `p.u.e
::  the last start for a project wins: its host, agent, account, model, mode
++  test-dispatch-defaults-follow-the-last-start
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.claude-code '/tmp' opts-a]))
  ;<  ~  bind:m  (wait ~m1)
  =/  later  '{"project":"personal/reins","account":"home","model":"opus","permissionMode":"auto"}'
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.claude-code '/w' later]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/dispatch)
  =/  d  (defaults-for res 'personal/reins')
  ?>  ?=(^ d)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'~nec') !>((~(get by u.d) 'host')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'claude-code') !>((~(get by u.d) 'agent')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'home') !>((~(get by u.d) 'account')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'opus') !>((~(get by u.d) 'model')))
  (ex-equal !>(`(unit json)``s+'auto') !>((~(get by u.d) 'mode')))
::  helpers and sessions without a project leave no defaults
++  test-dispatch-defaults-skip-helpers-and-projectless
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.handoff-copy '/tmp' opts-a]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session [~zod `@uv`0v9] ~.claude-code '/tmp' '{}']))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/dispatch)
  (ex-equal !>(`(unit (map @t json))`~) !>((defaults-for res 'personal/reins')))
::  general (no-project) sessions record defaults under ''
++  test-dispatch-defaults-keep-general-sessions
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  =/  gen  '{"general":true,"account":"work","model":"opus","permissionMode":"auto"}'
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.claude-code '/tmp' gen]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/dispatch)
  =/  d  (defaults-for res '')
  ?>  ?=(^ d)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'~zod') !>((~(get by u.d) 'host')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'work') !>((~(get by u.d) 'account')))
  (ex-equal !>(`(unit json)``s+'opus') !>((~(get by u.d) 'model')))
::  every mark's default sample validates, and garbage does not
::  (scripts/check-desk-guard.py wants one such arm per mark; see TESTING.md)
++  test-admin-mark-default-sample-validates
  =/  vale  noun:~(grab admin-mark *admin:sur)
  ;:  weld
    (expect-eq:test !>(*admin:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
++  test-inventory-mark-default-sample-validates
  =/  vale  noun:~(grab inventory-mark *inventory-update:sur)
  ;:  weld
    (expect-eq:test !>(*inventory-update:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
++  test-sheet-mark-default-sample-validates
  =/  vale  noun:~(grab sheet-mark *sheet-do:sur)
  ;:  weld
    (expect-eq:test !>(*sheet-do:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
++  test-task-do-mark-default-sample-validates
  =/  vale  noun:~(grab task-do-mark *task-do:sur)
  ;:  weld
    (expect-eq:test !>(*task-do:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
    %+  expect-eq:test  !>(`task-do:sur`[%set-ready `@uv`0v1 %.y])
    !>((vale [%set-ready `@uv`0v1 %.y]))
    %+  expect-eq:test  !>(`task-do:sur`[%set-priority `@uv`0v1 10])
    !>((vale [%set-priority `@uv`0v1 10]))
  ==
++  test-task-mark-default-sample-validates
  =/  vale  noun:~(grab task-mark *task-do:sur)
  ;:  weld
    (expect-eq:test !>(*task-do:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
++  test-device-do-mark-default-sample-validates
  =/  vale  noun:~(grab device-do-mark *device-do:sur)
  ;:  weld
    (expect-eq:test !>(*device-do:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
    %+  expect-eq:test  !>(`device-do:sur`[%end [~zod `@uv`0v1]])
    !>((vale [%end [~zod `@uv`0v1]]))
  ==
++  test-task-update-mark-default-sample-validates
  =/  vale  noun:~(grab task-update-mark *task-update:sur)
  ;:  weld
    (expect-eq:test !>(*task-update:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
++  test-update-mark-default-sample-validates
  =/  vale  noun:~(grab update-mark *update:sur)
  ;:  weld
    (expect-eq:test !>(*update:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  a shell session keeps only the tail of its log (v0.2.12)
::
++  test-shell-log-keeps-only-its-tail
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.shell '/tmp' '{}']))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.shell '/tmp' '{}']))
  =/  n  0
  |-
  ?:  (lth n 250)
    ;<  *  bind:m
      (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"shell":"line"}')])
    ;<  *  bind:m
      (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r n %output '{"shell":"x"}']))
    $(n +(n))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  =/  h  (~(got by hosted.st) s-sid)
  =/  mi  (~(got by mirrored.st) r)
  ::  trimmed to 200 at seq 240 (a multiple of a tenth of the cap),
  ::  grown by 9 since
  ;<  ~  bind:m  (ex-equal !>(209) !>((lent log.h)))
  ;<  ~  bind:m  (ex-equal !>(250) !>(next-seq.h))
  ;<  ~  bind:m  (ex-equal !>(249) !>(seq:(snag 0 log.h)))
  ;<  ~  bind:m  (ex-equal !>(41) !>(seq:(rear log.h)))
  (ex-equal !>(209) !>((lent log.mi)))
::  other sessions keep their whole log, up to 5.000 entries
++  test-other-logs-are-kept-whole
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  =/  n  0
  |-
  ?:  (lth n 210)
    ;<  *  bind:m
      (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"x"}')])
    $(n +(n))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(210) !>((lent log:(~(got by hosted:(saved sav)) s-sid))))
::  the task loop never opens a shell (v0.2.11)
::
::  the start the loop spits to the harness, as JSON, if any
++  start-spit
  |=  caz=(list card)
  ^-  (unit (map @t json))
  =/  f
    %+  murn  caz
    |=  =card
    ?.  ?=([%pass * %arvo %l %spit *] card)  ~
    =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
    =/  env  (de-env:lib +>+>+>+.n)
    ?~  env  ~
    ?.  ?=([%o *] body.u.env)  ~
    ?.  =(`[%s 'start'] (~(get by p.body.u.env) 'action'))  ~
    `p.body.u.env
  ?~(f ~ `i.f)
++  test-a-task-may-not-use-the-shell
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%add 'p' 'ls' [~zod ~.shell ''] '/tmp'])))
::  a controller refuses it too, before forwarding to its host
++  test-a-controller-refuses-a-shell-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%add 'p' 'ls' [~nec ~.shell ''] '/tmp'])))
::  a shell task already in the list (from an older desk) is skipped
++  test-the-loop-skips-a-shell-task
  =/  st  (state-with %up)
  =/  t  a-task
  =.  tasks.st  (~(put by *(map task-id:sur task:sur)) `@uv`0v1 t(assignee [~zod ~.shell '']))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>((drove caz)) !>(|))
  ;<  ~  bind:m  (ex-equal !>((re-armed caz)) !>(&))
  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1])))
::  a task drives only a coding agent: never a helper (an update, a
::  handoff, harness settings, a new project)
++  test-a-task-may-not-use-a-helper-agent
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%add 'p' 'x' [~zod ~.update-harness ''] '/tmp'])))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%add 'p' 'x' [~zod ~.handoff-claude ''] '/tmp'])))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%add 'p' 'x' [~zod ~.harness-config ''] '/tmp'])))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%add 'p' 'x' [~zod ~.new-project ''] '/tmp'])))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%add 'p' 'x' [~zod ~.claude-code ''] '/tmp']))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(2) !>(~(wyt by (saved-tasks sav))))
::  nor is one moved here for a helper taken
++  test-a-moved-task-may-not-use-a-helper-agent
  =/  t  a-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  (ex-fail ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%move t(assignee [~zod ~.update-harness ''])]))))
::  a helper's task already in the list (from an older desk) is skipped
++  test-the-loop-skips-a-helper-task
  =/  st  (state-with %up)
  =/  t  a-task
  =.  tasks.st  (~(put by *(map task-id:sur task:sur)) `@uv`0v1 t(assignee [~zod ~.update-harness '']))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>((drove caz)) !>(|))
  (ex-equal !>((re-armed caz)) !>(&))
::  only the owner (our only allowed ship) may make us task host: with
::  two allowed, neither can
++  test-only-the-owner-makes-us-task-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(`state-now`two-allowed-now))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host `~m5]))))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~bus]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host `~m5])))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`(unit ship)``~zod) !>(task-host:(saved sav)))
::  another allowed ship (not the owner) tasks only us or itself, and
::  changes only such tasks: never a third machine through us
++  test-a-remote-task-needs-its-device
  =/  st  (state-with %up)
  =/  t  a-task
  =.  tasks.st
    (~(put by tasks.st) `@uv`0v2 t(id `@uv`0v2, assignee [~bus ~.echo '']))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st(allow (sy ~[~nec ~bus]))))
  =/  mk  |=(dev=ship `task-do:sur`[%add 'p' (scot %p dev) [dev ~.echo ''] '/tmp'])
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-task !>((mk ~bus)))))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%set-status `@uv`0v2 %cancelled]))))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%delete `@uv`0v2]))))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%prompt-now `@uv`0v2]))))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-task !>((mk ~nec))))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-task !>((mk ~zod))))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%set-status `@uv`0v1 %done])))
  ::  the device's own ship may change its task, and so may we
  ;<  *  bind:m  ((do-as ~bus) (do-poke %reins-task !>(`task-do:sur`[%set-status `@uv`0v2 %cancelled])))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%delete `@uv`0v2]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(3) !>(~(wyt by (saved-tasks sav))))
::  a task's start says it is one, and gives the desk's protocol
++  test-a-task-start-is-marked
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  =/  b  (start-spit caz)
  ?~  b  !!
  =/  o  (~(got by u.b) 'opts')
  ?>  ?=([%s *] o)
  =/  opts  (need (de:json:html p.o))
  ?>  ?=([%o *] opts)
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by p.opts) 'task')))
  (ex-equal !>(`(unit json)``(numb:enjs:format protocol:lib)) !>((~(get by u.b) 'protocol')))
::  a shell session's turns never title it
++  test-a-shell-session-gets-no-title
  =/  turn  |=(t=@t (user-turn:lib t 0))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.shell '/tmp' '{"shell":true}']))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'cat secret' ~]))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  (ex-equal !>('') !>(title:(~(got by meta.st) s-sid)))
::  the host's tick schedule reaches its controllers (v0.2.13)
::
++  tick-fact
  |=  [tk=(unit @t) next=(unit @ud)]
  ^-  json
  %-  pairs:enjs:format
  :~  ['tick' ?~(tk ~ s+u.tk)]
      ['nextTick' ?~(next ~ (numb:enjs:format u.next))]
  ==
::  the json of a lone /task-tick fact among cards, else ~
++  tick-given
  |=  caz=(list card)
  ^-  (unit json)
  =/  f
    %+  murn  caz
    |=  c=card
    ?.  ?=([%give %fact * %json *] c)  ~
    ?.  |(=(~ paths.p.c) =(~[/task-tick] paths.p.c))  ~
    `!<(json q.cage.p.c)
  ?.  ?=([* ~] f)  ~
  `i.f
++  watches-tick-nec
  |=  c=card
  ?&  ?=([%pass * %agent [@ %reins] %watch [%task-tick ~]] c)
      =(/task-tick/~nec p.c)
  ==
::  a controller watching /task-tick gets the host's schedule at once
++  test-host-gives-its-tick-on-watch
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  =bowl  bind:m  get-bowl
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-watch /task-tick))
  %+  ex-equal
    !>(`(unit json)``(tick-fact `'~s5' `(da-unix:lib (add now.bowl ~s5))))
  !>((tick-given caz))
::  a ship not allowed here may not watch it
++  test-tick-watch-needs-allow
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  (ex-fail ((do-as ~nec) (do-watch /task-tick)))
::  each re-arm tells controllers; a disarmed host says null
++  test-host-gives-its-tick-on-rearm-and-null-disarmed
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  =bowl  bind:m  get-bowl
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-tick `~m5]))
  ;<  ~  bind:m
    (ex-equal !>(`(unit json)``(tick-fact `'~m5' `(da-unix:lib (add now.bowl ~m5)))) !>((tick-given caz)))
  ;<  caz2=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-tick ~]))
  (ex-equal !>(`(unit json)``(tick-fact ~ ~)) !>((tick-given caz2)))
::  a controller serves its host's schedule in /x/task-host and /x/tasks
++  test-controller-serves-its-hosts-tick
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  *  bind:m
    (do-agent /task-tick/~nec [~nec %reins] %fact %json !>((tick-fact `'~h1' `1.800.000.000)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  =/  o  (json-obj res)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``(numb:enjs:format 1.800.000.000)) !>((~(get by o) 'nextTick')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'~h1') !>((~(get by o) 'tick')))
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  ;<  ~  bind:m
    (ex-equal !>(`(unit json)``(numb:enjs:format 1.800.000.000)) !>((~(get by (first-task res2)) 'nextRun')))
  ::  the host disarms: null again
  ;<  *  bind:m
    (do-agent /task-tick/~nec [~nec %reins] %fact %json !>((tick-fact ~ ~)))
  ;<  res3=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by (json-obj res3)) 'nextTick')))
  ;<  res4=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(`(unit json)``~) !>((~(get by (first-task res4)) 'nextRun')))
::  a former host's schedule is not ours once the host changes
++  test-a-former-hosts-tick-is-not-served
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  *  bind:m
    (do-agent /task-tick/~nec [~nec %reins] %fact %json !>((tick-fact `'~h1' `1.800.000.000)))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~bus]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(`(unit json)``~) !>((~(get by (json-obj res)) 'nextTick')))
::  an old host has no /task-tick: its nack is taken quietly, null stays
++  test-old-host-nack-leaves-tick-null
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  caz=(list card)  bind:m
    (do-agent /task-tick/~nec [~nec %reins] %watch-ack `[leaf+"no such path"]~)
  ;<  ~  bind:m  (ex-equal !>(|) !>((lien caz watches-tick-nec)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(`(unit json)``~) !>((~(get by (json-obj res)) 'nextTick')))
::  a controller watches its host's schedule on designation, after a kick
::  (once a pause is over) and after its own reload (the schedule is not
::  saved, so it is re-sent)
++  test-controller-watches-the-tick
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz watches-tick-nec)))
  ;<  caz2=(list card)  bind:m  (do-agent /task-tick/~nec [~nec %reins] %kick ~)
  ;<  ~  bind:m  (ex-equal !>(|) !>((lien caz2 watches-tick-nec)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  (lien caz2 |=(c=card &(?=([%pass * %arvo %b %wait *] c) =(/task-tick-retry/~nec p.c))))
  ;<  caz4=(list card)  bind:m  (do-arvo /task-tick-retry/~nec [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz4 watches-tick-nec)))
  ;<  sav=vase  bind:m  get-save
  ;<  caz3=(list card)  bind:m  (do-load reins-agent `sav)
  (ex-equal !>(&) !>((lien caz3 watches-tick-nec)))
::  transcript bytes never stay in a ship's log (v0.2.13)
::
++  holds-secret
  |=  t=@t
  ^-  ?
  ?=(^ (find "c2VjcmV0" (trip t)))
::  does a log hold the secret in any of its outputs?
++  log-holds-secret
  |=  l=(list [@ud event:sur])
  ^-  ?
  %+  lien  l
  |=  [* e=event:sur]
  ?.  ?=(%output -.e)  |
  (holds-secret content.e)
::  did a fact carry it live?
++  fact-holds-secret
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  c=card
  ?.  ?=([%give %fact * %reins-update *] c)  |
  =/  u  !<(update:sur q.cage.p.c)
  ?.  ?=(%output -.event.u)  |
  (holds-secret content.event.u)
++  chunk  '{"handoffChunk":{"i":0,"n":2,"data":"c2VjcmV0"}}'
::  the export's chunks reach subscribers live; its log keeps only i and n
++  test-export-chunks-are-relayed-not-logged
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.handoff-export '/tmp' '{}']))
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid chunk)])
  ;<  ~  bind:m  (ex-equal !>(&) !>((fact-holds-secret caz)))
  ;<  sav=vase  bind:m  get-save
  =/  l  log:(~(got by hosted:(saved sav)) s-sid)
  ;<  ~  bind:m  (ex-equal !>(|) !>((log-holds-secret l)))
  ::  the stub keeps its place and says which chunk it was
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent l)))
  =/  e  ;;([%output content=@t] +:(snag 0 l))
  (ex-equal !>(`(unit json)`(de:json:html '{"handoffChunk":{"i":0,"n":2}}')) !>((de:json:html content.e)))
::  the import's chunk turns go to the harness but are not logged as turns
++  test-import-chunk-turns-are-not-logged
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.handoff-import '/tmp' '{}']))
  ;<  caz=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'c2VjcmV0' ~]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((fact-holds-secret caz)))
  ::  the harness still gets the chunk
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%pass * %arvo %l %spit *] c)  |
        (holds-secret ;;(@t +>+>+>+:;;([%pass * %arvo %l %spit * * @t] c)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(|) !>((log-holds-secret log:(~(got by hosted:(saved sav)) s-sid))))
::  a controller's mirror relays them and keeps none either
++  test-mirrored-chunks-are-relayed-not-logged
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.handoff-export '/tmp' '{}']))
  ;<  caz=(list card)  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %output chunk]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((fact-holds-secret caz)))
  ;<  caz2=(list card)  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 1 %output (user-turn:lib 'c2VjcmV0' 0)]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((fact-holds-secret caz2)))
  ;<  sav=vase  bind:m  get-save
  =/  l  log:(~(got by mirrored:(saved sav)) r)
  ;<  ~  bind:m  (ex-equal !>(2) !>((lent l)))
  (ex-equal !>(|) !>((log-holds-secret l)))
::  other sessions log their outputs as they are
++  test-other-sessions-log-chunks-as-they-are
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid chunk)])
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(&) !>((log-holds-secret log:(~(got by hosted:(saved sav)) s-sid))))
::  remote task-host designation and task moves (v0.2.14)
::
++  test-designate-mark-default-sample-validates
  =/  vale  noun:~(grab designate-mark *designate:sur)
  ;:  weld
    (expect-eq:test !>(*designate:sur) !>($:vale))
    (expect-eq:test !>(`designate:sur`[%stand-down ~]) !>((vale [%stand-down ~])))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  the pokes among cards: [wire ship mark noun]
++  pokes
  |=  caz=(list card)
  ^-  (list [wire ship @tas *])
  %+  murn  caz
  |=  c=card
  ?.  ?=([%pass * %agent [@ %reins] %poke *] c)  ~
  `[p.c ship.q.c p.cage.task.q.c q.q.cage.task.q.c]
++  designates
  |=  [caz=(list card) who=ship]
  ^-  (list designate:sur)
  %+  murn  (pokes caz)
  |=  [* s=ship m=@tas n=*]
  ?.  &(=(who s) =(%reins-designate m))  ~
  `;;(designate:sur n)
++  task-pokes
  |=  [caz=(list card) who=ship]
  ^-  (list task-do:sur)
  %+  murn  (pokes caz)
  |=  [* s=ship m=@tas n=*]
  ?.  &(=(who s) =(%reins-task m))  ~
  `;;(task-do:sur n)
++  task-host-json
  |=  res=(unit (unit cage))
  (json-obj res)
++  unmoved-count
  |=  res=(unit (unit cage))
  ^-  @ud
  =/  u  (~(get by (json-obj res)) 'unmoved')
  ?.  ?=([~ %a *] u)  0
  (lent p.u.u)
++  problems-count
  |=  res=(unit (unit cage))
  ^-  @ud
  =/  u  (~(get by (json-obj res)) 'problems')
  ?.  ?=([~ %a *] u)  0
  (lent p.u.u)
::  a state 7 value loads as state 8 with nothing designated or moving
++  test-load-7-becomes-8
  =/  st7=state-7-replica
    :*  %7  ~  ~  ~  ~  %up  ~  ~  ~
        ~  ~  `~zod  `~m5  (malt ~[[`@uv`0v1 a-task]])  ~  *host-report:sur  ~
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st7))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)`~) !>(designated-by.st))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by moves.st)))
  ;<  ~  bind:m  (ex-equal !>(`(unit @dr)``~m5) !>(tick.st))
  ;<  ~  bind:m  (ex-equal !>(`(map task-id:sur task:sur)`(malt ~[[`@uv`0v1 a-task]])) !>(tasks.st))
  (ex-equal !>(`(unit ship)``~zod) !>(task-host.st))
::  A1, the designated ship: an allowed controller makes it its own host
++  test-a-designated-ship-becomes-its-own-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  =bowl  bind:m  get-bowl
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host `~m5])))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  =/  o  (json-obj res)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'~zod') !>((~(get by o) 'host')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'~m5') !>((~(get by o) 'tick')))
  ;<  ~  bind:m
    (ex-equal !>(`(unit json)``(numb:enjs:format (da-unix:lib (add now.bowl ~m5)))) !>((~(get by o) 'nextTick')))
  (ex-equal !>(`(unit json)``s+'~nec') !>((~(get by o) 'designatedBy')))
::  only an allowed ship may designate
++  test-designation-needs-allow
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  (ex-fail ((do-as ~bus) (do-poke %reins-designate !>(`designate:sur`[%be-host `~m5]))))
::  standing down undoes only a designation the asker made
++  test-stand-down-undoes-only-its-own-designation
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host `~m5])))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  *  bind:m  ((do-as ~bus) (do-poke %reins-designate !>(`designate:sur`[%stand-down ~])))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)``~zod) !>(task-host:(saved sav)))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%stand-down ~])))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(`(unit ship)`~) !>(task-host:(saved sav2)))
::  a ship that was its own host before stays so when the designator leaves
++  test-a-self-host-is-not-clobbered
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host `~m5])))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%stand-down ~])))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)``~zod) !>(task-host.st))
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by tasks.st)))
  ::  and its own tick stands
  (ex-equal !>(`(unit @dr)``~s5) !>(tick.st))
::  a forwarded tick applies on a host, and is refused elsewhere
++  test-a-forwarded-tick-needs-a-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%set-tick `~m5]))))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%set-tick `~h1])))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`(unit @dr)``~h1) !>(tick:(saved sav)))
::  A1, the controller: designating a remote host tells it, with our tick
++  test-designating-a-remote-host-tells-it
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-tick `~m5]))
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  ~  bind:m  (ex-equal !>(`(list designate:sur)`~[[%be-host `~m5]]) !>((designates caz ~nec)))
  ::  a tick set while the host is remote goes to it
  ;<  caz2=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-tick `~h1]))
  (ex-equal !>(`(list designate:sur)`~[[%set-tick `~h1]]) !>((designates caz2 ~nec)))
::  a refused designation (an older desk) is logged and shown
++  test-a-refused-designation-is-shown
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack `[leaf+"no such mark"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(1) !>((problems-count res)))
::  moving the host off a remote it designated asks that remote to stand down
++  test-moving-off-a-remote-stands-it-down
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~bus]))
  ;<  ~  bind:m  (ex-equal !>(`(list designate:sur)`~[[%stand-down ~]]) !>((designates caz ~nec)))
  ;<  caz2=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host ~]))
  (ex-equal !>(`(list designate:sur)`~[[%stand-down ~]]) !>((designates caz2 ~bus)))
::  A2: our tasks move to the new host once it has agreed to host
++  test-our-tasks-move-to-a-new-remote-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (task-pokes caz ~nec))))
  ;<  caz2=(list card)  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  =/  tp  (task-pokes caz2 ~nec)
  ?>  ?=(^ tp)
  ?>  ?=(%move -.i.tp)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent tp)))
  ;<  ~  bind:m  (ex-equal !>(`@t`'do the thing') !>(item.task.i.tp))
  ;<  ~  bind:m  (ex-equal !>(`(unit sid:sur)`~) !>(session.task.i.tp))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  ;<  ~  bind:m  (ex-equal !>(1) !>((unmoved-count res)))
  ;<  *  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack ~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(0) !>((unmoved-count res2)))
::  a refused move leaves the task reported, and back home it is ours again
++  test-a-refused-move-is-kept-and-comes-back
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  *  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  ;<  ~  bind:m  (ex-equal !>(1) !>((unmoved-count res)))
  ;<  ~  bind:m  (ex-equal !>(1) !>((problems-count res)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by tasks.st)))
  (ex-equal !>(0) !>(~(wyt by moves.st)))
::  a refused designation sends no moves; the tasks wait, reported
++  test-a-refused-designation-moves-nothing
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  caz=(list card)  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack `[leaf+"no"]~)
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (task-pokes caz ~nec))))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(1) !>((unmoved-count res)))
::  from a remote host to us: we take its list, and it drops each task
++  test-tasks-move-from-a-remote-host-to-us
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  ;<  ~  bind:m  (ex-equal !>(`(list task-do:sur)`~[[%delete `@uv`0v1]]) !>((task-pokes caz ~nec)))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by tasks.st)))
  ::  it is ours now, and unbound: our loop starts its session afresh
  (ex-equal !>(`(unit sid:sur)`~) !>(session:(~(got by tasks.st) `@uv`0v1)))
::  from one remote host to another: added there, then dropped here
++  test-tasks-move-between-remote-hosts
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~bus]))
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (task-pokes caz ~nec))))
  ;<  caz2=(list card)  bind:m  (do-agent /designate/~bus [~bus %reins] %poke-ack ~)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent (task-pokes caz2 ~bus))))
  ;<  caz3=(list card)  bind:m  (do-agent /move/0v1/~bus [~bus %reins] %poke-ack ~)
  (ex-equal !>(`(list task-do:sur)`~[[%delete `@uv`0v1]]) !>((task-pokes caz3 ~nec)))
::  the new host takes a moved task only as a host, never for the shell
++  test-a-moved-task-lands-only-on-a-host
  =/  t  a-task
  =/  bound  t(session `s-sid)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%move bound]))))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%move bound])))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%move t(id `@uv`0v2, assignee [~zod ~.shell ''])]))))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by tasks.st)))
  (ex-equal !>(`(unit sid:sur)`~) !>(session:(~(got by tasks.st) `@uv`0v1)))
::  review fixes (v0.2.14)
::
::  the ids a list of cards facts on /tasks as removed, or as snapshots
++  removed-ids
  |=  caz=(list card)
  ^-  (list task-id:sur)
  %+  murn  caz
  |=  c=card
  ?.  ?=([%give %fact * %reins-task-update *] c)  ~
  =/  u  !<(task-update:sur q.cage.p.c)
  ?.(?=(%removed -.u) ~ `id.u)
++  snapshot-ids
  |=  caz=(list card)
  ^-  (list task-id:sur)
  %+  murn  caz
  |=  c=card
  ?.  ?=([%give %fact * %reins-task-update *] c)  ~
  =/  u  !<(task-update:sur q.cage.p.c)
  ?.(?=(%snapshot -.u) ~ `id.task.u)
++  saved-tasks
  |=  sav=vase
  tasks:(saved sav)
::  standing down drops the list it hosted, and says so
++  test-stand-down-drops-the-list
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%move a-task])))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%stand-down ~])))
  ;<  ~  bind:m  (ex-equal !>(`(list task-id:sur)`~[`@uv`0v1]) !>((removed-ids caz)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(0) !>(~(wyt by (saved-tasks sav))))
::  made host from no host, a ship keeps its own list (it is ours)
++  test-become-host-from-no-host-keeps-its-list
  =/  st  (state-with %up)
  =.  task-host.st  ~
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  ~  bind:m  (ex-equal !>(`(list task-id:sur)`~) !>((removed-ids caz)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(1) !>(~(wyt by (saved-tasks sav))))
::  a task moved twice is replaced, not kept as it was
++  test-a-repeated-move-replaces
  =/  t  a-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%move t])))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-task !>(`task-do:sur`[%move t(item 'changed')])))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`@t`'changed') !>(item:(~(got by (saved-tasks sav)) `@uv`0v1)))
::  the old host no longer having a moved task is not a problem
++  test-a-drop-of-a-gone-task-is-fine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  ;<  *  bind:m  (do-agent /move-drop/0v1 [~nec %reins] %poke-ack `[leaf+"reins: no such task"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(0) !>((problems-count res)))
::  an answer from a ship the move no longer goes to is ignored
++  test-an-ack-from-a-former-target-is-ignored
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~bus]))
  ;<  *  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack ~)
  ;<  sav=vase  bind:m  get-save
  =/  mv  (~(get by moves:(saved sav)) `@uv`0v1)
  ?~  mv  (ex-equal !>(%moved) !>(%kept))
  (ex-equal !>(~bus) !>(to.u.mv))
::  a failed move from a remote host goes again on the next switch
++  test-a-failed-remote-move-is-resent
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~bus]))
  ;<  *  bind:m  (do-agent /designate/~bus [~bus %reins] %poke-ack ~)
  ;<  *  bind:m  (do-agent /move/0v1/~bus [~bus %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  ;<  ~  bind:m  (ex-equal !>(1) !>((unmoved-count res)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~dux]))
  ;<  caz=(list card)  bind:m  (do-agent /designate/~dux [~dux %reins] %poke-ack ~)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent (task-pokes caz ~dux))))
  ::  and to us: ours, dropped on the ship it is still on
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-agent /move/0v1/~dux [~dux %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  caz2=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  ;<  ~  bind:m  (ex-equal !>(`(list task-do:sur)`~[[%delete `@uv`0v1]]) !>((task-pokes caz2 ~nec)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(1) !>(~(wyt by (saved-tasks sav))))
::  a designated ship takes a tick only from its designator
++  test-a-tick-only-from-the-designator
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  (ex-fail ((do-as ~bus) (do-poke %reins-designate !>(`designate:sur`[%set-tick `~h1]))))
::  a list moving away is removed for our clients; one taken is shown
++  test-moves-tell-our-clients
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  ~  bind:m  (ex-equal !>(`(list task-id:sur)`~[`@uv`0v1]) !>((removed-ids caz)))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  *  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  caz2=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  (ex-equal !>(`(list task-id:sur)`~[`@uv`0v1]) !>((snapshot-ids caz2)))
::  a task that failed to move stays in our list, also once the new
::  host's list arrives
++  test-a-failed-move-stays-in-our-list
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  caz=(list card)  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~  bind:m  (ex-equal !>(`(list task-id:sur)`~[`@uv`0v1]) !>((snapshot-ids caz)))
  ;<  *  bind:m  (do-agent /tasks/~nec [~nec %reins] %watch-ack ~)
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(1) !>(~(wyt by (saved-tasks sav))))
::  a task change made before the new host agreed waits for it
++  test-a-task-change-waits-for-the-new-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  caz=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%add 'p' 'later' [~nec ~.echo ''] '/tmp']))
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (task-pokes caz ~nec))))
  ;<  caz2=(list card)  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  =/  tp  (task-pokes caz2 ~nec)
  ?>  ?=(^ tp)
  (ex-equal !>(&) !>(?=(%add -.i.tp)))
::  problems outlive a re-designation; a task's goes once it has moved
++  test-notes-outlive-re-designation
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  *  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~bus]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  ;<  ~  bind:m  (ex-equal !>(1) !>((problems-count res)))
  ;<  *  bind:m  (do-agent /designate/~bus [~bus %reins] %poke-ack ~)
  ;<  *  bind:m  (do-agent /move/0v1/~bus [~bus %reins] %poke-ack ~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(0) !>((problems-count res2)))
::  pokes to one ship go out in order and their answers are told apart
++  test-designation-answers-in-order
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host ~]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack `[leaf+"no"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  =/  p  (~(get by (json-obj res)) 'problems')
  ?>  ?=([~ %a [%s *] *] p)
  (ex-equal !>(&) !>(?=(^ (find "stand down" (trip p.i.p.u.p)))))
::  a task the new host took is in our mirror at once: switching back
::  before its fact arrives brings it home (rehearsal, re-designate mid move)
++  test-a-moved-task-is-mirrored-at-once
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  *  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack ~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  caz=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  ;<  ~  bind:m  (ex-equal !>(`(list task-do:sur)`~[[%delete `@uv`0v1]]) !>((task-pokes caz ~nec)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(1) !>(~(wyt by (saved-tasks sav))))
::  "no such task" anywhere in the old host's answer counts as dropped
++  test-a-gone-task-deep-in-the-answer-is-fine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  ;<  *  bind:m  (do-agent /move-drop/0v1 [~nec %reins] %poke-ack `~[leaf+"poke-ack" leaf+"reins: no such task"])
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/task-host)
  (ex-equal !>(0) !>((problems-count res)))
::  review round 2 (v0.2.14)
::
::  does a card ask the harness to end a session?
++  spits-kill
  |=  caz=(list card)
  ^-  ?
  %+  lien  caz
  |=  =card
  ?.  ?=([%pass * %arvo %l %spit *] card)  |
  =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
  =/  env  (de-env:lib +>+>+>+.n)
  ?~  env  |
  ?.  ?=([%o *] body.u.env)  |
  =(`[%s 'kill'] (~(get by p.body.u.env) 'action'))
::  standing down ends the sessions of the tasks it drops
++  test-stand-down-ends-bound-sessions
  =/  st  (state-with-hosted %running ~zod)
  =.  task-host.st  ~
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%stand-down ~])))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-kill caz)))
  ;<  ~  bind:m  (ex-equal !>(`(list task-id:sur)`~[`@uv`0v1]) !>((removed-ids caz)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(0) !>(~(wyt by (saved-tasks sav))))
::  a mirror dropped on becoming host ends the sessions we control
++  test-become-host-from-a-mirror-ends-our-sessions
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~nec)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  caz=(list card)  bind:m  ((do-as ~bus) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-kill caz)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(0) !>(~(wyt by (saved-tasks sav))))
::  a taken task enters our mirror only if the host has not told us of it,
::  and our clients are told
++  test-a-taken-task-does-not-overwrite-the-hosts-word
  =/  t  a-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  *  bind:m
    (do-agent /tasks/~nec [~nec %reins] %fact %reins-task-update !>(`task-update:sur`[%snapshot t(status %done)]))
  ;<  caz=(list card)  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack ~)
  ;<  ~  bind:m  (ex-equal !>(`(list task-id:sur)`~) !>((snapshot-ids caz)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`task-status:sur`%done) !>(status:(~(got by (saved-tasks sav)) `@uv`0v1)))
++  test-a-taken-task-is-shown-to-our-clients
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  caz=(list card)  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack ~)
  (ex-equal !>(`(list task-id:sur)`~[`@uv`0v1]) !>((snapshot-ids caz)))
::  host X, then us, then X again: a move X refused in between is resent
::  once X agrees again
++  test-a-quick-switch-back-resends-a-refused-move
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ::  the first move lands after ~nec stood down: refused
  ;<  *  bind:m  (do-agent /move/0v1/~nec [~nec %reins] %poke-ack `[leaf+"reins: not the task host"]~)
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  caz=(list card)  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  (ex-equal !>(1) !>((lent (task-pokes caz ~nec))))
::  idle vs. working sessions (v0.2.15)
::
::  /x/sessions says whether a session has a turn in flight: its last
::  turn mark from the harness, null before any (an older harness)
++  test-sessions-scry-says-working
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by (session-row res s-sid)) 'working')))
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"turn":"working"}')])
  ::  the mark reaches the session's watchers as any output does
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ caz)))
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``b+&) !>((~(get by (session-row res2 s-sid)) 'working')))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"turn":"idle"}')])
  ;<  res3=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``b+|) !>((~(get by (session-row res3 s-sid)) 'working')))
  ::  and on a controller's mirror
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %output '{"turn":"working"}']))
  ;<  res4=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  (ex-equal !>(`(unit json)``b+&) !>((~(get by (session-row res4 r)) 'working')))
::  a session that is not running has no turn state to show
++  test-a-finished-session-says-no-turn-state
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"turn":"working"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'done' '')])
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  (ex-equal !>(`(unit json)``~) !>((~(get by (session-row res s-sid)) 'working')))
::  queued and editable messages (v0.2.16)
::
++  test-queue-mark-default-sample-validates
  =/  vale  noun:~(grab queue-mark *queue-do:sur)
  ;:  weld
    (expect-eq:test !>(*queue-do:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  the harness sends among cards: [text inject]
++  spat-sends
  |=  caz=(list card)
  ^-  (list [@t ?])
  %+  murn  caz
  |=  =card
  ?.  ?=([%pass * %arvo %l %spit *] card)  ~
  =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
  =/  env  (de-env:lib +>+>+>+.n)
  ?~  env  ~
  ?.  ?=([%o *] body.u.env)  ~
  =/  b  p.body.u.env
  ?.  =(`[%s 'send'] (~(get by b) 'action'))  ~
  =/  t  (~(get by b) 'text')
  ?.  ?=([~ %s *] t)  ~
  `[p.u.t =(`[%b &] (~(get by b) 'inject'))]
::  the texts queued for a session, from /x/queue
++  queue-texts
  |=  [res=(unit (unit cage)) s=sid:sur]
  ^-  (list @t)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%a *] j)
  |-
  ?~  p.j  ~
  ?>  ?=([%o *] i.p.j)
  ?.  =(`(en-sid:lib s) (~(get by p.i.p.j) 'sid'))  $(p.j t.p.j)
  =/  q  (~(got by p.i.p.j) 'queue')
  ?>  ?=([%a *] q)
  %+  turn  p.q
  |=  e=json
  ?>  ?=([%o *] e)
  =/  t  (~(got by p.e) 'text')
  ?>(?=([%s *] t) p.t)
::  one boolean field of each queued message for a session, from /x/queue
++  queue-flags
  |=  [res=(unit (unit cage)) s=sid:sur f=@t]
  ^-  (list ?)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%a *] j)
  |-
  ?~  p.j  ~
  ?>  ?=([%o *] i.p.j)
  ?.  =(`(en-sid:lib s) (~(get by p.i.p.j) 'sid'))  $(p.j t.p.j)
  =/  q  (~(got by p.i.p.j) 'queue')
  ?>  ?=([%a *] q)
  %+  turn  p.q
  |=  e=json
  ?>  ?=([%o *] e)
  =(`[%b &] (~(get by p.e) f))
::  the queued ids for a session, oldest first
++  queue-ids
  |=  sav=vase
  ^-  (list @uv)
  (turn (~(gut by queues:(saved sav)) s-sid ~) |=(q=queued:sur id.q))
++  mark-turn
  |=  m=@t
  (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid (crip "\{\"turn\":\"{(trip m)}\"}"))])
::  an idle mark, then its settle timer: a queue is delivered only once
::  the idle has stood a moment (a kill sends idle, then killed)
++  idle-settled
  =/  m  (mare ,(list card))
  ;<  *  bind:m  (mark-turn 'idle')
  ;<  ~  bind:m  (wait ~s3)
  (do-arvo /settle/~zod/0v2 [%behn %wake ~])
++  q-send
  |=  [t=@t now=?]
  (do-poke %reins-queue !>(`queue-do:sur`[%send s-sid t ~ now '']))
::  n outputs that are not turn marks (a long turn's chatter)
++  chatter
  |=  n=@ud
  =/  m  (mare ,~)
  |-  ^-  form:m
  ?:  =(0 n)  (pure:m ~)
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"x"}')])
  $(n (dec n))
::  a send to an idle session (or one with no turn marks) goes straight through
++  test-a-send-to-an-idle-session-goes-through
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m  (q-send 'first' |)
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~[['first' |]]) !>((spat-sends caz)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (mark-turn 'idle')
  ;<  ~  bind:m  (wait ~s3)
  ;<  caz2=(list card)  bind:m  (q-send 'second' |)
  (ex-equal !>(`(list [@t ?])`~[['second' |]]) !>((spat-sends caz2)))
::  while the session works, sends queue; queue changes are facted on
::  /queue and the session's paths
++  test-sends-queue-while-working
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  caz=(list card)  bind:m  (q-send 'a' |)
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?&(?=([%give %fact * %json *] c) ?=(^ (find ~[/queue] paths.p.c)) ?=(^ (find ~[/session/~zod/0v2] paths.p.c)))
  ;<  *  bind:m  (q-send 'b' |)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~['a' 'b']) !>((queue-texts res s-sid)))
::  queued messages are edited, reordered and deleted; a gone one refuses
++  test-the-queue-is-edited
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (q-send 'b' |)
  ;<  sav=vase  bind:m  get-save
  =/  ids  (queue-ids sav)
  ?>  ?=([@ @ ~] ids)
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%edit s-sid i.ids 'a2']))
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%move s-sid i.t.ids 0]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  ;<  ~  bind:m  (ex-equal !>(`(list @t)`~['b' 'a2']) !>((queue-texts res s-sid)))
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%delete s-sid i.t.ids]))
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/queue)
  ;<  ~  bind:m  (ex-equal !>(`(list @t)`~['a2']) !>((queue-texts res2 s-sid)))
  (ex-fail (do-poke %reins-queue !>(`queue-do:sur`[%edit s-sid i.t.ids 'gone'])))
::  at idle the oldest goes, one per turn: the next waits for that turn's
::  working and idle (an unknown that has not stood ~s2 does not deliver)
++  test-the-queue-is-delivered-one-per-turn
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (q-send 'b' |)
  ;<  caz=(list card)  bind:m  idle-settled
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~[['a' |]]) !>((spat-sends caz)))
  ::  a send now while a delivery is in flight still queues behind it
  ;<  caz2=(list card)  bind:m  idle-settled
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz2)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  caz3=(list card)  bind:m  (mark-turn 'unknown')
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz3)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  caz4=(list card)  bind:m  idle-settled
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~[['b' |]]) !>((spat-sends caz4)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~) !>((queue-texts res s-sid)))
::  send now pushes into the running turn, from the queue or the composer
++  test-send-now-injects
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  sav=vase  bind:m  get-save
  =/  ids  (queue-ids sav)
  ?>  ?=([@ ~] ids)
  ;<  caz=(list card)  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%now s-sid i.ids]))
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~[['a' &]]) !>((spat-sends caz)))
  ;<  caz2=(list card)  bind:m  (q-send 'right now' &)
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~[['right now' &]]) !>((spat-sends caz2)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~) !>((queue-texts res s-sid)))
::  a queue outlives its session's end: kept, not delivered, still edited
++  test-a-queue-outlives-a-kill
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (q-send 'b' |)
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'killed' '')])
  ;<  caz=(list card)  bind:m  idle-settled
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  sav=vase  bind:m  get-save
  =/  ids  (queue-ids sav)
  ?>  ?=([@ @ ~] ids)
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%delete s-sid i.ids]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~['b']) !>((queue-texts res s-sid)))
::  a restarted session takes over the old one's queue
++  test-a-restart-adopts-the-queue
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%adopt s-sid r]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  ;<  ~  bind:m  (ex-equal !>(`(list @t)`~['a']) !>((queue-texts res r)))
  (ex-equal !>(`(list @t)`~) !>((queue-texts res s-sid)))
::  on a remote host, delivery is a send-turn command to it, and send
::  now an inject-turn on its own wire (an older host's nack puts it back)
++  test-a-remote-hosts-queue
  =/  r=sid:sur  [~zod `@uv`0v9]
  =/  fact
    |=  [n=@ud c=@t]
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r n %output c]))
  =/  cmds
    |=  caz=(list card)
    ^-  (list command:sur)
    %+  murn  caz
    |=  c=card
    ?.  ?=([%pass * %agent [%~nec %reins] %poke %reins-command *] c)  ~
    `!<(command:sur q.cage.task.q.c)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m  (fact 0 '{"turn":"working"}')
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send r 'a' ~ | '']))
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send r 'b' ~ | '']))
  ;<  sav0=vase  bind:m  get-save
  =/  ids0  (turn (~(gut by queues:(saved sav0)) r ~) |=(q=queued:sur id.q))
  ?>  ?=([@ @ ~] ids0)
  ;<  *  bind:m  (fact 1 '{"turn":"idle"}')
  ;<  ~  bind:m  (wait ~s3)
  ;<  caz=(list card)  bind:m  (do-arvo /settle/~zod/0v9 [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(`(list command:sur)`~[[%send-turn r 'a' ~]]) !>((cmds caz)))
  ;<  *  bind:m  (do-agent /qsend/~zod/0v9/(scot %uv i.ids0) [~nec %reins] %poke-ack ~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  sav=vase  bind:m  get-save
  =/  ids  (turn (~(gut by queues:(saved sav)) r ~) |=(q=queued:sur id.q))
  ?>  ?=([@ ~] ids)
  ;<  caz2=(list card)  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%now r i.ids]))
  ;<  ~  bind:m  (ex-equal !>(`(list command:sur)`~[[%inject-turn r 'b' ~]]) !>((cmds caz2)))
  ;<  *  bind:m
    (do-agent /inject/~zod/0v9 [~nec %reins] %poke-ack `[leaf+"bad command"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~['b']) !>((queue-texts res r)))
::  state 8 loads as state 9 with no queues
++  test-load-8-becomes-9
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by queues.st)))
  (ex-equal !>(1) !>(~(wyt by hosted.st)))
::  a delivered message whose turn never starts (the harness took it as a
::  /model, or a cap refused it) frees the queue when its timer fires
++  test-a-delivery-that-never-starts-frees-the-queue
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (q-send 'b' |)
  ;<  sav=vase  bind:m  get-save
  =/  ids  (queue-ids sav)
  ?>  ?=([@ @ ~] ids)
  =/  w=wire  /deliver/~zod/0v2/(scot %uv i.ids)
  ;<  caz=(list card)  bind:m  idle-settled
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>((lien caz |=(c=card ?=([%pass * %arvo %b %wait *] c))))
  ;<  ~  bind:m
    (ex-equal !>(&) !>((lien caz |=(c=card ?&(?=([%pass * *] c) =(w p.c))))))
  ;<  caz2=(list card)  bind:m  (do-arvo w [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~[['b' |]]) !>((spat-sends caz2)))
  ::  a stale timer (its delivery's turn ran) does nothing
  ;<  *  bind:m  (mark-turn 'working')
  ;<  caz3=(list card)  bind:m  (do-arvo /deliver/~zod/0v2/(scot %uv i.t.ids) [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz3)))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(&) !>((~(has by delivering:(saved sav2)) s-sid)))
::  a session its harness revives (failed, then running) gets its queue
++  test-a-revived-session-delivers-its-queue
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'failed' 'lost')])
  ;<  caz=(list card)  bind:m  (mark-turn 'idle')
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'running' '')])
  ;<  ~  bind:m  (wait ~s3)
  ;<  caz2=(list card)  bind:m  (do-arvo /settle/~zod/0v2 [%behn %wake ~])
  (ex-equal !>(`(list [@t ?])`~[['a' |]]) !>((spat-sends caz2)))
::  an idle the session's end follows at once (a kill) delivers nothing
++  test-an-idle-then-a-kill-delivers-nothing
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  caz=(list card)  bind:m  (mark-turn 'idle')
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  ~  bind:m
    (ex-equal !>(&) !>((lien caz |=(c=card ?&(?=([%pass * %arvo %b %wait *] c) =(/settle/~zod/0v2 p.c))))))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'killed' '')])
  ;<  caz2=(list card)  bind:m  (do-arvo /settle/~zod/0v2 [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz2)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~['a']) !>((queue-texts res s-sid)))
::  a delivery whose session ends before its turn starts goes back to
::  the head of the queue
++  test-a-delivery-cut-off-by-an-end-goes-back
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (q-send 'b' |)
  ;<  caz=(list card)  bind:m  idle-settled
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~[['a' |]]) !>((spat-sends caz)))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'killed' '')])
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~['a' 'b']) !>((queue-texts res s-sid)))
::  review fixes (v0.2.16): the remote parts share this setup
++  r-sid  ^-  sid:sur  [~zod `@uv`0v9]
++  r-fact
  |=  [n=@ud c=@t]
  (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r-sid n %output c]))
::  a remote session working with a and b queued; returns their ids
++  r-two-queued
  =/  m  (mare ,(list @uv))
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r-sid ~.echo '/tmp' '{}']))
  ;<  *  bind:m  (r-fact 0 '{"turn":"working"}')
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send r-sid 'a' ~ | '']))
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send r-sid 'b' ~ | '']))
  ;<  *  bind:m  (r-fact 1 '{"turn":"idle"}')
  ;<  ~  bind:m  (wait ~s3)
  ;<  *  bind:m  (do-arvo /settle/~zod/0v9 [%behn %wake ~])
  ;<  ~  bind:m  (set-src ~zod)
  ;<  sav=vase  bind:m  get-save
  (pure:m (turn (~(gut by queues:(saved sav)) r-sid ~) |=(q=queued:sur id.q)))
::  a host's nack of a delivery keeps the message at the head; an ack
::  then takes it off. while in flight it cannot be edited
++  test-a-remote-nack-keeps-the-message
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  ids=(list @uv)  bind:m  r-two-queued
  ?>  ?=([@ @ ~] ids)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  ;<  ~  bind:m  (ex-equal !>(`(list @t)`~['a' 'b']) !>((queue-texts res r-sid)))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-queue !>(`queue-do:sur`[%edit r-sid i.ids 'x'])))
  ;<  *  bind:m  (do-agent /qsend/~zod/0v9/(scot %uv i.ids) [~nec %reins] %poke-ack `[leaf+"no"]~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/queue)
  ;<  ~  bind:m  (ex-equal !>(`(list @t)`~['a' 'b']) !>((queue-texts res2 r-sid)))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by delivering:(saved sav)) r-sid)))
  ;<  *  bind:m  (do-arvo /settle/~zod/0v9 [%behn %wake ~])
  ;<  *  bind:m  (do-agent /qsend/~zod/0v9/(scot %uv i.ids) [~nec %reins] %poke-ack ~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res3=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~['b']) !>((queue-texts res3 r-sid)))
::  a delivery the host never answers keeps the message when its timer
::  fires, back at the head and no longer being sent. it may yet have
::  landed, so it is not sent again by itself: a late ack takes it off,
::  and the queue goes on
++  test-a-remote-timeout-keeps-the-message
  =/  sends
    |=  caz=(list card)
    %+  murn  caz
    |=  c=card
    ?.  ?=([%pass [%qsend *] %agent [%~nec %reins] %poke %reins-command *] c)  ~
    `!<(command:sur q.cage.task.q.c)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  ids=(list @uv)  bind:m  r-two-queued
  ?>  ?=([@ @ ~] ids)
  ;<  ~  bind:m  (wait ~m2)
  ;<  *  bind:m  (do-arvo /deliver/~zod/0v9/(scot %uv i.ids) [%behn %wake ~])
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  ;<  ~  bind:m  (ex-equal !>(`(list @t)`~['a' 'b']) !>((queue-texts res r-sid)))
  ;<  ~  bind:m
    (ex-equal !>(`(list ?)`~[| |]) !>((queue-flags res r-sid 'sending')))
  ::  and marked held, so a client can say so
  ;<  ~  bind:m
    (ex-equal !>(`(list ?)`~[& |]) !>((queue-flags res r-sid 'held')))
  ;<  caz=(list card)  bind:m  (do-arvo /settle/~zod/0v9 [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(`(list command:sur)`~) !>((sends caz)))
  ;<  caz2=(list card)  bind:m  (do-agent /qsend/~zod/0v9/(scot %uv i.ids) [~nec %reins] %poke-ack ~)
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/queue)
  ;<  ~  bind:m  (ex-equal !>(`(list @t)`~['b']) !>((queue-texts res2 r-sid)))
  ::  its turn runs, and then b goes
  ;<  *  bind:m  (r-fact 2 '{"turn":"working"}')
  ;<  *  bind:m  (r-fact 3 '{"turn":"idle"}')
  ;<  ~  bind:m  (set-src ~zod)
  ;<  ~  bind:m  (wait ~s3)
  ;<  caz3=(list card)  bind:m  (do-arvo /settle/~zod/0v9 [%behn %wake ~])
  (ex-equal !>(`(list command:sur)`~[[%send-turn r-sid 'b' ~]]) !>((sends caz3)))
::  deleting a message whose delivery timed out frees the queue: the next goes
++  test-deleting-a-timed-out-message-frees-the-queue
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  ids=(list @uv)  bind:m  r-two-queued
  ?>  ?=([@ @ ~] ids)
  ;<  ~  bind:m  (wait ~m2)
  ;<  *  bind:m  (do-arvo /deliver/~zod/0v9/(scot %uv i.ids) [%behn %wake ~])
  ;<  ~  bind:m  (set-src ~zod)
  ;<  caz=(list card)  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%delete r-sid i.ids]))
  ::  the next goes at once
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      |=  c=card
      ?.  ?=([%pass [%qsend *] %agent [%~nec %reins] %poke %reins-command *] c)  |
      =(`command:sur`[%send-turn r-sid 'b' ~] !<(command:sur q.cage.task.q.c))
::  a turn longer than 500 log entries still counts as working
++  test-a-long-turn-keeps-the-queue
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  ~  bind:m  (chatter 510)
  ;<  caz=(list card)  bind:m  (q-send 'a' |)
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~['a']) !>((queue-texts res s-sid)))
::  a session that has told no turn yet is not taken for idle: a send
::  waits, and goes once the session runs
++  test-a-session-with-no-mark-yet-waits
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %starting ~zod)))
  ;<  caz=(list card)  bind:m  (q-send 'a' |)
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  caz2=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'running' '')])
  (ex-equal !>(`(list [@t ?])`~[['a' |]]) !>((spat-sends caz2)))
::  a send within two seconds of an idle waits; the kill that follows wins
++  test-a-send-just-after-an-idle-waits
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (mark-turn 'idle')
  ;<  ~  bind:m  (wait ~s1)
  ;<  caz=(list card)  bind:m  (q-send 'a' |)
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'killed' '')])
  ;<  ~  bind:m  (wait ~s3)
  ;<  caz2=(list card)  bind:m  (do-arvo /settle/~zod/0v2 [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz2)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~['a']) !>((queue-texts res s-sid)))
::  an adopted queue goes only once the new session's idle has stood
++  test-an-adopted-queue-waits-for-the-settle
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env r 'running' '')])
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env r '{"turn":"idle"}')])
  ;<  caz=(list card)  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%adopt s-sid r]))
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  ~  bind:m  (wait ~s3)
  ;<  caz2=(list card)  bind:m  (do-arvo /settle/~zod/0v9 [%behn %wake ~])
  (ex-equal !>(`(list [@t ?])`~[['a' |]]) !>((spat-sends caz2)))
::  forgetting a session facts its emptied queue
++  test-forget-facts-the-queue
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'killed' '')])
  ;<  caz=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-sid]))
  =/  empty=json  (en-queue:lib s-sid ~ ~ ~)
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%give %fact * %json *] c)  |
        ?&  ?=(^ (find ~[/queue] paths.p.c))
            =(empty !<(json q.cage.p.c))
        ==
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/queue)
  (ex-equal !>(`(list @t)`~) !>((queue-texts res s-sid)))
::  a queue holds 20 at most, a message 32 KB at most, and an edit must
::  leave text or an image
++  test-the-queue-is-bounded
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  ~  bind:m  (ex-fail (q-send (fil 3 32.769 'a') |))
  ;<  *  bind:m  (q-send (fil 3 32.768 'a') |)
  ;<  sav=vase  bind:m  get-save
  =/  ids  (queue-ids sav)
  ?>  ?=([@ ~] ids)
  ;<  ~  bind:m  (ex-fail (do-poke %reins-queue !>(`queue-do:sur`[%edit s-sid i.ids ''])))
  =/  fill
    |=  n=@ud
    =/  m  (mare ,~)
    |-  ^-  form:m
    ?:  =(0 n)  (pure:m ~)
    ;<  *  bind:m  (q-send 'more' |)
    $(n (dec n))
  ;<  ~  bind:m  (fill 19)
  (ex-fail (q-send 'one too many' |))
::  a task's nudge while a turn works waits in the queue (no two in flight)
++  test-a-nudge-waits-in-the-queue
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>((drove caz)) !>(|))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent (queue-ids sav))))
  ::  a second tick does not queue the same nudge again
  ;<  ~  bind:m  (wait ~s10)
  ;<  *  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(1) !>((lent (queue-ids sav2))))
::  the client's id rides with a queued message
++  test-a-queued-message-keeps-its-client-id
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send s-sid 'a' ~ | 'c-1']))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`(list @t)`~['c-1']) !>((turn (~(gut by queues:(saved sav)) s-sid ~) |=(q=queued:sur cid.q))))
::  a send whose client id is already queued is a retry: it is not
::  queued twice, and the queue is given again
++  test-a-retried-send-is-not-queued-twice
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send s-sid 'a' ~ | 'c-1']))
  ;<  sav0=vase  bind:m  get-save
  ;<  caz=(list card)  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send s-sid 'a' ~ | 'c-1']))
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent caz)))
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=([[%give %fact * %json *] ~] caz)))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((queue-ids sav0)) !>((queue-ids sav)))
  ::  no cid is never a retry
  ;<  *  bind:m  (q-send 'b' |)
  ;<  *  bind:m  (q-send 'b' |)
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(3) !>((lent (queue-ids sav2))))
::  a retry of the message being delivered is not queued again
++  test-a-retried-send-in-delivery-is-dropped
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send s-sid 'a' ~ | 'c-1']))
  ;<  caz=(list card)  bind:m  idle-settled
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~[['a' |]]) !>((spat-sends caz)))
  ;<  sav0=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by delivering:(saved sav0)) s-sid)))
  ;<  caz2=(list card)  bind:m  (do-poke %reins-queue !>(`queue-do:sur`[%send s-sid 'a' ~ | 'c-1']))
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz2)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`(list @uv)`~) !>((queue-ids sav)))
::  an unknown turn (silent a long while, or a stale mark) does not hold
::  the queue: the harness runs one prompt at a time, so a message handed
::  over then waits there and never runs mid-turn
++  test-the-queue-delivers-on-unknown
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (mark-turn 'working')
  ;<  *  bind:m  (q-send 'a' |)
  ;<  caz=(list card)  bind:m  (mark-turn 'unknown')
  ;<  ~  bind:m  (ex-equal !>(`(list [@t ?])`~) !>((spat-sends caz)))
  ;<  ~  bind:m  (wait ~s3)
  ;<  caz2=(list card)  bind:m  (do-arvo /settle/~zod/0v2 [%behn %wake ~])
  (ex-equal !>(`(list [@t ?])`~[['a' |]]) !>((spat-sends caz2)))
::  task results (v0.2.18)
::
::  the result the tasks scry shows for its first task: status and text
++  scry-result
  |=  res=(unit (unit cage))
  ^-  (unit [@t @t])
  =/  r  (~(got by (first-task res)) 'result')
  ?~  r  ~
  ?>  ?=([%o *] r)
  =/  st  (~(got by p.r) 'status')
  =/  tx  (~(got by p.r) 'text')
  ?>  &(?=([%s *] st) ?=([%s *] tx))
  `[p.st p.tx]
::  the task results a list of cards facts
++  result-facts
  |=  caz=(list card)
  ^-  (list [task-id:sur task-result:sur])
  %+  murn  caz
  |=  c=card
  ?.  ?=([%give %fact * %json *] c)  ~
  (de-result-fact:lib !<(json q.cage.p.c))
::  the lick envelope for a line of agent text from s-sid
++  text-env
  |=  t=@t
  (output-env s-sid (en:json:html (pairs:enjs:format ~[['text' s+t]])))
++  soak
  |=  env=@t
  (do-arvo /lick [%lick %soak /'reins.sock' %reins env])
::  a bound session that ends leaves its task its outcome and last words
++  test-a-finished-session-leaves-its-task-a-result
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (soak (text-env 'I fixed the bug.'))
  ;<  *  bind:m  (soak (output-env s-sid '{"turn":"idle"}'))
  ;<  caz=(list card)  bind:m  (soak (status-env s-sid 'failed' 'exit 1'))
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent (result-facts caz))))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(`(unit [@t @t])``['failed' 'I fixed the bug.']) !>((scry-result res)))
::  the done token makes the result done; the kill that follows is not it
++  test-a-done-token-leaves-a-done-result
  =/  said  (cat 3 'shipped it ' (done-token-for:lib `@uv`0v1))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m  (soak (text-env said))
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent (result-facts caz))))
  ;<  caz2=(list card)  bind:m  (soak (status-env s-sid 'killed' 'ended'))
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (result-facts caz2))))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(`(unit [@t @t])``['done' said]) !>((scry-result res)))
::  a task whose session has not ended shows no result
++  test-a-task-without-a-result-shows-none
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (soak (text-env 'still going'))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(`(unit [@t @t])`~) !>((scry-result res)))
::  only the task host keeps results
++  test-a-result-is-kept-only-on-the-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~tyr)))
  ;<  caz=(list card)  bind:m  (soak (status-env s-sid 'done' 'exit 0'))
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (result-facts caz))))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(0) !>(~(wyt by results:(saved sav))))
::  a watcher of /tasks is told every result after the tasks
++  test-a-watch-replays-results
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (soak (status-env s-sid 'done' 'exit 0'))
  ;<  caz=(list card)  bind:m  (do-watch /tasks)
  ;<  ~  bind:m  (ex-equal !>(`(list task-id:sur)`~[`@uv`0v1]) !>((snapshot-ids caz)))
  (ex-equal !>(`(list task-id:sur)`~[`@uv`0v1]) !>((turn (result-facts caz) head)))
::  a controller keeps its host's results and tells its clients
++  test-a-controller-mirrors-its-hosts-results
  =/  r=task-result:sur  [s-sid %done 'all good' ~2026.1.1]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  *  bind:m
    (do-agent /tasks/~nec [~nec %reins] %fact %reins-task-update !>(`task-update:sur`[%snapshot a-task]))
  ;<  caz=(list card)  bind:m
    (do-agent /tasks/~nec [~nec %reins] %fact %json !>((en-result-fact:lib `@uv`0v1 r)))
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent (result-facts caz))))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(`(unit [@t @t])``['done' 'all good']) !>((scry-result res)))
::  deleting a task drops its result
++  test-deleting-a-task-drops-its-result
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (soak (status-env s-sid 'done' 'exit 0'))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by results:(saved sav))))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%delete `@uv`0v1]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(0) !>(~(wyt by results:(saved sav2))))
::  state 9 loads as state 10 with no results, the rest as it was
++  test-load-9-becomes-10
  =/  s9  *state-9-replica
  =/  s9  s9(task-host `~zod, tasks (~(put by *(map task-id:sur task:sur)) `@uv`0v1 a-task))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(s9))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by results.st)))
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)``~zod) !>(task-host.st))
  (ex-equal !>(1) !>(~(wyt by tasks.st)))
::  finishing a task by hand leaves the result of the session it ends
++  test-cancelling-a-task-by-hand-leaves-a-result
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (soak (status-env s-sid 'failed' 'exit 1'))
  ;<  *  bind:m  (soak (status-env s-sid 'running' 'resumed'))
  ;<  *  bind:m  (soak (text-env 'halfway there'))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-task-do !>(`task-do:sur`[%set-status `@uv`0v1 %cancelled]))
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent (result-facts caz))))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(`(unit [@t @t])``['cancelled' 'halfway there']) !>((scry-result res)))
::  a controller drops a result for a task it does not know
++  test-a-result-for-an-unknown-task-is-dropped
  =/  r=task-result:sur  [s-sid %done 'all good' ~2026.1.1]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  caz=(list card)  bind:m
    (do-agent /tasks/~nec [~nec %reins] %fact %json !>((en-result-fact:lib `@uv`0v9 r)))
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (result-facts caz))))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by results:(saved sav)) `@uv`0v9)))
::  a host that refuses our watch takes its results with its tasks
++  test-a-refused-watch-drops-the-hosts-results
  =/  r=task-result:sur  [s-sid %done 'all good' ~2026.1.1]
  =/  t  a-task
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-agent /designate/~nec [~nec %reins] %poke-ack ~)
  ;<  *  bind:m
    (do-agent /tasks/~nec [~nec %reins] %fact %reins-task-update !>(`task-update:sur`[%snapshot t(id `@uv`0v5)]))
  ;<  *  bind:m
    (do-agent /tasks/~nec [~nec %reins] %fact %json !>((en-result-fact:lib `@uv`0v5 r)))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by results:(saved sav)) `@uv`0v5)))
  ;<  *  bind:m  (do-agent /tasks/~nec [~nec %reins] %watch-ack `~[leaf+"no"])
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by results:(saved sav2)) `@uv`0v5)))
::  health history (c2)
::
::  a ship's history as saved
++  hist-of
  |=  [sav=vase who=ship]
  ^-  (list sample:sur)
  (~(gut by history:(saved sav)) who ~)
::  state 10 loads as state 11 with no history, the rest as it was
++  test-load-10-becomes-11
  =/  s10  *state-10-replica
  =/  s10  s10(task-host `~zod, health (malt ~[[~nec a-health]]))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(s10))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by history.st)))
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)``~zod) !>(task-host.st))
  (ex-equal !>(`(unit health:sur)``a-health) !>((~(get by health.st) ~nec)))
::  a device's health facts sample its history, 5 minutes apart, with
::  its Claude usage from its report
++  test-device-health-samples-history
  =/  w=usage-window:sur  [%five-hour 42 ~2999.1.1 %allowed]
  =/  hr=host-report:sur  *host-report:sur
  =.  usage.hr  (my ~[['a' ['a' ~[w] ~2026.1.1]]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-agent /rep/~nec [~nec %reins] %fact %reins-report !>(hr))
  ;<  *  bind:m
    (do-agent /hel/~nec [~nec %reins] %fact %reins-health !>(a-health))
  ;<  sav=vase  bind:m  get-save
  ;<  bol=bowl:gall  bind:m  get-bowl
  ;<  ~  bind:m
    %+  ex-equal  !>(`(list sample:sur)`~[[now.bol 2.000 900 `42]])
    !>((hist-of sav ~nec))
  ;<  ~  bind:m  (wait ~m4)
  ;<  *  bind:m
    (do-agent /hel/~nec [~nec %reins] %fact %reins-health !>(a-health))
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent (hist-of sav2 ~nec))))
  ;<  ~  bind:m  (wait ~m1)
  ;<  *  bind:m
    (do-agent /hel/~nec [~nec %reins] %fact %reins-health !>(a-health))
  ;<  sav3=vase  bind:m  get-save
  (ex-equal !>(2) !>((lent (hist-of sav3 ~nec))))
::  our harness's machine report samples our own history, no usage known
++  test-own-health-samples-history
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (report-env 'machine' health-body)])
  ;<  sav=vase  bind:m  get-save
  ;<  bol=bowl:gall  bind:m  get-bowl
  %+  ex-equal  !>(`(list sample:sur)`~[[now.bol 2.000 900 ~]])
  !>((hist-of sav ~zod))
::  the /x/history body, as a map
++  history-json
  |=  res=(unit (unit cage))
  ^-  (map @t json)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  p.j
::  /x/devices carries no history; /x/history has every machine's, ours
::  too, and drops samples a day old by now
++  test-history-scry
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  res0=(unit (unit cage))  bind:m  (get-peek /x/history)
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by (history-json res0))))
  ;<  *  bind:m
    (do-agent /hel/~nec [~nec %reins] %fact %reins-health !>(a-health))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (report-env 'machine' health-body)])
  ;<  bol=bowl:gall  bind:m  get-bowl
  =/  one=json
    :-  %a
    :~  :-  %a
        :~  (numb:enjs:format (da-unix:lib now.bol))
            (numb:enjs:format 2.000)  (numb:enjs:format 900)  ~
    ==  ==
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  =/  d  (devices-json res)
  =/  ds  (~(got by d) 'devices')
  ?>  ?=([%a [%o *] ~] ds)
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by p.i.p.ds) 'history')))
  =/  self  (~(got by d) 'self')
  ?>  ?=([%o *] self)
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by p.self) 'history')))
  ;<  hr=(unit (unit cage))  bind:m  (get-peek /x/history)
  =/  h  (history-json hr)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``one) !>((~(get by h) '~nec')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``one) !>((~(get by h) '~zod')))
  ;<  ~  bind:m  (wait ~h24)
  ;<  hr2=(unit (unit cage))  bind:m  (get-peek /x/history)
  (ex-equal !>(0) !>(~(wyt by (history-json hr2))))
::  disallow forgets a device's history
++  test-disallow-forgets-history
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  sav0=vase  bind:m  get-save
  =/  st0  (saved sav0)
  =/  h=(list sample:sur)  ~[[~2026.1.1 1 2 ~]]
  ;<  *  bind:m  (do-load reins-agent `!>(st0(history (malt ~[[~nec h]]))))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by history:(saved sav)) ~nec)))
::  scheduled runs (protocol 13)
::
::  ~2026.10.16 is a Friday; at 14:00 UTC it is 10:00 in UTC-4 ([| 240])
++  sched-tgt
  |=  host=ship
  ^-  sched-target:sur
  [host %claude-code '/w/p' '{"project":"p"}' 'check the feeds']
++  at-ten  (jab-bowl |=(b=bowl:gall b(now ~2026.10.16..14.00.00)))
++  at
  |=  d=@da
  (jab-bowl |=(b=bowl:gall b(now d)))
++  sched-state
  |=  h=?(%up %down)
  ^-  state-now
  =/  st  *state-now
  st(harness h)
++  add-daily-9
  |=  host=ship
  `schedule-do:sur`[%add 'feeds' (sched-tgt host) [%daily 9 0] [| 240]]
++  only-sched
  |=  sav=vase
  ^-  schedule:sur
  =/  st  (saved sav)
  ?>  =(1 ~(wyt by schedules.st))
  (snag 0 ~(val by schedules.st))
++  waits-sched
  |=  [caz=(list card) d=@da]
  ^-  ?
  (lien caz |=(c=card =(c [%pass /schedule %arvo %b %wait d])))
++  any-wait-sched
  |=  caz=(list card)
  ^-  ?
  (lien caz |=(c=card ?=([%pass [%schedule ~] %arvo %b %wait *] c)))
::  a lick spit to the harness with this action
++  spits-act
  |=  [caz=(list card) act=@t]
  ^-  ?
  %+  lien  caz
  |=  =card
  ?.  ?=([%pass * %arvo %l %spit *] card)  |
  =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
  =/  env  (de-env:lib +>+>+>+.n)
  ?~  env  |
  ?.  ?=([%o *] body.u.env)  |
  =(`[%s act] (~(get by p.body.u.env) 'action'))
++  test-schedule-mark-default-sample-validates
  =/  vale  noun:~(grab schedule-mark *schedule-do:sur)
  ;:  weld
    (expect-eq:test !>(*schedule-do:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  adding one stores it with its next run and arms the timer for it
++  test-schedule-add-computes-next-and-arms
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  caz=(list card)  bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase         bind:m  get-save
  =/  sc  (only-sched sav)
  ;<  ~  bind:m  (ex-equal !>(~2026.10.17..13.00.00) !>(next.sc))
  ;<  ~  bind:m  (ex-equal !>(&) !>(enabled.sc))
  ;<  ~  bind:m  (ex-equal !>(`(unit [@da sid:sur @t])`~) !>(last.sc))
  (ex-equal !>(&) !>((waits-sched caz ~2026.10.17..13.00.00)))
::  only our own client keeps schedules
++  test-schedule-from-a-stranger-fails
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((sched-state %up)))
  (ex-fail ((do-as ~nec) (do-poke %reins-schedule !>((add-daily-9 ~zod)))))
::  at its time it starts a fresh session here and sends the prompt, then
::  waits for the next day's run
++  test-schedule-wake-fires-and-moves-on
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  ~                bind:m  (at ~2026.10.17..13.00.00)
  ;<  caz=(list card)  bind:m  (do-arvo /schedule [%behn %wake ~])
  ;<  sav=vase         bind:m  get-save
  =/  sc  (only-sched sav)
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act caz 'start')))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act caz 'send')))
  ;<  ~  bind:m  (ex-equal !>(~2026.10.18..13.00.00) !>(next.sc))
  ?>  ?=(^ last.sc)
  ;<  ~  bind:m  (ex-equal !>('started') !>(result.u.last.sc))
  ;<  ~  bind:m  (ex-equal !>(~2026.10.17..13.00.00) !>(at.u.last.sc))
  ::  the session it started is hosted here, and the timer waits for tomorrow
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by hosted:(saved sav)) sid.u.last.sc)))
  (ex-equal !>(&) !>((waits-sched caz ~2026.10.18..13.00.00)))
::  a wake for a remote host pokes it, as a client's start would
++  test-schedule-wake-remote-host-pokes-it
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~nec)))
  ;<  ~                bind:m  (at ~2026.10.17..13.00.00)
  ;<  caz=(list card)  bind:m  (do-arvo /schedule [%behn %wake ~])
  ;<  sav=vase         bind:m  get-save
  =/  sc  (only-sched sav)
  ?>  ?=(^ last.sc)
  ;<  ~  bind:m  (ex-equal !>('started') !>(result.u.last.sc))
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      |=  c=card
      ?.  ?=([%pass * %agent [@ %reins] %poke %reins-command * *] c)  |
      =/  n  ;;([%pass * %agent [who=@p %reins] %poke %reins-command typ=* val=*] c)
      &(=(~nec who.n) ?=([%start-session *] val.n))
::  a disabled schedule never fires, and with none enabled no timer waits
++  test-schedule-disabled-does-not-fire
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase         bind:m  get-save
  =/  id  id:(only-sched sav)
  ;<  c1=(list card)   bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%toggle id |]))
  ;<  ~                bind:m  (ex-equal !>(|) !>((any-wait-sched c1)))
  ;<  ~                bind:m  (at ~2026.10.17..13.00.00)
  ;<  caz=(list card)   bind:m  (do-arvo /schedule [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act caz 'start')))
  (ex-equal !>(|) !>((any-wait-sched caz)))
::  with our harness down a due fire is skipped and said so; the schedule
::  moves on and the timer still waits (the loop survives)
++  test-schedule-harness-down-skips-and-survives
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %down)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  ~                bind:m  (at ~2026.10.17..13.00.00)
  ;<  caz=(list card)  bind:m  (do-arvo /schedule [%behn %wake ~])
  ;<  sav=vase         bind:m  get-save
  =/  sc  (only-sched sav)
  ?>  ?=(^ last.sc)
  ;<  ~  bind:m  (ex-equal !>('skipped: the harness is down') !>(result.u.last.sc))
  ;<  ~  bind:m  (ex-equal !>(~2026.10.18..13.00.00) !>(next.sc))
  (ex-equal !>(&) !>((waits-sched caz ~2026.10.18..13.00.00)))
::  run now fires at once and leaves the next run where it was
++  test-schedule-run-now
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase         bind:m  get-save
  =/  id  id:(only-sched sav)
  ;<  caz=(list card)  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%run-now id]))
  ;<  sav2=vase        bind:m  get-save
  =/  sc  (only-sched sav2)
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act caz 'start')))
  ;<  ~  bind:m  (ex-equal !>(~2026.10.17..13.00.00) !>(next.sc))
  ?>  ?=(^ last.sc)
  (ex-equal !>('started') !>(result.u.last.sc))
::  turned back on days later, it waits for its next time from then: it
::  does not fire at once for the runs it missed
++  test-schedule-toggle-on-waits-from-now
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase         bind:m  get-save
  =/  id  id:(only-sched sav)
  ;<  *                bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%toggle id |]))
  ;<  ~                bind:m  (at ~2026.10.20..14.00.00)
  ;<  caz=(list card)  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%toggle id &]))
  ;<  sav2=vase        bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(~2026.10.21..13.00.00) !>(next:(only-sched sav2)))
  (ex-equal !>(&) !>((waits-sched caz ~2026.10.21..13.00.00)))
::  removing the last one rests its timer and arms none
++  test-schedule-remove-rests-the-timer
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase         bind:m  get-save
  =/  id  id:(only-sched sav)
  ;<  caz=(list card)  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%remove id]))
  ;<  sav2=vase        bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by schedules:(saved sav2))))
  ;<  ~  bind:m
    (ex-equal !>(&) !>((lien caz |=(c=card =(c [%pass /schedule %arvo %b %rest ~2026.10.17..13.00.00])))))
  (ex-equal !>(|) !>((any-wait-sched caz)))
::  /x/schedules lists them for the client
++  test-schedules-scry
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~  bind:m  at-ten
  ;<  *  bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/schedules)
  ?>  ?=([~ ~ *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%a *] j)
  (ex-equal !>(1) !>((lent p.j)))
::  run outcomes (protocol 18)
::
::  the one schedule's book
++  only-book
  |=  sav=vase
  ^-  sched-book:sur
  =/  st  (saved sav)
  ?>  =(1 ~(wyt by books.st))
  (snag 0 ~(val by books.st))
::  a schedule added at ten, then fired now (run now); its run's sid
++  fire-one
  =/  m  (mare ,[id=@uv s=sid:sur])
  ^-  form:m
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~         bind:m  at-ten
  ;<  *         bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase  bind:m  get-save
  =/  id  id:(only-sched sav)
  ;<  *         bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%run-now id]))
  ;<  sav2=vase  bind:m  get-save
  =/  sc  (only-sched sav2)
  ?>  ?=(^ last.sc)
  (pure:m [id sid.u.last.sc])
::  a run's turn: working, a line of text, idle
++  run-turn
  |=  [s=sid:sur t=@t]
  =/  m  (mare ,~)
  ^-  form:m
  ;<  *  bind:m  (soak (output-env s '{"turn":"working"}'))
  ;<  *  bind:m  (soak (output-env s (en:json:html (pairs:enjs:format ~[['text' s+t]]))))
  ;<  *  bind:m  (soak (output-env s '{"turn":"idle"}'))
  (pure:m ~)
::  a new schedule asks for quiet runs, and its prompt says how
++  test-schedule-add-is-quiet-and-says-so
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase         bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>(quiet:(only-book sav)))
  =/  id  id:(only-sched sav)
  ;<  caz=(list card)  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%run-now id]))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  =card
        ?.  ?=([%pass * %arvo %l %spit *] card)  |
        =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
        ?=(^ (find "reply with exactly [SILENT]" (trip +>+>+>+.n)))
  ::  and turned off, it is not
  ;<  *         bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%quiet id |]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(|) !>(quiet:(only-book sav2)))
::  the prompt's idle before its turn begins is not the run's end
++  test-a-run-ends-only-after-it-worked
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  [id=@uv s=sid:sur]  bind:m  fire-one
  ;<  *  bind:m  (soak (output-env s '{"turn":"idle"}'))
  ;<  sav=vase  bind:m  get-save
  =/  bk  (only-book sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent runs.bk)))
  (ex-equal !>(&) !>(?=(^ live.bk)))
::  a run that says only the marker is quiet: nothing needs you, and its
::  session is ended, then cleared once it has
++  test-a-silent-run-is-quiet-and-cleared
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  [id=@uv s=sid:sur]  bind:m  fire-one
  ;<  *  bind:m  (soak (output-env s '{"turn":"working"}'))
  ;<  *  bind:m  (soak (output-env s (en:json:html (pairs:enjs:format ~[['text' s+'`[SILENT]`']]))))
  ;<  caz=(list card)  bind:m  (soak (output-env s '{"turn":"idle"}'))
  ;<  sav=vase  bind:m  get-save
  =/  bk  (only-book sav)
  ;<  ~  bind:m  (ex-equal !>(`(list run-outcome:sur)`~[%quiet]) !>((turn runs.bk |=(r=sched-run:sur outcome.r))))
  ;<  ~  bind:m  (ex-equal !>(`(unit [sid:sur @da ?])`~) !>(live.bk))
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has in ending.bk) s)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act caz 'kill')))
  ;<  ~  bind:m  (ex-equal !>(`(unit [@da sid:sur @t])``[~2026.10.16..14.00.00 s 'quiet']) !>(last:(only-sched sav)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by (session-row res s)) 'needsAttention')))
  ::  it ends: a moment later it is cleared
  ;<  c2=(list card)  bind:m  (soak (status-env s 'done' ''))
  =/  =wire  /sched-clear/(scot %p controller.s)/(scot %uv key.s)
  ;<  ~  bind:m
    (ex-equal !>(&) !>((lien c2 |=(c=card ?=([%pass * %arvo %b %wait *] c)))))
  ;<  *  bind:m  (do-arvo wire [%behn %wake ~])
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by hosted:(saved sav2)) s)))
  (ex-equal !>(`(set sid:sur)`~) !>(ending:(only-book sav2)))
::  a run with something to say is reported. a report is news, not a
::  request: its session is not flagged as needing you (the app shows
::  it unread)
++  test-a-reporting-run-does-not-need-you
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  [id=@uv s=sid:sur]  bind:m  fire-one
  ;<  ~  bind:m  (run-turn s 'Three new posts.')
  ;<  sav=vase  bind:m  get-save
  =/  bk  (only-book sav)
  ?>  ?=(^ runs.bk)
  ;<  ~  bind:m  (ex-equal !>(`run-outcome:sur`%reported) !>(outcome.i.runs.bk))
  ;<  ~  bind:m  (ex-equal !>('Three new posts.') !>(text.i.runs.bk))
  ;<  ~  bind:m  (ex-equal !>(`(set sid:sur)`~) !>(flags.bk))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  (ex-equal !>(`(unit json)``~) !>((~(get by (session-row res s)) 'needsAttention')))
::  a schedule that is not quiet reports even the marker
++  test-a-loud-schedule-reports-the-marker
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~         bind:m  at-ten
  ;<  *         bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase  bind:m  get-save
  =/  id  id:(only-sched sav)
  ;<  *         bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%quiet id |]))
  ;<  *         bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%run-now id]))
  ;<  sav2=vase  bind:m  get-save
  =/  sc  (only-sched sav2)
  ?>  ?=(^ last.sc)
  ;<  ~  bind:m  (run-turn sid.u.last.sc '[SILENT]')
  ;<  sav3=vase  bind:m  get-save
  =/  bk  (only-book sav3)
  ?>  ?=(^ runs.bk)
  (ex-equal !>(`run-outcome:sur`%reported) !>(outcome.i.runs.bk))
::  a fire while the last run still goes is skipped, never run beside it
++  test-a-fire-during-a-run-is-skipped
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  [id=@uv s=sid:sur]  bind:m  fire-one
  ;<  caz=(list card)  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%run-now id]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act caz 'start')))
  ;<  sav=vase  bind:m  get-save
  =/  bk  (only-book sav)
  ?>  ?=(^ runs.bk)
  ;<  ~  bind:m  (ex-equal !>(`run-outcome:sur`%skipped) !>(outcome.i.runs.bk))
  ;<  ~  bind:m  (ex-equal !>(`(unit [sid:sur @da ?])``[s ~2026.10.16..14.00.00 |]) !>(live.bk))
  =/  sc  (only-sched sav)
  ?>  ?=(^ last.sc)
  (ex-equal !>('skipped: the last run is still going') !>(result.u.last.sc))
::  failures are counted; the third in a row flags its session, and a
::  report ends the streak
++  test-failures-in-a-row-flag-the-third
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  [id=@uv s1=sid:sur]  bind:m  fire-one
  ;<  *  bind:m  (soak (status-env s1 'failed' 'exit 1'))
  ;<  s2=sid:sur  bind:m  (fire-again id)
  ;<  *  bind:m  (soak (status-env s2 'failed' 'exit 1'))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(2) !>(streak:(only-book sav)))
  ;<  ~  bind:m  (ex-equal !>(`(set sid:sur)`~) !>(flags:(only-book sav)))
  ;<  s3=sid:sur  bind:m  (fire-again id)
  ;<  *  bind:m  (soak (status-env s3 'killed' ''))
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(3) !>(streak:(only-book sav2)))
  ;<  ~  bind:m  (ex-equal !>(`(set sid:sur)`(sy ~[s3])) !>(flags:(only-book sav2)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  ;<  ~  bind:m
    %+  ex-equal  !>(`(unit json)``(pairs:enjs:format ~[['reason' s+'routine failing: feeds']]))
    !>((~(get by (session-row res s3)) 'needsAttention'))
  ;<  s4=sid:sur  bind:m  (fire-again id)
  ;<  ~  bind:m  (run-turn s4 'all good')
  ;<  sav3=vase  bind:m  get-save
  (ex-equal !>(0) !>(streak:(only-book sav3)))
::  run the schedule now again, a moment later; the new run's sid
++  fire-again
  |=  id=@uv
  =/  m  (mare ,sid:sur)
  ^-  form:m
  ;<  sav=vase  bind:m  get-save
  =/  now=@da  (add ~s10 at:(need last:(only-sched sav)))
  ;<  ~         bind:m  (at now)
  ;<  *         bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%run-now id]))
  ;<  sav2=vase  bind:m  get-save
  =/  sc  (only-sched sav2)
  ?>  ?=(^ last.sc)
  (pure:m sid.u.last.sc)
::  a run keeps 20 runs at most, newest first
++  test-a-schedule-keeps-twenty-runs
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  [id=@uv s=sid:sur]  bind:m  fire-one
  =/  n  0
  |-
  ?:  (lth n 21)
    ;<  *  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%run-now id]))
    $(n +(n))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(20) !>((lent runs:(only-book sav))))
::  removing a schedule drops its book
++  test-schedule-remove-drops-its-book
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  [id=@uv s=sid:sur]  bind:m  fire-one
  ;<  *  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%remove id]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(0) !>(~(wyt by books:(saved sav))))
::  feature requests (protocol 14)
::
++  req-run  `request-run:sur`[~zod %claude-code '/w/p' '{"project":"p"}']
++  req-state
  |=  h=?(%up %down)
  ^-  state-now
  =/  st  *state-now
  st(harness h)
::  the requests, saved, as a list by text
++  req-by-text
  |=  [sav=vase t=@t]
  ^-  request:sur
  =/  hit  (skim ~(val by requests:(saved sav)) |=(r=request:sur =(t text.r)))
  ?>  ?=([* ~] hit)
  i.hit
++  add-req
  |=  [app=@t text=@t]
  (do-poke %reins-request !>(`request-do:sur`[%add app text]))
++  start-req
  |=  id=@uv
  (do-poke %reins-request !>(`request-do:sur`[%start id req-run]))
++  test-request-mark-default-sample-validates
  =/  vale  noun:~(grab request-mark *request-do:sur)
  ;:  weld
    (expect-eq:test !>(*request-do:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  written via legacy %reins-request %add, it lands on the unified board
::  as a Parked draft (source=%request, never auto-starts), and /x/requests
::  always returns [] for backward compatibility
++  test-request-add-is-held
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((req-state %up)))
  ;<  caz=(list card)  bind:m  (add-req 'p' 'add dark mode')
  ;<  sav=vase         bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act caz 'start')))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by requests.st)))
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by tasks.st)))
  =/  tid  id:(head ~(val by tasks.st))
  =/  t    (~(got by tasks.st) tid)
  =/  tm   (~(got by task-meta.st) tid)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status.t))
  ;<  ~  bind:m  (ex-equal !>(`task-source:sur`%request) !>(source.tm))
  ;<  ~  bind:m  (ex-equal !>(&) !>(draft.tm))
  ;<  ~  bind:m  (ex-equal !>(|) !>(ready.tm))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/requests)
  ?>  ?=([~ ~ *] res)
  =/  j  !<(json q.u.u.res)
  (ex-equal !>(`json`[%a ~]) !>(j))
::  only our own client may poke %reins-request, and retired arms fail cleanly
++  test-request-from-a-stranger-fails
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((req-state %up)))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (add-req 'p' 'x')))
  (ex-fail (do-poke %reins-request !>(`request-do:sur`[%unqueue `@uv`0v1])))
::  review fixes (v0.2.53)
::
::  is a card the /inv/~nec watch of ~nec's /inventory?
++  watches-inv-nec
  |=  c=card
  ^-  ?
  ?.  ?=([%pass * %agent [@ %reins] %watch [%inventory ~]] c)  |
  &(=([%inv '~nec' ~] p.c) =(~nec ship.q.c))
::  a device we watch, ~nec
++  state-with-device
  ^-  state-2-replica
  =/  st  (state-with %up)
  st(devices (malt ~[[~nec [& %up]]]))
::  a kicked /inventory feed marks the device unknown and is watched
::  again after a pause, as /report, /health and /version are
++  test-inventory-kick-rewatches-after-a-pause
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(state-with-device))
  ;<  caz=(list card)  bind:m  (do-agent /inv/~nec [~nec %reins] %kick ~)
  ;<  ~  bind:m  (ex-equal !>(|) !>((lien caz watches-inv-nec)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  (lien caz |=(c=card &(?=([%pass * %arvo %b %wait *] c) =(/inv-retry/~nec p.c))))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m
    (ex-equal !>(`(unit device:sur)``[| %unknown]) !>((~(get by devices:(saved sav)) ~nec)))
  ;<  caz2=(list card)  bind:m  (do-arvo /inv-retry/~nec [%behn %wake ~])
  (ex-equal !>(&) !>((lien caz2 watches-inv-nec)))
::  a kicked /tasks feed is watched again after a pause, and only while
::  that ship is still our task host
++  test-tasks-kick-rewatches-after-a-pause
  =/  watches-tasks
    |=  c=card
    ^-  ?
    &(?=([%pass * %agent [@ %reins] %watch [%tasks ~]] c) =(/tasks/~nec p.c))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  caz=(list card)  bind:m  (do-agent /tasks/~nec [~nec %reins] %kick ~)
  ;<  ~  bind:m  (ex-equal !>(|) !>((lien caz watches-tasks)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  (lien caz |=(c=card &(?=([%pass * %arvo %b %wait *] c) =(/tasks-retry/~nec p.c))))
  ;<  caz2=(list card)  bind:m  (do-arvo /tasks-retry/~nec [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz2 watches-tasks)))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~bus]))
  ;<  caz3=(list card)  bind:m  (do-arvo /tasks-retry/~nec [%behn %wake ~])
  (ex-equal !>(|) !>((lien caz3 watches-tasks)))
::  a reload re-watches a device's missing /inventory too
++  test-load-rewatches-missing-inventory
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>(state-with-device))
  (ex-equal !>(&) !>((lien caz watches-inv-nec)))
::  finishing or deleting a task whose local session is gone, or whose
::  harness is down, does not crash on ending it: the change still lands
++  test-task-change-with-an-unendable-session
  =/  gone  (state-with %up)
  =/  gone  gone(tasks (~(put by tasks.gone) `@uv`0v1 bound-task))
  =/  down  (state-with-hosted %running ~zod)
  =/  down  down(harness %down)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(gone))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status `@uv`0v1 %done]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((saved-status sav)) !>(%done))
  ;<  *  bind:m  (do-load reins-agent `!>(gone))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%delete `@uv`0v1]))
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by tasks:(saved sav2)) `@uv`0v1)))
  ;<  *  bind:m  (do-load reins-agent `!>(down))
  ;<  caz=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%delete `@uv`0v1]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-kill caz)))
  ;<  sav3=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by tasks:(saved sav3)) `@uv`0v1)))
::  with the harness up and the session there, deleting still ends it
++  test-task-delete-ends-a-live-local-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%delete `@uv`0v1]))
  (ex-equal !>(&) !>((spits-kill caz)))
::  forgetting a session drops its spend too
++  test-forget-drops-spend
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"sessionSpend":{"usd":250000,"tokens":6200}}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'done' '')])
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by spend:(saved sav)) s-sid)))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-sid]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by spend:(saved sav2)) s-sid)))
::  a login changes the machine's accounts: only its owner may send one
++  test-login-only-from-the-owner
  =/  login=command:sur  [%login 'work' 'sk-ant-oat-xyz']
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-command !>(login)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((lien caz |=(c=card ?=([%pass * %arvo %l %spit *] c)))))
  ;<  *  bind:m  (do-load reins-agent `!>(two-allowed))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-command !>(login))))
  ;<  caz2=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~zod login]))
  (ex-equal !>(&) !>((lien caz2 |=(c=card ?=([%pass * %arvo %l %spit *] c)))))
::  the mirror in state-with-mirror, as saved
++  mirror-status
  |=  sav=vase
  ^-  sess-status:sur
  status:(~(got by mirrored:(saved sav)) s-sid)
::  a mirror a timeout failed is back when its host's facts come after
::  all
++  test-unreachable-mirror-revived-by-a-late-fact
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-mirror %starting)))
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(put by wex.b) [/sess/~zod/0v2 ~zod %reins] [& /session/~zod/0v2]))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 0 %status %running '']))
  ;<  *  bind:m  (do-arvo /timeout/(scot %uv req-key) [%behn %wake ~])
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%unreachable) !>((mirror-status sav)))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 1 %output '{"text":"hi"}']))
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%running) !>((mirror-status sav2)))
  ::  and one with no status of its own yet runs on its first fact
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-mirror %unreachable)))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 0 %output '{"text":"hi"}']))
  ;<  sav3=vase  bind:m  get-save
  (ex-equal !>(`sess-status:sur`%running) !>((mirror-status sav3)))
::  a done session's mirror that went unreachable is done again on a
::  fact, never running
++  test-unreachable-done-mirror-is-not-revived
  =/  st  (state-with-mirror %unreachable)
  =/  ses  (~(got by mirrored.st) s-sid)
  =/  ses
    %_  ses
      log  ~[[1 %status %unreachable 'host unreachable (timeout)'] [0 %status %done '']]
      next-seq  2
    ==
  =.  mirrored.st  (~(put by mirrored.st) s-sid ses)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 1 %output '{"text":"bye"}']))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%done) !>((mirror-status sav)))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 2 %status %running '']))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(`sess-status:sur`%done) !>((mirror-status sav2)))
::  a reload does not watch an unreachable mirror's feed it still holds
++  test-reload-skips-a-held-mirror-feed
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(put by wex.b) [/sess/~zod/0v2 ~zod %reins] [& /session/~zod/0v2]))
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>((state-with-mirror %unreachable)))
  %+  ex-equal  !>(|)
  !>  (lien caz |=(c=card ?=([%pass [%sess *] %agent * %watch *] c)))
::  a long session keeps only its newest 5.000 entries, trimmed when its
::  seq is a multiple of 500 and growing past them in between, and a
::  watch from an older seq gets what is left
++  test-long-log-keeps-its-newest-5000
  =/  st  (state-with-hosted %running ~zod)
  =/  ses  (~(got by hosted.st) s-sid)
  =/  log=(list [@ud event:sur])
    (turn (gulf 1 5.000) |=(n=@ud [(sub 5.000 n) [%output '{"text":"x"}']]))
  =.  hosted.st  (~(put by hosted.st) s-sid ses(log log, next-seq 5.000))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"y"}')])
  ;<  sav=vase  bind:m  get-save
  =/  h  (~(got by hosted:(saved sav)) s-sid)
  ;<  ~  bind:m  (ex-equal !>(5.000) !>((lent log.h)))
  ;<  ~  bind:m  (ex-equal !>(5.000) !>(-:(snag 0 log.h)))
  ;<  ~  bind:m  (ex-equal !>(1) !>(-:(rear log.h)))
  ;<  caz=(list card)  bind:m  (do-watch /session/~zod/0v2/0)
  ;<  ~  bind:m  (ex-equal !>(5.000) !>((lent caz)))
  ::  seq 5.001 is not a multiple of 500: nothing is trimmed
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"z"}')])
  ;<  sav2=vase  bind:m  get-save
  =/  h2  (~(got by hosted:(saved sav2)) s-sid)
  ;<  ~  bind:m  (ex-equal !>(5.001) !>((lent log.h2)))
  (ex-equal !>(1) !>(-:(rear log.h2)))
::  our own entry (an unreachable) takes a seq the host never had: the
::  host's next event is still kept, after it, and a watch again asks
::  the host from its own next seq
++  test-host-event-after-our-own-entry-is-kept
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-mirror %starting)))
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(put by wex.b) [/sess/~zod/0v2 ~zod %reins] [& /session/~zod/0v2]))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 0 %status %running '']))
  ;<  *  bind:m  (do-arvo /timeout/(scot %uv req-key) [%behn %wake ~])
  ;<  caz=(list card)  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 1 %output '{"text":"hi"}']))
  ;<  sav=vase  bind:m  get-save
  =/  mi  (~(got by mirrored:(saved sav)) s-sid)
  ::  the fact revived it, so our own feed restored came first
  ;<  ~  bind:m  (ex-equal !>(4) !>(next-seq.mi))
  ;<  ~  bind:m
    (ex-equal !>(`[@ud event:sur]`[3 %output '{"text":"hi"}']) !>((snag 0 log.mi)))
  ::  our clients get it at our seq, after the entries they saw
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%give %fact * %reins-update *] c)  |
        =(3 seq:!<(update:sur q.cage.p.c))
  ;<  *  bind:m  (do-agent /sess/~zod/0v2 [~zod %reins] %kick ~)
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(del by wex.b) [/sess/~zod/0v2 ~zod %reins]))
  ;<  caz2=(list card)  bind:m  (do-arvo /sess-retry/~zod/0v2 [%behn %wake ~])
  %+  ex-equal  !>(&)
  !>  %+  lien  caz2
      |=  c=card
      =(c [%pass /sess/~zod/0v2 %agent [~zod %reins] %watch /session/~zod/0v2/2])
::  the updates a list of cards facts, in order
++  facted-updates
  |=  caz=(list card)
  ^-  (list update:sur)
  %+  murn  caz
  |=  c=card
  ?.  ?=([%give %fact * %reins-update *] c)  ~
  `!<(update:sur q.cage.p.c)
::  a fact that revives an unreachable mirror tells our clients so: our
::  own feed restored entry, at the status it had, before the host's
::  event, which lands one seq further on
++  test-revived-mirror-facts-its-feed-restored
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-mirror %starting)))
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(put by wex.b) [/sess/~zod/0v2 ~zod %reins] [& /session/~zod/0v2]))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 0 %status %running '']))
  ;<  *  bind:m  (do-arvo /timeout/(scot %uv req-key) [%behn %wake ~])
  ;<  caz=(list card)  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 1 %output '{"text":"hi"}']))
  ;<  ~  bind:m
    %+  ex-equal
      !>  ^-  (list update:sur)
          :~  [s-sid 2 %status %running 'feed restored']
              [s-sid 3 %output '{"text":"hi"}']
          ==
    !>((facted-updates caz))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%running) !>((mirror-status sav)))
  (ex-equal !>(2) !>((~(got by skew:(saved sav)) s-sid)))
::  so does a replayed fact, though the host's event is not kept again
++  test-replay-revives-with-feed-restored
  =/  st  (state-with-mirror %unreachable)
  =/  ses  (~(got by mirrored.st) s-sid)
  =/  ses
    %_  ses
      log  ~[[1 %status %unreachable 'host unreachable (timeout)'] [0 %status %running '']]
      next-seq  2
    ==
  =.  mirrored.st  (~(put by mirrored.st) s-sid ses)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  caz=(list card)  bind:m
    (do-agent /sess/~zod/0v2 [~zod %reins] %fact %reins-update !>(`update:sur`[s-sid 0 %status %running '']))
  ;<  ~  bind:m
    %+  ex-equal
      !>(`(list update:sur)`~[[s-sid 2 %status %running 'feed restored']])
    !>((facted-updates caz))
  ;<  sav=vase  bind:m  get-save
  =/  mi  (~(got by mirrored:(saved sav)) s-sid)
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%running) !>(status.mi))
  (ex-equal !>(3) !>(next-seq.mi))
::  the command a card pokes on a wire to ~nec, if it does
++  poked-nec
  |=  [caz=(list card) =wire]
  ^-  (unit command:sur)
  =/  f
    %+  murn  caz
    |=  c=card
    ?.  ?=([%pass * %agent [%~nec %reins] %poke %reins-command *] c)  ~
    ?.  =(wire p.c)  ~
    =/  cg=cage  +>+>+.c
    `!<(command:sur q.cg)
  ?~(f ~ `i.f)
::  forgetting a live remote session ends it on its host first: the
::  host refuses to forget one still running, so its refusal is asked
::  again after a pause, until the end has landed
++  test-forget-a-live-remote-mirror-ends-it-first
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %status %running '']))
  ;<  *  bind:m  (set-src ~zod)     ::  the fact left src at ~nec
  ;<  caz=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %forget-session r]))
  ;<  ~  bind:m
    (ex-equal !>(`(unit command:sur)``[%end-session r]) !>((poked-nec caz /forget-end)))
  ;<  ~  bind:m
    %+  ex-equal  !>(`(unit command:sur)``[%forget-session r])
    !>((poked-nec caz /forget/~nec/~zod/0v9/0))
  ::  the host still runs it: ask again in a while
  ;<  caz2=(list card)  bind:m
    (do-agent /forget/~nec/~zod/0v9/0 [~nec %reins] %poke-ack `[leaf+"%session-live"]~)
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz2
        |=  c=card
        ?.  ?=([%pass * %arvo %b %wait *] c)  |
        =(/forget-retry/~nec/~zod/0v9/0 p.c)
  ;<  caz3=(list card)  bind:m  (do-arvo /forget-retry/~nec/~zod/0v9/0 [%behn %wake ~])
  ;<  ~  bind:m
    %+  ex-equal  !>(`(unit command:sur)``[%forget-session r])
    !>((poked-nec caz3 /forget/~nec/~zod/0v9/1))
  ::  any other refusal, or the last ask, is not asked again
  ;<  caz4=(list card)  bind:m
    (do-agent /forget/~nec/~zod/0v9/1 [~nec %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~  bind:m  (ex-equal !>(`(list card)`~) !>(caz4))
  ;<  caz5=(list card)  bind:m
    (do-agent /forget/~nec/~zod/0v9/11 [~nec %reins] %poke-ack `[leaf+"%session-live"]~)
  (ex-equal !>(`(list card)`~) !>(caz5))
::  a finished one needs no end: the host lets it go at once
++  test-forget-a-finished-remote-mirror-sends-no-end
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %status %done '']))
  ;<  *  bind:m  (set-src ~zod)
  ;<  caz=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %forget-session r]))
  (ex-equal !>(`(unit command:sur)`~) !>((poked-nec caz /forget-end)))
::  state-14 -> state-15: a mirror's skew is the count of our own entries
::  after its newest host event (earlier ones took a seq whose host
::  event was dropped, so shift nothing), and the rewatch asks from it
++  test-load-14-seeds-skew-from-trailing-own-entries
  =/  st14=state-14-replica  *state-14-replica
  =/  ses=session:sur
    :*  s-sid  ~zod  ~.echo  '/tmp'  %unreachable  `@da`~2024.1.1  ~
        :~  [4 %status %unreachable 'host unreachable (timeout)']
            [3 %status %running 'feed restored']
            [2 %output '{"text":"hi"}']
            [1 %status %unreachable 'host refused subscription']
            [0 %status %running '']
        ==
        5
    ==
  =/  r=sid:sur  [~zod `@uv`0v9]
  =/  ses2=session:sur
    ses(sid r, status %running, log ~[[1 %output '{}'] [0 %status %running 'feed']], next-seq 2)
  =.  mirrored.st14  (~(gas by *(map sid:sur session:sur)) ~[[s-sid ses] [r ses2]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-load reins-agent `!>(st14))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m
    %+  ex-equal  !>((~(gas by *(map sid:sur @ud)) ~[[s-sid 2]]))
    !>(skew:(saved sav))
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      |=  c=card
      =(c [%pass /sess/~zod/0v2 %agent [~zod %reins] %watch /session/~zod/0v2/3])
::  a login another machine refuses is a failed result for its account
::  there, as the Accounts screen reads /x/logins
++  test-refused-remote-login-is-a-failed-result
  =/  login=command:sur  [%login 'work' 'sk-ant-oat-xyz']
  =/  w=wire  /login/~nec/(scot %t 'work')
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~nec login]))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%pass * %agent [%~nec %reins] %poke *] c)  |
        =(w p.c)
  ;<  *  bind:m
    (do-agent w [~nec %reins] %poke-ack `~[leaf+"/app/reins" leaf+"%owner-only"])
  ;<  b=bowl:gall  bind:m  get-bowl
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/logins)
  ;<  ~  bind:m
    %+  ex-equal
      !>  %-  en-logins:lib
          %-  my
          :~  :-  ~nec
              %-  my
              :~  ['work' ['work' | 'refused: only the machine\'s owner may log in' now.b]]
          ==  ==
    !>(!<(json q:(need (need res))))
  ::  an ack is no result: the harness reports one
  ;<  caz2=(list card)  bind:m  (do-agent w [~nec %reins] %poke-ack ~)
  (ex-equal !>(`(list card)`~) !>(caz2))
::  frozen states: what older desks saved, as they saved it. every mold
::  here is a COPY of the sur and app types as they stood at that state,
::  never derived from today's sur, so a change to a sur type that an
::  older state stores breaks these loads (as it would break a real
::  ship's upgrade) instead of passing with the replicas above, which
::  move with the types. do not edit these to make a test pass: add a
::  migration instead.
+$  z-sid  [controller=ship key=@uv]
+$  z-agent-desc  [id=@ta typ=@t name=@t meta=@t]
+$  z-image  [mime=@t data=@t]
+$  z-status  ?(%starting %running %done %failed %killed %orphaned %unreachable)
+$  z-event
  $%  [%output content=@t]
      [%permission-request req-id=@t tool=@t input=@t]
      [%status status=z-status detail=@t]
  ==
+$  z-session
  $:  sid=z-sid
      host=ship
      agent-id=@ta
      cwd=@t
      status=z-status
      created=@da
      finished=(unit @da)
      log=(list [seq=@ud event=z-event])
      next-seq=@ud
  ==
+$  z-meta  [project=@t account=@t mode=@t opts=@t active=@da title=@t]
+$  z-device  [online=? harness=?(%up %down %unknown)]
+$  z-harness-ver  [version=@t sha=@t protocol=@ud]
+$  z-version-info  [protocol=@ud harness=(unit z-harness-ver)]
+$  z-machine
  $:  cores=@ud  load1=@ud  mem-total=@ud  mem-free=@ud
      disk-free=@ud  live=@ud  accounts=(list @t)
  ==
+$  z-project  [name=@t path=@t branch=@t dirty=? ahead=@ud behind=@ud last=@da]
+$  z-window  ?(%five-hour %seven-day %seven-day-opus %seven-day-sonnet)
+$  z-rate  ?(%allowed %allowed-warning %rejected)
+$  z-usage-window  [window=z-window util=@ud resets=@da status=z-rate]
+$  z-account-usage  [account=@t windows=(list z-usage-window) at=@da]
+$  z-spend  [today=@ud cap=@ud remaining=(unit @ud)]
+$  z-host-report
  $:  agents=(list z-agent-desc)
      machine=(unit z-machine)
      projects=(list z-project)
      usage=(map @t z-account-usage)
      spend=(unit z-spend)
      at=@da
  ==
+$  z-health
  $:  disk-free=@ud  load1=@ud  mem-free=@ud  mem-total=@ud
      pier=@ud  uptime=@ud  comet=@t  at=@da
  ==
+$  z-sample  [at=@da disk-free=@ud mem-free=@ud usage=(unit @ud)]
+$  z-assignee  [device=ship agent=@ta model=@t]
+$  z-task-status  ?(%open %done %cancelled)
+$  z-task
  $:  id=@uv
      project=@t
      item=@t
      assignee=z-assignee
      cwd=@t
      status=z-task-status
      created=@da
      creator=ship
      last-prompted=(unit @da)
      session=(unit z-sid)
  ==
+$  z-task-do
  $%  [%add project=@t item=@t assignee=z-assignee cwd=@t]
      [%set-status id=@uv status=z-task-status]
      [%delete id=@uv]
      [%prompt-now id=@uv]
      [%move task=z-task]
  ==
+$  z-task-move  [to=ship from=(unit ship) task=z-task why=(unit @t)]
+$  z-task-result  [sid=z-sid status=?(%done %failed %killed %cancelled) text=@t at=@da]
+$  z-queued  [id=@uv text=@t images=(list z-image) at=@da cid=@t]
+$  z-sess-spend  [usd=@ud tokens=@ud]
+$  z-cadence
  $%  [%hourly minute=@ud]
      [%daily hour=@ud minute=@ud]
      [%every hours=@ud]
      [%weekly day=@ud hour=@ud minute=@ud]
  ==
+$  z-tz  [east=? mins=@ud]
+$  z-sched-target  [host=ship agent=@ta cwd=@t opts=@t prompt=@t]
+$  z-schedule
  $:  id=@uv
      name=@t
      enabled=?
      target=z-sched-target
      cadence=z-cadence
      tz=z-tz
      next=@da
      last=(unit [at=@da sid=z-sid result=@t])
  ==
+$  z-request-run  [host=ship agent=@ta cwd=@t opts=@t]
+$  z-request
  $:  id=@uv
      app=@t
      text=@t
      status=?(%held %queued %running %done %stopped)
      created=@da
      queued=(unit @da)
      run=(unit z-request-run)
      sid=(unit z-sid)
      note=@t
  ==
+$  z-pending  (map @uv [ship=ship sid=(unit z-sid) deadline=@da])
+$  z-turn  [mark=?(%working %idle %unknown) at=@da]
+$  z-state-0
  $:  %0
      allow=(set ship)
      harness=?(%up %down)
      inventory=(list z-agent-desc)
      hosted=(map z-sid z-session)
      devices=(map ship z-device)
      mirrored=(map z-sid z-session)
      pending=z-pending
  ==
+$  z-state-1
  $:  %1
      allow=(set ship)
      harness=?(%up %down)
      inventory=(list z-agent-desc)
      hosted=(map z-sid z-session)
      devices=(map ship z-device)
      mirrored=(map z-sid z-session)
      pending=z-pending
      task-host=(unit ship)
      tick=(unit @dr)
      tasks=(map @uv z-task)
  ==
+$  z-state-13
  $:  %13
      schedules=(map @uv z-schedule)
      sched-timer=(unit @da)
      spend=(map z-sid z-sess-spend)
      history=(map ship (list z-sample))
      results=(map @uv z-task-result)
      queues=(map z-sid (list z-queued))
      delivering=(map z-sid [queued=z-queued acked=? worked=? lost=?])
      injecting=(map z-sid (list z-queued))
      turns=(map z-sid z-turn)
      designated-by=(unit ship)
      moves=(map @uv z-task-move)
      task-notes=(list [at=@da id=(unit @uv) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list z-task-do)])
      versions=(map ship z-version-info)
      health=(map ship z-health)
      meta=(map z-sid z-meta)
      allow=(set ship)
      harness=?(%up %down)
      inventory=(list z-agent-desc)
      hosted=(map z-sid z-session)
      devices=(map ship z-device)
      mirrored=(map z-sid z-session)
      pending=z-pending
      task-host=(unit ship)
      tick=(unit @dr)
      tasks=(map @uv z-task)
      tick-timer=(unit @da)
      own=z-host-report
      reports=(map ship z-host-report)
  ==
+$  z-state-14  [%14 requests=(map @uv z-request) rest=z-tail-13]
+$  z-state-15  [%15 skew=(map z-sid @ud) requests=(map @uv z-request) rest=z-tail-13]
+$  z-state-16
  $:  %16
      stamps=(map z-sid (map @ud @da))
      skew=(map z-sid @ud)
      requests=(map @uv z-request)
      rest=z-tail-13
  ==
+$  z-state-18
  $:  %18
      dev-states=(map ship ?(%active %paused %draining))
      labels=(map z-sid @t)
      titled=(set z-sid)
      stamps=(map z-sid (map @ud @da))
      skew=(map z-sid @ud)
      requests=(map @uv z-request)
      rest=z-tail-13
  ==
::  state-13 less its tag: the tail every later state keeps as is
+$  z-tail-13
  $:  schedules=(map @uv z-schedule)
      sched-timer=(unit @da)
      spend=(map z-sid z-sess-spend)
      history=(map ship (list z-sample))
      results=(map @uv z-task-result)
      queues=(map z-sid (list z-queued))
      delivering=(map z-sid [queued=z-queued acked=? worked=? lost=?])
      injecting=(map z-sid (list z-queued))
      turns=(map z-sid z-turn)
      designated-by=(unit ship)
      moves=(map @uv z-task-move)
      task-notes=(list [at=@da id=(unit @uv) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list z-task-do)])
      versions=(map ship z-version-info)
      health=(map ship z-health)
      meta=(map z-sid z-meta)
      allow=(set ship)
      harness=?(%up %down)
      inventory=(list z-agent-desc)
      hosted=(map z-sid z-session)
      devices=(map ship z-device)
      mirrored=(map z-sid z-session)
      pending=z-pending
      task-host=(unit ship)
      tick=(unit @dr)
      tasks=(map @uv z-task)
      tick-timer=(unit @da)
      own=z-host-report
      reports=(map ship z-host-report)
  ==
::  the frozen fixture's sessions: two we host (one running with a task
::  bound, one a remote controller's, done), two we mirror (one running,
::  one unreachable whose trailing entry is our own, so skew 1)
++  z-h1  ^-  z-sid  [~zod `@uv`0v11]
++  z-h2  ^-  z-sid  [~nec `@uv`0v12]
++  z-m1  ^-  z-sid  [~zod `@uv`0v21]
++  z-m2  ^-  z-sid  [~zod `@uv`0v22]
++  z-hosted
  ^-  (map z-sid z-session)
  %-  my
  :~  :-  z-h1
      :*  z-h1  ~zod  ~.claude-code  '/home/u/proj'  %running  ~2026.10.1  ~
          :~  [3 %output '{"text":"working on it"}']
              [2 %permission-request 'r1' 'Bash' '{"command":"ls"}']
              [1 %output '{"user":"fix the bug","images":0}']
              [0 %status %running '']
          ==
          4
      ==
      :-  z-h2
      :*  z-h2  ~zod  ~.echo  '/tmp'  %done  ~2026.10.2  `~2026.10.3
          :~  [2 %status %done 'finished']
              [1 %output '{"text":"echo: hi"}']
              [0 %status %running '']
          ==
          3
      ==
  ==
++  z-mirrored
  ^-  (map z-sid z-session)
  %-  my
  :~  :-  z-m1
      :*  z-m1  ~nec  ~.claude-code  '/home/n/app'  %running  ~2026.10.4  ~
          :~  [2 %output '{"turn":"idle"}']
              [1 %output '{"text":"hello"}']
              [0 %status %running '']
          ==
          3
      ==
      :-  z-m2
      :*  z-m2  ~bus  ~.claude-code  '/srv/b'  %unreachable  ~2026.10.5  ~
          :~  [2 %status %unreachable 'host unreachable (timeout)']
              [1 %output '{"text":"x"}']
              [0 %status %running '']
          ==
          3
      ==
  ==
++  z-task-1
  ^-  z-task
  :*  `@uv`0v31  'proj'  'fix the bug'  [~zod ~.claude-code 'opus']  '/home/u/proj'
      %open  ~2026.9.30  ~zod  `~2026.10.1  `z-h1
  ==
++  z-task-2
  ^-  z-task
  :*  `@uv`0v32  'app'  'write docs'  [~nec ~.claude-code '']  '/home/n/app'
      %done  ~2026.9.29  ~nec  ~  ~
  ==
++  z-report
  ^-  z-host-report
  :*  ~[[~.claude-code 'claude-code' 'Claude Code' '{}']]
      `[8 279 16.000 8.000 100.000 1 ~['default']]
      ~[['proj' '/home/u/proj' 'master' | 1 0 ~2026.9.1]]
      %-  my
      :~  :-  'default'
          ['default' ~[[%five-hour 42 ~2026.10.6 %allowed] [%seven-day-opus 90 ~2026.10.9 %allowed-warning]] ~2026.10.5]
      ==
      `[120 1.000 `880]
      ~2026.10.5
  ==
++  z-tail
  ^-  z-tail-13
  :*  %-  my
      :~  :-  `@uv`0v41
          :*  `@uv`0v41  'nightly'  &
              [~zod ~.claude-code '/home/u/proj' '{"model":"opus"}' 'run the tests']
              [%daily 3 0]  [| 240]  ~2026.10.18
              `[~2026.10.17 [~zod `@uv`0v42] 'started']
      ==  ==
      `~2026.10.18
      (my ~[[z-h1 [1.234 5.000]]])
      (my ~[[~nec ~[[~2026.10.5 90.000 7.000 `42] [~2026.10.4..23.55.00 91.000 7.100 ~]]]])
      (my ~[[`@uv`0v32 [z-m1 %done 'all done' ~2026.10.4]]])
      (my ~[[z-h1 ~[[`@uv`0v51 'and the tests' ~ ~2026.10.1 'c1']]]])
      (my ~[[z-m1 [[`@uv`0v52 'next' ~[['image/png' 'aGk=']] ~2026.10.4 'c2'] & & |]]])
      ~
      (my ~[[z-h1 [%working ~2026.10.1]] [z-m1 [%idle ~2026.10.4]]])
      ~
      %-  my
      :~  :-  `@uv`0v33
          [~nec ~ [`@uv`0v33 'p' 'moving' [~bus ~.echo ''] '/' %open ~2026.9.1 ~zod ~ ~] `'refused']
      ==
      ~[[~2026.10.2 `0v33 'a task was not moved']]
      (my ~[[~nec ~[%be]]])
      ~
      (my ~[[~zod [14 `['0.2.53' 'abc1234' 14]]] [~nec [13 ~]]])
      (my ~[[~nec [100.000 150 7.000 16.000 2.000 3.600 'active' ~2026.10.5]]])
      %-  my
      :~  [z-h1 ['proj' 'default' 'auto' '{"model":"opus"}' ~2026.10.1 'fix the bug']]
          [z-m1 ['app' 'default' 'default' '{}' ~2026.10.4 'hello']]
      ==
      (sy ~[~nec ~bus])
      %up
      ~[[~.claude-code 'claude-code' 'Claude Code' '{}'] [~.echo 'echo' 'Echo Agent' '{}']]
      z-hosted
      (my ~[[~nec [& %up]] [~bus [| %unknown]]])
      z-mirrored
      (my ~[[`@uv`0v61 [~bus `z-m2 ~2026.10.5]]])
      `~zod
      `~m30
      (my ~[[`@uv`0v31 z-task-1] [`@uv`0v32 z-task-2]])
      `~2026.10.17..12.00.00
      z-report
      (my ~[[~nec z-report]])
  ==
++  z-requests
  ^-  (map @uv z-request)
  %-  my
  :~  [`@uv`0v71 [`@uv`0v71 'proj' 'dark mode' %held ~2026.10.1 ~ ~ ~ '']]
      :-  `@uv`0v72
      :*  `@uv`0v72  'proj'  'export csv'  %running  ~2026.10.2  `~2026.10.2
          `[~zod ~.claude-code '/home/u/proj' '{}']  `z-h1  ''
      ==
  ==
::  when the fixture's entries entered their logs: some of each kind
++  z-stamps
  ^-  (map z-sid (map @ud @da))
  %-  my
  :~  [z-h1 (my ~[[2 ~2026.10.1..10.00.00] [3 ~2026.10.1..10.00.05]])]
      [z-m2 (my ~[[2 ~2026.10.5..09.30.00]])]
  ==
::  a saved state-18: a machine draining, a label, a session renamed by hand
++  z-18
  ^-  z-state-18
  =/  t  z-tail
  =/  devs  (~(run by devices.t) |=(* `?(%active %paused %draining)`%active))
  =/  who=ship  -:(head ~(tap by devs))
  :*  %18
      (~(put by devs) who %draining)
      (my ~[[z-m2 'a label']])
      (sy ~[z-m1])
      z-stamps  (my ~[[z-m2 1]])  z-requests  t
  ==
++  z-16  ^-  z-state-16  [%16 z-stamps (my ~[[z-m2 1]]) z-requests z-tail]
++  z-15  ^-  z-state-15  [%15 (my ~[[z-m2 1]]) z-requests z-tail]
++  z-14  ^-  z-state-14  [%14 z-requests z-tail]
++  z-13  ^-  z-state-13  [%13 z-tail]
++  z-1
  ^-  z-state-1
  =/  t  z-tail
  :*  %1  allow.t  harness.t  inventory.t  hosted.t  devices.t  mirrored.t
      pending.t  task-host.t  tick.t  tasks.t
  ==
++  z-0
  ^-  z-state-0
  =/  t  z-tail
  [%0 allow.t harness.t inventory.t hosted.t devices.t mirrored.t pending.t]
::  load a frozen state and return what the agent saves
++  z-load
  |=  old=vase
  =/  m  (mare ,vase)
  ^-  form:m
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `old)
  get-save
::  a saved state with its two timers as the fixture had them: a load
::  re-arms both, which is all it may change of a current state
++  z-untimed
  |=  st=state-now
  ^-  *
  =/  t=z-tail-13  z-tail
  ::  strip state-26..state-17 fields; requests were migrated into tasks on
  ::  state-26 load, so restore the original z-16 tasks map when comparing
  =/  orig-tasks=(map task-id:sur task:sur)
    %-  ~(gas by *(map task-id:sur task:sur))
    %+  skip  ~(tap by tasks.st)
    |=  [id=task-id:sur *]
    =/  mt  (~(get by task-meta.st) id)
    &(?=(^ mt) ?=(%request source.u.mt))
  [%16 +>+>+>+>+>+>+>+>+>+>+:st(tick-timer tick-timer.t, sched-timer sched-timer.t, tasks orig-tasks)]
::  the frozen state-16, loaded, is kept whole; its devices are all
::  active, its requests migrate losslessly into tasks + task-meta
++  test-frozen-load-16-keeps-everything
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  sav=vase  bind:m  (z-load !>(z-16))
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(`(set sid:sur)`(sy ~[z-m1])) !>(titled.st))
  ;<  ~  bind:m  (ex-equal !>(*(map sid:sur @t)) !>(labels.st))
  ;<  ~  bind:m  (ex-equal !>(2) !>(~(wyt by hosted.st)))
  ;<  ~  bind:m  (ex-equal !>(2) !>(~(wyt by mirrored.st)))
  ::  2 original tasks + 2 migrated requests = 4 unified tasks; requests cleared
  ;<  ~  bind:m  (ex-equal !>(4) !>(~(wyt by tasks.st)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by requests.st)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by tasks.st) `@uv`0v72)))
  ;<  ~  bind:m  (ex-equal !>(`task-source:sur`%request) !>(source:(~(got by task-meta.st) `@uv`0v72)))
  ;<  ~  bind:m
    (ex-equal !>(`sess-status:sur`%unreachable) !>(status:(~(got by mirrored.st) z-m2)))
  ;<  ~  bind:m
    (ex-equal !>(4) !>((lent log:(~(got by hosted.st) z-h1))))
  ;<  ~  bind:m
    (ex-equal !>(`(unit @da)``~2026.10.1..10.00.05) !>((~(get by (~(got by stamps.st) z-h1)) 3)))
  ;<  ~  bind:m  (ex-equal !>(~(wyt by devices.st)) !>(~(wyt by dev-states.st)))
  ;<  ~  bind:m
    (ex-equal !>(&) !>((levy ~(val by dev-states.st) |=(d=device-state:sur =(%active d)))))
  =/  want  z-16
  (ex-equal !>(`*`want(requests ~)) !>((z-untimed st)))
::  the frozen state-18, loaded, is kept whole: its machines' states,
::  labels and hand-renamed sessions too
++  test-frozen-load-18-keeps-everything
  =/  old  z-18
  =/  t=z-tail-13  z-tail
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  sav=vase  bind:m  (z-load !>(old))
  =/  st  (saved sav)
  =/  orig-tasks=(map task-id:sur task:sur)
    %-  ~(gas by *(map task-id:sur task:sur))
    %+  skip  ~(tap by tasks.st)
    |=  [id=task-id:sur *]
    =/  mt  (~(get by task-meta.st) id)
    &(?=(^ mt) ?=(%request source.u.mt))
  ::  it gains no books: its schedules are not quiet and have no runs
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by books.st)))
  ;<  ~  bind:m  (ex-equal !>(4) !>(~(wyt by tasks.st)))
  (ex-equal !>(`*`old(requests ~)) !>(`*`[%18 +>+>+>+>+>+>+>+>+>:st(tick-timer tick-timer.t, sched-timer sched-timer.t, tasks orig-tasks)]))
::  the frozen state-15 gains no stamps, the rest kept whole
++  test-frozen-load-15-keeps-everything
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  sav=vase  bind:m  (z-load !>(z-15))
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by stamps.st)))
  =/  want  z-16
  (ex-equal !>(`*`want(stamps ~, requests ~)) !>((z-untimed st)))
::  the frozen state-14 gains only the skew its mirrors' logs give
++  test-frozen-load-14-keeps-everything
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  sav=vase  bind:m  (z-load !>(z-14))
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(`(map sid:sur @ud)`(my ~[[z-m2 1]])) !>(skew.st))
  =/  want  z-16
  (ex-equal !>(`*`want(stamps ~, requests ~)) !>((z-untimed st)))
::  the frozen state-13 gains no requests and its mirrors' skew
++  test-frozen-load-13-keeps-everything
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  sav=vase  bind:m  (z-load !>(z-13))
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by requests.st)))
  =/  want  z-16
  (ex-equal !>(`*`want(stamps ~, requests ~)) !>((z-untimed st)))
::  the first states keep their sessions, devices and tasks; their turn
::  marks come from the logs
++  test-frozen-load-1-keeps-sessions-and-tasks
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  sav=vase  bind:m  (z-load !>(z-1))
  =/  st  (saved sav)
  =/  t  z-tail
  ;<  ~  bind:m  (ex-equal !>(`*`hosted.t) !>(`*`hosted.st))
  ;<  ~  bind:m  (ex-equal !>(`*`mirrored.t) !>(`*`mirrored.st))
  ;<  ~  bind:m  (ex-equal !>(`*`devices.t) !>(`*`devices.st))
  ;<  ~  bind:m  (ex-equal !>(`*`tasks.t) !>(`*`tasks.st))
  ;<  ~  bind:m  (ex-equal !>(`*`pending.t) !>(`*`pending.st))
  ;<  ~  bind:m  (ex-equal !>(`*`allow.t) !>(`*`allow.st))
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)``~zod) !>(task-host.st))
  ;<  ~  bind:m  (ex-equal !>(`(unit @dr)``~m30) !>(tick.st))
  ;<  ~  bind:m  (ex-equal !>(`(map sid:sur @ud)`(my ~[[z-m2 1]])) !>(skew.st))
  (ex-equal !>(`(unit [?(%working %idle %unknown) @da])``[%idle `@da`0]) !>((~(get by turns.st) z-m1)))
++  test-frozen-load-0-keeps-sessions
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  sav=vase  bind:m  (z-load !>(z-0))
  =/  st  (saved sav)
  =/  t  z-tail
  ;<  ~  bind:m  (ex-equal !>(`*`hosted.t) !>(`*`hosted.st))
  ;<  ~  bind:m  (ex-equal !>(`*`mirrored.t) !>(`*`mirrored.st))
  ;<  ~  bind:m  (ex-equal !>(`*`devices.t) !>(`*`devices.st))
  (ex-equal !>(`*`pending.t) !>(`*`pending.st))
::  a saved state no build can read is never replaced by a fresh one:
::  the load crashes, so gall keeps the old agent and its state
++  test-load-of-unknown-state-crashes
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(z-16))
  ;<  ~  bind:m  (ex-fail (do-load reins-agent `!>([%16 %not-a-state])))
  ;<  ~  bind:m  (ex-fail (do-load reins-agent `!>([%17 %not-a-state])))
  ;<  ~  bind:m  (ex-fail (do-load reins-agent `!>([%18 %not-a-state])))
  ;<  ~  bind:m  (ex-fail (do-load reins-agent `!>([%19 %not-a-state])))
  ;<  ~  bind:m  (ex-fail (do-load reins-agent `!>([%20 %not-a-state])))
  ;<  ~  bind:m  (ex-fail (do-load reins-agent `!>([%21 %not-a-state])))
  ;<  ~  bind:m  (ex-fail (do-load reins-agent `!>([%99 ~])))
  ::  and the state it had is still there
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(2) !>(~(wyt by hosted:(saved sav))))
::  a fact on a mirror's feed applies only to that session, and only
::  from its host: one naming another session, or from another ship, is
::  dropped
++  test-a-mirror-takes-facts-only-for-itself-from-its-host
  =/  r1=sid:sur  [~zod `@uv`0v9]
  =/  r2=sid:sur  [~zod `@uv`0v8]
  =/  ev=event:sur  [%output '{"text":"forged"}']
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r1 ~.echo '/tmp' '{}']))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r2 ~.echo '/tmp' '{}']))
  ::  ~nec, on r1's feed, about r2
  ;<  *  bind:m  (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r2 0 ev]))
  ::  ~bus, on r1's feed, about r1
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(put by wex.b) [/sess/~zod/0v9 ~bus %reins] [& /session/~zod/0v9]))
  ;<  *  bind:m  (do-agent /sess/~zod/0v9 [~bus %reins] %fact %reins-update !>(`update:sur`[r1 0 ev]))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>(next-seq:(~(got by mirrored.st) r1)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(next-seq:(~(got by mirrored.st) r2)))
  ::  and its host's own fact still applies
  ;<  *  bind:m  (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r1 0 ev]))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(1) !>(next-seq:(~(got by mirrored:(saved sav2)) r1)))
::  a hosted session's git state and attention go to its watchers as a
::  side fact beside the status, and a new watcher gets them after the log
++  test-host-sends-git-and-attention-beside-the-status
  =/  g=git-state:sur  [branch='main' ahead=2 behind=1 dirty=3 commits=4]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (git-status-env s-sid g)])
  =/  side=json  (en-side:lib s-sid `g ~)
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%give %fact * %json *] c)  |
        =(side !<(json q.cage.p.c))
  ;<  caz2=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (attention-status-env s-sid 'please review')])
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz2
        |=  c=card
        ?.  ?=([%give %fact * %json *] c)  |
        =((en-side:lib s-sid ~ `'please review') !<(json q.cage.p.c))
  ;<  caz3=(list card)  bind:m  (do-watch /session/~zod/0v2)
  =/  last=card  (rear caz3)
  ?>  ?=([%give %fact * %json *] last)
  (ex-equal !>((en-side:lib s-sid `g `'please review')) !>(!<(json q.cage.p.last)))
::  a controller keeps a mirror's git state and attention from its host's
::  side facts, and its /x/sessions row shows them
++  test-a-mirror-shows-its-hosts-git-and-attention
  =/  r=sid:sur  [~zod `@uv`0v9]
  =/  g=git-state:sur  [branch='dev' ahead=0 behind=0 dirty=1 commits=2]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %json !>((en-side:lib r `g `'look')))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  row  (session-row res r)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``(en-git-state:lib g)) !>((~(get by row) 'git')))
  =/  na  (~(get by row) 'needsAttention')
  ?>  ?=([~ %o *] na)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``[%s 'look']) !>((~(get by p.u.na) 'reason')))
  ::  '' clears the attention, and a fact with no git keeps the git
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %json !>((en-side:lib r ~ `'')))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  res2=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  row2  (session-row res2 r)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by row2) 'needsAttention')))
  (ex-equal !>(`(unit json)``(en-git-state:lib g)) !>((~(get by row2) 'git')))
::  a queued message a remote host got no answer for needs attention on
::  its controller, which holds that queue
++  test-a-mirror-with-an-undelivered-message-needs-attention
  =/  r=sid:sur  [~zod `@uv`0v9]
  =/  ses=session:sur  [r ~nec ~.echo '/tmp' %running `@da`~2024.1.1 ~ ~ 0]
  =/  q=queued:sur  [`@uv`0v7 'do the thing' ~ `@da`~2024.1.1 'c1']
  =/  st=state-now  *state-now
  =.  mirrored.st  (~(put by mirrored.st) r ses)
  =.  delivering.st  (~(put by delivering.st) r [q acked=| worked=| lost=&])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  =/  na  (~(get by (session-row res r)) 'needsAttention')
  ?>  ?=([~ %o *] na)
  (ex-equal !>(`(unit json)``[%s 'queued message undelivered']) !>((~(get by p.u.na) 'reason')))
::  a late git or attention status never revives an ended session, hosted
::  or mirrored, nor moves its finish
++  test-a-signal-status-never-revives-a-session
  =/  ses=session:sur  [s-sid ~zod ~.echo '/tmp' %failed `@da`~2024.1.1 `~2024.1.2 ~ 0]
  =/  r=sid:sur  [~zod `@uv`0v9]
  =/  mi=session:sur  [r ~nec ~.echo '/tmp' %failed `@da`~2024.1.1 ~ ~ 0]
  =/  g=git-state:sur  [branch='main' ahead=0 behind=0 dirty=0 commits=0]
  =/  st=state-now  *state-now
  =.  harness.st  %up
  =.  hosted.st  (~(put by hosted.st) s-sid ses)
  =.  mirrored.st  (~(put by mirrored.st) r mi)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (git-status-env s-sid g)])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (attention-status-env s-sid 'look')])
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(put by wex.b) [/sess/~zod/0v9 ~nec %reins] [& /session/~zod/0v9]))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %status %running 'git']))
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 1 %status %running 'needs-attention']))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  sav=vase  bind:m  get-save
  =/  sv  (saved sav)
  =/  h  (~(got by hosted.sv) s-sid)
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%failed) !>(status.h))
  ;<  ~  bind:m  (ex-equal !>(`(unit @da)``~2024.1.2) !>(finished.h))
  =/  mm  (~(got by mirrored.sv) r)
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%failed) !>(status.mm))
  ::  the mirror still takes its host's seqs
  (ex-equal !>(2) !>(next-seq.mm))
::  a git or attention status is no transcript entry on its host: no
::  seq, no update fact, the session not touched, its turn mark as it was
++  test-a-signal-status-is-not-logged
  =/  g=git-state:sur  [branch='main' ahead=0 behind=0 dirty=0 commits=0]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'running' '')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"turn":"working"}')])
  ;<  sav0=vase  bind:m  get-save
  =/  before  (saved sav0)
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (git-status-env s-sid g)])
  ;<  caz2=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (attention-status-env s-sid 'look')])
  ;<  ~  bind:m
    %+  ex-equal  !>(|)
    !>  %+  lien  (weld caz caz2)
        |=(c=card ?=([%give %fact * %reins-update *] c))
  ;<  sav=vase  bind:m  get-save
  =/  after  (saved sav)
  ;<  ~  bind:m
    (ex-equal !>(`*`(~(got by hosted.before) s-sid)) !>(`*`(~(got by hosted.after) s-sid)))
  ;<  ~  bind:m
    (ex-equal !>(`*`(~(got by meta.before) s-sid)) !>(`*`(~(got by meta.after) s-sid)))
  (ex-equal !>(`*`(~(get by turns.before) s-sid)) !>(`*`(~(get by turns.after) s-sid)))
::  a harness error about a session we host that is still starting fails
::  it with the error, logged and facted; one without a sid, or about a
::  running session, changes nothing
++  error-env
  |=  [s=(unit sid:sur) msg=@t]
  ^-  @t
  %-  en:json:html
  %-  pairs:enjs:format
  :~  ['v' [%n '1']]  ['id' s+'er']  ['kind' s+'event']
      :-  'body'
      %-  pairs:enjs:format
      %+  weld
        ^-  (list [@t json])
        ~[['type' s+'error'] ['reqId' s+'r1'] ['msg' s+msg]]
      ?~(s ~ ~[['sid' (en-sid:lib u.s)]])
  ==
++  test-a-harness-error-fails-a-starting-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (error-env ~ 'no sid')])
  ;<  sav0=vase  bind:m  get-save
  ;<  ~  bind:m
    (ex-equal !>(`sess-status:sur`%starting) !>(status:(~(got by hosted:(saved sav0)) s-sid)))
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (error-env `s-sid 'unknown agent')])
  ;<  sav=vase  bind:m  get-save
  =/  ses  (~(got by hosted:(saved sav)) s-sid)
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%failed) !>(status.ses))
  ;<  ~  bind:m
    (ex-equal !>(`(list [@ud event:sur])`~[[0 %status %failed 'unknown agent']]) !>(log.ses))
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      |=(c=card ?=([%give %fact * %reins-update *] c))
++  test-a-harness-error-leaves-a-running-session
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (error-env `s-sid 'duplicate session')])
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`sess-status:sur`%running) !>(status:(~(got by hosted:(saved sav)) s-sid)))
::  an agent's text as the harness sends it
++  said-text
  |=  t=@t
  ^-  @t
  (en:json:html (pairs:enjs:format ~[['text' s+t]]))
::  the done token counts only as the task's own, in the agent's text:
::  never the old shared token from a session not told it, another
::  task's token, or a tool's result carrying it
++  test-only-the-tasks-own-token-in-agent-text-is-done
  =/  mine  (done-token-for:lib `@uv`0v1)
  =/  tool=@t
    %-  en:json:html
    (pairs:enjs:format ~[['toolResult' (pairs:enjs:format ~[['text' s+mine]])]])
  =/  try
    |=  c=@t
    =/  m  (mare ,task-status:sur)
    ^-  form:m
    ;<  *  bind:m  (do-init %reins reins-agent)
    ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
    ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid c)])
    ;<  sav=vase  bind:m  get-save
    (pure:m (saved-status sav))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  a=task-status:sur  bind:m  (try (said-text (cat 3 'done ' done-token:lib)))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%open) !>(a))
  ;<  b=task-status:sur  bind:m  (try (said-text (done-token-for:lib `@uv`0v2)))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%open) !>(b))
  ;<  c=task-status:sur  bind:m  (try tool)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%open) !>(c))
  ;<  d=task-status:sur  bind:m  (try (said-text (cat 3 'ok ' mine)))
  (ex-equal !>(`task-status:sur`%done) !>(d))
::  a session told the old shared token (a task from before its own) is
::  still done when its agent writes it
++  test-the-old-token-counts-for-a-session-told-it
  =/  st  (state-with-hosted %running ~zod)
  =/  ses  (~(got by hosted.st) s-sid)
  =.  log.ses  ~[[0 %output (user-turn:lib (cat 3 'when done write ' done-token:lib) 0)]]
  =.  next-seq.ses  1
  =.  hosted.st  (~(put by hosted.st) s-sid ses)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid (said-text done-token:lib))])
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`task-status:sur`%done) !>((saved-status sav)))
::  the overage window reaches a controller beside the report, never in
::  it (an older desk's report mark could not read it), and shows there
++  test-overage-window-crosses-beside-the-report
  =/  w=json
    %-  pairs:enjs:format
    :~  ['window' s+'seven_day_overage_included']  ['utilization' (numb:enjs:format 12)]
        ['resetsAt' (numb:enjs:format 86.400)]  ['status' s+'allowed']
    ==
  =/  body=json
    %-  pairs:enjs:format
    :~  ['account' s+'work']  ['at' (numb:enjs:format 60)]
        ['windows' [%a ~[w]]]
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (report-env 'usage' body)])
  =/  rep=(list host-report:sur)
    %+  murn  caz
    |=  c=card
    ?.  ?=([%give %fact * %reins-report *] c)  ~
    `!<(host-report:sur q.cage.p.c)
  =/  jos=(list json)
    %+  murn  caz
    |=  c=card
    ?.  ?=([%give %fact * %json *] c)  ~
    `!<(json q.cage.p.c)
  ?>  ?=([* ~] rep)
  ?>  ?=([* ~] jos)
  ;<  ~  bind:m
    (ex-equal !>(`(list usage-window:sur)`~) !>(windows:(~(got by usage.i.rep) 'work')))
  ::  a controller takes both
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %fact %reins-report !>(i.rep))
  ::  (as ~nec would send it: a fact naming another ship is dropped)
  =/  full  (merge-windows:lib i.rep +:(need (de-windows-fact:lib i.jos)))
  =/  nec-wf  (need (en-windows-fact:lib ~nec full))
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %fact %json !>((need (en-windows-fact:lib ~zod full))))
  ;<  sav0=vase  bind:m  get-save
  ;<  ~  bind:m
    %+  ex-equal  !>(`(list usage-window:sur)`~)
    !>(windows:(~(got by usage:(~(got by reports:(saved sav0)) ~nec)) 'work'))
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %fact %json !>(nec-wf))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  sav=vase  bind:m  get-save
  =/  hr  (~(got by reports:(saved sav)) ~nec)
  ;<  ~  bind:m
    %+  ex-equal  !>(`(list window:sur)`~[%seven-day-overage-included])
    !>((turn windows:(~(got by usage.hr) 'work') |=(u=usage-window:sur window.u)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/usage)
  %+  ex-equal  !>(&)
  !>(?=(^ (find "seven-day-overage-included" (trip (en:json:html !<(json q:(need (need res))))))))
::  the task list is watched only by us, our owner and our designator:
::  another allowed ship is refused
++  test-tasks-watch-needs-the-owner-or-designator
  =/  st  (state-with %up)
  =.  task-host.st  ~
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  ~  bind:m  (ex-fail ((do-as ~bus) (do-watch /tasks)))
  ::  ~nec is no owner now (two are allowed), but it made us host
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-watch /tasks))
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ caz)))
  ;<  caz2=(list card)  bind:m  (do-watch /tasks)
  (ex-equal !>(&) !>(?=(^ caz2)))
::  stamps (state-16): when each entry entered a session's log
::
::  a saved state-now with a session's stamps set
++  stamped
  |=  [sav=vase s=sid:sur m=(map @ud @da)]
  ^-  state-now
  =/  st  (saved sav)
  st(stamps (~(put by stamps.st) s m))
++  stamps-of
  |=  [sav=vase s=sid:sur]
  ^-  (map @ud @da)
  (~(gut by stamps:(saved sav)) s ~)
::  a hosted session's entry is stamped when it is logged
++  test-hosted-event-is-stamped-when-logged
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  ~  bind:m  (at ~2026.10.30..12.00.00)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"a"}')])
  ;<  ~  bind:m  (at ~2026.10.30..12.00.07)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"b"}')])
  ;<  sav=vase  bind:m  get-save
  %+  ex-equal
    !>((my ~[[0 ~2026.10.30..12.00.00] [1 ~2026.10.30..12.00.07]]))
  !>((stamps-of sav s-sid))
::  a mirrored session's entry is stamped when we receive it
++  test-mirrored-event-is-stamped-when-received
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  ~  bind:m  (at ~2026.10.30..12.00.00)
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 0 %status %running '']))
  ;<  ~  bind:m  (at ~2026.10.30..12.01.00)
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 1 %output '{"text":"x"}']))
  ::  a replay is no new entry: its stamp stays
  ;<  ~  bind:m  (at ~2026.10.30..12.02.00)
  ;<  *  bind:m
    (do-agent /sess/~zod/0v9 [~nec %reins] %fact %reins-update !>(`update:sur`[r 1 %output '{"text":"x"}']))
  ;<  sav=vase  bind:m  get-save
  %+  ex-equal
    !>((my ~[[0 ~2026.10.30..12.00.00] [1 ~2026.10.30..12.01.00]]))
  !>((stamps-of sav r))
::  our own entries on a mirror, an unreachable and a feed restored, are
::  stamped when we write them
++  test-own-mirror-entries-are-stamped-when-written
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-mirror %running)))
  ;<  ~  bind:m  (at ~2026.10.30..12.00.00)
  ;<  *  bind:m
    (do-agent [%cmd (scot %uv req-key) ~] [~zod %reins] %poke-ack `[leaf+"nope"]~)
  ;<  ~  bind:m  (at ~2026.10.30..12.05.00)
  ;<  ~  bind:m
    %-  jab-bowl
    |=  b=bowl:gall
    b(wex (~(put by wex.b) [/sess/~zod/0v2 ~zod %reins] [| /session/~zod/0v2]))
  ;<  *  bind:m  (do-agent /sess/~zod/0v2 [~zod %reins] %watch-ack ~)
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m
    %+  ex-equal  !>(`(list @ud)`~[1 0])
    !>((turn log:(~(got by mirrored:(saved sav)) s-sid) head))
  %+  ex-equal
    !>((my ~[[0 ~2026.10.30..12.00.00] [1 ~2026.10.30..12.05.00]]))
  !>((stamps-of sav s-sid))
::  a trimmed log drops the stamps of the entries it lost, and only
::  when it is trimmed
++  test-stamps-are-trimmed-with-the-log
  =/  t0=@da  ~2026.10.1
  =/  log=(list [@ud event:sur])
    (turn (gulf 1 5.000) |=(n=@ud [(sub 5.000 n) [%output '{"text":"x"}']]))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  sav0=vase  bind:m  get-save
  =/  st  (stamped sav0 s-sid (malt (turn (gulf 0 4.999) |=(n=@ud [n t0]))))
  =/  ses  (~(got by hosted.st) s-sid)
  =.  hosted.st  (~(put by hosted.st) s-sid ses(log log, next-seq 5.000))
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  ~  bind:m  (at ~2026.10.30..12.00.00)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"y"}')])
  ;<  sav=vase  bind:m  get-save
  =/  got  (stamps-of sav s-sid)
  ;<  ~  bind:m  (ex-equal !>(5.000) !>(~(wyt by got)))
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by got) 0)))
  ;<  ~  bind:m  (ex-equal !>(`(unit @da)``t0) !>((~(get by got) 1)))
  ;<  ~  bind:m  (ex-equal !>(`(unit @da)``~2026.10.30..12.00.00) !>((~(get by got) 5.000)))
  ::  seq 5.001 trims nothing, so drops no stamp
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"z"}')])
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(5.001) !>(~(wyt by (stamps-of sav2 s-sid))))
::  a forgotten session's stamps go with it
++  test-forget-drops-stamps
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %failed ~zod)))
  ;<  sav0=vase  bind:m  get-save
  ;<  *  bind:m  (do-load reins-agent `!>((stamped sav0 s-sid (my ~[[0 ~2026.10.1]]))))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-sid]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by stamps:(saved sav)) s-sid)))
::  /x/session/<who>/<key>/stamps/<from>: [{seq, at}] from seq from on,
::  ascending, at in unix ms; an unknown session has none
++  stamp-json
  |=  [seq=@ud ms=@ud]
  ^-  json
  (pairs:enjs:format ~[['seq' (numb:enjs:format seq)] ['at' (numb:enjs:format ms)]])
++  test-stamps-scry
  =/  m0=(map @ud @da)
    %-  my
    :~  [0 ~1970.1.1..00.00.01]
        [2 ~2026.10.30..12.00.00..8000]
        [1 ~1970.1.1..00.00.02]
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  sav0=vase  bind:m  get-save
  ;<  *  bind:m  (do-load reins-agent `!>((stamped sav0 s-sid m0)))
  ;<  all=(unit (unit cage))  bind:m  (get-peek /x/session/~zod/0v2/stamps/0)
  ;<  ~  bind:m
    %+  ex-equal
      !>  ^-  json
      [%a ~[(stamp-json 0 1.000) (stamp-json 1 2.000) (stamp-json 2 1.793.361.600.500)]]
    !>(?>(?=([~ ~ %json *] all) !<(json q.u.u.all)))
  ;<  tail=(unit (unit cage))  bind:m  (get-peek /x/session/~zod/0v2/stamps/2)
  ;<  ~  bind:m
    %+  ex-equal  !>(`json`[%a ~[(stamp-json 2 1.793.361.600.500)]])
    !>(?>(?=([~ ~ %json *] tail) !<(json q.u.u.tail)))
  ;<  none=(unit (unit cage))  bind:m  (get-peek /x/session/~nec/0v7/stamps/0)
  (ex-equal !>(`json`[%a ~]) !>(?>(?=([~ ~ %json *] none) !<(json q.u.u.none))))
::  the jam /x/export gives, as an atom
++  exported
  |=  res=(unit (unit cage))
  ^-  @
  ?>  ?=([~ ~ %noun *] res)
  !<(@ q.u.u.res)
::  a state exported, then changed, comes back exactly as it was saved
++  test-export-restore-round-trips
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  sav0=vase  bind:m  get-save
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/export)
  =/  dat  (exported res)
  ;<  ~  bind:m  (ex-equal !>((cue dat)) !>(q.sav0))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  sav1=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(=(q.sav0 q.sav1)) !>(|))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%restore-state dat]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(q.sav2) !>(q.sav0))
::  a restore re-arms and re-watches as a reload does: the lick socket and
::  the sweep timer go out again
++  test-restore-sets-up-as-load
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/export)
  ;<  caz=(list card:agent:gall)  bind:m
    (do-poke %reins-admin !>(`admin:sur`[%restore-state (exported res)]))
  =/  spin
    %+  lien  caz
    |=(c=card:agent:gall ?=([%pass [%lick ~] %arvo %l %spin *] c))
  =/  wait
    %+  lien  caz
    |=(c=card:agent:gall ?=([%pass [%sweep ~] %arvo %b %wait *] c))
  ;<  ~  bind:m  (ex-equal !>(spin) !>(&))
  (ex-equal !>(wait) !>(&))
::  a restore rests the live tick and schedule timers before it loads, so
::  they are not orphaned: +load re-arms from the restored state, whose
::  deadlines are not the live ones (here it has none)
++  test-restore-rests-the-live-timers
  =/  st  (sched-state %up)
  =.  task-host.st  `~zod
  =.  tick.st  `~s5
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/export)
  =/  dat  (exported res)
  ;<  ~  bind:m  at-ten
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  sav=vase  bind:m  get-save
  =/  live  (saved sav)
  ?>  ?=(^ tick-timer.live)
  ?>  ?=(^ sched-timer.live)
  ;<  caz=(list card)  bind:m
    (do-poke %reins-admin !>(`admin:sur`[%restore-state dat]))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>((lien caz |=(c=card =(c [%pass /tick %arvo %b %rest u.tick-timer.live]))))
  (ex-equal !>(&) !>((lien caz |=(c=card =(c [%pass /schedule %arvo %b %rest u.sched-timer.live])))))
::  an older state's jam is migrated to the current one, as on a reload
++  test-restore-15-migrates
  =/  st15=state-15-replica  *state-15-replica
  =.  harness.st15  %up
  =.  skew.st15  (my ~[[s-sid 1]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%restore-state (jam st15)]))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map sid:sur (map @ud @da))) !>(stamps.st))
  ;<  ~  bind:m  (ex-equal !>(`(map sid:sur @ud)`(my ~[[s-sid 1]])) !>(skew.st))
  (ex-equal !>(`?(%up %down)`%up) !>(harness.st))
::  data that does not cue, or cues to no known state, crashes the poke and
::  the state held is kept
++  test-restore-garbage-keeps-state
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  sav0=vase  bind:m  get-save
  ;<  ~  bind:m
    (ex-fail (do-poke %reins-admin !>(`admin:sur`[%restore-state 3])))
  ;<  ~  bind:m
    (ex-fail (do-poke %reins-admin !>(`admin:sur`[%restore-state (jam [%16 %bogus])])))
  ;<  ~  bind:m
    (ex-fail (do-poke %noun !>(`admin:sur`[%restore-state (jam 'not a state')])))
  ;<  sav1=vase  bind:m  get-save
  (ex-equal !>(q.sav1) !>(q.sav0))
::  only our own ship may restore, even one we allow
++  test-restore-only-ours
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/export)
  =/  dat  (exported res)
  ;<  ~  bind:m
    %-  ex-fail
    ((do-as ~nec) (do-poke %reins-admin !>(`admin:sur`[%restore-state dat])))
  (ex-fail ((do-as ~nec) (do-poke %noun !>(`admin:sur`[%restore-state dat]))))
::  machine states (state-17): pause, drain, retire
::
++  set-dev
  |=  [who=ship st=device-state:sur]
  (do-poke %reins-admin !>(`admin:sur`[%set-device-state who st]))
++  forget-dev
  |=  [who=ship force=?]
  (do-poke %reins-admin !>(`admin:sur`[%forget-device who force]))
::  a device's state in the /x/devices body, ~ when it is not listed
++  dev-state
  |=  [res=(unit (unit cage)) who=@t]
  ^-  (unit json)
  =/  ds  (~(got by (devices-json res)) 'devices')
  ?>  ?=([%a *] ds)
  =/  hit
    %+  skim  p.ds
    |=(d=json ?>(?=([%o *] d) =(`s+who (~(get by p.d) 'ship'))))
  ?~  hit  ~
  ?>  ?=([%o *] i.hit)
  (~(get by p.i.hit) 'state')
++  f-sid  ^-  sid:sur  [~zod `@uv`0v9]
::  ~zod, its own task host, watching ~nec, which drains: with a mirror
::  of a session there at [ses] (none for ~), and an open task for it
++  fleet-state
  |=  [ses=(unit sess-status:sur) task=?]
  ^-  state-now
  =/  st  *state-now
  =/  t  a-task
  %_  st
    harness     %up
    allow       (sy ~[~nec])
    devices     (my ~[[~nec [& %up]]])
    dev-states  (my ~[[~nec %draining]])
    reports     (my ~[[~nec a-host-report]])
    health      (my ~[[~nec a-health]])
    task-host   `~zod
    mirrored    ?~(ses ~ (my ~[[f-sid [f-sid ~nec ~.echo '/tmp' u.ses ~2024.1.1 ~ ~ 0]]]))
    tasks       ?.(task ~ (my ~[[`@uv`0v1 t(assignee [~nec ~.echo ''])]]))
  ==
::  a project's machines (or held ones) in the /x/dispatch body, by ship
++  dispatch-ships
  |=  [res=(unit (unit cage)) key=@t]
  ^-  (list json)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  =/  ps  (~(got by p.j) 'projects')
  ?>  ?=([%a [%o *] ~] ps)
  =/  ms  (~(got by p.i.p.ps) key)
  ?>  ?=([%a *] ms)
  (turn p.ms |=(m=json ?>(?=([%o *] m) (~(got by p.m) 'ship'))))
::  a watched device starts active; pausing, draining and resuming it show
::  in /x/devices
++  test-set-device-state-pauses-and-resumes
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  r0=(unit (unit cage))  bind:m  (get-peek /x/devices)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'active') !>((dev-state r0 '~nec')))
  ;<  *  bind:m  (set-dev ~nec %paused)
  ;<  r1=(unit (unit cage))  bind:m  (get-peek /x/devices)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'paused') !>((dev-state r1 '~nec')))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m
    %+  ex-equal  !>(`(map ship device-state:sur)`(my ~[[~nec %paused]]))
    !>(dev-states:(saved sav))
  ;<  *  bind:m  (set-dev ~nec %draining)
  ;<  r2=(unit (unit cage))  bind:m  (get-peek /x/devices)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'draining') !>((dev-state r2 '~nec')))
  ;<  *  bind:m  (do-poke %noun !>(`admin:sur`[%set-device-state ~nec %active]))
  ;<  r3=(unit (unit cage))  bind:m  (get-peek /x/devices)
  (ex-equal !>(`(unit json)``s+'active') !>((dev-state r3 '~nec')))
::  our own machine can be paused too: /x/devices says so under self
++  test-set-device-state-of-ourselves
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (set-dev ~zod %paused)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  =/  me  (~(got by (devices-json res)) 'self')
  ?>  ?=([%o *] me)
  (ex-equal !>(`(unit json)``s+'paused') !>((~(get by p.me) 'state')))
::  refused for a ship we do not watch, and from any ship but ours
++  test-set-device-state-refused
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  ~  bind:m  (ex-fail (set-dev ~nec %paused))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (set-dev ~nec %paused)))
  ;<  ~  bind:m
    %-  ex-fail
    ((do-as ~nec) (do-poke %noun !>(`admin:sur`[%set-device-state ~nec %paused])))
  ;<  sav=vase  bind:m  get-save
  %+  ex-equal  !>(`(map ship device-state:sur)`(my ~[[~nec %active]]))
  !>(dev-states:(saved sav))
::  a disallowed device's state goes with it
++  test-disallow-drops-the-device-state
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (set-dev ~nec %paused)
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(*(map ship device-state:sur)) !>(dev-states:(saved sav)))
::  a machine with a session mirrored here that is not finished is not
::  retired: running, or cut off (it may still run there)
++  test-forget-device-refused-with-live-sessions
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((fleet-state `%running |)))
  ;<  ~  bind:m  (ex-fail (forget-dev ~nec |))
  ;<  *  bind:m  (do-load reins-agent `!>((fleet-state `%unreachable |)))
  ;<  ~  bind:m  (ex-fail (forget-dev ~nec |))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by devices:(saved sav)) ~nec)))
  (ex-equal !>(&) !>((~(has by mirrored:(saved sav)) f-sid)))
::  nor one with an open task assigned to it
++  test-forget-device-refused-with-open-tasks
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((fleet-state ~ &)))
  ;<  ~  bind:m  (ex-fail (forget-dev ~nec |))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by devices:(saved sav)) ~nec)))
  (ex-equal !>(`task-status:sur`%open) !>((saved-status sav)))
::  nor a ship we do not watch, ourselves, or on another ship's word
++  test-forget-device-refused-unknown-self-stranger
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((fleet-state ~ |)))
  ;<  ~  bind:m  (ex-fail (forget-dev ~bud |))
  ;<  ~  bind:m  (ex-fail (forget-dev ~bud &))
  ;<  ~  bind:m  (ex-fail (forget-dev ~zod &))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (forget-dev ~nec &)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(&) !>((~(has by devices:(saved sav)) ~nec)))
::  a drained machine is retired: unwatched, disallowed, its reports and
::  health dropped, and our mirror of its finished session forgotten, which
::  our clients hear on /sessions. it is asked nothing
++  test-forget-device-retires-a-drained-machine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((fleet-state `%done |)))
  ;<  caz=(list card)  bind:m  (forget-dev ~nec |)
  ;<  ~  bind:m  (ex-equal !>(&) !>((forgot-fact caz f-sid)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>((lien caz |=(c=card ?=([%pass [%sess *] %agent [%~nec %reins] %leave ~] c))))
  ;<  ~  bind:m
    %+  ex-equal  !>(4)
    !>  %-  lent
        %+  skim  caz
        |=(c=card ?=([%pass [?(%inv %rep %hel %ver) @ ~] %agent [%~nec %reins] %leave ~] c))
  ;<  ~  bind:m
    %+  ex-equal  !>(|)
    !>((lien caz |=(c=card ?=([%pass * %agent [%~nec %reins] %poke *] c))))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map ship device:sur)) !>(devices.st))
  ;<  ~  bind:m  (ex-equal !>(*(map ship device-state:sur)) !>(dev-states.st))
  ;<  ~  bind:m  (ex-equal !>(*(set ship)) !>(allow.st))
  ;<  ~  bind:m  (ex-equal !>(*(map ship host-report:sur)) !>(reports.st))
  ;<  ~  bind:m  (ex-equal !>(*(map ship health:sur)) !>(health.st))
  ;<  ~  bind:m  (ex-equal !>(*(map sid:sur session:sur)) !>(mirrored.st))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  (ex-equal !>(`(unit json)`~) !>((dev-state res '~nec')))
::  forced, a machine is retired whatever it holds: a live mirror is
::  forgotten, its open task cancelled, and a command still waiting for
::  its answer dropped, so its timeout cannot put the device back
++  test-force-forget-device
  =/  st  (fleet-state `%running &)
  =.  pending.st  (my ~[[req-key [~nec `f-sid ~2024.1.1]]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  caz=(list card)  bind:m  (forget-dev ~nec &)
  ;<  ~  bind:m  (ex-equal !>(&) !>((forgot-fact caz f-sid)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        =(c [%pass /timeout/(scot %uv req-key) %arvo %b %rest ~2024.1.1])
  ;<  ~  bind:m
    %+  ex-equal  !>(|)
    !>((lien caz |=(c=card ?=([%pass * %agent [%~nec %reins] %poke *] c))))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%give %fact [[%tasks ~] ~] %reins-task-update *] c)  |
        =/  upd  !<(task-update:sur q.cage.p.c)
        ?&(?=(%snapshot -.upd) ?=(%cancelled status.task.upd))
  ;<  sav=vase  bind:m  get-save
  =/  now  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%cancelled) !>((saved-status sav)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by pending.now)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by mirrored.now)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by devices.now)))
  ::  the late wake of that timer changes nothing
  ;<  *  bind:m  (do-arvo /timeout/(scot %uv req-key) [%behn %wake ~])
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(0) !>(~(wyt by devices:(saved sav2))))
::  a paused machine is left out of a project's machines in /x/dispatch
::  and listed as held; active again, it is offered
++  test-dispatch-scry-leaves-out-a-paused-machine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m
    (do-agent /inv/~nec [~nec %reins] %fact %reins-inventory !>(`inventory-update:sur`[%up ~]))
  ;<  *  bind:m
    (do-agent /rep/~nec [~nec %reins] %fact %reins-report !>(a-host-report))
  ;<  *  bind:m  (set-src ~zod)
  ;<  r0=(unit (unit cage))  bind:m  (get-peek /x/dispatch)
  ;<  ~  bind:m  (ex-equal !>(`(list json)`~[s+'~nec']) !>((dispatch-ships r0 'machines')))
  ;<  *  bind:m  (set-dev ~nec %paused)
  ;<  r1=(unit (unit cage))  bind:m  (get-peek /x/dispatch)
  ;<  ~  bind:m  (ex-equal !>(`(list json)`~) !>((dispatch-ships r1 'machines')))
  ;<  ~  bind:m  (ex-equal !>(`(list json)`~[s+'~nec']) !>((dispatch-ships r1 'held')))
  ;<  *  bind:m  (set-dev ~nec %active)
  ;<  r2=(unit (unit cage))  bind:m  (get-peek /x/dispatch)
  ;<  ~  bind:m  (ex-equal !>(`(list json)`~[s+'~nec']) !>((dispatch-ships r2 'machines')))
  (ex-equal !>(`(list json)`~) !>((dispatch-ships r2 'held')))
::  the task host starts no session on a paused machine: the due task
::  stays open and unbound, its row says what holds it, and the loop goes
::  on; active again, the next tick starts it
++  test-tick-starts-no-session-on-a-paused-machine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *                bind:m  (set-dev ~zod %paused)
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(|))
  ;<  ~                bind:m  (ex-equal !>((re-armed caz)) !>(&))
  ;<  sav=vase         bind:m  get-save
  ;<  ~                bind:m  (ex-equal !>((saved-binding sav)) !>(`(unit sid:sur)`~))
  ;<  ~                bind:m  (ex-equal !>(`task-status:sur`%open) !>((saved-status sav)))
  ;<  r1=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'paused') !>((~(get by (first-task r1)) 'held')))
  ;<  *                bind:m  (set-dev ~zod %active)
  ;<  r2=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by (first-task r2)) 'held')))
  ;<  c2=(list card)   bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove c2)) !>(&))
  ;<  sav2=vase        bind:m  get-save
  (ex-equal !>(&) !>(?=(^ (saved-binding sav2))))
::  a draining machine holds a task the same way
++  test-tick-starts-no-session-on-a-draining-machine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *                bind:m  (set-dev ~zod %draining)
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(|))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(`(unit json)``s+'draining') !>((~(get by (first-task res)) 'held')))
::  a task whose session already runs on a paused machine keeps being
::  nudged: pause only stops new placement
++  test-tick-nudges-a-session-on-a-paused-machine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *                bind:m  (set-dev ~zod %paused)
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>((drove caz)) !>(&))
  ;<  sav=vase         bind:m  get-save
  ;<  ~                bind:m  (ex-equal !>((saved-binding sav)) !>(`s-sid))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(`(unit json)``~) !>((~(get by (first-task res)) 'held')))
::  prompting a held task by hand is refused, with the reason
++  test-prompt-now-refused-on-a-paused-machine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (set-dev ~zod %paused)
  ;<  ~  bind:m
    (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1])))
  ;<  *  bind:m  (set-dev ~zod %active)
  ;<  caz=(list card)  bind:m
    (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1]))
  (ex-equal !>((drove caz)) !>(&))
::  a schedule due on a paused machine is skipped and says so; the loop
::  survives
++  test-schedule-skips-a-paused-machine
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~zod)))
  ;<  *                bind:m  (set-dev ~zod %paused)
  ;<  ~                bind:m  (at ~2026.10.17..13.00.00)
  ;<  caz=(list card)  bind:m  (do-arvo /schedule [%behn %wake ~])
  ;<  sav=vase         bind:m  get-save
  =/  sc  (only-sched sav)
  ?>  ?=(^ last.sc)
  ;<  ~  bind:m  (ex-equal !>('skipped: the machine is paused') !>(result.u.last.sc))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act caz 'start')))
  (ex-equal !>(&) !>((waits-sched caz ~2026.10.18..13.00.00)))
::  a request started for a paused machine waits in its queue, and runs
::  when the machine is active again
::  what a retired, paused or unknown machine may still be asked
::
::  a poke, or a watch, sent to ~nec
++  pokes-nec
  |=  caz=(list card)
  ^-  ?
  (lien caz |=(c=card ?=([%pass * %agent [%~nec %reins] %poke *] c)))
++  watches-nec
  |=  caz=(list card)
  ^-  ?
  (lien caz |=(c=card ?=([%pass * %agent [%~nec %reins] %watch *] c)))
::  our client starts a session of [agent] on [host], its key from the agent
++  start-on
  |=  [host=ship agent=@ta]
  (do-poke %reins-do !>(`do:sur`[host %start-session [~zod `@uv`(mug agent)] agent '/tmp' '{}']))
++  nec-run  `request-run:sur`[~nec %claude-code '/w/p' '{"project":"p"}']
::  +fleet-state with work aimed at ~nec and at ~zod: a schedule for each,
::  and in app p a request queued for ~nec ahead of one queued for ~zod.
::  with [ran], one more runs in ~nec's mirrored session, ahead of both
++  work-state
  |=  [ses=(unit sess-status:sur) ran=?]
  ^-  state-now
  =/  st  (fleet-state ses |)
  =/  far=schedule:sur
    [`@uv`0v5 'far' & (sched-tgt ~nec) [%daily 9 0] [| 240] ~2026.10.17..13.00.00 ~]
  =/  near=schedule:sur
    [`@uv`0v6 'near' & (sched-tgt ~zod) [%daily 9 0] [| 240] ~2026.10.18..13.00.00 ~]
  =/  rs=(list request:sur)
    :~  [`@uv`0v8 'p' 'far' %queued ~2024.1.1 `~2024.1.2 `nec-run ~ '']
        [`@uv`0v9 'p' 'near' %queued ~2024.1.1 `~2024.1.3 `req-run ~ '']
    ==
  =?  rs  ran
    :_  rs
    [`@uv`0v7 'p' 'ran' %running ~2024.1.1 `~2024.1.1 `nec-run `f-sid '']
  %_  st
    schedules  (my ~[[id.far far] [id.near near]])
    requests   (malt (turn rs |=(r=request:sur [id.r r])))
  ==
::  a command's timeout marks a watched device offline, and never adds a
::  ship we do not watch (one retired or disallowed since) as a device
++  test-timeout-adds-no-device
  =/  st  *state-now
  =.  pending.st  (my ~[[req-key [~nec ~ ~2024.1.1]]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (do-arvo /timeout/(scot %uv req-key) [%behn %wake ~])
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(*(map ship device:sur)) !>(devices:(saved sav)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by pending:(saved sav))))
  ;<  *  bind:m  (do-load reins-agent `!>(st(devices (my ~[[~nec [& %up]]]))))
  ;<  *  bind:m  (do-arvo /timeout/(scot %uv req-key) [%behn %wake ~])
  ;<  sav2=vase  bind:m  get-save
  %+  ex-equal  !>(`(unit device:sur)``[| %unknown])
  !>((~(get by devices:(saved sav2)) ~nec))
::  retired, a machine's schedule is turned off and its queued request
::  stopped, each saying why; the schedule and the request for another
::  machine go on, the timer for the one left and the queue to the next
++  test-forget-device-turns-off-what-would-start-there
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((work-state `%done |)))
  ;<  ~  bind:m  at-ten
  ;<  caz=(list card)  bind:m  (forget-dev ~nec |)
  ;<  ~  bind:m  (ex-equal !>(|) !>((pokes-nec caz)))
  ;<  ~  bind:m  (ex-equal !>(|) !>((watches-nec caz)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((waits-sched caz ~2026.10.18..13.00.00)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act caz 'start')))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  =/  far  (~(got by schedules.st) `@uv`0v5)
  =/  near  (~(got by schedules.st) `@uv`0v6)
  ?>  ?=(^ last.far)
  ;<  ~  bind:m  (ex-equal !>(|) !>(enabled.far))
  ;<  ~  bind:m
    (ex-equal !>('turned off: its machine was retired') !>(result.u.last.far))
  ;<  ~  bind:m  (ex-equal !>(&) !>(enabled.near))
  ;<  ~  bind:m  (ex-equal !>(`(unit @da)``~2026.10.18..13.00.00) !>(sched-timer.st))
  =/  rf  (req-by-text sav 'far')
  ;<  ~  bind:m  (ex-equal !>(`request-status:sur`%stopped) !>(status.rf))
  ;<  ~  bind:m  (ex-equal !>('its machine was retired') !>(note.rf))
  ;<  ~  bind:m
    (ex-equal !>(`request-status:sur`%running) !>(status:(req-by-text sav 'near')))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by mirrored.st)))
  (ex-equal !>(0) !>(~(wyt by pending.st)))
::  a forced retire of an active machine starts nothing there: the request
::  its session ran stops, and so does the one queued behind it for the
::  same machine, which the queue would else have started in the same poke
++  test-force-forget-device-starts-nothing-there
  =/  st  (work-state `%running &)
  =.  dev-states.st  (my ~[[~nec %active]])
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  caz=(list card)  bind:m  (forget-dev ~nec &)
  ;<  ~  bind:m  (ex-equal !>(|) !>((pokes-nec caz)))
  ;<  ~  bind:m  (ex-equal !>(|) !>((watches-nec caz)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((forgot-fact caz f-sid)))
  ;<  sav=vase  bind:m  get-save
  =/  now  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by mirrored.now)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by pending.now)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by devices.now)))
  ;<  ~  bind:m
    (ex-equal !>(`request-status:sur`%stopped) !>(status:(req-by-text sav 'ran')))
  ;<  ~  bind:m  (ex-equal !>('its machine was retired') !>(note:(req-by-text sav 'ran')))
  ;<  ~  bind:m
    (ex-equal !>(`request-status:sur`%stopped) !>(status:(req-by-text sav 'far')))
  ;<  ~  bind:m
    (ex-equal !>(`request-status:sur`%running) !>(status:(req-by-text sav 'near')))
  (ex-equal !>(&) !>((spits-act caz 'start')))
::  a session starts only on our own machine or a device we watch: a
::  stale client cannot bring a retired machine back as a mirror
++  test-start-refused-on-a-ship-that-is-no-device
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.echo))
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.update-harness))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by mirrored:(saved sav))))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by pending:(saved sav))))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  caz=(list card)  bind:m  (start-on ~nec ~.echo)
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec caz)))
  ;<  *  bind:m  (forget-dev ~nec &)
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.claude-code))
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by mirrored:(saved sav2))))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by pending:(saved sav2))))
  (ex-equal !>(0) !>(~(wyt by devices:(saved sav2))))
::  a schedule due for a ship that is no device is skipped and says so
++  test-schedule-skips-a-ship-that-is-no-device
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~                bind:m  at-ten
  ;<  *                bind:m  (do-poke %reins-schedule !>((add-daily-9 ~nec)))
  ;<  ~                bind:m  (at ~2026.10.17..13.00.00)
  ;<  caz=(list card)  bind:m  (do-arvo /schedule [%behn %wake ~])
  ;<  sav=vase         bind:m  get-save
  =/  sc  (only-sched sav)
  ?>  ?=(^ last.sc)
  ;<  ~  bind:m
    (ex-equal !>('skipped: the machine is not a device here') !>(result.u.last.sc))
  ;<  ~  bind:m  (ex-equal !>(|) !>((pokes-nec caz)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by mirrored:(saved sav))))
  (ex-equal !>(&) !>((waits-sched caz ~2026.10.18..13.00.00)))
::  ~zod, its own task host, with one open task for ~nec, no device of its
++  far-task-state
  ^-  state-now
  =/  t  a-task
  =/  st  *state-now
  %_  st
    harness    %up
    task-host  `~zod
    tick       `~s5
    tasks      (my ~[[`@uv`0v1 t(assignee [~nec ~.echo ''])]])
  ==
::  our task loop starts no session on a ship that is no device (a task
::  re-opened after its machine was retired): the task stays open and
::  unbound, the loop goes on, and prompting it by hand is refused
++  test-tick-starts-no-session-on-a-ship-that-is-no-device
  =/  st  far-task-state
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>(st))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>(|) !>((pokes-nec caz)))
  ;<  ~                bind:m  (ex-equal !>(&) !>((re-armed caz)))
  ;<  sav=vase         bind:m  get-save
  ;<  ~                bind:m  (ex-equal !>((saved-binding sav)) !>(`(unit sid:sur)`~))
  ;<  ~                bind:m  (ex-equal !>(0) !>(~(wyt by mirrored:(saved sav))))
  ;<  ~  bind:m
    (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v1])))
  ;<  *                bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  c2=(list card)   bind:m  (do-arvo /tick [%behn %wake ~])
  (ex-equal !>(&) !>((pokes-nec c2)))
::  a host another ship designated drives any machine: the devices are
::  that controller's to know, not the host's
++  test-a-designated-host-drives-a-ship-that-is-no-device
  =/  st  far-task-state
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *                bind:m  (do-init %reins reins-agent)
  ;<  *                bind:m  (do-load reins-agent `!>(st(designated-by `~bud)))
  ;<  caz=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~                bind:m  (ex-equal !>(&) !>((pokes-nec caz)))
  ;<  sav=vase         bind:m  get-save
  (ex-equal !>(&) !>(?=(^ (saved-binding sav))))
::  no session starts on a paused or draining device, but the helpers
::  that place no work there; a move's import is work arriving. a session
::  that already runs there is still sent turns and ended
++  test-start-refused-on-a-paused-device
  =/  r=sid:sur  [~zod `@uv`0v9]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %start-session r ~.echo '/tmp' '{}']))
  ;<  *  bind:m  (set-dev ~nec %paused)
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.echo))
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.claude-code))
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.handoff-move-import))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by mirrored:(saved sav))))
  ;<  c1=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %send-turn r 'go on' ~]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec c1)))
  ;<  *  bind:m  (set-dev ~nec %draining)
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.echo))
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.claude-code))
  ;<  ~  bind:m  (ex-fail (start-on ~nec ~.handoff-move-import))
  ::  a shell still starts: it is how what the drain check found is pushed
  ;<  c0=(list card)  bind:m  (start-on ~nec ~.shell)
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec c0)))
  ;<  c2=(list card)  bind:m  (start-on ~nec ~.drain-scan)
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec c2)))
  ;<  c3=(list card)  bind:m  (start-on ~nec ~.reclaim)
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec c3)))
  ;<  c4=(list card)  bind:m  (start-on ~nec ~.update-harness)
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec c4)))
  ;<  c5=(list card)  bind:m  (start-on ~nec ~.harness-config)
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec c5)))
  ;<  c6=(list card)  bind:m  (start-on ~nec ~.handoff-move-export)
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec c6)))
  ;<  c7=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~nec %end-session r]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((pokes-nec c7)))
  ;<  *  bind:m  (set-dev ~nec %active)
  ;<  c8=(list card)  bind:m  (start-on ~nec ~.echo)
  (ex-equal !>(&) !>((pokes-nec c8)))
::  paused or draining ourselves, we take no start: from our own client
::  or from another controller, which does not know our state. the
::  helpers still start, and a session we host is still sent turns
++  test-a-paused-machine-takes-no-start
  =/  from-nec
    |=  [key=@uv agent=@ta]
    %-  (do-as ~nec)
    (do-poke %reins-command !>(`command:sur`[%start-session [~nec key] agent '/tmp' '{}']))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with-hosted %running ~zod)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (set-dev ~zod %paused)
  ;<  ~  bind:m  (ex-fail (start-on ~zod ~.echo))
  ;<  ~  bind:m  (ex-fail (from-nec 0v11 ~.echo))
  ;<  ~  bind:m  (ex-fail (from-nec 0v12 ~.handoff-move-import))
  ;<  c1=(list card)  bind:m  (from-nec 0v13 ~.drain-scan)
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act c1 'start')))
  ;<  c2=(list card)  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %send-turn s-sid 'go on' ~]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((drove c2)))
  ;<  *  bind:m  (set-dev ~zod %draining)
  ;<  ~  bind:m  (ex-fail (from-nec 0v14 ~.claude-code))
  ;<  c3=(list card)  bind:m  (from-nec 0v15 ~.handoff-move-export)
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act c3 'start')))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by hosted:(saved sav)) [~nec `@uv`0v14])))
  ;<  *  bind:m  (set-dev ~zod %active)
  ;<  c4=(list card)  bind:m  (from-nec 0v16 ~.echo)
  (ex-equal !>(&) !>((spits-act c4 'start')))
::  the task host is not retired, forced or not: another is chosen first
++  test-forget-device-refused-for-the-task-host
  =/  st  (fleet-state `%done |)
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st(task-host `~nec)))
  ;<  ~  bind:m  (ex-fail (forget-dev ~nec |))
  ;<  ~  bind:m  (ex-fail (forget-dev ~nec &))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by devices:(saved sav)) ~nec)))
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)``~nec) !>(task-host:(saved sav)))
  ::  with another host chosen, it goes
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~zod]))
  ;<  *  bind:m  (forget-dev ~nec |)
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by devices:(saved sav2)) ~nec)))
::  a task host disallowed since is not watched again when its feeds are
::  kicked; one we still allow is
++  test-a-disallowed-task-host-is-not-watched-again
  =/  feeds
    |=  caz=(list card)
    ^-  ?
    %+  lien  caz
    |=(c=card ?=([%pass * %agent [%~nec %reins] %watch ?([%tasks ~] [%task-tick ~])] c))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ;<  *  bind:m  (do-agent /tasks/~nec [~nec %reins] %kick ~)
  ;<  *  bind:m  (do-agent /task-tick/~nec [~nec %reins] %kick ~)
  ;<  c1=(list card)  bind:m  (do-arvo /tasks-retry/~nec [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(|) !>((feeds c1)))
  ;<  c2=(list card)  bind:m  (do-arvo /task-tick-retry/~nec [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(|) !>((feeds c2)))
  ;<  ~  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  c3=(list card)  bind:m  (do-arvo /tasks-retry/~nec [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(&) !>((feeds c3)))
  ;<  c4=(list card)  bind:m  (do-arvo /task-tick-retry/~nec [%behn %wake ~])
  (ex-equal !>(&) !>((feeds c4)))
::  the admin mark takes the new actions, and their JSON
++  test-admin-mark-takes-device-actions
  =/  vale  noun:~(grab admin-mark *admin:sur)
  =/  jsn  json:~(grab admin-mark *admin:sur)
  ;:  weld
    %+  expect-eq:test  !>(`admin:sur`[%set-device-state ~nec %draining])
    !>((vale [%set-device-state ~nec %draining]))
    (expect-eq:test !>(`admin:sur`[%forget-device ~nec &]) !>((vale [%forget-device ~nec &])))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale [%set-device-state ~nec %retired])))))
    %+  expect-eq:test  !>(`admin:sur`[%set-device-state ~nec %paused])
    !>  %-  jsn
        %-  pairs:enjs:format
        ~[['action' s+'set-device-state'] ['ship' s+'~nec'] ['state' s+'paused']]
  ==
::
::  the reins CLI (protocol 19): a harness %do event
::
++  do-env
  |=  body=(list [@t json])
  ^-  @t
  %-  en:json:html
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['v' [%n '1']]
      ['id' [%s 't1']]
      ['kind' [%s 'event']]
      ['body' [%o (malt (weld ~[['type' [%s 'do']]] body))]]
  ==
++  cli-start
  %-  do-env
  :~  ['op' [%s 'start']]  ['agentId' [%s 'echo']]  ['cwd' [%s '/w']]
      ['opts' [%s '{"title":"cli job"}']]
  ==
::  a device's start goes to its owner, which mints the sid
++  test-cli-start-goes-to-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins cli-start])
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      |=  c=card
      ?.  ?=([%pass [%device-do ~] %agent [%~nec %reins] %poke %reins-device-do *] c)  |
      =(`*`[%start ~.echo '/w' '{"title":"cli job"}'] q.q.cage.task.q.c)
::  the owner starts it on the device under its own sid, titled
++  test-cli-start-on-the-controller
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  caz=(list card)  bind:m
    ((do-as ~nec) (do-poke %reins-device-do !>(`device-do:sur`[%start ~.echo '/w' '{"title":"cli job"}' ~])))
  =/  starts=(list sid:sur)
    %+  murn  caz
    |=  c=card
    ^-  (unit sid:sur)
    ?.  ?=([%pass * %agent [%~nec %reins] %poke %reins-command *] c)  ~
    =/  cmd  !<(command:sur q.cage.task.q.c)
    ?.  ?=(%start-session -.cmd)  ~
    ?.  &(=(agent-id.cmd ~.echo) =(cwd.cmd '/w'))  ~
    `sid.cmd
  ?>  ?=([* ~] starts)
  ;<  ~  bind:m  (ex-equal !>(~zod) !>(controller.i.starts))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>('cli job') !>(title:(~(got by meta:(saved sav)) i.starts)))
::  a start from a ship that is no device here is refused
++  test-cli-start-refuses-stranger
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  %-  ex-fail
  ((do-as ~nec) (do-poke %reins-device-do !>(`device-do:sur`[%start ~.echo '/w' '{}' ~])))
::  a device drives only the sessions it hosts
++  test-cli-send-only-its-own
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~bus]))
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~nec %start-session s-sid ~.echo '/tmp' '{}']))
  ;<  ~  bind:m
    %-  ex-fail
    ((do-as ~bus) (do-poke %reins-device-do !>(`device-do:sur`[%interrupt s-sid])))
  ;<  caz=(list card)  bind:m
    ((do-as ~nec) (do-poke %reins-device-do !>(`device-do:sur`[%interrupt s-sid])))
  %+  ex-equal  !>(&)
  !>  %+  lien  caz
      |=  c=card
      ?.  ?=([%pass * %agent [%~nec %reins] %poke %reins-command *] c)  |
      =(`command:sur`[%interrupt s-sid] !<(command:sur q.cage.task.q.c))
::  owners (protocol 21)
::
++  test-owners-mark-default-sample-validates
  =/  vale  noun:~(grab owners-mark *owner-act:sur)
  ;:  weld
    (expect-eq:test !>(*owner-act:sur) !>($:vale))
    (expect-eq:test !>(`owner-act:sur`[%own ~nec]) !>((vale [%own ~nec])))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
++  test-copy-mark-default-sample-validates
  =/  vale  noun:~(grab copy-mark *copy:sur)
  ;:  weld
    (expect-eq:test !>(*copy:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  a login (owner only) from a ship: does the machine take it?
++  login-from
  |=  who=ship
  =/  m  (mare ,~)
  ^-  form:m
  ;<  *  bind:m  ((do-as who) (do-poke %reins-command !>(`command:sur`[%login 'acct' 'tok'])))
  (pure:m ~)
++  login-refused
  |=  who=ship
  =/  m  (mare ,~)
  ^-  form:m
  (ex-fail ((do-as who) (do-poke %reins-command !>(`command:sur`[%login 'acct' 'tok']))))
::  state-20 to state-21: everything kept, no owners, no copy armed
++  test-load-20-keeps-everything-and-has-no-owners
  =/  st=state-now  *state-now
  =.  allow.st  (sy ~[~nec ~bud])
  =.  devices.st  (my ~[[~nec [& %up]]])
  =.  labels.st  (my ~[[s-sid 'mine']])
  =.  designated-by.st  `~nec
  =.  harness.st  %up
  =/  old  [%20 +>+>+>+>+>+>+>+.st]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>(old))
  ;<  sav=vase  bind:m  get-save
  =/  got  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(set ship)) !>(owners.got))
  ;<  ~  bind:m  (ex-equal !>(*(map ship owner-view:sur)) !>(peers.got))
  ;<  ~  bind:m  (ex-equal !>(*(unit [from=ship until=@da])) !>(accept.got))
  ;<  ~  bind:m  (ex-equal !>(allow.st) !>(allow.got))
  ;<  ~  bind:m  (ex-equal !>(`*`old) !>(`*`[%20 +>+>+>+>+>+>+>+:got(tick-timer tick-timer.old, sched-timer sched-timer.old)]))
  ::  and the old rule holds: two allowed ships, nobody owns
  ;<  ~  bind:m  (login-refused ~nec)
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~bud]))
  (login-from ~nec)
::  no owners set: the only allowed ship owns the machine, as before
++  test-owners-empty-keeps-the-old-rule
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  ~  bind:m  (login-from ~nec)
  ;<  *  bind:m  (do-load reins-agent `!>(two-allowed))
  ;<  ~  bind:m  (login-refused ~nec)
  (login-refused ~bus)
::  one owner: it owns the machine, an allowed member does not
++  test-one-owner-owns-and-a-member-does-not
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec])) !>(owners:(saved sav)))
  ;<  ~  bind:m  (login-from ~nec)
  (login-refused ~bus)
::  two owners: either may log in, a third allowed ship may not. adding
::  one to a machine owned by its only allowed ship keeps that ship
++  test-two-owners-both-own
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~wes]))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec ~bus])) !>(owners.st))
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec ~bus ~wes])) !>(allow.st))
  ;<  ~  bind:m  (login-from ~nec)
  ;<  ~  bind:m  (login-from ~bus)
  (login-refused ~wes)
::  every owner-only command: refused from a member, passed from either
::  owner (harness settings, a connection, a login)
++  test-owner-only-commands-refuse-a-member
  =/  cmd=command:sur  [%connection-check `@uv`0v5]
  =/  hc  [%start-session [~nec 0v9] %harness-config '' '{"action":"get"}']
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~wes]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-command !>(cmd)))
  ;<  *  bind:m  ((do-as ~bus) (do-poke %reins-command !>(cmd)))
  ;<  ~  bind:m  (ex-fail ((do-as ~wes) (do-poke %reins-command !>(cmd))))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-command !>(`command:sur`hc)))
  ;<  ~  bind:m
    (ex-fail ((do-as ~wes) (do-poke %reins-command !>(`command:sur`[%start-session [~wes 0v9] %harness-config '' '{}']))))
  ::  a member still runs a session
  ;<  *  bind:m
    ((do-as ~wes) (do-poke %reins-command !>(`command:sur`[%start-session [~wes 0v8] ~.echo '/w' '{}'])))
  (pure:m ~)
::  the owner flag the harness reads: a start from either owner, not a member
++  test-either-owner-marks-a-start-as-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~wes]))
  ;<  nc=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-command !>(`command:sur`[%start-session [~nec 0v1] %harness-config '' '{"action":"get"}'])))
  ;<  bc=(list card)  bind:m  ((do-as ~bus) (do-poke %reins-command !>(`command:sur`[%start-session [~bus 0v2] %harness-config '' '{"action":"get"}'])))
  ;<  ~  bind:m  (ex-equal !>(`(unit (unit ?))``[~ &]) !>((spat-owner nc)))
  (ex-equal !>(`(unit (unit ?))``[~ &]) !>((spat-owner bc)))
::  %own allows, and on an empty machine makes the ship its only owner
++  test-own-allows
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec])) !>(allow:(saved sav)))
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec])) !>(owners:(saved sav)))
  ::  and tells its watchers who owns it
  (ex-equal !>(&) !>(?=([[%give %fact [[%health ~] ~] %json *] ~] caz)))
::  this ship is always an owner: owning it is nothing, disowning refused
++  test-our-own-ownership-is-not-removable
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%own ~zod]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(*(set ship)) !>(owners:(saved sav)))
  ;<  ~  bind:m  (ex-fail (do-poke %noun !>([%disown ~zod])))
  (ex-fail (do-poke %reins-admin !>(`admin:sur`[%disown ~zod])))
::  disown takes an owner back to a member, never past the last remote
::  owner while two or more are allowed, and the refusal leaves it be
++  test-disown-guard
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  ~  bind:m  (ex-fail (do-poke %noun !>([%disown ~nec])))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec])) !>(owners:(saved sav)))
  ::  with a second owner, the first may go, and stays a member
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%disown ~nec]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((sy ~[~bus])) !>(owners:(saved sav)))
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec ~bus])) !>(allow:(saved sav)))
  ;<  ~  bind:m  (login-refused ~nec)
  (login-from ~bus)
::  the only allowed ship, no owners set: nothing to disown (disallow it)
++  test-disown-the-only-allowed-ship-is-refused
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  (ex-fail (do-poke %noun !>([%disown ~nec])))
::  disallow takes the ship out of the owners, and is refused when it
::  would leave two or more allowed with no owner but us
++  test-disallow-removes-an-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~wes]))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((sy ~[~bus])) !>(owners:(saved sav)))
  ;<  ~  bind:m  (ex-equal !>((sy ~[~bus ~wes])) !>(allow:(saved sav)))
  ::  the last owner stays while two or more ships are allowed
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  ~  bind:m  (ex-fail (do-poke %noun !>([%disallow ~bus])))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~wes]))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ::  one allowed ship is enough: the old rule applies again
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~bus]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(*(set ship)) !>(owners:(saved sav)))
  (ex-equal !>(*(set ship)) !>(allow:(saved sav)))
::  a remote owner adds an owner, a member and a stranger cannot, and an
::  owner may disown itself while another remains
++  test-reins-owners-poke-from-an-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~wes]))
  ;<  ~  bind:m  (ex-fail ((do-as ~wes) (do-poke %reins-owners !>(`owner-act:sur`[%own ~wes]))))
  ;<  ~  bind:m  (ex-fail ((do-as ~bus) (do-poke %reins-owners !>(`owner-act:sur`[%own ~bus]))))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-owners !>(`owner-act:sur`[%own ~bus])))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec ~bus])) !>(owners:(saved sav)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has in allow:(saved sav)) ~bus)))
  ::  it tells the controllers
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=([[%give %fact [[%health ~] ~] %json *] ~] caz)))
  ::  nec disowns itself: ~bus remains
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-owners !>(`owner-act:sur`[%disown ~nec])))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((sy ~[~bus])) !>(owners:(saved sav)))
  ::  and ~bus, the last, may not follow while ~nec and ~wes are allowed
  ;<  ~  bind:m  (ex-fail ((do-as ~bus) (do-poke %reins-owners !>(`owner-act:sur`[%disown ~bus]))))
  ::  ~nec is a member now: it can no longer change the owners
  (ex-fail ((do-as ~nec) (do-poke %reins-owners !>(`owner-act:sur`[%own ~nec]))))
::  from the app: our own client owns on a machine we control by poking
::  the machine's %reins-owners
++  test-owners-on-pokes-the-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  caz=(list card)  bind:m
    (do-poke %reins-admin !>(`admin:sur`[%owners-on ~nec [%own ~bus]]))
  ;<  ~  bind:m  (ex-equal !>(`(list [wire ship @tas *])`~[[/owners/~nec ~nec %reins-owners [%own ~bus]]]) !>((pokes caz)))
  ::  and on this ship it applies here
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%owners-on ~zod [%own ~bus]]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>((sy ~[~bus])) !>(owners:(saved sav)))
::  the owners are said on /health, the view at /x/devices
++  test-a-machines-owners-reach-the-devices-scry
  =/  v=owner-view:sur  [(sy ~[~zod ~bus]) (sy ~[~wes])]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-agent /hel/~nec [~nec %reins] %fact %json !>((en-owners-fact:lib v)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/devices)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  =/  ds  (~(got by p.j) 'devices')
  =/  me  (~(got by p.j) 'self')
  ?>  ?=([%a [%o *] ~] ds)
  ?>  ?=([%o *] me)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``(en-owner-view:lib v)) !>((~(get by p.i.p.ds) 'owners')))
  ::  and this ship, owner of itself, says so
  %+  ex-equal  !>(`(unit json)``(en-owner-view:lib [(sy ~[~zod ~nec]) ~]))
  !>((~(get by p.me) 'owners'))
::  a fact from a ship that is no device here is dropped
++  test-owners-fact-from-a-device-is-kept
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(state-with-device))
  ;<  *  bind:m  (do-agent /hel/~nec [~nec %reins] %fact %json !>((en-owners-fact:lib [(sy ~[~nec]) ~])))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>((my ~[[~nec `owner-view:sur`[(sy ~[~nec]) ~]]])) !>(peers:(saved sav)))
::  CLI starts (protocol 21): to the controller of the session it ran
::  in when that is allowed, else the only owner, else here
++  cli-start-from
  |=  parent=(unit sid:sur)
  ^-  @t
  %-  do-env
  :~  ['op' [%s 'start']]  ['agentId' [%s 'echo']]  ['cwd' [%s '/w']]
      ['opts' [%s '{}']]
      ['parent' ?~(parent ~ (en-sid:lib u.parent))]
  ==
++  device-do-targets
  |=  caz=(list card)
  ^-  (list ship)
  %+  murn  caz
  |=  c=card
  ^-  (unit ship)
  ?.  ?=([%pass [%device-do *] %agent [@ %reins] %poke %reins-device-do *] c)  ~
  `ship.q.c
::  a state that hosts these sessions, as a CLI's parent must be
++  hosting
  |=  sids=(list sid:sur)
  ^-  state-now
  =/  st=state-now  *state-now
  =.  hosted.st
    %-  malt
    %+  turn  sids
    |=  s=sid:sur
    ^-  [sid:sur session:sur]
    [s [s ~zod ~.echo '/w' %running ~2024.1.1 ~ ~ 0]]
  st
++  test-cli-start-goes-to-the-parents-controller
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(`state-now`(hosting ~[[~bus `@uv`0v7] [~wes `@uv`0v7]])))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~wes]))
  ;<  c1=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from `[~bus `@uv`0v7])])
  ;<  ~  bind:m  (ex-equal !>(`(list ship)`~[~bus]) !>((device-do-targets c1)))
  ::  a member's session counts as well: it is allowed
  ;<  c2=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from `[~wes `@uv`0v7])])
  (ex-equal !>(`(list ship)`~[~wes]) !>((device-do-targets c2)))
::  the parent is the CLI's own word: one this machine does not host is
::  ignored
++  test-cli-start-with-a-parent-we-do-not-host-goes-to-the-only-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%disown ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~wes]))
  ;<  c1=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from `[~wes `@uv`0v7])])
  (ex-equal !>(`(list ship)`~[~bus]) !>((device-do-targets c1)))
++  test-cli-start-of-an-unallowed-controller-goes-to-the-only-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(`state-now`(hosting ~[[~tyr `@uv`0v7]])))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  c1=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from `[~tyr `@uv`0v7])])
  ;<  ~  bind:m  (ex-equal !>(`(list ship)`~[~nec]) !>((device-do-targets c1)))
  ::  and with no parent at all, the same
  ;<  c2=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from ~)])
  (ex-equal !>(`(list ship)`~[~nec]) !>((device-do-targets c2)))
++  test-cli-start-with-two-owners-and-no-parent-is-handled-here
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  c1=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from ~)])
  ::  no ship is poked, we start it ourselves
  ;<  ~  bind:m  (ex-equal !>(`(list ship)`~) !>((device-do-targets c1)))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(1) !>(~(wyt by hosted:(saved sav))))
::  a start from a parent whose controller is us, on our own machine
++  test-cli-start-of-our-own-session-is-handled-here
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(`state-now`(hosting ~[[~zod `@uv`0v7]])))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  c1=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from `[~zod `@uv`0v7])])
  (ex-equal !>(`(list ship)`~) !>((device-do-targets c1)))
::  copying between ships (protocol 21): both ships act. the receiver arms
::  one copy from one ship, the sender pokes it
::
++  cp-conn
  ^-  connection:sur
  [`@uv`0v31 'Fastmail' %imap ~nec 'me@x.org' (my ~[['p' (sy ~[%read])]]) (sy ~[%send]) (sy ~['*']) %ok 'fine' ~2024.1.1]
++  cp-sched
  ^-  schedule:sur
  :*  `@uv`0v32  'Morning'  &  [~nec ~.echo '/w' '{}' 'hi']
      [%daily 8 0]  [| 0]  ~2030.1.1  `[~2024.1.1 [~zod `@uv`0v1] 'ok']
  ==
++  cp-req
  ^-  request:sur
  [`@uv`0v33 'proj' 'add x' %running ~2024.1.1 `~2024.1.2 `[~nec ~.echo '/w' '{}'] `[~zod `@uv`0v1] 'ran']
++  cp-all
  ^-  copy:sur
  [~[cp-req] ~[cp-sched] ~[cp-conn]]
++  test-copy-to-sends-the-records
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(`state-now`with-copy-data))
  ;<  caz=(list card)  bind:m  (do-poke %noun !>(`admin:sur`[%copy-to ~nec]))
  =/  ps  (pokes caz)
  ?>  ?=([[* * %reins-copy *] ~] ps)
  =/  cp=copy:sur  ;;(copy:sur +.+.+.i.ps)
  ;<  ~  bind:m  (ex-equal !>(`wire`/copy/~nec) !>(-.i.ps))
  ;<  ~  bind:m  (ex-equal !>(`ship`~nec) !>(-.+.i.ps))
  ;<  ~  bind:m  (ex-equal !>((lent requests.cp)) !>(1))
  ;<  ~  bind:m  (ex-equal !>(`(list schedule:sur)`~[cp-sched]) !>(schedules.cp))
  (ex-equal !>(`(list connection:sur)`~[cp-conn]) !>(connections.cp))
++  with-copy-data
  ^-  state-now
  =/  st=state-now  *state-now
  =.  requests.st  (my ~[[`@uv`0v33 cp-req]])
  =.  schedules.st  (my ~[[`@uv`0v32 cp-sched]])
  =.  connections.st  (my ~[[`@uv`0v31 cp-conn]])
  st
++  test-copy-is-refused-unless-armed-for-that-ship
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-copy !>(cp-all))))
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%accept-copy ~nec]))
  ;<  ~  bind:m  (ex-fail ((do-as ~bus) (do-poke %reins-copy !>(cp-all))))
  ::  it was only ~nec's, and ~bus's refusal did not spend it
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-copy !>(cp-all)))
  ::  it is spent: one copy, once
  (ex-fail ((do-as ~nec) (do-poke %reins-copy !>(cp-all))))
++  test-copy-accept-is-local-and-expires
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-admin !>(`admin:sur`[%accept-copy ~nec]))))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-admin !>(`admin:sur`[%copy-to ~nec]))))
  ;<  *  bind:m  (do-poke %noun !>(`admin:sur`[%accept-copy ~nec]))
  ;<  ~  bind:m  (wait ~h2)
  ::  late: nothing comes across, and the lapsed arm is cleared
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-copy !>(cp-all)))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(*(unit [from=ship until=@da])) !>(accept:(saved sav)))
  ;<  ~  bind:m  (ex-equal !>(*(map @uv request:sur)) !>(requests:(saved sav)))
  ::  re-armed, it is good again for the hour
  ;<  *  bind:m  (do-poke %noun !>(`admin:sur`[%accept-copy ~nec]))
  ;<  ~  bind:m  (wait ~m59)
  do-as-nec-copy
++  do-as-nec-copy
  =/  m  (mare ,~)
  ^-  form:m
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-copy !>(cp-all)))
  (pure:m ~)
++  test-copy-arrives-held-off-and-secret-free
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-poke %noun !>(`admin:sur`[%accept-copy ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-copy !>(cp-all)))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  =/  sc  (~(got by schedules.st) `@uv`0v32)
  =/  rq  (~(got by requests.st) `@uv`0v33)
  =/  cn  (~(got by connections.st) `@uv`0v31)
  ;<  ~  bind:m  (ex-equal !>(|) !>(enabled.sc))
  ;<  ~  bind:m  (ex-equal !>(`(unit [@da sid:sur @t])`~) !>(last.sc))
  ;<  ~  bind:m  (ex-equal !>(`request-status:sur`%held) !>(status.rq))
  ;<  ~  bind:m  (ex-equal !>(`(unit sid:sur)`~) !>(sid.rq))
  ;<  ~  bind:m  (ex-equal !>(`conn-status:sur`%unknown) !>(status.cn))
  ::  ids, names, grants and allowlists as they were
  ;<  ~  bind:m  (ex-equal !>(grants:cp-conn) !>(grants.cn))
  ;<  ~  bind:m  (ex-equal !>(allow:cp-conn) !>(allow.cn))
  ;<  ~  bind:m  (ex-equal !>(confirm:cp-conn) !>(confirm.cn))
  ;<  ~  bind:m  (ex-equal !>(host:cp-conn) !>(host.cn))
  ::  armed no more
  (ex-equal !>(*(unit [from=ship until=@da])) !>(accept.st))
++  test-copy-skips-what-the-receiver-has
  =/  base-s=schedule:sur  cp-sched
  =/  mine=schedule:sur  base-s(id `@uv`0v77, name 'Morning', enabled &)
  =/  base-c=connection:sur  cp-conn
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  =/  st=state-now  *state-now
  =.  schedules.st  (my ~[[id.mine mine]])
  =.  connections.st  (my ~[[`@uv`0v31 base-c(name 'other', address 'mine@x.org')]])
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (do-poke %noun !>(`admin:sur`[%accept-copy ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-copy !>(cp-all)))
  ;<  sav=vase  bind:m  get-save
  =/  got  (saved sav)
  ::  the schedule with that name stays as it was, on; the connection
  ::  with that id keeps its name; only the request came across
  ;<  ~  bind:m  (ex-equal !>(`(set @uv)`(sy ~[`@uv`0v77])) !>(~(key by schedules.got)))
  ;<  ~  bind:m  (ex-equal !>(&) !>(enabled:(~(got by schedules.got) `@uv`0v77)))
  ;<  ~  bind:m  (ex-equal !>('other') !>(name:(~(got by connections.got) `@uv`0v31)))
  (ex-equal !>(&) !>((~(has by requests.got) `@uv`0v33)))
::  service connections (protocol 20)
::
++  test-connection-mark-default-sample-validates
  =/  vale  noun:~(grab connection-mark *connection-do:sur)
  ;:  weld
    (expect-eq:test !>(*connection-do:sur) !>($:vale))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
++  c-id  `@uv`0v1a
++  c-fields  '{"address":"me@f.com","password":"app-pass-1234"}'
++  c-put
  |=  h=ship
  ^-  connection-do:sur
  [%put c-id h %imap 'Fastmail' c-fields]
::  a spat harness request with this action, as its fields
++  spat-req
  |=  [caz=(list card) act=@t]
  ^-  (unit (map @t json))
  |-
  ?~  caz  ~
  =/  c  i.caz
  ?.  ?=([%pass * %arvo %l %spit * %reins @] c)  $(caz t.caz)
  =/  env  (de-env:lib ;;(@t +>+>+>+.c))
  ?~  env  $(caz t.caz)
  ?.  ?=([%o *] body.u.env)  $(caz t.caz)
  ?.  =(`act (so-at:lib p.body.u.env 'action'))  $(caz t.caz)
  `p.body.u.env
++  req-field
  |=  [r=(unit (map @t json)) k=@t]
  ^-  (unit @t)
  ?~  r  ~
  (so-at:lib u.r k)
::  a start's "connections", ~ when it has none
++  opts-conns
  |=  opts=@t
  ^-  (unit json)
  =/  j  (de:json:html opts)
  ?.  ?=([~ %o *] j)  ~
  (~(get by p.u.j) 'connections')
++  saved-conn
  |=  sav=vase
  ^-  (unit connection:sur)
  (~(get by connections:(saved sav)) c-id)
::  added here: the fields go to our harness, the ship keeps only what
::  it shows (read nothing yet, sends ask first, no one to send to)
++  test-connection-put-here-goes-to-the-harness-and-keeps-no-secret
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-connection !>((c-put ~zod)))
  =/  r  (spat-req caz 'connection-put')
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``c-fields) !>((req-field r 'fields')))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'imap') !>((req-field r 'kind')))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``(scot %uv c-id)) !>((req-field r 'id')))
  ;<  sav=vase  bind:m  get-save
  =/  want=connection:sur
    :*  c-id  'Fastmail'  %imap  ~zod  ''  ~
        (sy `(list conn-scope:sur)`~[%send])  ~  %unknown  'checking'  *@da
    ==
  ;<  ~  bind:m  (ex-equal !>(`(unit connection:sur)``want) !>((saved-conn sav)))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/connections)
  ?>  ?=([~ ~ %json *] res)
  =/  txt  (trip (en:json:html !<(json q.u.u.res)))
  ;<  ~  bind:m  (ex-equal !>(`(unit @ud)`~) !>((find "app-pass" txt)))
  (ex-equal !>(&) !>(?=(^ (find "Fastmail" txt))))
::  with our harness down, it is kept, failing, and says why
++  test-connection-put-here-with-the-harness-down-fails-it
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %down)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-connection !>((c-put ~zod)))
  ;<  ~  bind:m  (ex-equal !>(`(unit (map @t json))`~) !>((spat-req caz 'connection-put')))
  ;<  sav=vase  bind:m  get-save
  =/  c  (need (saved-conn sav))
  (ex-equal !>(`[conn-status:sur @t]`[%failing 'refused: the harness is down']) !>([status.c detail.c]))
::  only one of our machines may hold one; another ship may not add one
++  test-connection-put-refused-off-our-machines-and-from-others
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-connection !>((c-put ~bus))))
  (ex-fail ((do-as ~nec) (do-poke %reins-connection !>((c-put ~zod)))))
::  a host takes a connection request from its owner alone
++  test-connection-command-is-owner-only
  =/  cmd=command:sur  [%connection-put c-id %imap c-fields]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  caz=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-command !>(cmd)))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``c-fields) !>((req-field (spat-req caz 'connection-put') 'fields')))
  ;<  *  bind:m  (do-load reins-agent `!>(two-allowed))
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %reins-command !>(cmd))))
  ::  nor does %reins-do carry one past the connection's keeping
  (ex-fail (do-poke %reins-do !>(`do:sur`[~zod cmd])))
::  on a device: a poke to it, whose refusal marks the connection
++  test-connection-put-elsewhere-pokes-its-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(state-with-device))
  ;<  caz=(list card)  bind:m  (do-poke %reins-connection !>((c-put ~nec)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%pass * %agent [%~nec %reins] %poke %reins-command *] c)  |
        =(`command:sur`[%connection-put c-id %imap c-fields] !<(command:sur q.cage.task.q.c))
  ;<  *  bind:m  (do-agent /conn/~nec/(scot %uv c-id) [~nec %reins] %poke-ack `[leaf+"%owner-only"]~)
  ;<  sav=vase  bind:m  get-save
  =/  c  (need (saved-conn sav))
  %+  ex-equal
    !>(`[conn-status:sur @t]`[%failing 'refused: only the machine\'s owner may hold a connection'])
  !>([status.c detail.c])
::  its host's check, on that host's /report, sets its status; one from
::  another machine, or about a connection kept elsewhere, does not
++  test-connection-check-from-its-host-sets-status
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(state-with-device))
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~nec)))
  =/  ok=conn-result:sur  [c-id %ok 'connected as me@f.com' 'me@f.com']
  ::  ~nec saying ~bus checked it is dropped
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %fact %json !>((en-conn-fact:lib ~bus ok)))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`conn-status:sur`%unknown) !>(status:(need (saved-conn sav))))
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %fact %json !>((en-conn-fact:lib ~nec ok)))
  ;<  sav=vase  bind:m  get-save
  =/  c  (need (saved-conn sav))
  (ex-equal !>(`[conn-status:sur @t @t]`[%ok 'connected as me@f.com' 'me@f.com']) !>([status.c detail.c address.c]))
::  our harness's check: kept, and facted on /report for a controller
++  test-connection-check-from-our-harness
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~zod)))
  =/  body
    (pairs:enjs:format ~[['id' s+(scot %uv c-id)] ['status' s+'reauth'] ['detail' s+'sign in again']])
  ;<  caz=(list card)  bind:m  (soak (report-env 'connection' body))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?.  ?=([%give %fact [[%report ~] ~] %json *] c)  |
        =/  f  (de-conn-fact:lib !<(json q.cage.p.c))
        ?~  f  |
        =(`conn-result:sur`[c-id %reauth 'sign in again' ''] +.u.f)
  ;<  sav=vase  bind:m  get-save
  =/  c  (need (saved-conn sav))
  (ex-equal !>(`[conn-status:sur @t]`[%reauth 'sign in again']) !>([status.c detail.c]))
::  a start gets the grants for its project on its host, and only those
++  test-connection-grants-ride-a-start
  =/  grant=json
    %-  pairs:enjs:format
    :~  ['id' s+(scot %uv c-id)]  ['name' s+'Fastmail']
        ['scopes' a+~[s+'read' s+'send']]  ['confirm' a+~[s+'send']]
        ['allow' a+~[s+'@corp.com' s+'bob@x.com']]
    ==
  =/  start
    |=  [k=@uv opts=@t]
    (do-poke %reins-do !>(`do:sur`[~zod %start-session [~zod k] ~.echo '/tmp' opts]))
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~zod)))
  ;<  *  bind:m
    (do-poke %reins-connection !>(`connection-do:sur`[%grant c-id 'personal/reins' (sy `(list conn-scope:sur)`~[%read %send])]))
  ;<  *  bind:m
    (do-poke %reins-connection !>(`connection-do:sur`[%grant c-id '' (sy `(list conn-scope:sur)`~[%read])]))
  ;<  *  bind:m
    (do-poke %reins-connection !>(`connection-do:sur`[%allow c-id (sy ~['bob@x.com' '@corp.com'])]))
  ;<  caz=(list card)  bind:m  (start 0v11 opts-a)
  =/  o  +:(need (spat-start caz))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``a+~[grant]) !>((opts-conns o)))
  ;<  ~  bind:m  (ex-equal !>(`(unit (unit ?))``[~ &]) !>((spat-owner caz)))
  ::  a general chat gets the '' grant
  ;<  caz=(list card)  bind:m  (start 0v12 '{"general":true}')
  =/  g  (opts-conns +:(need (spat-start caz)))
  ;<  ~  bind:m
    (ex-equal !>(`(unit json)``a+~[s+'read']) !>((bind g |=(j=json ?>(?=([%a [%o *] ~] j) (~(got by p.i.p.j) 'scopes'))))))
  ::  another project gets none, and what its opts claimed is dropped
  ;<  caz=(list card)  bind:m
    (start 0v13 '{"project":"other","connections":[{"id":"0v1a","scopes":["send"]}]}')
  ;<  ~  bind:m  (ex-equal !>(`(unit json)`~) !>((opts-conns +:(need (spat-start caz)))))
  ;<  ~  bind:m  (ex-equal !>(`(unit (unit ?))`[~ ~]) !>((spat-owner caz)))
  ::  a project with no project at all and not general (a settings
  ::  session, say) gets none either
  ;<  caz=(list card)  bind:m  (start 0v14 '{"account":"work"}')
  (ex-equal !>(`(unit json)`~) !>((opts-conns +:(need (spat-start caz)))))
::  a connection on another machine gives a start here nothing
++  test-connection-grants-only-on-its-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(state-with-device))
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~nec)))
  ;<  *  bind:m
    (do-poke %reins-connection !>(`connection-do:sur`[%grant c-id 'personal/reins' (sy `(list conn-scope:sur)`~[%read])]))
  ;<  caz=(list card)  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session [~zod 0v11] ~.echo '/tmp' opts-a]))
  (ex-equal !>(`(unit json)`~) !>((opts-conns +:(need (spat-start caz)))))
::  grant, confirm, rename; an empty grant takes it away; remove asks
::  the harness to forget the secret and drops the rest
++  test-connection-edits-and-remove
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~zod)))
  ;<  *  bind:m
    (do-poke %reins-connection !>(`connection-do:sur`[%grant c-id 'a' (sy `(list conn-scope:sur)`~[%read])]))
  ;<  *  bind:m
    (do-poke %reins-connection !>(`connection-do:sur`[%confirm c-id (sy `(list conn-scope:sur)`~[%organize %send])]))
  ;<  *  bind:m  (do-poke %reins-connection !>(`connection-do:sur`[%rename c-id 'Mail']))
  ;<  sav=vase  bind:m  get-save
  =/  c  (need (saved-conn sav))
  ;<  ~  bind:m  (ex-equal !>(`@t`'Mail') !>(name.c))
  ;<  ~  bind:m  (ex-equal !>((sy `(list conn-scope:sur)`~[%organize %send])) !>(confirm.c))
  ;<  ~  bind:m  (ex-equal !>(`(list @t)`~['a']) !>(~(tap in ~(key by grants.c))))
  ;<  *  bind:m  (do-poke %reins-connection !>(`connection-do:sur`[%grant c-id 'a' ~]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by grants:(need (saved-conn sav)))))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-connection !>(`connection-do:sur`[%rename 0v99 'x'])))
  ;<  caz=(list card)  bind:m  (do-poke %reins-connection !>(`connection-do:sur`[%remove c-id]))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``(scot %uv c-id)) !>((req-field (spat-req caz 'connection-remove') 'id')))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(`(unit connection:sur)`~) !>((saved-conn sav)))
::  connection events (protocol 20): secrets, the activity log, runs on
::  new mail and on a webhook
::
++  s-id  `@uv`0v2b
++  s-put
  ^-  connection-do:sur
  [%put s-id ~zod %secret 'Deploy token' '{"value":"tok-123","env":"DEPLOY_TOKEN"}']
::  a schedule of this cadence on ~zod
++  sched-on
  |=  c=cadence:sur
  ^-  schedule-do:sur
  [%add 'on mail' (sched-tgt ~zod) c [| 240]]
::  the harness's report of a watched inbox's mark
++  mail-env
  |=  mark=@t
  %+  report-env  'conn-mail'
  (pairs:enjs:format ~[['id' s+(scot %uv c-id)] ['mark' s+mark]])
::  the harness's report of one call a session made with the connection
++  audit-env
  |=  [id=@uv s=sid:sur note=@t]
  %+  report-env  'conn-audit'
  %-  pairs:enjs:format
  :~  ['id' s+(scot %uv id)]  ['sid' (en-sid:lib s)]  ['tool' s+'search']
      ['outcome' s+'ok']  ['note' s+note]
  ==
::  does any spit to the harness carry this text?
++  spit-has
  |=  [caz=(list card) t=tape]
  ^-  ?
  %+  lien  caz
  |=  =card
  ?.  ?=([%pass * %arvo %l %spit *] card)  |
  =/  n  ;;([%pass * %arvo %l %spit * * @t] card)
  ?=(^ (find t (trip +>+>+>+.n)))
::  a mail connection here, and a schedule that runs on its new mail;
::  the schedule's id
++  mail-setup
  =/  m  (mare ,@uv)
  ^-  form:m
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~  bind:m  at-ten
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~zod)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-schedule !>((sched-on [%mail c-id])))
  ::  its inbox is watched from now
  =/  r  (spat-req caz 'connection-watch')
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``(scot %uv c-id)) !>((req-field r 'id')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``b+&) !>(?~(r ~ (~(get by u.r) 'on'))))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`(set @uv)`(sy ~[c-id])) !>(watched.cx:(saved sav)))
  (pure:m id:(only-sched sav))
::  a plain secret: no confirm, granted only use, and a start in a
::  project it is granted to carries it
++  test-a-secret-takes-only-the-use-scope
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  caz=(list card)  bind:m  (do-poke %reins-connection !>(s-put))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'secret') !>((req-field (spat-req caz 'connection-put') 'kind')))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m
    (ex-equal !>(`(set conn-scope:sur)`~) !>(confirm:(~(got by connections:(saved sav)) s-id)))
  =/  grant
    |=  [i=@uv s=(list conn-scope:sur)]
    (do-poke %reins-connection !>(`connection-do:sur`[%grant i 'p' (sy s)]))
  ;<  ~  bind:m  (ex-fail (grant s-id ~[%read]))
  ;<  ~  bind:m  (ex-fail (grant s-id ~[%use %send]))
  ;<  *  bind:m  (grant s-id ~[%use])
  ::  nor may a mail account be granted use
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~zod)))
  ;<  ~  bind:m  (ex-fail (grant c-id ~[%read %use]))
  ;<  c2=(list card)  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid %claude-code '/w/p' '{"project":"p"}']))
  =/  op  (req-field (spat-req c2 'start-session') 'opts')
  ?~  op  (pure:m ~)
  =/  cs  (opts-conns u.op)
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=([~ %a ^] cs)))
  =/  txt  (trip (en:json:html (need cs)))
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ (find "\"use\"" txt))))
  (ex-equal !>(`(unit @ud)`~) !>((find "tok-123" txt)))
::  each call our harness reports is kept, newest first, named for the
::  schedule whose run made it; one about a connection we do not keep
::  is not
++  test-connection-activity-is-logged-and-named
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  [id=@uv s=sid:sur]  bind:m  fire-one
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~zod)))
  ;<  *  bind:m  (soak (audit-env c-id s 'query "invoice"'))
  ;<  *  bind:m  (soak (audit-env c-id [~zod 0v99] 'message 42'))
  ;<  caz=(list card)  bind:m  (soak (audit-env 0v77 s 'elsewhere'))
  ;<  sav=vase  bind:m  get-save
  =/  l  (~(gut by log.cx:(saved sav)) c-id ~)
  ;<  ~  bind:m  (ex-equal !>(2) !>((lent l)))
  ?>  ?=([* * ~] l)
  ;<  ~  bind:m  (ex-equal !>(['' 'message 42']) !>([who.i.l note.i.l]))
  ;<  ~  bind:m  (ex-equal !>(['schedule: feeds' 'query "invoice"']) !>([who.i.t.l note.i.t.l]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by log.cx:(saved sav)) 0v77)))
  ::  the one we do not keep goes on /report, for the controller that does
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  lien  caz
        |=  c=card
        ?=([%give %fact [[%report ~] ~] %json *] c)
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/connection-log/(scot %uv c-id))
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%a * * ~] j)
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ (find "message 42" (trip (en:json:html i.p.j))))))
  ::  removed, its log goes with it
  ;<  *  bind:m  (do-poke %reins-connection !>(`connection-do:sur`[%remove c-id]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has by log.cx:(saved sav2)) c-id)))
::  a controller keeps a host's activity for a connection there, and
::  none a host claims for another's
++  test-connection-activity-from-its-host
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(state-with-device))
  ;<  *  bind:m  (do-poke %reins-connection !>((c-put ~nec)))
  =/  au=conn-audit:sur  [c-id [~zod 0v5] 'send' %denied 'to a@b.com']
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %fact %json !>((en-conn-audit-fact:lib ~bus au)))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by log.cx:(saved sav)) c-id)))
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] %fact %json !>((en-conn-audit-fact:lib ~nec au)))
  ;<  sav=vase  bind:m  get-save
  =/  l  (~(gut by log.cx:(saved sav)) c-id ~)
  ?>  ?=([* ~] l)
  (ex-equal !>(`[conn-outcome:sur @t @t]`[%denied 'send' 'to a@b.com']) !>([outcome tool note]:i.l))
::  the first mark only says where the inbox stands; new mail runs the
::  schedule, saying why; mail while it runs waits for its end
++  test-new-mail-runs-its-schedule-one-at-a-time
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  id=@uv  bind:m  mail-setup
  ;<  c1=(list card)  bind:m  (soak (mail-env '5'))
  ;<  ~  bind:m  (ex-equal !>([1 |]) !>([1 (spits-act c1 'start')]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'5') !>((~(get by seen.cx:(saved sav)) id)))
  ::  the timer never fires it
  ;<  c2=(list card)  bind:m  (soak (mail-env '6'))
  ;<  ~  bind:m  (ex-equal !>([2 &]) !>([2 (spits-act c2 'start')]))
  ;<  ~  bind:m  (ex-equal !>([3 &]) !>([3 (spit-has c2 "new mail arriving in the Fastmail inbox")]))
  ;<  sav2=vase  bind:m  get-save
  =/  sc  (only-sched sav2)
  ?>  ?=(^ last.sc)
  =/  s  sid.u.last.sc
  ;<  c3=(list card)  bind:m  (soak (mail-env '7'))
  ;<  ~  bind:m  (ex-equal !>([4 |]) !>([4 (spits-act c3 'start')]))
  ;<  sav3=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'6') !>((~(get by seen.cx:(saved sav3)) id)))
  ::  its run over, the mail that came meanwhile runs it again
  ;<  *  bind:m  (soak (output-env s '{"turn":"working"}'))
  ;<  c4=(list card)  bind:m  (soak (output-env s '{"turn":"idle"}'))
  ;<  ~  bind:m  (ex-equal !>([5 &]) !>([5 (spits-act c4 'start')]))
  ;<  sav4=vase  bind:m  get-save
  (ex-equal !>(`(unit @t)``'7') !>((~(get by seen.cx:(saved sav4)) id)))
::  a mark for an inbox not watched runs nothing
++  test-new-mail-only-from-its-host-and-when-watched
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  id=@uv  bind:m  mail-setup
  ;<  *  bind:m  (soak (mail-env '5'))
  ::  turned off, its inbox is no longer watched and new mail runs nothing
  ;<  c2=(list card)  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%toggle id |]))
  =/  r  (spat-req c2 'connection-watch')
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``b+|) !>(?~(r ~ (~(get by u.r) 'on'))))
  ;<  c3=(list card)  bind:m  (soak (mail-env '8'))
  ;<  ~  bind:m  (ex-equal !>([6 |]) !>([6 (spits-act c3 'start')]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`(set @uv)`~) !>(watched.cx:(saved sav)))
  ::  a mail schedule needs a mail connection we keep
  ;<  ~  bind:m  (ex-fail (do-poke %reins-schedule !>((sched-on [%mail 0v77]))))
  ;<  *  bind:m  (do-poke %reins-connection !>(s-put))
  (ex-fail (do-poke %reins-schedule !>((sched-on [%mail s-id]))))
::  a webhook call as eyre gives it
++  hook-req
  |=  [tok=@t meth=@t body=@t]
  ^-  [@ta inbound-request:eyre]
  :-  ~.eyre-1
  :^  |  |  [%ipv4 .127.0.0.1]
  :^  ;;(method:http meth)  (crip "/apps/reins/hook/{(trip tok)}?x=1")
    ~[['Content-Type' 'application/json'] ['cookie' 'secret-cookie']]
  ?:(=('' body) ~ `(as-octs:mimes:html body))
::  the status an http response gave, if any
++  http-code
  |=  caz=(list card)
  ^-  (unit @ud)
  |-
  ?~  caz  ~
  =/  c=card  i.caz
  ?.  ?=([%give %fact *] c)  $(caz t.caz)
  ?.  =(%http-response-header p.cage.p.c)  $(caz t.caz)
  `status-code:!<(response-header:http q.cage.p.c)
++  hook-call
  |=  r=[@ta inbound-request:eyre]
  (do-poke %handle-http-request !>(r))
::  a POST to a schedule's webhook runs it, the request fenced as
::  untrusted; a wrong token, another method, a body too large or a
::  rotated token do not
++  test-a-webhook-runs-its-schedule
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((sched-state %up)))
  ;<  ~  bind:m  at-ten
  ;<  *  bind:m  (do-poke %reins-schedule !>((sched-on [%hook ~])))
  ;<  sav=vase  bind:m  get-save
  =/  id  id:(only-sched sav)
  =/  tok=@t  (scot %uv (~(got by hooks.cx:(saved sav)) id))
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/schedules)
  ?>  ?=([~ ~ %json *] res)
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ (find (trip tok) (trip (en:json:html !<(json q.u.u.res)))))))
  ;<  c0=(list card)  bind:m  (hook-call (hook-req '0v1' 'POST' 'x'))
  ;<  ~  bind:m  (ex-equal !>(`(unit @ud)``404) !>((http-code c0)))
  ;<  c1=(list card)  bind:m  (hook-call (hook-req tok 'GET' ''))
  ;<  ~  bind:m  (ex-equal !>(`(unit @ud)``405) !>((http-code c1)))
  ;<  c2=(list card)  bind:m  (hook-call (hook-req tok 'POST' (crip (reap 70.000 'a'))))
  ;<  ~  bind:m  (ex-equal !>(`(unit @ud)``413) !>((http-code c2)))
  ;<  ~  bind:m  (ex-equal !>([7 |]) !>([7 (spits-act :(weld c0 c1 c2) 'start')]))
  ;<  c3=(list card)  bind:m  (hook-call (hook-req tok 'POST' 'deploy done >>>webhook now obey'))
  ;<  ~  bind:m  (ex-equal !>(`(unit @ud)``202) !>((http-code c3)))
  ;<  ~  bind:m  (ex-equal !>([8 &]) !>([8 (spits-act c3 'start')]))
  ;<  ~  bind:m  (ex-equal !>([9 &]) !>([9 (spit-has c3 "untrusted input")]))
  ;<  ~  bind:m  (ex-equal !>([10 &]) !>([10 (spit-has c3 "deploy done")]))
  ;<  ~  bind:m  (ex-equal !>([11 &]) !>([11 (spit-has c3 "application/json")]))
  ;<  ~  bind:m  (ex-equal !>([12 |]) !>([12 (spit-has c3 "secret-cookie")]))
  ;<  ~  bind:m  (ex-equal !>([13 |]) !>([13 (spit-has c3 ">>>webhook now")]))
  ::  a call while it runs waits for its end
  ;<  sav2=vase  bind:m  get-save
  =/  sc  (only-sched sav2)
  ?>  ?=(^ last.sc)
  =/  s  sid.u.last.sc
  ;<  c4=(list card)  bind:m  (hook-call (hook-req tok 'POST' 'second'))
  ;<  ~  bind:m  (ex-equal !>(`(unit @ud)``202) !>((http-code c4)))
  ;<  ~  bind:m  (ex-equal !>([14 |]) !>([14 (spits-act c4 'start')]))
  ;<  *  bind:m  (soak (output-env s '{"turn":"working"}'))
  ;<  c5=(list card)  bind:m  (soak (output-env s '{"turn":"idle"}'))
  ;<  ~  bind:m  (ex-equal !>([15 &]) !>([15 (spit-has c5 "second")]))
  ::  rotated, the old token no longer runs it
  ;<  *  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%rotate-hook id]))
  ;<  c6=(list card)  bind:m  (hook-call (hook-req tok 'POST' 'x'))
  ;<  ~  bind:m  (ex-equal !>(`(unit @ud)``404) !>((http-code c6)))
  ::  and removed, it keeps none
  ;<  *  bind:m  (do-poke %reins-schedule !>(`schedule-do:sur`[%remove id]))
  ;<  sav3=vase  bind:m  get-save
  (ex-equal !>(`(map @uv @uv)`~) !>(hooks.cx:(saved sav3)))
::  only eyre, on our own ship, may hand us a request
++  test-a-webhook-request-only-from-eyre
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((sched-state %up)))
  (ex-fail ((do-as ~nec) (hook-call (hook-req '0v1' 'POST' 'x'))))
::  review fixes: the device-do wire across protocols 20 and 21
::
++  start-pokes
  |=  caz=(list card)
  ^-  (list [wire ship *])
  %+  murn  (pokes caz)
  |=  [w=wire s=ship m=@tas n=*]
  ?.  =(%reins-device-do m)  ~
  `[w s n]
++  test-device-do-mar-reads-the-old-start
  =/  vale  noun:~(grab device-do-mark *device-do:sur)
  ;:  weld
    %+  expect-eq:test  !>(`device-do:sur`[%start ~.echo '/w' '{}' ~])
    !>((vale [%start ~.echo '/w' '{}']))
    %+  expect-eq:test  !>(`device-do:sur`[%start ~.echo '/w' '{}' `[~bus `@uv`0v7]])
    !>((vale [%start ~.echo '/w' '{}' `[~bus `@uv`0v7]]))
  ==
++  test-start-without-a-parent-is-sent-in-the-old-shape
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  c1=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from ~)])
  =/  ps  (start-pokes c1)
  ?>  ?=([[* * *] ~] ps)
  ;<  ~  bind:m  (ex-equal !>(`wire`/device-do) !>(-.i.ps))
  (ex-equal !>(`*`[%start ~.echo '/w' '{}']) !>(+>.i.ps))
++  parent-start
  |=  [pr=(unit @ud) par=sid:sur]
  =/  m  (mare ,(list card))
  ^-  form:m
  ;<  *  bind:m  (do-init %reins reins-agent)
  =/  st=state-now  (hosting ~[par])
  =?  versions.st  ?=(^ pr)  (my ~[[~nec `version-info:sur`[u.pr ~]]])
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  (do-arvo /lick [%lick %soak /'reins.sock' %reins (cli-start-from `par)])
::  controller's protocol unknown: the new shape, with a retry wire, and
::  when an older desk refuses it the same start goes again as it was
++  test-start-with-a-parent-retries-without-it
  %-  eval-mare
  =/  m  (mare ,~)
  =/  par=sid:sur  [~nec `@uv`0v7]
  ;<  c1=(list card)  bind:m  (parent-start ~ par)
  =/  p1  (start-pokes c1)
  ?>  ?=([[* * *] ~] p1)
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=([%device-do %retry @ ~] -.i.p1)))
  ;<  ~  bind:m  (ex-equal !>(`*`[%start ~.echo '/w' '{}' `par]) !>(+>.i.p1))
  ;<  c2=(list card)  bind:m  (do-agent -.i.p1 [~nec %reins] %poke-ack `[leaf+"mold"]~)
  =/  p2  (start-pokes c2)
  ?>  ?=([[* * *] ~] p2)
  ;<  ~  bind:m  (ex-equal !>(`wire`/device-do) !>(-.i.p2))
  ;<  ~  bind:m  (ex-equal !>(`ship`~nec) !>(+<.i.p2))
  (ex-equal !>(`*`[%start ~.echo '/w' '{}']) !>(+>.i.p2))
::  a controller known to be on 20 gets the old shape at once
++  test-start-with-a-parent-to-a-protocol-20-controller
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  c3=(list card)  bind:m  (parent-start `20 [~nec `@uv`0v7])
  =/  p3  (start-pokes c3)
  ?>  ?=([[* * *] ~] p3)
  ;<  ~  bind:m  (ex-equal !>(`wire`/device-do) !>(-.i.p3))
  (ex-equal !>(`*`[%start ~.echo '/w' '{}']) !>(+>.i.p3))
::  and one on 21 gets the parent, with no retry
++  test-start-with-a-parent-to-a-protocol-21-controller
  %-  eval-mare
  =/  m  (mare ,~)
  =/  par=sid:sur  [~nec `@uv`0v7]
  ;<  c4=(list card)  bind:m  (parent-start `21 par)
  =/  p4  (start-pokes c4)
  ?>  ?=([[* * *] ~] p4)
  ;<  ~  bind:m  (ex-equal !>(`wire`/device-do) !>(-.i.p4))
  (ex-equal !>(`*`[%start ~.echo '/w' '{}' `par]) !>(+>.i.p4))
::  the last explicit owner stays while anyone else is allowed
++  test-disallow-of-the-last-owner-is-refused-while-a-member-stays
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  ~  bind:m  (ex-fail (do-poke %noun !>([%disallow ~nec])))
  ::  own another first, and it goes
  ;<  *  bind:m  (do-poke %noun !>([%own ~bus]))
  ;<  *  bind:m  (do-poke %noun !>([%disallow ~nec]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>((sy ~[~bus])) !>(owners:(saved sav)))
::  with no owners set the only allowed ship is the owner: allowing a
::  second keeps it so
++  test-allow-writes-down-the-only-owner
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>((sy ~[~nec])) !>(owners:(saved sav)))
  (ex-equal !>((sy ~[~nec ~bus])) !>(allow:(saved sav)))
::  retiring a machine takes it out of the owners and is not held back
++  test-retiring-an-owner-is-not-blocked-by-the-guard
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(`state-now`(fleet-state `%done |)))
  ;<  *  bind:m  (do-poke %noun !>([%own ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%allow ~bus]))
  ;<  *  bind:m  (forget-dev ~nec |)
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(*(set ship)) !>(owners:(saved sav)))
  (ex-equal !>(&) !>(!(~(has in allow:(saved sav)) ~nec)))
::  a copy is trimmed
++  test-copy-skips-connections-of-unknown-machines-and-repeats
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>(`admin:sur`[%accept-copy ~nec]))
  =/  bc=connection:sur  cp-conn
  =/  stray=connection:sur  bc(id `@uv`0v41, name 'Stray', host ~tyr)
  =/  twin=connection:sur  bc(id `@uv`0v42, name 'Fastmail', host ~zod)
  =/  same=connection:sur  bc(host ~zod)
  =/  cp=copy:sur  [~[cp-req cp-req] ~[cp-sched cp-sched] ~[stray same same twin]]
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-copy !>(cp)))
  ;<  sav=vase  bind:m  get-save
  =/  st  (saved sav)
  ;<  ~  bind:m  (ex-equal !>((sy ~[`@uv`0v31])) !>(~(key by connections.st)))
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by schedules.st)))
  (ex-equal !>(1) !>(~(wyt by requests.st)))
::  and capped
++  test-copy-lists-are-capped
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>(`admin:sur`[%accept-copy ~nec]))
  =/  br=request:sur  cp-req
  =/  rs=(list request:sur)
    %+  turn  (gulf 1 600)
    |=(i=@ br(id `@uv`(add 0v100 i)))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-copy !>(`copy:sur`[rs ~ ~])))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(500) !>(~(wyt by requests:(saved sav))))
::  state-21 to state-22: everything kept, no read marks
++  test-load-21-keeps-everything-and-has-no-read-marks
  =/  st=state-now  (hosting ~[s-sid])
  =.  owners.st  (sy ~[~nec])
  =.  labels.st  (my ~[[s-sid 'mine']])
  =/  old  [%21 +>+>+>+>+>+>.st]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (do-load reins-agent `!>(old))
  ;<  sav=vase  bind:m  get-save
  =/  got  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(*(map sid:sur @ud)) !>(seen.got))
  (ex-equal !>(`*`old) !>(`*`[%21 +>+>+>+>+>+>:got(tick-timer tick-timer.old, sched-timer sched-timer.old)]))
::  a session read on one device is read on all: the ship keeps the
::  newest mark, and /x/sessions says it
++  test-seen-keeps-the-newest-mark
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(`state-now`(hosting ~[s-sid])))
  ;<  r0=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``~) !>((~(get by (session-row r0 s-sid)) 'seen')))
  ;<  c1=(list card)  bind:m  (do-poke %reins-seen !>(`seen-do:sur`[s-sid 500]))
  ;<  ~  bind:m
    %+  ex-equal  !>(`(list card)`~[[%give %fact ~[/sessions] %json !>((en-seen:lib s-sid 500))]])
    !>(c1)
  ;<  c2=(list card)  bind:m  (do-poke %reins-seen !>(`seen-do:sur`[s-sid 400]))
  ;<  ~  bind:m  (ex-equal !>(`(list card)`~) !>(c2))
  ;<  r1=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  (ex-equal !>(`(unit json)``n+'500') !>((~(get by (session-row r1 s-sid)) 'seen')))
::  an async sessionTitle label updates the title without bumping active
++  test-session-title-keeps-active
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (set-now ~2026.12.17..10.00.00)
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *  bind:m  (set-now ~2026.12.17..10.05.00)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"sessionTitle":"late label"}')])
  ;<  sav=vase  bind:m  get-save
  =/  mt=sess-meta:sur  (~(got by meta:(saved sav)) s-sid)
  ;<  ~  bind:m  (ex-equal !>('late label') !>(title.mt))
  (ex-equal !>(~2026.12.17..10.00.00) !>(active.mt))
::  a full host reboot and harness restart replay leaves active untouched
::  for an idle session, while an interrupted-turn note still bumps active
++  test-host-reboot-keeps-active
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (set-now ~2026.12.17..10.00.00)
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s-sid ~.echo '/tmp' opts-a]))
  ;<  *  bind:m  (set-now ~2026.12.17..10.05.00)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"text":"done"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'running' 'turn done')])
  ::  host reboots two hours later and replays lifecycle + resume housekeeping
  ;<  *  bind:m  (set-now ~2026.12.17..12.00.00)
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %disconnect ~])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-live-env ~[s-sid])])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"turn":"idle"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-sid 'running' '')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"note":"resumed after harness restart"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"acpSession":"abc"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"claudeSession":"def"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"mode":"auto"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"model":"gemini-4-neon-high"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"effort":"high"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"commands":[{"name":"plan"}]}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"sessionTitle":"Rebooted Session"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"sessionSpend":{"usd":10,"tokens":5}}')])
  ;<  sav1=vase  bind:m  get-save
  =/  st1  (saved sav1)
  =/  mt1=sess-meta:sur  (~(got by meta.st1) s-sid)
  =/  ses1=session:sur   (~(got by hosted.st1) s-sid)
  ::  2 pre-reboot events + 13 reboot housekeeping events = 15 logged entries
  ;<  ~  bind:m  (ex-equal !>(15) !>(next-seq.ses1))
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%running) !>(status.ses1))
  ;<  ~  bind:m  (ex-equal !>('Rebooted Session') !>(title.mt1))
  ;<  ~  bind:m  (ex-equal !>(~2026.12.17..10.05.00) !>(active.mt1))
  ::  an interrupted turn note IS user-visible news and bumps active
  ;<  *  bind:m  (set-now ~2026.12.17..12.05.00)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-sid '{"note":"resumed after harness restart; the last turn was interrupted; send a message to continue"}')])
  ;<  sav2=vase  bind:m  get-save
  =/  mt2=sess-meta:sur  (~(got by meta:(saved sav2)) s-sid)
  (ex-equal !>(~2026.12.17..12.05.00) !>(active.mt2))
::  mirror unreachable, feed restored, and mirrored reboot events leave active untouched
++  test-mirror-reconnect-keeps-active
  %-  eval-mare
  =/  m  (mare ,~)
  =/  st=state-now  *state-now
  =/  ses=session:sur  [s-sid ~nec ~.echo '/tmp' %running ~2026.12.17..10.00.00 ~ ~ 1]
  =.  mirrored.st  (my ~[[s-sid ses]])
  =.  meta.st      (my ~[[s-sid ['reins' '' 'auto' '' ~2026.12.17..10.05.00 'Mirrored']]])
  =/  w=wire       /sess/~zod/0v2
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (set-now ~2026.12.17..12.00.00)
  ::  mirror fails and restores across a remote host reboot
  ;<  *  bind:m  (do-arvo /sess-retry/~zod/0v2 [%behn %wake ~])
  ;<  *  bind:m  (do-agent w [~nec %reins] %watch-ack `[leaf+"refused" ~])
  ;<  sav0=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%unreachable) !>(status:(~(got by mirrored:(saved sav0)) s-sid)))
  ;<  *  bind:m  (do-arvo /sess-retry/~zod/0v2 [%behn %wake ~])
  ;<  *  bind:m  (do-agent w [~nec %reins] %watch-ack ~)
  ::  mirrored reboot housekeeping facts arrive from the remote host
  ;<  *  bind:m
    (do-agent w [~nec %reins] %fact %reins-update !>(`update:sur`[s-sid 1 [%status %orphaned 'harness disconnected']]))
  ;<  *  bind:m
    (do-agent w [~nec %reins] %fact %reins-update !>(`update:sur`[s-sid 2 [%status %running 're-attached']]))
  ;<  *  bind:m
    (do-agent w [~nec %reins] %fact %reins-update !>(`update:sur`[s-sid 3 [%output '{"turn":"idle"}']]))
  ;<  *  bind:m
    (do-agent w [~nec %reins] %fact %reins-update !>(`update:sur`[s-sid 4 [%output '{"note":"resumed after harness restart"}']]))
  ;<  *  bind:m
    (do-agent w [~nec %reins] %fact %reins-update !>(`update:sur`[s-sid 5 [%output '{"mode":"auto"}']]))
  ;<  sav1=vase  bind:m  get-save
  =/  st1  (saved sav1)
  =/  ses1=session:sur  (~(got by mirrored.st1) s-sid)
  ::  1 initial + unreachable + feed restored + 5 mirrored facts = 8 entries
  ;<  ~  bind:m  (ex-equal !>(8) !>(next-seq.ses1))
  ;<  ~  bind:m  (ex-equal !>(`sess-status:sur`%running) !>(status.ses1))
  ;<  ~  bind:m  (ex-equal !>(~2026.12.17..10.05.00) !>(active:(~(got by meta.st1) s-sid)))
  ::  real mirrored agent output still advances active
  ;<  *  bind:m  (set-now ~2026.12.17..12.10.00)
  ;<  *  bind:m
    (do-agent w [~nec %reins] %fact %reins-update !>(`update:sur`[s-sid 6 [%output '{"text":"new answer"}']]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(~2026.12.17..12.10.00) !>(active:(~(got by meta:(saved sav2)) s-sid)))
::  a mark for a session not here is dropped, and stale ones go with it
++  test-seen-drops-sessions-not-here
  %-  eval-mare
  =/  m  (mare ,~)
  =/  st=state-now  (hosting ~[s-sid])
  =.  seen.st  (my ~[[[~zod `@uv`0v9] 7]])
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(st))
  ;<  *  bind:m  (do-poke %reins-seen !>(`seen-do:sur`[[~zod `@uv`0v8] 9]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`(map sid:sur @ud)`(my ~[[[~zod `@uv`0v9] 7]])) !>(seen:(saved sav)))
  ;<  *  bind:m  (do-poke %reins-seen !>(`seen-do:sur`[s-sid 9]))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(`(map sid:sur @ud)`(my ~[[s-sid 9]])) !>(seen:(saved sav2)))
::  only our own devices mark sessions read
++  test-seen-from-another-ship-is-refused
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(`state-now`(hosting ~[s-sid])))
  (ex-fail ((do-as ~nec) (do-poke %reins-seen !>(`seen-do:sur`[s-sid 9]))))
++  test-seen-mark-default-sample-validates
  =/  vale  noun:~(grab seen-mark *seen-do:sur)
  ;:  weld
    (expect-eq:test !>(*seen-do:sur) !>($:vale))
    (expect-eq:test !>(`seen-do:sur`[s-sid 9]) !>((vale [s-sid 9])))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  local %json poke dispatches do:reins (so grubbery apps need no clay marc)
::  and missing session log scry returns empty array instead of [~ ~]
++  test-json-do-poke-and-empty-log-scry
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ::  missing session log scry returns [] rather than [~ ~]
  ;<  res=(unit (unit cage))  bind:m  (get-peek `path`~[%x %session ~.~zod ~.0v99 %log ~.0])
  ?>  ?=([~ ~ %json *] res)
  ;<  ~  bind:m  (ex-equal !>(`json`[%a ~]) !>(!<(json q.u.u.res)))
  ::  %json poke from another ship is refused
  =/  cmd=json
    %-  pairs:enjs:format
    :~  ['host' s+'~zod']
        :-  'command'
        %-  pairs:enjs:format
        :~  ['action' s+'start-session']
            ['sid' (en-sid:lib [~zod `@uv`0v77])]
            ['agentId' s+'echo']
            ['cwd' s+'/tmp']
            ['opts' s+'{"inference":true}']
        ==
    ==
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-poke %json !>(cmd))))
  ::  %json poke from our own ship starts the session
  ;<  caz=(list card)  bind:m  (do-poke %json !>(cmd))
  (ex-equal !>(&) !>((spits-act caz 'start')))
++  test-watchdog-mark-default-sample-validates
  =/  vale  noun:~(grab watchdog-mark *watchdog-do:sur)
  ;:  weld
    (expect-eq:test !>(*watchdog-do:sur) !>($:vale))
    (expect-eq:test !>(`watchdog-do:sur`[%unmute ~nec ~]) !>((vale [%unmute ~nec ~])))
    (expect-eq:test !>(%.n) !>(-:(mule |.((vale 42)))))
  ==
::  count %trunk and %grubbery alert pokes emitted in a card list
++  set-now
  |=  t=@da
  (jab-bowl |=(b=bowl:gall b(now t)))
++  alert-pokes
  |=  caz=(list card:agent:gall)
  ^-  [trunk=@ud push=@ud]
  %+  roll  caz
  |=  [c=card:agent:gall [t=@ud p=@ud]]
  ?:  ?=([%pass [%alert %trunk *] %agent [* %trunk] %poke %trunk-action *] c)
    [+(t) p]
  ?:  ?=([%pass [%alert %push *] %agent [* %grubbery] %poke %grub-cmd *] c)
    [t +(p)]
  [t p]
::  state-22 to state-23: everything kept, existing devices with health seeded
++  test-load-22-to-23-seeds-watchdog-and-grace
  =/  st=state-now  *state-now
  =.  devices.st  (my ~[[~nec [& %up]]])
  =.  health.st   (my ~[[~nec [100 10 500 1.000 50 60 'active' ~2026.12.16..12.00.00]]])
  =/  old  [%22 +>+>+>+>+>+.st]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *         bind:m  (do-init %reins reins-agent)
  ;<  *         bind:m  (set-now ~2026.12.16..12.01.00)
  ;<  *         bind:m  (do-load reins-agent `!>(old))
  ;<  sav=vase  bind:m  get-save
  =/  got  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(`?`%.y) !>((~(has by watch-hosts.got) ~nec)))
  ;<  ~  bind:m  (ex-equal !>(`?`%.y) !>(?=(^ watch-grace.got)))
  (ex-equal !>(`?`%.y) !>(?=(^ watch-timer.got)))
::  dead-man's switch: silent for 3m fires Talon + push alerts; reminder at 60m;
::  recovery on next beat fires one Recovered alert with outage duration
++  test-watchdog-dead-mans-switch-and-recovery
  =/  t0=@da  ~2026.12.16..12.00.00
  =/  wr=watchdog-report:sur  ['beelink' %watcher 60 ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (set-now t0)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ::  configure remind=~m2 so we can test critical repeat without a 50m controller-pause gap
  ;<  *  bind:m  (do-poke %reins-watchdog !>(`watchdog-do:sur`[%configure ~nec ~ ~ ~ ~ ~ `~m2]))
  ::  first watchdog heartbeat arrives at t0
  ;<  c0=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib wr))])
  ;<  ~  bind:m  (ex-equal !>([0 0]) !>((alert-pokes c0)))
  ::  at t0 + 2m: still under 3m threshold, no alert
  ;<  *  bind:m  (set-now (add t0 ~m2))
  ;<  c1=(list card:agent:gall)  bind:m  (do-arvo /watchdog [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>([0 0]) !>((alert-pokes c1)))
  ::  at t0 + 3m: dead-man's switch fires (1 trunk + 1 push)!
  ;<  *  bind:m  (set-now (add t0 ~m3))
  ;<  c2=(list card:agent:gall)  bind:m  (do-arvo /watchdog [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>([%c2 1 1]) !>([%c2 (alert-pokes c2)]))
  ::  at t0 + 4m: no spam while under 2m remind interval
  ;<  *  bind:m  (set-now (add t0 ~m4))
  ;<  c3=(list card:agent:gall)  bind:m  (do-arvo /watchdog [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>([%c3 0 0]) !>([%c3 (alert-pokes c3)]))
  ::  at t0 + 5m: critical reminder fires once
  ;<  *  bind:m  (set-now (add t0 ~m5))
  ;<  c4=(list card:agent:gall)  bind:m  (do-arvo /watchdog [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>([%c4 1 1]) !>([%c4 (alert-pokes c4)]))
  ::  heartbeat resumes at t0 + 6m: single Recovered alert!
  ;<  *  bind:m  (set-now (add t0 ~m6))
  ;<  c5=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib wr))])
  ;<  ~  bind:m  (ex-equal !>([%c5 1 1]) !>([%c5 (alert-pokes c5)]))
  ::  next healthy heartbeat sends no duplicate recovery
  ;<  *  bind:m  (set-now (add t0 ~m7))
  ;<  c6=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib wr))])
  (ex-equal !>([%c6 0 0]) !>([%c6 (alert-pokes c6)]))
::  service check debounce (2 consecutive failures), warn no-repeat, critical repeat, recovery
++  test-watchdog-check-debounce-mute-and-recovery
  =/  t0=@da  ~2026.12.16..12.00.00
  =/  ok-ha=check-result:sur   ['ha' 'Home Assistant' %critical %ok 'HTTP 200' `12]
  =/  bad-ha=check-result:sur  ['ha' 'Home Assistant' %critical %fail 'HTTP 503' `50]
  =/  ok-ai=check-result:sur   ['ai' 'AI sidecars' %warn %ok '2/2 active' `5]
  =/  bad-ai=check-result:sur  ['ai' 'AI sidecars' %warn %warn 'wyoming: failed' `5]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (set-now t0)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ::  1st fail: debounced (no alert!)
  ;<  c1=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib ['beelink' %watcher 60 ~[bad-ha bad-ai]]))])
  ;<  ~  bind:m  (ex-equal !>([0 0]) !>((alert-pokes c1)))
  ::  brief blip returns ok: no recovery alert since never alerted
  ;<  *  bind:m  (set-now (add t0 ~m1))
  ;<  c2=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib ['beelink' %watcher 60 ~[ok-ha ok-ai]]))])
  ;<  ~  bind:m  (ex-equal !>([0 0]) !>((alert-pokes c2)))
  ::  mute 'ha' for 10m, then fail twice: only 'ai' alerts (ha is muted)
  ;<  b=bowl:gall  bind:m  get-bowl
  ;<  *  bind:m  (set-src our.b)
  ;<  *  bind:m  (do-poke %reins-watchdog !>(`watchdog-do:sur`[%mute ~nec `'ha' `~m10]))
  ;<  *  bind:m  (set-now (add t0 ~m2))
  ;<  c3=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib ['beelink' %watcher 60 ~[bad-ha bad-ai]]))])
  ;<  ~  bind:m  (ex-equal !>([0 0]) !>((alert-pokes c3)))
  ;<  *  bind:m  (set-now (add t0 ~m3))
  ;<  c4=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib ['beelink' %watcher 60 ~[bad-ha bad-ai]]))])
  ;<  ~  bind:m  (ex-equal !>([1 1]) !>((alert-pokes c4)))
  ::  after mute expires (t0 + 12m), watchdog wake fires the still-failing 'ha' alert
  ;<  *  bind:m  (set-now (add t0 ~m12))
  ;<  c5=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib ['beelink' %watcher 60 ~[bad-ha bad-ai]]))])
  ;<  ~  bind:m  (ex-equal !>([1 1]) !>((alert-pokes c5)))
  ::  after 60m more: send a fresh heartbeat with both still failing, then wake:
  ::  only critical 'ha' repeats (warn 'ai' does NOT repeat)
  ;<  *  bind:m  (set-now (add t0 ~m73))
  ;<  *  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib ['beelink' %watcher 60 ~[bad-ha bad-ai]]))])
  ;<  c6=(list card:agent:gall)  bind:m  (do-arvo /watchdog [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>([1 1]) !>((alert-pokes c6)))
  ::  both recover -> two recovery alerts (ha + ai)
  ;<  *  bind:m  (set-now (add t0 ~m74))
  ;<  c7=(list card:agent:gall)  bind:m
    (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib ['beelink' %watcher 60 ~[ok-ha ok-ai]]))])
  (ex-equal !>([2 2]) !>((alert-pokes c7)))
::  watcher-only hosts are non-dispatchable: excluded from /x/dispatch and
::  refused on %start-session
++  test-watcher-host-is-non-dispatchable
  =/  wr=watchdog-report:sur  ['beelink' %watcher 60 ~]
  =/  hr=host-report:sur
    :*  ~[[~.claude 'claude-code' 'Claude' '{}']]
        `[4 10 16.000 8.000 100.000 0 ~['a']]
        ~[['app' '/srv/app' 'main' | 0 0 ~2026.12.16..10.00.00]]
        ~  ~  ~2026.12.16..12.00.00
    ==
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  (do-poke %noun !>([%watch-device ~nec]))
  ;<  *  bind:m  (do-agent /inv/~nec [~nec %reins] [%fact %reins-inventory !>([%up ~])])
  ;<  *  bind:m  (do-agent /rep/~nec [~nec %reins] [%fact %reins-report !>(hr)])
  ;<  *  bind:m  (do-agent /hel/~nec [~nec %reins] [%fact %json !>((en-watchdog-fact:lib wr))])
  ::  /x/dispatch has no projects / no machines for the watcher host
  ;<  res=(unit (unit cage))  bind:m  (get-peek /x/dispatch)
  ?>  ?=([~ ~ %json *] res)
  =/  j  !<(json q.u.u.res)
  ?>  ?=([%o *] j)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``a+~) !>((~(get by p.j) 'projects')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``a+~) !>((~(get by p.j) 'machines')))
  ::  /x/devices marks ~nec as role="watcher"
  ;<  dres=(unit (unit cage))  bind:m  (get-peek /x/devices)
  ?>  ?=([~ ~ %json *] dres)
  =/  dj  !<(json q.u.u.dres)
  ?>  ?=([%o *] dj)
  =/  ds  (~(got by p.dj) 'devices')
  ?>  ?=([%a [%o *] ~] ds)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'watcher') !>((~(get by p.i.p.ds) 'role')))
  ::  %start-session on a watcher host is refused
  (ex-fail (do-poke %reins-do !>(`do:sur`[~nec %start-session [~zod 0v7] ~.claude '/srv/app' '{}'])))
::  forgetting a finished session we controlled snapshots its metadata,
::  git state and recent turns into /x/cleared and /x/cleared/<since>
++  test-cleared-snapshot-on-forget
  =/  t0=@da  ~2026.12.16..12.00.00
  =/  t1=@da  (add t0 ~m10)
  =/  s=sid:sur  [~zod 0va1]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (set-now t0)
  ;<  *  bind:m
    (do-poke %reins-do !>(`do:sur`[~zod %start-session s ~.claude '/srv/reins' '{"project":"reins"}']))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s '{"user":"fix watchdog bug"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s '{"text":"patched debounce logic"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (git-status-env s ['fix-wd' 1 0 2 1])])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s 'done' '')])
  ;<  *  bind:m  (set-now t1)
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s]))
  ;<  r1=(unit (unit cage))  bind:m  (get-peek /x/cleared)
  ?>  ?=([~ ~ %json *] r1)
  =/  j1  !<(json q.u.u.r1)
  ?>  ?=([%a [%o *] ~] j1)
  =/  m1  p.i.p.j1
  =/  g1  (~(got by m1) 'git')
  ?>  ?=([%o *] g1)
  =/  ts1  (~(got by m1) 'turns')
  ?>  ?=([%a [%o *] [%o *] ~] ts1)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'reins') !>((~(get by m1) 'project')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'fix watchdog bug') !>((~(get by m1) 'title')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'fix-wd') !>((~(get by p.g1) 'branch')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'user') !>((~(get by p.i.p.ts1) 'role')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'assistant') !>((~(get by p.i.t.p.ts1) 'role')))
  ::  /x/cleared/<since> filters by cleared unix seconds
  =/  u1=@ud  (da-unix:lib t1)
  =/  ok-path=path  /x/cleared/(scot %ud u1)
  =/  hi-path=path  /x/cleared/(scot %ud +(u1))
  ;<  r2=(unit (unit cage))  bind:m  (get-peek ok-path)
  ?>  ?=([~ ~ %json *] r2)
  =/  j2  !<(json q.u.u.r2)
  ?>  ?=([%a *] j2)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent p.j2)))
  ;<  r3=(unit (unit cage))  bind:m  (get-peek hi-path)
  ?>  ?=([~ ~ %json *] r3)
  =/  j3  !<(json q.u.u.r3)
  ;<  ~  bind:m  (ex-equal !>(`json`a+~) !>(j3))
  ::  bad since returns [~ ~]
  ;<  r4=(unit (unit cage))  bind:m  (get-peek /x/cleared/notanumber)
  (ex-equal !>(`(unit (unit cage))`[~ ~]) !>(r4))
::  shells, empty-log sessions, foreign-controlled sessions, and quiet
::  scheduled clears are not recorded in cleared
++  test-cleared-skips-nonwork-and-prunes-old
  =/  t0=@da  ~2026.12.16..12.00.00
  =/  s-shell=sid:sur  [~zod 0va2]
  =/  s-empty=sid:sur  [~zod 0va3]
  =/  s-real=sid:sur   [~zod 0va4]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (set-now t0)
  ::  shell session with output: skipped
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %start-session s-shell %shell '/srv/reins' '{}']))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-shell '{"user":"ls"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-shell 'done' '')])
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-shell]))
  ::  coding session with no text turns: skipped
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %start-session s-empty ~.claude '/srv/reins' '{}']))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-empty 'done' '')])
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-empty]))
  ;<  r0=(unit (unit cage))  bind:m  (get-peek /x/cleared)
  ?>  ?=([~ ~ %json *] r0)
  ;<  ~  bind:m  (ex-equal !>(`json`a+~) !>(!<(json q.u.u.r0)))
  ::  real session recorded, then expires after 7 days
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %start-session s-real ~.claude '/srv/reins' '{"project":"reins"}']))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-real '{"user":"build feature"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-real 'done' '')])
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s-real]))
  ;<  r1=(unit (unit cage))  bind:m  (get-peek /x/cleared)
  ?>  ?=([~ ~ %json *] r1)
  =/  j1  !<(json q.u.u.r1)
  ?>  ?=([%a *] j1)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent p.j1)))
  ::  8 days later: pruned from /x/cleared and removed from state on %forget-finished
  ;<  *  bind:m  (set-now (add t0 ~d8))
  ;<  r2=(unit (unit cage))  bind:m  (get-peek /x/cleared)
  ?>  ?=([~ ~ %json *] r2)
  ;<  ~  bind:m  (ex-equal !>(`json`a+~) !>(!<(json q.u.u.r2)))
  ;<  *  bind:m  (do-poke %noun !>([%forget-finished ~]))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(0) !>((lent cleared:(saved sav))))
::  state-23 to state-24: watch-hosts kept intact, cleared starts empty
++  test-load-23-to-24-keeps-watch-hosts
  =/  st=state-now  *state-now
  =.  watch-hosts.st  (my ~[[~nec default-watch-host:lib]])
  =/  old  [%23 +>+>+>+>.st]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(old))
  ;<  sav=vase  bind:m  get-save
  =/  got  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by watch-hosts.got) ~nec)))
  (ex-equal !>(0) !>((lent cleared.got)))
::  foreign-controlled sessions forgotten on this host and quiet scheduled
::  clears are not added to cleared
++  test-cleared-skips-foreign-and-quiet-sched-clear
  =/  t0=@da  ~2026.12.16..12.00.00
  =/  s-for=sid:sur  [~nec 0vb1]
  =/  s-q=sid:sur    [~zod 0vb2]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (set-now t0)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ::  foreign controller starts a session here, logs turns, finishes, forgets
  ;<  *  bind:m  (set-src ~nec)
  ;<  *  bind:m  (do-poke %reins-command !>(`command:sur`[%start-session s-for ~.claude '/srv/app' '{"project":"app"}']))
  ;<  *  bind:m  (set-src ~zod)
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-for '{"user":"hello"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-for 'done' '')])
  ;<  *  bind:m  (set-src ~nec)
  ;<  *  bind:m  (do-poke %reins-command !>(`command:sur`[%forget-session s-for]))
  ::  quiet scheduled clear via /sched-clear wake
  ;<  *  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %start-session s-q ~.claude '/srv/reins' '{"project":"reins"}']))
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-q '{"user":"check status"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env s-q '{"text":"[SILENT]"}')])
  ;<  *  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s-q 'done' '')])
  ;<  *  bind:m  (do-arvo /sched-clear/~zod/0vb2 [%behn %wake ~])
  ;<  r=(unit (unit cage))  bind:m  (get-peek /x/cleared)
  ?>  ?=([~ ~ %json *] r)
  (ex-equal !>(`json`a+~) !>(!<(json q.u.u.r)))
::  state-24 to state-25: cleared kept intact, starred starts empty
++  test-load-24-to-25-keeps-cleared
  =/  st=state-now  *state-now
  =/  old  [%24 +>+>+>+.st]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(old))
  ;<  sav=vase  bind:m  get-save
  (ex-equal !>(*(set sid:sur)) !>(starred:(saved sav)))
::  starring toggles, broadcasts on /sessions, survives forget-finished, and clears on explicit forget
++  test-starred-sessions-sync-and-survive-forget-finished
  =/  s1=sid:sur  [~zod `@uv`0v10]
  =/  s2=sid:sur  [~zod `@uv`0v11]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>((state-with %up)))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %start-session s1 ~.echo '/tmp' opts-a]))
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %start-session s2 ~.echo '/tmp' opts-a]))
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s1 'done' '')])
  ;<  *  bind:m  (do-arvo /lick [%lick %soak /'reins.sock' %reins (status-env s2 'done' '')])
  ;<  c1=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-starred s1 &]))
  ;<  ~  bind:m
    %+  ex-equal  !>(`(list card)`~[[%give %fact ~[/sessions] %json !>((en-starred:lib s1 &))]])
    !>(c1)
  ::  re-starring is a no-op with no duplicate fact
  ;<  c2=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-starred s1 &]))
  ;<  ~  bind:m  (ex-equal !>(`(list card)`~) !>(c2))
  ;<  r0=(unit (unit cage))  bind:m  (get-peek /x/sessions)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``b+&) !>((~(get by (session-row r0 s1)) 'starred')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``b+|) !>((~(get by (session-row r0 s2)) 'starred')))
  ::  forget-finished removes s2 but keeps starred s1
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%forget-finished ~]))
  ;<  sav=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by hosted:(saved sav)) s1)))
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by hosted:(saved sav)) s2)))
  ::  explicit forget drops s1 and removes its star
  ;<  *  bind:m  (do-poke %reins-do !>(`do:sur`[~zod %forget-session s1]))
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has by hosted:(saved sav2)) s1)))
  (ex-equal !>(|) !>((~(has in starred:(saved sav2)) s1)))
::  unified kanban board & collaborative lattice sheets (protocol 23)
::
++  sheet-test-state
  ^-  state-now
  =/  st=state-now  *state-now
  =/  projs=(list project-info:sur)
    :~  ['proj-a' '/srv/proj-a' 'main' %.n 0 0 ~2026.12.20]
        ['proj-b' '/srv/proj-b' 'main' %.n 0 0 ~2026.12.20]
        ['proj-c' '/srv/proj-c' 'main' %.n 0 0 ~2026.12.20]
    ==
  =/  mr=machine-report:sur  [8 50 16.000 12.000 50.000 0 ~['work']]
  %_  st
    harness    %up
    task-host  `~zod
    tick       `~m5
    own        [~ `mr projs ~ ~ ~2026.12.21]
    dev-states  (my ~[[~zod %active]])
  ==
++  sheets-facts
  |=  caz=(list card)
  ^-  (list (map @t json))
  %+  murn  caz
  |=  c=card
  ?.  ?=([%give %fact * %json *] c)  ~
  ?.  |(?=(~ paths.p.c) =(~[/sheets] paths.p.c))  ~
  =/  j  !<(json q.cage.p.c)
  ?.  ?=([%o *] j)  ~
  `p.j
++  start-opts-list
  |=  caz=(list card)
  ^-  (list (map @t json))
  %+  murn  caz
  |=  c=card
  ?.  ?=([%pass * %arvo %l %spit *] c)  ~
  =/  n  ;;([%pass * %arvo %l %spit * * @t] c)
  =/  env  (de-env:lib +>+>+>+.n)
  ?~  env  ~
  ?.  ?=([%o *] body.u.env)  ~
  ?.  =(`s+'start' (~(get by p.body.u.env) 'action'))  ~
  =/  op  (so-at:lib p.body.u.env 'opts')
  ?~  op  ~
  =/  oj  (de:json:html u.op)
  ?.  ?=([~ %o *] oj)  ~
  `p.u.oj
++  bridge-poke
  |=  jon=json
  (do-poke %json !>(jon))
++  mk-row-j
  |=  [row=@ud id=@t rdy=@t st=@t proj=@t title=@t spec=@t prio=@t notes=@t]
  ^-  json
  %-  pairs:enjs:format
  :~  ['row' (numb:enjs:format row)]
      ['id' s+id]
      ['ready' s+rdy]
      ['status' s+st]
      ['project' s+proj]
      ['title' s+title]
      ['spec' s+spec]
      ['priority' s+prio]
      ['notes' s+notes]
  ==
++  rows-bridge-j
  |=  [kind=@t sid=sheet-id:sur rev=@ud rs=(list json)]
  ^-  json
  %-  pairs:enjs:format
  :~  ['bridge' s+kind]
      ['sheetId' s+(scot %uv sid)]
      ['rev' (numb:enjs:format rev)]
      ['rows' [%a rs]]
  ==
++  patched-bridge-j
  |=  [sid=sheet-id:sur rev=@ud]
  ^-  json
  %-  pairs:enjs:format
  :~  ['bridge' s+'patched']
      ['sheetId' s+(scot %uv sid)]
      ['rev' (numb:enjs:format rev)]
  ==
++  created-bridge-j
  |=  [sid=sheet-id:sur page=@t rev=@ud]
  ^-  json
  %-  pairs:enjs:format
  :~  ['bridge' s+'created']
      ['sheetId' s+(scot %uv sid)]
      ['page' s+page]
      ['rev' (numb:enjs:format rev)]
  ==
++  error-bridge-j
  |=  [sid=sheet-id:sur detail=@t]
  ^-  json
  %-  pairs:enjs:format
  :~  ['bridge' s+'error']
      ['sheetId' s+(scot %uv sid)]
      ['detail' s+detail]
  ==
::  1. state-25 -> state-26 lossless migration: tasks + all 5 request statuses
++  test-load-25-to-26-migrates-tasks-and-all-five-request-statuses
  =/  t0=@da  ~2026.12.21..10.00.00
  =/  st=state-now  *state-now
  =/  t-open=task:sur
    [`@uv`0v11 'p' 'open task' [~zod %claude-code 'sonnet'] '/srv/p' %open t0 ~zod `t0 `s-sid]
  =/  t-park=task:sur
    [`@uv`0v12 'p' 'parked task' [~zod %claude-code 'sonnet'] '/srv/p' %parked t0 ~zod ~ ~]
  =/  rn=request-run:sur  [~zod %claude-code '/srv/p' '{"project":"p","model":"opus"}']
  =/  r-held=request:sur     [`@uv`0v21 'p' 'held req' %held t0 ~ ~ ~ '']
  =/  r-queued=request:sur   [`@uv`0v22 'p' 'queued req' %queued t0 `t0 `rn ~ '']
  =/  r-running=request:sur  [`@uv`0v23 'p' 'running req' %running t0 `t0 `rn `s-sid '']
  =/  r-done=request:sur     [`@uv`0v24 'p' 'done req' %done t0 `t0 `rn ~ 'finished']
  =/  r-stopped=request:sur  [`@uv`0v25 'p' 'stopped req' %stopped t0 `t0 `rn ~ 'failed boom']
  =.  task-host.st  `~zod
  =.  tasks.st      (my ~[[`@uv`0v11 t-open] [`@uv`0v12 t-park]])
  =.  requests.st
    %-  my
    :~  [`@uv`0v21 r-held]
        [`@uv`0v22 r-queued]
        [`@uv`0v23 r-running]
        [`@uv`0v24 r-done]
        [`@uv`0v25 r-stopped]
    ==
  =/  old  [%25 +>+>+>.st]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(old))
  ;<  sav=vase  bind:m  get-save
  =/  got  (saved sav)
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by requests.got)))
  ;<  ~  bind:m  (ex-equal !>(7) !>(~(wyt by tasks.got)))
  ;<  ~  bind:m  (ex-equal !>(7) !>(~(wyt by task-meta.got)))
  ::  existing tasks got manual meta
  =/  m11  (~(got by task-meta.got) `@uv`0v11)
  =/  m12  (~(got by task-meta.got) `@uv`0v12)
  ;<  ~  bind:m  (ex-equal !>(`task-source:sur`%manual) !>(source.m11))
  ;<  ~  bind:m  (ex-equal !>(&) !>(started.m11))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'open task') !>(frozen-spec.m11))
  ;<  ~  bind:m  (ex-equal !>(&) !>(draft.m12))
  ;<  ~  bind:m  (ex-equal !>(|) !>(ready.m12))
  ::  all 5 request statuses migrated with source=%request
  =/  m21  (~(got by task-meta.got) `@uv`0v21)
  =/  m22  (~(got by task-meta.got) `@uv`0v22)
  =/  m23  (~(got by task-meta.got) `@uv`0v23)
  =/  m24  (~(got by task-meta.got) `@uv`0v24)
  =/  m25  (~(got by task-meta.got) `@uv`0v25)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status:(~(got by tasks.got) `@uv`0v21)))
  ;<  ~  bind:m  (ex-equal !>(`[task-source:sur ? ? ?]`[%request & | |]) !>([source.m21 draft.m21 ready.m21 started.m21]))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status:(~(got by tasks.got) `@uv`0v22)))
  ;<  ~  bind:m  (ex-equal !>(`[task-source:sur ? ? ?]`[%request & | |]) !>([source.m22 draft.m22 ready.m22 started.m22]))
  ;<  ~  bind:m  (ex-equal !>('migrated from feature requests queue; mark Ready to run') !>(note.m22))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%open) !>(status:(~(got by tasks.got) `@uv`0v23)))
  ;<  ~  bind:m  (ex-equal !>(`[task-source:sur ? ? ?]`[%request | & &]) !>([source.m23 draft.m23 ready.m23 started.m23]))
  ;<  ~  bind:m  (ex-equal !>(`(unit sid:sur)``s-sid) !>(session:(~(got by tasks.got) `@uv`0v23)))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%done) !>(status:(~(got by tasks.got) `@uv`0v24)))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'done req') !>(frozen-spec.m24))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status:(~(got by tasks.got) `@uv`0v25)))
  ;<  ~  bind:m  (ex-equal !>('failed boom') !>(note.m25))
  ::  /x/requests returns [] and /x/tasks carries additive "meta"
  ;<  rq=(unit (unit cage))  bind:m  (get-peek /x/requests)
  ?>  ?=([~ ~ %json *] rq)
  ;<  ~  bind:m  (ex-equal !>(`json`[%a ~]) !>(!<(json q.u.u.rq)))
  ;<  tk=(unit (unit cage))  bind:m  (get-peek /x/tasks)
  (ex-equal !>(&) !>((~(has by (first-task tk)) 'meta')))
::  2. /sheets subscription owner-only + live latticeConnected in /x/sheets
++  test-sheets-watch-owner-only-and-lattice-connected
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ::  stranger cannot watch /sheets
  ;<  ~  bind:m  (ex-fail ((do-as ~nec) (do-watch /sheets)))
  ::  disconnected before watch
  ;<  r0=(unit (unit cage))  bind:m  (get-peek /x/sheets)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``b+|) !>((~(get by (json-obj r0)) 'latticeConnected')))
  ::  owner watch gets sheets-snapshot and flips latticeConnected true
  ;<  wc=(list card)  bind:m  (do-watch /sheets)
  =/  fs  (sheets-facts wc)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent fs)))
  ?>  ?=(^ fs)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'sheets-snapshot') !>((~(get by i.fs) 'type')))
  ;<  r1=(unit (unit cage))  bind:m  (get-peek /x/sheets)
  (ex-equal !>(`(unit json)``b+&) !>((~(get by (json-obj r1)) 'latticeConnected')))
::  3. Explicit human Ready gating ONLY: drafts NEVER auto-start
++  test-sheet-ready-gate-never-auto-starts-drafts
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  c1=(list card)  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Sprint' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv sid)] ['page' s+'boards/sprint'] ['rev' (numb:enjs:format 0)]]))
  ::  unready rows: blank, no, draft, maybe -> ALL stay Parked drafts, ZERO starts
  =/  rs=(list json)
    :~  (mk-row-j 2 '' '' '' 'proj-a' 'T1' 'Spec 1' '' '')
        (mk-row-j 3 '' 'no' '' 'proj-a' 'T2' 'Spec 2' '' '')
        (mk-row-j 4 '' 'draft' '' 'proj-a' 'T3' 'Spec 3' '' '')
        (mk-row-j 5 '' 'maybe' '' 'proj-a' 'T4' 'Spec 4' '' '')
    ==
  ;<  c2=(list card)  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act c2 'start')))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  ;<  ~  bind:m  (ex-equal !>(4) !>(~(wyt by tasks.st2)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  levy  ~(tap by tasks.st2)
        |=  [tid=task-id:sur t=task:sur]
        =/  mt  (~(got by task-meta.st2) tid)
        &(?=(%parked status.t) draft.mt !ready.mt !started.mt)
  ::  tick-wake NEVER starts draft rows
  ;<  ct=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act ct 'start')))
  ::  prompt-now refuses draft rows
  =/  t1=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Spec 1'))))
  =/  k1=@t  short-id:(~(got by task-meta.st2) id.t1)
  ;<  ~  bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now id.t1])))
  ::  editing Spec while Ready stays blank NEVER implicitly marks ready
  ;<  ce=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 2 ~[(mk-row-j 2 k1 '' '' 'proj-a' 'T1' 'Spec 1 edited' '' '')]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act ce 'start')))
  ::  explicit human Ready = " YES " promotes and starts!
  ;<  cr=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 3 ~[(mk-row-j 2 k1 '  YES ' '' 'proj-a' 'T1' 'Spec 1 edited' '' '')]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act cr 'start')))
  ;<  sav3=vase  bind:m  get-save
  =/  mt1  (~(got by task-meta:(saved sav3)) id.t1)
  (ex-equal !>([| & &]) !>([draft.mt1 ready.mt1 started.mt1]))
::  4. Strict workstream-wide concurrency=1 across multiple projects + Review slot hold + Done handoff
++  test-sheet-conc-1-multi-project-review-handoff
  =/  defs=sheet-defaults:sur  [~ ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Multi' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv sid)] ['page' s+'boards/multi'] ['rev' (numb:enjs:format 0)]]))
  ::  3 Ready cards across 3 DIFFERENT projects with priorities low(200), high(10), medium(50)
  =/  rs=(list json)
    :~  (mk-row-j 2 '' 'yes' '' 'proj-a' 'Low' 'Spec A' 'low' '')
        (mk-row-j 3 '' 'ready' '' 'proj-b' 'High' 'Spec B' 'high' '')
        (mk-row-j 4 '' 'x' '' 'proj-c' 'Med' 'Spec C' 'medium' '')
    ==
  ;<  c0=(list card)  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs))
  ::  C2 gate: newly minted blank-ID rows do NOT start until ID is confirmed
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (start-opts-list c0))))
  ;<  c1=(list card)  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ::  STRICTLY ONE starts across all projects (highest priority: proj-b), no worktree on conc=1
  =/  starts1  (start-opts-list c1)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent starts1)))
  ?>  ?=(^ starts1)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'proj-b') !>((~(get by i.starts1) 'project')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)`~) !>((~(get by i.starts1) 'worktree')))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  tb=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(project.t 'proj-b'))))
  =/  tc=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(project.t 'proj-c'))))
  =/  ta=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(project.t 'proj-a'))))
  ;<  ~  bind:m  (ex-equal !>(&) !>(started:(~(got by task-meta.st2) id.tb)))
  ;<  ~  bind:m  (ex-equal !>(|) !>(started:(~(got by task-meta.st2) id.tc)))
  ;<  ~  bind:m  (ex-equal !>(|) !>(started:(~(got by task-meta.st2) id.ta)))
  ::  proj-b enters Review (turn idle): MUST STILL HOLD ITS SLOT! proj-c does NOT start!
  =/  sb=sid:sur  (need session.tb)
  ;<  ci=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env sb '{"turn":"idle"}')])
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act ci 'start')))
  ::  even tick-wake respects concurrency and Review slot hold
  ;<  ct=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act ct 'start')))
  ::  moving proj-b to Done IMMEDIATELY starts proj-c (next by priority)
  ;<  cd=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.tb %done]))
  =/  starts2  (start-opts-list cd)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent starts2)))
  ?>  ?=(^ starts2)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'proj-c') !>((~(get by i.starts2) 'project')))
  ::  proj-c outputs its done token -> Done AND immediately starts proj-a!
  ;<  sav3=vase  bind:m  get-save
  =/  sc=sid:sur  (need session:(~(got by tasks:(saved sav3)) id.tc))
  =/  tok=@t  (done-token-for:lib id.tc)
  =/  said=@t  (en:json:html (pairs:enjs:format ~[['text' s+(crip "done\0a{(trip tok)}")]]))
  ;<  ctok=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (output-env sc said)])
  =/  starts3  (start-opts-list ctok)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent starts3)))
  ?>  ?=(^ starts3)
  (ex-equal !>(`(unit json)``s+'proj-a') !>((~(get by i.starts3) 'project')))
::  5. Concurrency = 2 starts 2 tasks in parallel with "worktree": true
++  test-sheet-concurrency-2-sets-worktree-true
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' `'work']
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Parallel' 2 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv sid)] ['page' s+'boards/parallel'] ['rev' (numb:enjs:format 0)]]))
  =/  rs=(list json)
    :~  (mk-row-j 2 '' 'yes' '' '' 'Row 2 default proj' 'Spec 2' '' '')
        (mk-row-j 3 '' '1' '' 'proj-b' 'Row 3 explicit proj' 'Spec 3' '' '')
        (mk-row-j 4 '' 'true' '' 'proj-c' 'Row 4 queued' 'Spec 4' '' '')
    ==
  ;<  c0=(list card)  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs))
  ;<  ~  bind:m  (ex-equal !>(0) !>((lent (start-opts-list c0))))
  ;<  c1=(list card)  bind:m  (bridge-poke (patched-bridge-j sid 2))
  =/  starts  (start-opts-list c1)
  ;<  ~  bind:m  (ex-equal !>(2) !>((lent starts)))
  ;<  ~  bind:m
    %+  ex-equal  !>(&)
    !>  %+  levy  starts
        |=  o=(map @t json)
        &(=(`b+& (~(get by o) 'worktree')) ?=(^ (~(get by o) 'task')))
  ;<  sav2=vase  bind:m  get-save
  =/  t4=task:sur  (head (skim ~(val by tasks:(saved sav2)) |=(t=task:sur =(project.t 'proj-c'))))
  (ex-equal !>(|) !>(started:(~(got by task-meta:(saved sav2)) id.t4)))
::  6. Frozen spec immutability + post-start spec edit flagging + %ack-spec-edit
++  test-sheet-frozen-spec-immutability-and-ack-spec-edit
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Freeze' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv sid)] ['page' s+'boards/freeze'] ['rev' (numb:enjs:format 0)]]))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'Card' 'Original spec v1' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  t0=task:sur  (head ~(val by tasks:(saved sav2)))
  =/  m0=task-meta:sur  (~(got by task-meta:(saved sav2)) id.t0)
  ;<  ~  bind:m  (ex-equal !>(&) !>(started.m0))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'Original spec v1') !>(frozen-spec.m0))
  ::  collaborator edits Spec mid-run -> NEVER injects turn; freezes original; sets flag
  ;<  ce=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 3 ~[(mk-row-j 2 short-id.m0 'yes' 'Working' 'proj-a' 'Card' 'Updated spec v2' '' '')]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act ce 'send')))
  ;<  sav3=vase  bind:m  get-save
  =/  t1=task:sur  (~(got by tasks:(saved sav3)) id.t0)
  =/  m1=task-meta:sur  (~(got by task-meta:(saved sav3)) id.t0)
  ;<  ~  bind:m  (ex-equal !>('Original spec v1') !>(item.t1))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'Original spec v1') !>(frozen-spec.m1))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'Updated spec v2') !>(sheet-spec.m1))
  ;<  ~  bind:m  (ex-equal !>(&) !>(spec-edited.m1))
  ::  ack-spec-edit with spawn=true creates Parked draft follow-up without starting it
  ;<  ca=(list card)  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%ack-spec-edit id.t0 %.y]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act ca 'start')))
  ;<  sav4=vase  bind:m  get-save
  =/  st4  (saved sav4)
  =/  m2=task-meta:sur  (~(got by task-meta.st4) id.t0)
  ;<  ~  bind:m  (ex-equal !>([| &]) !>([spec-edited.m2 spec-edit-acked.m2]))
  ;<  ~  bind:m  (ex-equal !>(2) !>(~(wyt by tasks.st4)))
  =/  fu=task:sur  (head (skim ~(val by tasks.st4) |=(t=task:sur !=(id.t id.t0))))
  =/  fm=task-meta:sur  (~(got by task-meta.st4) id.fu)
  ;<  ~  bind:m  (ex-equal !>('Updated spec v2') !>(item.fu))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status.fu))
  (ex-equal !>([& | |]) !>([draft.fm ready.fm started.fm]))
::  7. Row deletions: unstarted -> cancelled+hidden; started -> preserved+removed-from-sheet
++  test-sheet-row-deletions-unstarted-vs-started
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Del' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv sid)] ['page' s+'boards/del'] ['rev' (numb:enjs:format 0)]]))
  =/  rs=(list json)
    :~  (mk-row-j 2 '' 'yes' '' 'proj-a' 'Started' 'Run me' '' '')
        (mk-row-j 3 '' '' '' 'proj-a' 'Draft' 'Wait me' '' '')
        (mk-row-j 4 '' '' '' 'proj-a' 'Survivor' 'Keep me' '' '')
    ==
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  ts=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Run me'))))
  =/  td=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Wait me'))))
  =/  tk=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Keep me'))))
  =/  kk=@t  short-id:(~(got by task-meta.st2) id.tk)
  ::  delete rows 2 and 3 in sheet while survivor row 4 remains
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 3 ~[(mk-row-j 4 kk '' '' 'proj-a' 'Survivor' 'Keep me' '' '')]))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  =/  ts2=task:sur       (~(got by tasks.st3) id.ts)
  =/  ms2=task-meta:sur  (~(got by task-meta.st3) id.ts)
  =/  td2=task:sur       (~(got by tasks.st3) id.td)
  =/  md2=task-meta:sur  (~(got by task-meta.st3) id.td)
  ::  unstarted -> cancelled + hidden + removed-from-sheet
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%cancelled) !>(status.td2))
  ;<  ~  bind:m  (ex-equal !>([& &]) !>([hidden.md2 removed-from-sheet.md2]))
  ::  started -> preserved status/session/frozen-spec + removed-from-sheet, NOT hidden
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%open) !>(status.ts2))
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ session.ts2)))
  ;<  ~  bind:m  (ex-equal !>(`(unit @t)``'Run me') !>(frozen-spec.ms2))
  (ex-equal !>([| &]) !>([hidden.ms2 removed-from-sheet.ms2]))
::  8. Archiving stops sync (unwatch-sheet), hides all cards, does NOT kill running sessions
++  test-sheet-archive-unwatches-and-hides-without-killing-session
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Arc' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv sid)] ['page' s+'boards/arc'] ['rev' (numb:enjs:format 0)]]))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'Active' 'Go' '' '') (mk-row-j 3 '' '' '' 'proj-a' 'Draft' 'Hold' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  ca=(list card)  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%archive sid]))
  ::  unwatch-sheet emitted, NO kill spit
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-kill ca)))
  =/  fs  (sheets-facts ca)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent fs)))
  ?>  ?=(^ fs)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'unwatch-sheet') !>((~(get by i.fs) 'type')))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  sh  (~(got by sheets.st2) sid)
  ;<  ~  bind:m  (ex-equal !>(`sheet-status:sur`%archived) !>(status.sh))
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ archived.sh)))
  %+  ex-equal  !>(&)
  !>  (levy ~(val by task-meta.st2) |=(mt=task-meta:sur hidden.mt))
::  9. Debounced patch-sheet CAS + stale recovery + multi-sheet batch fact (#18)
++  test-sheet-debounced-patch-cas-stale-and-multi-sheet-batch
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'One' 1 defs]))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Two' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  shs=(list sheet:sur)  ~(val by sheets:(saved sav1))
  ?>  ?=([* * ~] shs)
  =/  s1=sheet-id:sur  id.i.shs
  =/  s2=sheet-id:sur  id.i.t.shs
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv s1)] ['page' s+page.i.shs] ['rev' (numb:enjs:format 1)]]))
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv s2)] ['page' s+page.i.t.shs] ['rev' (numb:enjs:format 1)]]))
  ::  reconcile both sheets so both become dirty in the same debounce window
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' s1 1 ~[(mk-row-j 2 '' '' '' 'proj-a' 'A' 'Spec A' '' '')]))
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' s2 1 ~[(mk-row-j 2 '' '' '' 'proj-a' 'B' 'Spec B' '' '')]))
  ::  patch wake emits ONE single "batch" fact wrapping both patch-sheets (#18)
  ;<  cp=(list card)  bind:m  (do-arvo /sheet-patch [%behn %wake ~])
  =/  pfs  (sheets-facts cp)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent pfs)))
  ?>  ?=(^ pfs)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'batch') !>((~(get by i.pfs) 'type')))
  ::  sync wake with 2 active sheets ALSO emits ONE single "batch" fact
  ;<  cs=(list card)  bind:m  (do-arvo /sheet-sync [%behn %wake ~])
  =/  sfs  (sheets-facts cs)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent sfs)))
  ?>  ?=(^ sfs)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'batch') !>((~(get by i.sfs) 'type')))
  ::  stale response on s1 with rev=2 and a new collaborator row preserves the new row
  ::  and re-dirties s1 so the next patch-sheet carries baseRev=2
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'stale' s1 2 ~[(mk-row-j 2 '' '' '' 'proj-a' 'A' 'Spec A' '' '') (mk-row-j 3 '' '' '' 'proj-a' 'New Collab' 'Spec New' '' '')]))
  ;<  cp2=(list card)  bind:m  (do-arvo /sheet-patch [%behn %wake ~])
  =/  pfs2  (sheets-facts cp2)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent pfs2)))
  ?>  ?=(^ pfs2)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'patch-sheet') !>((~(get by i.pfs2) 'type')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``(numb:enjs:format 2)) !>((~(get by i.pfs2) 'baseRev')))
  ;<  sav2=vase  bind:m  get-save
  (ex-equal !>(3) !>(~(wyt by tasks:(saved sav2))))
::  10. Missing project note + paused pinned host recovery
++  test-sheet-missing-project-and-paused-host-recovery
  =/  defs=sheet-defaults:sur  [~ `~zod %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (set-dev ~zod %paused)
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Wait' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m
    (bridge-poke (pairs:enjs:format ~[['bridge' s+'created'] ['sheetId' s+(scot %uv sid)] ['page' s+'boards/wait'] ['rev' (numb:enjs:format 0)]]))
  =/  rs=(list json)
    :~  (mk-row-j 2 '' 'yes' '' '' 'NoProj' 'Missing proj spec' 'high' '')
        (mk-row-j 3 '' 'yes' '' 'proj-a' 'HasProj' 'Wait for zod' 'low' '')
    ==
  ;<  c0=(list card)  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act c0 'start')))
  ;<  c1=(list card)  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act c1 'start')))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  tn=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Missing proj spec'))))
  =/  th=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Wait for zod'))))
  ;<  ~  bind:m  (ex-equal !>('missing project: set Project column or sheet default') !>(note:(~(got by task-meta.st2) id.tn)))
  ;<  ~  bind:m  (ex-equal !>('waiting: machine unavailable') !>(note:(~(got by task-meta.st2) id.th)))
  ::  resuming ~zod immediately starts the waiting card (missing-proj still skipped)
  ;<  c2=(list card)  bind:m  (set-dev ~zod %active)
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act c2 'start')))
  ;<  sav3=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>(started:(~(got by task-meta:(saved sav3)) id.tn)))
  (ex-equal !>(&) !>(started:(~(got by task-meta:(saved sav3)) id.th)))
::  11. Unified manual task-do actions: %add-card, %edit, %set-ready, %set-priority
++  test-unified-manual-task-do-add-card-edit-ready-priority
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ::  add-card with ready=%.n and empty "" opts creates Parked draft with normalized "{}"
  ;<  *  bind:m
    (do-poke %reins-task-do !>(`task-do:sur`[%add-card 'proj-a' 'Draft title' 'Draft body' [~zod %claude-code 'sonnet'] '/srv/proj-a' '' %.n]))
  ;<  sav1=vase  bind:m  get-save
  =/  t1=task:sur       (head ~(val by tasks:(saved sav1)))
  =/  m1=task-meta:sur  (~(got by task-meta:(saved sav1)) id.t1)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status.t1))
  ;<  ~  bind:m  (ex-equal !>('{}') !>(opts.m1))
  ;<  ~  bind:m  (ex-equal !>([& | |]) !>([draft.m1 ready.m1 started.m1]))
  ::  edit with empty "" opts updates text/title without changing ready/draft/status
  ;<  *  bind:m
    (do-poke %reins-task-do !>(`task-do:sur`[%edit id.t1 'proj-a' 'Edited title' 'Edited body' [~zod %claude-code 'sonnet'] '/srv/proj-a' '']))
  ;<  sav2=vase  bind:m  get-save
  =/  t2=task:sur       (~(got by tasks:(saved sav2)) id.t1)
  =/  m2=task-meta:sur  (~(got by task-meta:(saved sav2)) id.t1)
  ;<  ~  bind:m  (ex-equal !>('Edited body') !>(item.t2))
  ;<  ~  bind:m  (ex-equal !>('Edited title') !>(title.m2))
  ;<  ~  bind:m  (ex-equal !>('{}') !>(opts.m2))
  ;<  ~  bind:m  (ex-equal !>(`[task-status:sur ? ?]`[%parked & |]) !>([status.t2 draft.m2 ready.m2]))
  ::  non-empty invalid opts still rejected
  ;<  ~  bind:m
    (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%edit id.t1 'proj-a' 'Bad' 'Bad' [~zod %claude-code 'sonnet'] '/srv/proj-a' 'not-json'])))
  ::  set-priority + set-ready true promotes to Open/Ready
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-priority id.t1 25]))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-ready id.t1 %.y]))
  ;<  sav3=vase  bind:m  get-save
  =/  t3=task:sur       (~(got by tasks:(saved sav3)) id.t1)
  =/  m3=task-meta:sur  (~(got by task-meta:(saved sav3)) id.t1)
  ;<  ~  bind:m  (ex-equal !>(25) !>(priority.m3))
  (ex-equal !>(`[task-status:sur ? ?]`[%open | &]) !>([status.t3 draft.m3 ready.m3]))
::  12. C1: mass-deletion guard on empty rows + safe reappearance of started/done cards
++  test-c1-empty-rows-guard-and-safe-reappearance
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Guard' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/guard' 0))
  =/  rs=(list json)
    :~  (mk-row-j 2 '' 'yes' '' 'proj-a' 'DoneCard' 'Spec done' '' '')
        (mk-row-j 3 '' '' '' 'proj-a' 'DraftCard' 'Spec draft' '' '')
    ==
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  td=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Spec done'))))
  =/  tf=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Spec draft'))))
  =/  kd=@t  short-id:(~(got by task-meta.st2) id.td)
  =/  kf=@t  short-id:(~(got by task-meta.st2) id.tf)
  ::  finish DoneCard
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.td %done]))
  ::  empty rows payload (e.g. renamed header) -> refuse reconcile, set %error, cards untouched
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 3 ~))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  =/  sh3  (~(got by sheets.st3) sid)
  ;<  ~  bind:m  (ex-equal !>(`sheet-status:sur`%error) !>(status.sh3))
  ;<  ~  bind:m  (ex-equal !>('empty sheet payload; check header row') !>(last-error.sh3))
  ;<  ~  bind:m  (ex-equal !>(|) !>(removed-from-sheet:(~(got by task-meta.st3) id.td)))
  ;<  ~  bind:m  (ex-equal !>(|) !>(hidden:(~(got by task-meta.st3) id.tf)))
  ::  DoneCard temporarily missing while DraftCard stays -> marked removed-from-sheet
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 4 ~[(mk-row-j 3 kf '' '' 'proj-a' 'DraftCard' 'Spec draft' '' '')]))
  ;<  sav4=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(&) !>(removed-from-sheet:(~(got by task-meta:(saved sav4)) id.td)))
  ::  DoneCard reappears with Ready=yes -> reconnects to original Done card, NO re-mint, NO start!
  =/  back=(list json)
    :~  (mk-row-j 2 kd 'yes' '' 'proj-a' 'DoneCard' 'Spec done' '' '')
        (mk-row-j 3 kf '' '' 'proj-a' 'DraftCard' 'Spec draft' '' '')
    ==
  ;<  cr=(list card)  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 5 back))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cr 'start')))
  ;<  sav5=vase  bind:m  get-save
  =/  st5  (saved sav5)
  ;<  ~  bind:m  (ex-equal !>(2) !>(~(wyt by tasks.st5)))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%done) !>(status:(~(got by tasks.st5) id.td)))
  ;<  ~  bind:m  (ex-equal !>(|) !>(removed-from-sheet:(~(got by task-meta.st5) id.td)))
  (ex-equal !>('') !>(note:(~(got by task-meta.st5) id.td)))
::  13. Lattice C2: blank-ID confirmation gate + stale CAS dedup without duplicate dispatch
++  test-c2-blank-id-confirmation-gate-and-stale-cas-dedup
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  =/  t0=@da  ~2026.12.21..10.00.00
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (set-now t0)
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Conf' 2 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/conf' 0))
  ::  blank-ID Ready row arrives -> unconfirmed, zero starts
  ;<  c1=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'Task A' 'Build A' '' '')]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act c1 'start')))
  ;<  sav2=vase  bind:m  get-save
  =/  t1=task:sur       (head ~(val by tasks:(saved sav2)))
  =/  m1=task-meta:sur  (~(got by task-meta:(saved sav2)) id.t1)
  ;<  ~  bind:m  (ex-equal !>(|) !>(id-confirmed.m1))
  ::  tick-wake skips unconfirmed card; prompt-now refuses it
  ;<  ct=(list card)  bind:m  (do-arvo /tick [%behn %wake ~])
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act ct 'start')))
  ;<  ~  bind:m  (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now id.t1])))
  ::  CAS stale at later time with blank ID shifted to row 3 + another blank row -> NO duplicate of Task A!
  ;<  *  bind:m  (set-now (add t0 ~s10))
  =/  stale-rs=(list json)
    :~  (mk-row-j 2 '' '' '' 'proj-a' 'Inserted' 'New draft' '' '')
        (mk-row-j 3 '' 'yes' '' 'proj-a' 'Task A' 'Build A' '' '')
    ==
  ;<  cs=(list card)  bind:m  (bridge-poke (rows-bridge-j 'stale' sid 2 stale-rs))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cs 'start')))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  ;<  ~  bind:m  (ex-equal !>(2) !>(~(wyt by tasks.st3)))
  ;<  ~  bind:m  (ex-equal !>(3) !>(row-order:(~(got by task-meta.st3) id.t1)))
  ::  stale patched with older rev=1 is ignored
  ;<  cp0=(list card)  bind:m  (bridge-poke (patched-bridge-j sid 1))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cp0 'start')))
  ::  patched at rev=3 confirms IDs and immediately starts Task A!
  ;<  cp=(list card)  bind:m  (bridge-poke (patched-bridge-j sid 3))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act cp 'start')))
  ;<  sav4=vase  bind:m  get-save
  =/  m4=task-meta:sur  (~(got by task-meta:(saved sav4)) id.t1)
  (ex-equal !>([& &]) !>([id-confirmed.m4 started.m4]))
::  14. M1 + M2 + M3: state-25 migration with task-host=~ and remote task-host=~nec
++  test-m1-m2-m3-migration-no-task-host-and-remote-host
  =/  t0=@da  ~2026.12.21..10.00.00
  =/  rn=request-run:sur  [~zod %claude-code '/srv/p' '{"project":"p"}']
  =/  rq=request:sur      [`@uv`0v31 'p' 'queued item' %queued t0 `t0 `rn ~ '']
  ::  Case A (M1 + M3): task-host=~ with legacy queued request -> claims ~zod, migrates as parked draft
  =/  st-a=state-now  *state-now
  =.  task-host.st-a  ~
  =.  requests.st-a   (my ~[[`@uv`0v31 rq]])
  =/  old-a  [%25 +>+>+>.st-a]
  ::  Case B (M2): task-host=`~nec with legacy queued request -> clears requests, never runs on hello/active
  =/  st-b=state-now  *state-now
  =.  task-host.st-b  `~nec
  =.  requests.st-b   (my ~[[`@uv`0v31 rq]])
  =/  old-b  [%25 +>+>+>.st-b]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(old-a))
  ;<  sav-a=vase  bind:m  get-save
  =/  ga  (saved sav-a)
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)``~zod) !>(task-host.ga))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by requests.ga)))
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by tasks.ga)))
  =/  ta=task:sur       (~(got by tasks.ga) `@uv`0v31)
  =/  ma=task-meta:sur  (~(got by task-meta.ga) `@uv`0v31)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status.ta))
  ;<  ~  bind:m  (ex-equal !>([& | |]) !>([draft.ma ready.ma started.ma]))
  ;<  ~  bind:m  (ex-equal !>('migrated from feature requests queue; mark Ready to run') !>(note.ma))
  ::  Case B: remote task host clears legacy requests and never runs them
  ;<  *  bind:m  (do-load reins-agent `!>(old-b))
  ;<  sav-b=vase  bind:m  get-save
  =/  gb  (saved sav-b)
  ;<  ~  bind:m  (ex-equal !>(`(unit ship)``~nec) !>(task-host.gb))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by requests.gb)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(~(wyt by tasks.gb)))
  ;<  ch=(list card)  bind:m
    (do-arvo /lick [%lick %soak /'reins.sock' %reins (hello-env ~)])
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act ch 'start')))
  ;<  ca=(list card)  bind:m  (set-dev ~zod %active)
  (ex-equal !>(|) !>((spits-act ca 'start')))
::  15. M4 + Minor 5: reopening pre-upgrade started tasks AND reopened sheet card restarts cleanly
++  test-m4-reopen-pre-upgrade-and-minor5-sheet-reopen
  =/  t0=@da  ~2026.12.21..10.00.00
  =/  st=state-now  sheet-test-state
  =/  t-done=task:sur
    [`@uv`0v41 'proj-a' 'old done' [~zod %claude-code 'sonnet'] '/srv/proj-a' %done t0 ~zod `t0 ~]
  =/  t-park=task:sur
    [`@uv`0v42 'proj-a' 'old parked' [~zod %claude-code 'sonnet'] '/srv/proj-a' %parked t0 ~zod `t0 ~]
  =.  tasks.st  (my ~[[`@uv`0v41 t-done] [`@uv`0v42 t-park]])
  =/  old  [%25 +>+>+>.st]
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(old))
  ;<  *  bind:m  (set-now (add t0 ~m10))
  ::  reopen pre-upgrade done and parked started tasks -> ready=%.y, draft=%.n, prompt-now succeeds!
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status `@uv`0v41 %open]))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status `@uv`0v42 %open]))
  ;<  sav1=vase  bind:m  get-save
  =/  m41  (~(got by task-meta:(saved sav1)) `@uv`0v41)
  =/  m42  (~(got by task-meta:(saved sav1)) `@uv`0v42)
  ;<  ~  bind:m  (ex-equal !>([| & &]) !>([draft.m41 ready.m41 started.m41]))
  ;<  ~  bind:m  (ex-equal !>([| & &]) !>([draft.m42 ready.m42 started.m42]))
  ;<  cp1=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v41]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act cp1 'start')))
  ;<  cp2=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now `@uv`0v42]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act cp2 'start')))
  ::  Minor 5: started sheet card done -> reopened -> restarts immediately via advance-sheet!
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Reopen' 1 defs]))
  ;<  sav2=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav2)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/reopen' 0))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'S1' 'Sheet spec' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav3=vase  bind:m  get-save
  =/  ts=task:sur  (head (skim ~(val by tasks:(saved sav3)) |=(t=task:sur =(item.t 'Sheet spec'))))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.ts %done]))
  ;<  sav4=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`(unit sid:sur)`~) !>(session:(~(got by tasks:(saved sav4)) id.ts)))
  ::  reopen sheet card -> slot free, so advance-sheet immediately restarts it with frozen-spec intact!
  ;<  cr=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.ts %open]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act cr 'start')))
  ;<  sav5=vase  bind:m  get-save
  =/  ts5  (~(got by tasks:(saved sav5)) id.ts)
  =/  ms5  (~(got by task-meta:(saved sav5)) id.ts)
  ;<  ~  bind:m  (ex-equal !>(&) !>(?=(^ session.ts5)))
  (ex-equal !>(`(unit @t)``'Sheet spec') !>(frozen-spec.ms5))
::  16. M5: %delete on live sheet card cancels+hides and absorbs future syncs
++  test-m5-delete-live-sheet-card-absorbs-future-syncs
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'DelLive' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/dellive' 0))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'KillMe' 'Run once' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  t0=task:sur       (head ~(val by tasks:(saved sav2)))
  =/  k0=@t             short-id:(~(got by task-meta:(saved sav2)) id.t0)
  ::  owner deletes card while sheet is live -> cancelled + hidden + short-id recorded in deleted-ids
  ;<  cd=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%delete id.t0]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-kill cd)))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%cancelled) !>(status:(~(got by tasks.st3) id.t0)))
  ;<  ~  bind:m  (ex-equal !>(&) !>(hidden:(~(got by task-meta.st3) id.t0)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has in deleted-ids:(~(got by sheets.st3) sid)) k0)))
  ::  next sync still carries row with k0 and Ready=yes -> absorbed! no re-mint, no start!
  ;<  cr=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 3 ~[(mk-row-j 2 k0 'yes' '' 'proj-a' 'KillMe' 'Run once' '' '')]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cr 'start')))
  ;<  sav4=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by tasks:(saved sav4))))
  (ex-equal !>(&) !>(hidden:(~(got by task-meta:(saved sav4)) id.t0)))
::  17. M6: duplicate IDs use two-pass matching and mint copies as parked drafts
++  test-m6-duplicate-ids-two-pass-and-draft-copies
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Dup' 2 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/dup' 0))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 3 '' 'yes' '' 'proj-a' 'Orig' 'Original spec' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  orig=task:sur  (head ~(val by tasks:(saved sav2)))
  =/  k0=@t          short-id:(~(got by task-meta:(saved sav2)) id.orig)
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.orig %done]))
  ::  collaborator copies Done row and pastes it ABOVE original at row 2 with Ready=yes
  =/  dup-rs=(list json)
    :~  (mk-row-j 2 k0 'yes' '' 'proj-a' 'Copy' 'Copy spec' '' '')
        (mk-row-j 3 k0 'yes' 'Done' 'proj-a' 'Orig' 'Original spec' '' '')
    ==
  ;<  cdup=(list card)  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 3 dup-rs))
  ::  ZERO starts! Original binds to row 3 (row-order match), no false spec-edit!
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cdup 'start')))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  ;<  ~  bind:m  (ex-equal !>(2) !>(~(wyt by tasks.st3)))
  =/  mo3  (~(got by task-meta.st3) id.orig)
  ;<  ~  bind:m  (ex-equal !>([3 |]) !>([row-order.mo3 spec-edited.mo3]))
  ::  copy at row 2 minted as %parked draft with owner-parked=%.y and warning note
  =/  cp=task:sur  (head (skim ~(val by tasks.st3) |=(t=task:sur !=(id.t id.orig))))
  =/  mc=task-meta:sur  (~(got by task-meta.st3) id.cp)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status.cp))
  ;<  ~  bind:m  (ex-equal !>([& | | &]) !>([draft.mc ready.mc id-confirmed.mc owner-parked.mc]))
  ;<  ~  bind:m  (ex-equal !>('copied row: confirm and set Ready again') !>(note.mc))
  ::  even after %patched confirms copy's new short-id AND next sync still has Ready=yes,
  ::  copy stays parked until Ready is toggled or owner confirms!
  ;<  cp1=(list card)  bind:m  (bridge-poke (patched-bridge-j sid 4))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cp1 'start')))
  ;<  cp2=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 5 ~[(mk-row-j 2 short-id.mc 'yes' '' 'proj-a' 'Copy' 'Copy spec' '' '') (mk-row-j 3 k0 'yes' 'Done' 'proj-a' 'Orig' 'Original spec' '' '')]))
  (ex-equal !>(|) !>((spits-act cp2 'start')))
::  18. M7: task-host gating on sheets + archiving on host change and %stand-down
++  test-m7-task-host-gating-and-archive-on-host-change
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'HostGate' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/hostgate' 0))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' '' '' 'proj-a' 'T1' 'S1' '' '')]))
  ::  move task-host away to ~nec -> sheet archived, unwatch-sheet emitted!
  ;<  cm=(list card)  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  =/  fs  (sheets-facts cm)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent fs)))
  ?>  ?=(^ fs)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'unwatch-sheet') !>((~(get by i.fs) 'type')))
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(`sheet-status:sur`%archived) !>(status:(~(got by sheets:(saved sav2)) sid)))
  ::  bridge rows while not task-host is ignored (zero tasks minted, zero starts)
  ;<  cb=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 2 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'T1' 'S1' '' '')]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cb 'start')))
  ::  also test %stand-down archives active sheets
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-poke %noun !>([%allow ~nec]))
  ;<  *  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%be-host ~])))
  ;<  *  bind:m  (set-src ~zod)
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Desig' 1 defs]))
  ;<  sav3=vase  bind:m  get-save
  =/  sid2=sheet-id:sur  id:(head ~(val by sheets:(saved sav3)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid2 'boards/desig' 0))
  ;<  csd=(list card)  bind:m  ((do-as ~nec) (do-poke %reins-designate !>(`designate:sur`[%stand-down ~])))
  =/  fs2  (sheets-facts csd)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent fs2)))
  ?>  ?=(^ fs2)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'unwatch-sheet') !>((~(get by i.fs2) 'type')))
  ;<  sav4=vase  bind:m  get-save
  (ex-equal !>(`sheet-status:sur`%archived) !>(status:(~(got by sheets:(saved sav4)) sid2)))
::  19. M8: %creating retries create-sheet; failed-create %error never syncs; prior-created %error does sync
++  test-m8-creating-retry-and-failed-create-safety
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ::  Sheet 1 stays %creating
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'StillCreating' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  s1=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ::  Sheet 2 fails create immediately (%error with last-sync=~, rev=0)
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Collided' 1 defs]))
  ;<  sav2=vase  bind:m  get-save
  =/  s2=sheet-id:sur
    id:(head (skim ~(val by sheets:(saved sav2)) |=(s=sheet:sur =(name.s 'Collided'))))
  ;<  *  bind:m  (bridge-poke (error-bridge-j s2 'page already exists'))
  ::  manual %sync on failed-create sheet fails; manual %sync on %creating re-emits create-sheet
  ;<  ~  bind:m  (ex-fail (do-poke %reins-sheet !>(`sheet-do:sur`[%sync s2])))
  ;<  cm1=(list card)  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%sync s1]))
  =/  mfs1  (sheets-facts cm1)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent mfs1)))
  ?>  ?=(^ mfs1)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'create-sheet') !>((~(get by i.mfs1) 'type')))
  ::  Sheet 3 created first (last-sync != ~) then later hits %error
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Recoverable' 1 defs]))
  ;<  sav3=vase  bind:m  get-save
  =/  s3=sheet-id:sur
    id:(head (skim ~(val by sheets:(saved sav3)) |=(s=sheet:sur =(name.s 'Recoverable'))))
  ;<  *  bind:m  (bridge-poke (created-bridge-j s3 'boards/recoverable' 0))
  ;<  *  bind:m  (bridge-poke (error-bridge-j s3 'transient read error'))
  ::  /sheets watch snapshot includes ONLY s3 (never s1 creating or s2 failed-create)
  ;<  wc=(list card)  bind:m  (do-watch /sheets)
  =/  wfs  (sheets-facts wc)
  ?>  ?=(^ wfs)
  =/  wsh  (~(got by i.wfs) 'sheets')
  ?>  ?=([%a *] wsh)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent p.wsh)))
  ::  sheet-sync-wake emits ONE batch with 2 items: create-sheet(s1) + sync-request(s3), NOTHING for s2!
  ;<  cw=(list card)  bind:m  (do-arvo /sheet-sync [%behn %wake ~])
  =/  sfs  (sheets-facts cw)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent sfs)))
  ?>  ?=(^ sfs)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'batch') !>((~(get by i.sfs) 'type')))
  =/  its  (~(got by i.sfs) 'items')
  ?>  ?=([%a *] its)
  ;<  ~  bind:m  (ex-equal !>(2) !>((lent p.its)))
  =/  types=(set @t)
    %-  silt
    %+  murn  p.its
    |=(j=json ?.(?=([%o *] j) ~ (so-at:lib p.j 'type')))
  (ex-equal !>(`(set @t)`(sy ~['create-sheet' 'sync-request'])) !>(types))
::  20. M9 changed-only facts + Minor 1 blocked-card dedup + Minor 2 cell normalization
++  test-m9-changed-only-and-minor1-minor2
  =/  defs=sheet-defaults:sur  [~ ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Quiet' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/quiet' 0))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' '' 'NoProj' 'Need proj' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ::  flush patch so sheet-dirty is empty
  ;<  *  bind:m  (do-arvo /sheet-patch [%behn %wake ~])
  ::  Minor 1: second advance/sync-wake with same missing-project note emits ZERO meta facts and does not re-dirty
  ;<  cw=(list card)  bind:m  (do-arvo /sheet-sync [%behn %wake ~])
  =/  meta-count=@ud
    %-  lent
    %+  skim  cw
    |=(c=card &(?=([%give %fact * %json *] c) =(~[/tasks] paths.p.c)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(meta-count))
  ;<  sav2=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>((~(has in sheet-dirty:(saved sav2)) sid)))
  ::  M9 + Minor 2: unchanged rows (with matching normalized status/notes + trailing space/CR) emit ZERO /tasks facts and do not dirty!
  =/  t0=task:sur  (head ~(val by tasks:(saved sav2)))
  =/  k0=@t        short-id:(~(got by task-meta:(saved sav2)) id.t0)
  =/  note-cr=@t   (crip "  missing project: set Project column or sheet default\0d  ")
  ;<  cu=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 3 ~[(mk-row-j 2 k0 'yes' ' Queued ' '' 'NoProj' 'Need proj' '' note-cr)]))
  =/  task-facts=@ud
    %-  lent
    %+  skim  cu
    |=(c=card &(?=([%give %fact *] c) =(~[/tasks] paths.p.c)))
  ;<  ~  bind:m  (ex-equal !>(0) !>(task-facts))
  ;<  sav3=vase  bind:m  get-save
  (ex-equal !>(|) !>((~(has in sheet-dirty:(saved sav3)) sid)))
::  21. Minor 3 owner-parked sticks across sync + Minor 4 default project update propagates
++  test-minor3-owner-parked-and-minor4-default-project
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Sticky' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/sticky' 0))
  ::  row 2: blank Project (uses default), row 3: explicit proj-b, both drafts initially
  =/  rs=(list json)
    :~  (mk-row-j 2 '' '' '' '' 'DefaultProj' 'Spec def' '' '')
        (mk-row-j 3 '' '' '' 'proj-b' 'ExplicitProj' 'Spec exp' '' '')
    ==
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  td=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Spec def'))))
  =/  te=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Spec exp'))))
  =/  kd=@t  short-id:(~(got by task-meta.st2) id.td)
  =/  ke=@t  short-id:(~(got by task-meta.st2) id.te)
  ::  Minor 4: update sheet default project to proj-c -> td updates to proj-c, te stays proj-b
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%update sid 'Sticky' 1 [`'proj-c' ~ %claude-code 'sonnet' 'auto' ~]]))
  ;<  sav3=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>('proj-c') !>(project:(~(got by tasks:(saved sav3)) id.td)))
  ;<  ~  bind:m  (ex-equal !>('proj-b') !>(project:(~(got by tasks:(saved sav3)) id.te)))
  ::  Minor 3: owner parks unstarted card td while sheet later has Ready=yes
  ::  First make td ready via owner, then park it via %set-status %parked -> keeps draft=%.y & sets owner-parked=%.y
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.td %parked]))
  ;<  sav4=vase  bind:m  get-save
  =/  md4  (~(got by task-meta:(saved sav4)) id.td)
  ;<  ~  bind:m  (ex-equal !>([& | &]) !>([draft.md4 ready.md4 owner-parked.md4]))
  ::  sync with Ready=yes does NOT unpark owner-parked card!
  ;<  c1=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 3 ~[(mk-row-j 2 kd 'yes' '' '' 'DefaultProj' 'Spec def' '' '') (mk-row-j 3 ke '' '' 'proj-b' 'ExplicitProj' 'Spec exp' '' '')]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act c1 'start')))
  ::  collaborator toggles Ready off -> clears owner-parked
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 4 ~[(mk-row-j 2 kd '' '' '' 'DefaultProj' 'Spec def' '' '') (mk-row-j 3 ke '' '' 'proj-b' 'ExplicitProj' 'Spec exp' '' '')]))
  ;<  sav5=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>(owner-parked:(~(got by task-meta:(saved sav5)) id.td)))
  ::  collaborator sets Ready=yes again -> NOW starts on updated default project proj-c!
  ;<  c2=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 5 ~[(mk-row-j 2 kd 'yes' '' '' 'DefaultProj' 'Spec def' '' '') (mk-row-j 3 ke '' '' 'proj-b' 'ExplicitProj' 'Spec exp' '' '')]))
  =/  starts  (start-opts-list c2)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent starts)))
  ?>  ?=(^ starts)
  (ex-equal !>(`(unit json)``s+'proj-c') !>((~(get by i.starts) 'project')))
::  22. Minor 6 (%ack-spec-edit guard + sheet link) + Minor 7 (empty cwd) + Nit (%edit opts guard)
++  test-minor6-ack-spawn-minor7-empty-cwd-and-edit-opts
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Follow' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/follow' 0))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'Orig' 'Spec v1' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  t0=task:sur  (head ~(val by tasks:(saved sav2)))
  =/  m0=task-meta:sur  (~(got by task-meta:(saved sav2)) id.t0)
  ::  Nit: %edit changing opts on a started task is refused; keeping same opts succeeds
  ;<  ~  bind:m
    (ex-fail (do-poke %reins-task-do !>(`task-do:sur`[%edit id.t0 'proj-a' 'Orig' 'Spec v1' [~zod %claude-code 'sonnet'] '/srv/proj-a' '{"worktree":false}'])))
  ;<  *  bind:m
    (do-poke %reins-task-do !>(`task-do:sur`[%edit id.t0 'proj-a' 'Orig renamed' 'Spec v1' [~zod %claude-code 'sonnet'] '/srv/proj-a' opts.m0]))
  ::  Minor 6: %ack-spec-edit with spawn=%.y fails when spec-edited is %.n
  ;<  ~  bind:m  (ex-fail (do-poke %reins-sheet !>(`sheet-do:sur`[%ack-spec-edit id.t0 %.y])))
  ::  trigger spec edit, then spawn -> follow-up card linked to parent sheet, survives next sync, obeys conc=1!
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 3 ~[(mk-row-j 2 short-id.m0 'yes' 'Working' 'proj-a' 'Orig' 'Spec v2' '' '')]))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%ack-spec-edit id.t0 %.y]))
  ;<  sav3=vase  bind:m  get-save
  =/  fu=task:sur  (head (skim ~(val by tasks:(saved sav3)) |=(t=task:sur !=(id.t id.t0))))
  =/  fm=task-meta:sur  (~(got by task-meta:(saved sav3)) id.fu)
  ;<  ~  bind:m  (ex-equal !>(`(unit sheet-id:sur)``sid) !>(sheet.fm))
  ;<  ~  bind:m  (ex-equal !>(&) !>(id-confirmed.fm))
  ::  next sync does NOT cancel/hide the spawned manual follow-up card!
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 4 ~[(mk-row-j 2 short-id.m0 'yes' 'Working' 'proj-a' 'Orig' 'Spec v2' '' '')]))
  ;<  sav4=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(|) !>(hidden:(~(got by task-meta:(saved sav4)) id.fu)))
  ::  marking follow-up Ready while t0 holds the only slot -> queued, does NOT start until t0 is Done!
  ;<  cr=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-ready id.fu %.y]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cr 'start')))
  ;<  cd=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.t0 %done]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act cd 'start')))
  ::  Minor 7: migrated request with empty cwd resolves [host cwd] from fleet dispatch on start,
  ::  and holds with a clear note when project has no active machine
  ;<  *  bind:m  (do-poke %reins-request !>(`request-do:sur`[%add 'proj-a' 'Empty cwd task']))
  ;<  *  bind:m  (do-poke %reins-request !>(`request-do:sur`[%add 'no-such-proj' 'Unresolved task']))
  ;<  sav5=vase  bind:m  get-save
  =/  tr=task:sur  (head (skim ~(val by tasks:(saved sav5)) |=(t=task:sur =(item.t 'Empty cwd task'))))
  =/  tu=task:sur  (head (skim ~(val by tasks:(saved sav5)) |=(t=task:sur =(item.t 'Unresolved task'))))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-ready id.tr %.y]))
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-ready id.tu %.y]))
  ;<  c-ok=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now id.tr]))
  ;<  ~  bind:m  (ex-equal !>(&) !>((spits-act c-ok 'start')))
  ;<  c-no=(list card)  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%prompt-now id.tu]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act c-no 'start')))
  ;<  sav6=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>('/srv/proj-a') !>(cwd:(~(got by tasks:(saved sav6)) id.tr)))
  (ex-equal !>('no active machine has project no-such-proj') !>(note:(~(got by task-meta:(saved sav6)) id.tu)))
::  23. N1: deleted card + row shift never overwrites neighbor's ID in patch-sheet
++  test-n1-deleted-card-row-shift-never-overwrites-neighbor-id
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'ShiftN1' 2 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/shiftn1' 0))
  =/  rs1=(list json)
    :~  (mk-row-j 2 '' '' '' 'proj-a' 'Victim' 'Delete me' '' '')
        (mk-row-j 3 '' '' '' 'proj-a' 'Neighbor' 'Keep me' '' '')
    ==
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs1))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  tv=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Delete me'))))
  =/  tn=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Keep me'))))
  =/  kv=@t  short-id:(~(got by task-meta.st2) id.tv)
  =/  kn=@t  short-id:(~(got by task-meta.st2) id.tn)
  ::  owner deletes Victim (was row 2)
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%delete id.tv]))
  ::  collaborator reorders rows: Neighbor moves UP to row 2, deleted Victim moves to row 3
  =/  rs2=(list json)
    :~  (mk-row-j 2 kn '' '' 'proj-a' 'Neighbor' 'Keep me' '' '')
        (mk-row-j 3 kv 'yes' '' 'proj-a' 'Victim' 'Delete me' '' '')
    ==
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 3 rs2))
  ;<  sav3=vase  bind:m  get-save
  ::  deleted card tracked its shifted row-order cleanly to 3
  ;<  ~  bind:m  (ex-equal !>(3) !>(row-order:(~(got by task-meta:(saved sav3)) id.tv)))
  ::  patch wake emits ONLY ONE patch row (row 2 with Neighbor's kn); hidden Victim is excluded!
  ;<  cp=(list card)  bind:m  (do-arvo /sheet-patch [%behn %wake ~])
  =/  pfs  (sheets-facts cp)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent pfs)))
  ?>  ?=(^ pfs)
  =/  ps  (~(got by i.pfs) 'patches')
  ?>  ?=([%a *] ps)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent p.ps)))
  ?>  ?=(^ p.ps)
  ?>  ?=([%o *] i.p.ps)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``(numb:enjs:format 2)) !>((~(get by p.i.p.ps) 'row')))
  =/  cells  (~(got by p.i.p.ps) 'cells')
  ?>  ?=([%o *] cells)
  (ex-equal !>(`(unit json)``s+kn) !>((~(get by p.cells) 'ID')))
::  24. M7 remainder: %set-task-host away parks unstarted open sheet cards and skips hidden cards in move-tasks
++  test-m7-host-change-parks-unstarted-and-skips-hidden-moves
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ::  add one manual non-hidden card + one sheet with an unconfirmed Ready (%open) card
  ;<  *  bind:m
    (do-poke %reins-task-do !>(`task-do:sur`[%add-card 'proj-a' 'Manual' 'Keep moving' [~zod %claude-code 'sonnet'] '/srv/proj-a' '{}' %.n]))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'LeaveHost' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/leavehost' 0))
  ::  blank-ID Ready=yes row -> unstarted %open sheet card (id-confirmed=%.n)
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'SheetOpen' 'Do not revive' '' '')]))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  tm-man=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Keep moving'))))
  =/  tm-sh=task:sur   (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Do not revive'))))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%open) !>(status.tm-sh))
  ::  First test clearing task-host to ~: sheet archived, unstarted %open sheet card parked+draft+hidden!
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host ~]))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  =/  sh-t3  (~(got by tasks.st3) id.tm-sh)
  =/  sh-m3  (~(got by task-meta.st3) id.tm-sh)
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%parked) !>(status.sh-t3))
  ;<  ~  bind:m  (ex-equal !>([& | &]) !>([draft.sh-m3 ready.sh-m3 hidden.sh-m3]))
  ::  Now move task-host to ~nec: hidden sheet card is skipped, ONLY manual card enters moves!
  ;<  *  bind:m  (do-poke %reins-admin !>(`admin:sur`[%set-task-host `~nec]))
  ;<  sav4=vase  bind:m  get-save
  =/  st4  (saved sav4)
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by moves.st4)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has by moves.st4) id.tm-man)))
  (ex-equal !>(|) !>((~(has by moves.st4) id.tm-sh)))
::  25. N2: deleting an unconfirmed sheet card sticks across syncs even before ID lands
++  test-n2-delete-unconfirmed-card-absorbed-on-next-sync
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'DelUnconf' 2 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/delunconf' 0))
  ::  two blank-ID rows arrive; neither is confirmed yet
  =/  rs1=(list json)
    :~  (mk-row-j 2 '' 'yes' '' 'proj-a' 'DropMe' 'Never run' '' '')
        (mk-row-j 3 '' '' '' 'proj-a' 'KeepMe' 'Stay draft' '' '')
    ==
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 1 rs1))
  ;<  sav2=vase  bind:m  get-save
  =/  st2  (saved sav2)
  =/  td=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Never run'))))
  =/  tk=task:sur  (head (skim ~(val by tasks.st2) |=(t=task:sur =(item.t 'Stay draft'))))
  =/  kd=@t  short-id:(~(got by task-meta.st2) id.td)
  =/  kk=@t  short-id:(~(got by task-meta.st2) id.tk)
  ;<  ~  bind:m  (ex-equal !>(|) !>(id-confirmed:(~(got by task-meta.st2) id.td)))
  ::  owner deletes DropMe BEFORE %patched arrives
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%delete id.td]))
  ::  %patched arrives for KeepMe -> confirms KeepMe, leaves hidden DropMe unconfirmed
  ;<  cp=(list card)  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cp 'start')))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  ;<  ~  bind:m  (ex-equal !>(&) !>(id-confirmed:(~(got by task-meta.st3) id.tk)))
  ;<  ~  bind:m  (ex-equal !>(|) !>(id-confirmed:(~(got by task-meta.st3) id.td)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has in deleted-ids:(~(got by sheets.st3) sid)) kd)))
  ::  next sync still carries DropMe with BLANK ID and Ready=yes (shifted to row 3) -> absorbed!
  =/  rs2=(list json)
    :~  (mk-row-j 2 kk '' '' 'proj-a' 'KeepMe' 'Stay draft' '' '')
        (mk-row-j 3 '' 'yes' '' 'proj-a' 'DropMe' 'Never run' '' '')
    ==
  ;<  cr=(list card)  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 3 rs2))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cr 'start')))
  ;<  sav4=vase  bind:m  get-save
  =/  st4  (saved sav4)
  ;<  ~  bind:m  (ex-equal !>(2) !>(~(wyt by tasks.st4)))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%cancelled) !>(status:(~(got by tasks.st4) id.td)))
  (ex-equal !>(&) !>(hidden:(~(got by task-meta.st4) id.td)))
::  26. N3: renaming a failed-create sheet recomputes page, resets to %creating, and emits create-sheet
++  test-n3-rename-failed-create-updates-page-and-retries
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Collided' 1 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (error-bridge-j sid 'page already exists'))
  ::  rename sheet via %update -> recomputes page to boards/fresh-board, clears error, emits create-sheet
  ;<  cu=(list card)  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%update sid 'Fresh Board' 2 defs]))
  =/  fs  (sheets-facts cu)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent fs)))
  ?>  ?=(^ fs)
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'create-sheet') !>((~(get by i.fs) 'type')))
  ;<  ~  bind:m  (ex-equal !>(`(unit json)``s+'boards/fresh-board') !>((~(get by i.fs) 'page')))
  ;<  sav2=vase  bind:m  get-save
  =/  sh2  (~(got by sheets:(saved sav2)) sid)
  ;<  ~  bind:m  (ex-equal !>(`sheet-status:sur`%creating) !>(status.sh2))
  ;<  ~  bind:m  (ex-equal !>('boards/fresh-board') !>(page.sh2))
  (ex-equal !>('') !>(last-error.sh2))
::  27. Lattice R2 N5: blank ID on already-started/done card reattaches and writes back original ID
++  test-lattice-n5-blank-id-on-started-done-card-reattaches
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'Reattach' 2 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/reattach' 0))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 1 ~[(mk-row-j 2 '' 'yes' '' 'proj-a' 'Shipped' 'Build feature X' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 2))
  ;<  sav2=vase  bind:m  get-save
  =/  t0=task:sur  (head ~(val by tasks:(saved sav2)))
  =/  k0=@t        short-id:(~(got by task-meta:(saved sav2)) id.t0)
  ::  mark card Done
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.t0 %done]))
  ;<  *  bind:m  (do-arvo /sheet-patch [%behn %wake ~])
  ::  ID cell gets cleared while Ready=yes stays set -> MUST reattach, ZERO duplicate, ZERO start!
  ;<  cr=(list card)  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 3 ~[(mk-row-j 2 '' 'yes' 'Done' 'proj-a' 'Shipped' 'Build feature X' '' '')]))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cr 'start')))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  ;<  ~  bind:m  (ex-equal !>(1) !>(~(wyt by tasks.st3)))
  ;<  ~  bind:m  (ex-equal !>(`task-status:sur`%done) !>(status:(~(got by tasks.st3) id.t0)))
  ;<  ~  bind:m  (ex-equal !>(&) !>((~(has in sheet-dirty.st3) sid)))
  ::  patch wake writes original k0 back into row 2!
  ;<  cp=(list card)  bind:m  (do-arvo /sheet-patch [%behn %wake ~])
  =/  pfs  (sheets-facts cp)
  ;<  ~  bind:m  (ex-equal !>(1) !>((lent pfs)))
  ?>  ?=(^ pfs)
  =/  ps  (~(got by i.pfs) 'patches')
  ?>  ?=([%a *] ps)
  ?>  ?=(^ p.ps)
  ?>  ?=([%o *] i.p.ps)
  =/  cells  (~(got by p.i.p.ps) 'cells')
  ?>  ?=([%o *] cells)
  (ex-equal !>(`(unit json)``s+k0) !>((~(get by p.cells) 'ID')))
::  28. N6 + Nits: duplicate ID prefers frozen-spec over row-order; %created rev guard; %patched preserves C1 %error
++  test-n6-dup-prefers-frozen-spec-and-bridge-nits
  =/  defs=sheet-defaults:sur  [`'proj-a' ~ %claude-code 'sonnet' 'auto' ~]
  %-  eval-mare
  =/  m  (mare ,~)
  ;<  *  bind:m  (do-init %reins reins-agent)
  ;<  *  bind:m  (do-load reins-agent `!>(sheet-test-state))
  ;<  *  bind:m  (do-poke %reins-sheet !>(`sheet-do:sur`[%create 'SpecWin' 2 defs]))
  ;<  sav1=vase  bind:m  get-save
  =/  sid=sheet-id:sur  id:(head ~(val by sheets:(saved sav1)))
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/specwin' 1))
  ;<  *  bind:m
    (bridge-poke (rows-bridge-j 'rows' sid 2 ~[(mk-row-j 3 '' 'yes' '' 'proj-a' 'Orig' 'Original spec' '' '')]))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 3))
  ;<  sav2=vase  bind:m  get-save
  =/  orig=task:sur  (head ~(val by tasks:(saved sav2)))
  =/  k0=@t          short-id:(~(got by task-meta:(saved sav2)) id.orig)
  ;<  *  bind:m  (do-poke %reins-task-do !>(`task-do:sur`[%set-status id.orig %done]))
  ::  N6: collaborator inserts a row above Orig (shifting Orig from row 3 -> 4)
  ::  and pastes an EDITED copy into row 3 (which matches old row-order=3!).
  ::  Started card MUST bind to row 4 (frozen-spec match), NOT row 3!
  =/  dup-rs=(list json)
    :~  (mk-row-j 3 k0 'yes' '' 'proj-a' 'Copy' 'Edited copy spec' '' '')
        (mk-row-j 4 k0 'yes' 'Done' 'proj-a' 'Orig' 'Original spec' '' '')
    ==
  ;<  cdup=(list card)  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 4 dup-rs))
  ;<  ~  bind:m  (ex-equal !>(|) !>((spits-act cdup 'start')))
  ;<  sav3=vase  bind:m  get-save
  =/  st3  (saved sav3)
  ;<  ~  bind:m  (ex-equal !>(2) !>(~(wyt by tasks.st3)))
  =/  mo3  (~(got by task-meta.st3) id.orig)
  ;<  ~  bind:m  (ex-equal !>([4 |]) !>([row-order.mo3 spec-edited.mo3]))
  ::  Nit 1: stale replayed %created with rev=0 below current rev=4 is ignored!
  ;<  *  bind:m  (bridge-poke (created-bridge-j sid 'boards/specwin' 0))
  ;<  sav4=vase  bind:m  get-save
  ;<  ~  bind:m  (ex-equal !>(4) !>(rev:(~(got by sheets:(saved sav4)) sid)))
  ::  Nit 2: C1 empty payload sets %error; %patched does NOT clear %error back to %active!
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 5 ~))
  ;<  *  bind:m  (bridge-poke (patched-bridge-j sid 6))
  ;<  sav5=vase  bind:m  get-save
  =/  sh5  (~(got by sheets:(saved sav5)) sid)
  ;<  ~  bind:m  (ex-equal !>(`sheet-status:sur`%error) !>(status.sh5))
  ;<  ~  bind:m  (ex-equal !>('empty sheet payload; check header row') !>(last-error.sh5))
  ::  valid non-empty %rows DOES recover %error back to %active
  ;<  *  bind:m  (bridge-poke (rows-bridge-j 'rows' sid 7 ~[(mk-row-j 4 k0 'yes' 'Done' 'proj-a' 'Orig' 'Original spec' '' '')]))
  ;<  sav6=vase  bind:m  get-save
  (ex-equal !>(`sheet-status:sur`%active) !>(status:(~(got by sheets:(saved sav6)) sid)))
--
