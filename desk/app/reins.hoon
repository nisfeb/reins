::  reins: command AI agents across a cluster of urbit-bearing machines
::
::    symmetric agent: controller role (forwards commands over ames,
::    mirrors sessions) + host role (owns the lick socket, relays to
::    the local harness daemon). protocol: sur/reins.hoon.
::
/-  reins
/+  lib=reins, default-agent, dbug
|%
+$  versioned-state  $%(state-0 state-1 state-2 state-3 state-4 state-5 state-6 state-7 state-8 state-9 state-10 state-11 state-12 state-13 state-14 state-15 state-16 state-17 state-18 state-19 state-20 state-21 state-22 state-23 state-24 state-25 state-26)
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
::  state-2 adds tick-timer: the deadline of the single outstanding /tick
::  behn timer (~ when disarmed). tracked so arm-tick can %rest the prior
::  wait before issuing a new one — behn keys timers by [date duct], so
::  exact cancellation needs the date. one live /tick timer at a time.
+$  state-2
  $:  %2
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
  ==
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
      own=host-report-3:reins
      reports=(map ship host-report-3:reins)
  ==
::  state-4: projects carry their last commit time
+$  state-4
  $:  %4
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
::  state-5: each session's start options and last activity (sess-meta),
::  for the client's session list. meta sits right after the tag so the
::  rest is state-4's tail as is; a session without meta has empty values.
+$  state-5
  $:  %5
      meta=(map sid:reins sess-meta:reins)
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
::  state-6: each machine's latest health (v0.2.0), ours included, right
::  after the tag so the rest is state-5's tail as is
+$  state-6
  $:  %6
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-7: each ship's desk protocol and harness version (v0.2.0), ours
::  included, right after the tag so the rest is state-6's tail as is
+$  state-7
  $:  %7
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-8: who made us task host (so only they can stand us down),
::  tasks on their way to a new host, and the last task-host problems for
::  the app (v0.2.14), right after the tag
+$  state-8
  $:  %8
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      ::  the last task-host problems, newest first, each about a task or not
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      ::  designate pokes awaiting their answer, oldest first, per ship
      ::  (one wire per ship, so they arrive and are answered in order)
      outbox=(map ship (list @ta))
      ::  task changes made before the new host agreed to host, held for it
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-9 (v0.2.16), right after the tag: each session's queued
::  messages (we control it); the one being delivered, whether its host
::  has acked it and whether its turn has started (worked); and each
::  session's last turn mark, with when it came
+$  state-9
  $:  %9
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      ::  send-now turns sent to a remote host, oldest first, until it
      ::  answers: an older host refuses them and they go back to the queue
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      ::  the last task-host problems, newest first, each about a task or not
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      ::  designate pokes awaiting their answer, oldest first, per ship
      ::  (one wire per ship, so they arrive and are answered in order)
      outbox=(map ship (list @ta))
      ::  task changes made before the new host agreed to host, held for it
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-10 (v0.2.18), right after the tag: how each task's session
::  last ended, on the task host and on its controllers' mirrors
+$  state-10
  $:  %10
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      ::  send-now turns sent to a remote host, oldest first, until it
      ::  answers: an older host refuses them and they go back to the queue
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      ::  the last task-host problems, newest first, each about a task or not
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      ::  designate pokes awaiting their answer, oldest first, per ship
      ::  (one wire per ship, so they arrive and are answered in order)
      outbox=(map ship (list @ta))
      ::  task changes made before the new host agreed to host, held for it
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-11 (c2), right after the tag: each machine's health history,
::  newest first, 5 minutes apart and at most a day (+add-sample:lib)
+$  state-11
  $:  %11
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      ::  send-now turns sent to a remote host, oldest first, until it
      ::  answers: an older host refuses them and they go back to the queue
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      ::  the last task-host problems, newest first, each about a task or not
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      ::  designate pokes awaiting their answer, oldest first, per ship
      ::  (one wire per ship, so they arrive and are answered in order)
      outbox=(map ship (list @ta))
      ::  task changes made before the new host agreed to host, held for it
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-12 (F1), right after the tag: each session's cumulative spend,
::  from its harness's {sessionSpend} output blocks; empty on migration
::  and for any harness too old to report it
+$  state-12
  $:  %12
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-13 (protocol 13), right after the tag: scheduled runs, and the
::  one behn timer that wakes for the soonest; both empty on migration
+$  state-13
  $:  %13
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-14 (protocol 14), right after the tag: feature requests; empty
::  on migration
+$  state-14
  $:  %14
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-15, right after the tag: how many entries of each mirror's log
::  are our own (an unreachable, a feed restored), not its host's. a
::  mirror's seqs are its host's shifted by that many, so the host's
::  next event never lands on a seq our own entry took; seeded on
::  migration from each mirror's log (+old-skew)
+$  state-15
  $:  %15
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-16, right after the tag: when each entry entered a session's
::  log, by seq (+stamp-entry): logged on a host, received on a mirror,
::  written for our own. beside the log, so the session and update molds
::  every ship shares stay as they are; none for entries before it
+$  state-16
  $:  %16
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-17 (protocol 16), right after the tag: the last label the
::  harness made for each session (its {"sessionTitle"} output), and the
::  sessions renamed by hand (%set-title). a label never replaces a name
::  given by hand; renaming such a session to nothing gives it its label
::  back
+$  state-17
  $:  %17
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-18 (protocol 17), right after the tag: each machine's state
::  (paused or draining; +device-state:reins), for the devices we watch
::  and for ourselves. beside the devices, whose mold every older state
::  shares; one without an entry is active, as every device is on
::  migration
+$  state-18
  $:  %18
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-19 (protocol 18), right after the tag: each schedule's book
::  of runs (+sched-book:reins), keyed by its id. a schedule without one
::  (every one on migration) is not quiet and has no runs
+$  state-19
  $:  %19
      books=(map @uv sched-book:reins)
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-20 (protocol 20), right after the tag: service connections,
::  secret-free (+connection:reins), and what their events keep (an
::  activity log, watched inboxes, webhooks). none on migration
+$  state-20
  $:  %20
      connections=(map @uv connection:reins)
      cx=conn-side:reins
      books=(map @uv sched-book:reins)
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-21 (protocol 21), right after the tag: who owns this machine
::  besides this ship (empty is the old rule: its only allowed ship),
::  who the machines we watch say their owners and members are, and the
::  one-shot acceptance of a copy from a ship (+handle-admin
::  %accept-copy). none on migration
+$  state-21
  $:  %21
      owners=(set ship)
      peers=(map ship owner-view:reins)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:reins)
      cx=conn-side:reins
      books=(map @uv sched-book:reins)
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-22 (v0.2.96): how far each session was read, on whichever
::  device read it last (%reins-seen), so a session read on one device
::  is read on all. none on migration
+$  state-22
  $:  %22
      seen=(map sid:reins @ud)
      owners=(set ship)
      peers=(map ship owner-view:reins)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:reins)
      cx=conn-side:reins
      books=(map @uv sched-book:reins)
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-23 (protocol 22): fleet watchdog hosts, periodic dead-man's
::  switch behn timer, and startup grace period after reload/controller gap
+$  state-23
  $:  %23
      watch-hosts=(map ship watch-host:reins)
      watch-timer=(unit @da)
      watch-grace=(unit @da)
      seen=(map sid:reins @ud)
      owners=(set ship)
      peers=(map ship owner-view:reins)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:reins)
      cx=conn-side:reins
      books=(map @uv sched-book:reins)
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-24: bounded snapshots of forgotten sessions we controlled
::  (/x/cleared), so external readers (orrery) never miss cleared work
+$  state-24
  $:  %24
      cleared=(list cleared-sess:reins)
      watch-hosts=(map ship watch-host:reins)
      watch-timer=(unit @da)
      watch-grace=(unit @da)
      seen=(map sid:reins @ud)
      owners=(set ship)
      peers=(map ship owner-view:reins)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:reins)
      cx=conn-side:reins
      books=(map @uv sched-book:reins)
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-25: starred/bookmarked sessions synced across devices and kept
::  out of forget-finished / 30-day sweeps
+$  state-25
  $:  %25
      starred=(set sid:reins)
      cleared=(list cleared-sess:reins)
      watch-hosts=(map ship watch-host:reins)
      watch-timer=(unit @da)
      watch-grace=(unit @da)
      seen=(map sid:reins @ud)
      owners=(set ship)
      peers=(map ship owner-view:reins)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:reins)
      cx=conn-side:reins
      books=(map @uv sched-book:reins)
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
::  state-26: unified kanban board metadata + collaborative lattice sheets
+$  state-26
  $:  %26
      sheets=(map sheet-id:reins sheet:reins)
      task-meta=(map task-id:reins task-meta:reins)
      sheet-timer=(unit @da)
      sheet-dirty=(set sheet-id:reins)
      sheet-patch-timer=(unit @da)
      starred=(set sid:reins)
      cleared=(list cleared-sess:reins)
      watch-hosts=(map ship watch-host:reins)
      watch-timer=(unit @da)
      watch-grace=(unit @da)
      seen=(map sid:reins @ud)
      owners=(set ship)
      peers=(map ship owner-view:reins)
      accept=(unit [from=ship until=@da])
      connections=(map @uv connection:reins)
      cx=conn-side:reins
      books=(map @uv sched-book:reins)
      dev-states=(map ship device-state:reins)
      labels=(map sid:reins @t)
      titled=(set sid:reins)
      stamps=(map sid:reins (map @ud @da))
      skew=(map sid:reins @ud)
      requests=(map @uv request:reins)
      schedules=(map @uv schedule:reins)
      sched-timer=(unit @da)
      spend=(map sid:reins sess-spend:reins)
      history=(map ship (list sample:reins))
      results=(map task-id:reins task-result:reins)
      queues=(map sid:reins (list queued:reins))
      delivering=(map sid:reins [=queued:reins acked=? worked=? lost=?])
      injecting=(map sid:reins (list queued:reins))
      turns=(map sid:reins [mark=?(%working %idle %unknown) at=@da])
      designated-by=(unit ship)
      moves=(map task-id:reins task-move:reins)
      task-notes=(list [at=@da id=(unit task-id:reins) note=@t])
      outbox=(map ship (list @ta))
      waiting=(unit [host=ship dos=(list task-do:reins)])
      versions=(map ship version-info:reins)
      health=(map ship health:reins)
      meta=(map sid:reins sess-meta:reins)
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
+$  card  card:agent:gall
--
%-  agent:dbug
::  each task host's schedule as it last told us (/task-tick). not saved:
::  a reload re-watches, and the host re-sends it on watch
=|  host-ticks=(map ship [tick=(unit @dr) next=(unit @da)])
::  each hosted session's cwd git state (F2, read-only), as the harness last
::  reported it on a %status event. not saved: the harness re-reports it each
::  turn, so a reload need not keep it.
=|  git-state=(map sid:reins git-state:reins)
::  each hosted session's explicit needs-attention reason (F3), the agent's own
::  hand-raise via [needs-attention: ...] in its output, as the harness last
::  reported it on a %status event. cleared on the session's next turn start.
::  not saved: it reflects the current situation, recomputed each render, and
::  the harness re-raises if still warranted. the derived parts (a failed/killed
::  last turn, an undelivered queued message) need no storage at all.
=|  attention=(map sid:reins @t)
::  the latest login-verification result per machine and account (v0.2.34),
::  from a harness %report of kind login. transient: it holds no token and
::  need not survive a reload (a fresh /login re-reports). /x/logins reads it.
=|  logins=(map ship (map @t login-result:reins))
=|  state-26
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
  [[%pass /lick %arvo %l %spin /'reins.sock'] bind-hook:hc arm-sweep:hc]
::
++  on-save  !>(state)
::
++  on-load
  |=  old-vase=vase
  ^-  (quip card _this)
  =/  old  ((soft versioned-state) q.old-vase)
  ::  a state we cannot read is never thrown away: crash, so gall refuses
  ::  the upgrade and keeps the old agent with every session, device and
  ::  task it holds, and the next build can read it
  ?~  old
    ~|  'reins: saved state does not fit any known state; upgrade refused'
    ~|  %reins-state-migration-failed
    !!
  =^  cards  state  (load:hc u.old)
  ::  reports no longer need you (v0.2.95): drop what older desks flagged
  =.  books.state  (drop-report-flags:lib books.state)
  ::  a new desk may speak a new protocol: tell /version watchers now,
  ::  not at the harness's next hello, which can be days away
  :_  this
  [[%give %fact ~[/version] %reins-version !>(own-version:hc)] cards]
::
++  on-poke
  |=  [=mark =vase]
  ^-  (quip card _this)
  ?+    mark  (on-poke:def mark vase)
      %noun
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-admin:hc ;;(admin:reins q.vase))
    [cards this(git-state live-git:hc, attention live-attention:hc, logins live-logins:hc)]
  ::
      %reins-admin
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-admin:hc !<(admin:reins vase))
    [cards this(git-state live-git:hc, attention live-attention:hc, logins live-logins:hc)]
  ::
      %reins-command
    ?>  (allowed:hc src.bowl)
    =^  cards  state  (handle-command:hc src.bowl !<(command:reins vase))
    [cards this(git-state live-git:hc, attention live-attention:hc)]
  ::
      %reins-do
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-do:hc !<(do:reins vase))
    [cards this(git-state live-git:hc, attention live-attention:hc)]
  ::
      %json
    ?>  =(our.bowl src.bowl)
    =/  jon=json  !<(json vase)
    ?:  ?&(?=([%o *] jon) (~(has by p.jon) 'bridge'))
      =/  br=sheet-bridge:reins
        ~|('reins: bad sheet bridge json' (need (de-sheet-bridge:lib jon)))
      =^  cards  state  (handle-sheet-bridge:hc br)
      [cards this(git-state live-git:hc, attention live-attention:hc)]
    =/  act=do:reins  ~|('reins: bad do json' (need (de-do:lib jon)))
    =^  cards  state  (handle-do:hc act)
    [cards this(git-state live-git:hc, attention live-attention:hc)]
  ::
      %reins-sheet
    ::  collaborative lattice workstream sheets (protocol 23)
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-sheet-do:hc !<(sheet-do:reins vase))
    [cards this(git-state live-git:hc, attention live-attention:hc)]
  ::
      %reins-device-do
    ::  a device's harness (its reins CLI) starts or drives a session we
    ::  control on it (protocol 19)
    ?>  (allowed:hc src.bowl)
    =^  cards  state  (handle-device-do:hc src.bowl !<(device-do:reins vase))
    [cards this(git-state live-git:hc, attention live-attention:hc)]
  ::
      %reins-owners
    ::  protocol 21: a machine's owner changes its owners. only an owner
    ::  may, and the guard in +owner-change keeps one remote owner
    ?>  (is-owner:hc src.bowl)
    =^  cards  state  (owner-change:hc !<(owner-act:reins vase))
    [cards this]
  ::
      %reins-copy
    ::  protocol 21: the copy we armed with %accept-copy, from that ship
    =^  cards  state  (take-copy:hc src.bowl !<(copy:reins vase))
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
  ::
      %reins-queue
    ::  a send (or a queued one) for a session we control, and queue edits
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-queue:hc !<(queue-do:reins vase))
    [cards this]
  ::
      %reins-designate
    ::  a controller makes us task host, or undoes it, or sets our tick
    ?>  (allowed:hc src.bowl)
    =^  cards  state  (handle-designate:hc src.bowl !<(designate:reins vase))
    [cards this]
  ::
      %reins-schedule
    ::  our own schedules (protocol 13): only we keep or edit them. the
    ::  inboxes they wait on are watched, and no others
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-schedule:hc !<(schedule-do:reins vase))
    =^  more  state  sync-watch:hc
    [(weld cards more) this]
  ::
      %handle-http-request
    ::  a call to a schedule's webhook (protocol 20), from eyre
    ?>  =(our.bowl src.bowl)
    =/  [eid=@ta req=inbound-request:eyre]
      !<([@ta inbound-request:eyre] vase)
    =^  cards  state  (handle-hook:hc eid req)
    [cards this]
  ::
      %reins-request
    ::  requests retired into unified kanban board (protocol 23):
    ::  %add creates a parked draft task; other arms return a clean error
    ?>  =(our.bowl src.bowl)
    =/  rd=request-do:reins  !<(request-do:reins vase)
    ?.  ?=(%add -.rd)
      ~|('reins: requests retired; use unified task board' !!)
    =^  cards  state  (add-legacy-request:hc app.rd text.rd)
    [cards this]
  ::
      %reins-seen
    ::  a session read on one of our devices (state-22): the newest mark
    ::  wins, marks for sessions no longer here are dropped, and a real
    ::  advance notifies every connected device on /sessions
    ?>  =(our.bowl src.bowl)
    =/  sd  !<(seen-do:reins vase)
    =/  here  |=(s=sid:reins |((~(has by hosted) s) (~(has by mirrored) s)))
    ?.  (here sid.sd)  `this
    =/  prev=@ud  (~(gut by seen) sid.sd 0)
    =/  next=@ud  (max active.sd prev)
    =.  seen  (~(put by seen) sid.sd next)
    =.  seen  (malt (skim ~(tap by seen) |=([s=sid:reins *] (here s))))
    ?:  =(next prev)  `this
    [[%give %fact ~[/sessions] %json !>((en-seen:lib sid.sd next))]~ this]
  ::
      %reins-connection
    ::  our own service connections (protocol 20)
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-connection:hc !<(connection-do:reins vase))
    =^  more  state  sync-watch:hc
    [(weld cards more) this]
  ::
      %reins-watchdog
    ::  fleet watchdog configuration and mute controls (protocol 22)
    ?>  =(our.bowl src.bowl)
    =^  cards  state  (handle-watchdog-do:hc !<(watchdog-do:reins vase))
    [cards this]
  ==
::
++  on-watch
  |=  =path
  ^-  (quip card _this)
  ?+    path  (on-watch:def path)
      [%http-response @ ~]
    ?>  =(our.bowl src.bowl)
    `this
  ::
      [%queue ~]
    ::  every session's queue now, then each change
    ?>  =(our.bowl src.bowl)
    :_  this
    %+  turn  ~(tap by queues)
    |=  [s=sid:reins q=(list queued:reins)]
    [%give %fact ~ %json !>((en-queue:lib s q (in-flight:hc s) (held:hc s)))]
  ::
      [%sessions ~]
    ::  forgotten sessions, as {"forgotten":[sid]} facts, for our clients
    ?>  =(our.bowl src.bowl)
    `this
  ::
      [%sheets ~]
    ::  same-ship Lattice bridge subscription for workstream sheets (protocol 23)
    ?>  =(our.bowl src.bowl)
    =/  live=(list sheet:reins)
      ?.  =(task-host `our.bowl)  ~
      %+  skim  ~(val by sheets)
      |=  s=sheet:reins
      ?|  ?=(%active status.s)
          &(?=(%error status.s) |(?=(^ last-sync.s) (gth rev.s 0)))
      ==
    :_  this
    [%give %fact ~ %json !>((en-sheets-snapshot:lib live now.bowl))]~
  ::
      [%inventory ~]
    ?>  (allowed:hc src.bowl)
    :_  this
    =/  inv=inventory-update:reins  [harness inventory]
    [%give %fact ~ %reins-inventory !>(inv)]~
  ::
      ?([%session @ @ ~] [%session @ @ @ ~])
    ::  an optional from seq: replay only the log from there on (a client
    ::  following a live session for notifications needs only new events)
    =/  who  (slaw %p i.t.path)
    =/  key  (slaw %uv i.t.t.path)
    =/  fro=(unit @ud)  ?~(t.t.t.path `0 (de-seq:lib i.t.t.t.path))
    ?>  &(?=(^ who) ?=(^ key) ?=(^ fro))
    ?>  |((allowed:hc src.bowl) =(our.bowl src.bowl))
    ?>  |(=(src.bowl u.who) =(src.bowl our.bowl))
    =/  s=sid:reins  [u.who u.key]
    =/  ses  (session-of:hc s)
    ?~  ses  `this                  ::  start poke may still be in flight
    :_  this
    %+  weld
      %+  turn
        %+  skim  (flop log.u.ses)  ::  replay backlog, ascending
        |=([seq=@ud *] (gte seq u.fro))
      |=  [seq=@ud e=event:reins]
      ^-  card
      [%give %fact ~ %reins-update !>(`update:reins`[s seq e])]
    ::  then its git state and attention, if we host it and know any
    ^-  (list card)
    =/  gi  (~(get by git-state) s)
    =/  at  (~(get by attention) s)
    ?.  ?&((~(has by hosted) s) |(?=(^ gi) ?=(^ at)))  ~
    [%give %fact ~ %json !>((en-side:lib s gi at))]~
  ::
      [%tasks ~]
    ::  the list, its items and its results: for us, our owner (who alone
    ::  may make us task host) and the ship that did, the controllers our
    ::  list is theirs to follow. /report and /health stay open to every
    ::  allowed ship: fleet monitoring follows them
    ?>  ?|((is-owner:hc src.bowl) =(designated-by `src.bowl))
    :_  this                        ::  replay every task as a snapshot
    ;:  weld
      %+  turn  ~(val by tasks)
      |=  t=task:reins
      ^-  card
      [%give %fact ~ %reins-task-update !>(`task-update:reins`[%snapshot t])]
      ::  then each task's result
      %+  turn  ~(tap by results)
      |=  [id=task-id:reins r=task-result:reins]
      ^-  card
      [%give %fact ~ %json !>((en-result-fact:lib id r))]
      ::  then each task's metadata (additive json fact, protocol 23)
      %+  turn  ~(val by tasks)
      |=  t=task:reins
      ^-  card
      (emit-meta-only:hc id.t (meta-of:hc id.t t))
    ==
  ::
      [%task-tick ~]
    ::  our tick schedule, now and at each re-arm (+arm-tick)
    ?>  (allowed:hc src.bowl)
    :_  this
    [%give %fact ~ %json !>((en-tick:lib own-tick:hc))]~
  ::
      [%report ~]
    ?>  (allowed:hc src.bowl)
    [(report-cards:hc ~) this]
  ::
      [%health ~]
    ?>  (allowed:hc src.bowl)
    =/  h  (~(get by health) our.bowl)
    ::  who owns us rides the same feed (protocol 21), as json
    =/  own=card  [%give %fact ~ %json !>((en-owners-fact:lib owner-view-now:hc))]
    =/  wd=(list card)
      =/  w  (~(get by watch-hosts) our.bowl)
      ?~  w  ~
      =/  wr=watchdog-report:reins
        [name.u.w role.u.w (div interval.u.w ~s1) checks.u.w]
      [%give %fact ~ %json !>((en-watchdog-fact:lib wr))]~
    :_  this
    ?~  h  [own wd]
    [[%give %fact ~ %reins-health !>(u.h)] own wd]
  ::
      [%version ~]
    ?>  (allowed:hc src.bowl)
    :_  this
    [%give %fact ~ %reins-version !>(own-version:hc)]~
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
  ::  a device's harness and agents: its status as we last saw it, its
  ::  agents from its latest /report. never crashes: an unknown ship (or
  ::  not a ship) is down with none; ourselves is our own inventory.
      [%x %inventory who=@ ~]
    =/  who  (slaw %p who.pole)
    =/  inv=inventory-update:reins
      ?~  who  [%down ~]
      ?:  =(u.who our.bowl)  [harness inventory]
      =/  d  (~(get by devices) u.who)
      :-  ?:(&(?=(^ d) =(%up harness.u.d)) %up %down)
      agents:(~(gut by reports) u.who *host-report:reins)
    ``json+!>((en-inventory:lib inv))
  ::
      [%x %devices ~]
    :^  ~  ~  %json
    !>  %+  with-device-roles:lib
          %:  en-devices:lib
            our.bowl
            (state-of:hc our.bowl)
            (~(put by peers) our.bowl owner-view-now:hc)
            %+  turn  ~(tap by devices)
            |=  [s=ship d=device:reins]
            [s online.d harness.d (state-of:hc s)]
            health
            versions
          ==
        [our.bowl roles-map:hc]
  ::
      [%x %watchdog ~]
    ::  fleet watchdog status, checks, alert state and mutes (protocol 22)
    ``json+!>((en-watchdog-all:lib watch-hosts now.bowl))
  ::
      [%x %history ~]
    ::  each machine's health history, its own scry so /x/devices stays small
    ``json+!>((en-history-all:lib history now.bowl))
  ::
      [%x %usage ~]
    ::  per-ship Claude usage windows + spend, for the providers pane
    ``json+!>((en-usage:lib reports))
  ::
      [%x %schedules ~]
    ::  our scheduled runs (protocol 13), soonest first
    ``json+!>((en-schedules-hooks:lib ~(val by schedules) books hooks.cx))
  ::
      [%x %connection-log id=@ ~]
    ::  a connection's activity (protocol 20), newest first
    =/  i  (slaw %uv id.pole)
    ?~  i  [~ ~]
    ``json+!>((en-conn-log:lib (~(gut by log.cx) u.i ~)))
  ::
      [%x %requests ~]
    ::  requests consolidated into unified task board (protocol 23); keep []
    ::  for backward compatibility with older external readers
    ``json+!>(`json`[%a ~])
  ::
      [%x %sheets ~]
    ::  collaborative workstream sheets + live Lattice connection status
    ``json+!>(en-sheets-now:hc)
  ::
      [%x %connections ~]
    ::  our service connections (protocol 20), by name. secret-free
    ``json+!>((en-connections:lib ~(val by connections)))
  ::
      [%x %export ~]
    ::  the whole saved state, jammed: a backup taken with the ship up,
    ::  which %restore-state puts back. a local scry, so ours alone
    ``noun+!>((jam state))
  ::
      [%x %logins ~]
    ::  the latest login-verification result per machine and account
    ::  (v0.2.34); secret-free, never carries a token
    ``json+!>((en-logins:lib logins))
  ::
      [%x %sessions ~]
    =/  all  (weld ~(tap by hosted) ~(tap by mirrored))
    :^  ~  ~  %json
    !>  ^-  json
    :-  %a
    %+  turn  all
    |=  [* s=session:reins]
    %+  with-starred:lib
      %+  with-seen:lib
        %:  en-session:lib
          s
          (~(get by meta) sid.s)
          (~(get by spend) sid.s)
          (~(get by git-state) sid.s)
          (needs-of:hc sid.s)
          (turn-mark:hc sid.s)
        ==
      (~(get by seen) sid.s)
    (~(has in starred) sid.s)
  ::
  ::  bounded snapshots of sessions we controlled and forgot (state-24),
  ::  newest first, for external readers such as orrery
      [%x %cleared ~]
    ``json+!>((en-cleared:lib prune-cleared:hc))
  ::
  ::  cleared sessions with cleared >= since (unix seconds)
      [%x %cleared since=@ ~]
    =/  sn  (de-seq:lib since.pole)
    ?~  sn  [~ ~]
    =/  cs=(list cleared-sess:reins)
      %+  skim  prune-cleared:hc
      |=(c=cleared-sess:reins (gte (da-unix:lib cleared.c) u.sn))
    ``json+!>((en-cleared:lib cs))
  ::
      [%x %queue ~]
    ::  every session's queued messages, oldest first
    :^  ~  ~  %json
    !>  ^-  json
    :-  %a
    %+  turn  ~(tap by queues)
    |=([s=sid:reins q=(list queued:reins)] (en-queue:lib s q (in-flight:hc s) (held:hc s)))
  ::
      [%x %tasks ~]
    :^  ~  ~  %json
    !>  ^-  json
    :-  %a
    %+  turn  ~(val by tasks)
    |=(t=task:reins (task-status:hc t))
  ::
      [%x %task-host ~]
    :^  ~  ~  %json
    !>  ^-  json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    ::  off the host, its schedule as it last told us
    =/  [tk=(unit @dr) nx=(unit @da)]
      ?:  =(task-host `our.bowl)  [tick tick-timer]
      schedule:hc
    :~  ['host' ?~(task-host ~ [%s (scot %p u.task-host)])]
        ['tick' ?~(tk ~ [%s (scot %dr u.tk)])]
        ::  when the host's tick next fires (unix s); null when disarmed or unknown
        ['nextTick' ?~(nx ~ (numb:enjs:format (da-unix:lib u.nx)))]
        ::  who made us task host, if a controller did
        ['designatedBy' ?~(designated-by ~ [%s (scot %p u.designated-by)])]
        ::  the last task-host problems, newest first, and tasks not yet moved
        ['problems' [%a (turn task-notes |=([* * n=@t] [%s n]))]]
        :-  'unmoved'
        :-  %a
        %+  turn  ~(val by moves)
        |=  mv=task-move:reins
        %-  pairs:enjs:format
        :~  ['id' [%s (scot %uv id.task.mv)]]
            ['item' [%s item.task.mv]]
            ['to' [%s (scot %p to.mv)]]
            ['why' ?~(why.mv ~ [%s u.why.mv])]
        ==
    ==
  ::
      [%x %dispatch ~]
    =/  remote=(list [ship host-report:reins])
      %+  murn  ~(tap by reports)
      |=  [s=ship hr=host-report:reins]
      =/  d  (~(get by devices) s)
      ?.  ?&(?=(^ d) online.u.d ?=(%up harness.u.d))  ~
      `[s hr]
    =/  hosts=(list [s=ship hr=host-report:reins])
      %+  skim
        ?.(?=(%up harness) remote [[our.bowl own-report:hc] remote])
      |=([s=ship *] !?=(%watcher (role-of:hc s)))
    =/  base=json  (en-dispatch:lib now.bowl hosts dev-states)
    ?>  ?=([%o *] base)
    ::  per project, what its last session we started was started with
    =/  ours=(list [session:reins sess-meta:reins])
      %+  murn  (weld ~(val by mirrored) ~(val by hosted))
      |=  s=session:reins
      ?.  =(controller.sid.s our.bowl)  ~
      =/  m  (~(get by meta) sid.s)
      ?~(m ~ `[s u.m])
    ``json+!>(`json`[%o (~(put by p.base) 'defaults' (en-defaults:lib ours))])
  ::
      [%x %session who=@ key=@ %log from=@ ~]
    =/  who  (slaw %p who.pole)
    =/  key  (slaw %uv key.pole)
    =/  fro  (de-seq:lib from.pole)
    ?:  |(?=(~ who) ?=(~ key) ?=(~ fro))  [~ ~]
    =/  s=sid:reins  [(need who) (need key)]
    =/  ses  (session-of:hc s)
    ?~  ses  ``json+!>(`json`[%a ~])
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
  ::
  ::  when each entry from seq from on entered the session's log
  ::  (+stamp-entry), ascending: [{seq, at}] with at in unix ms. an
  ::  unknown session, or entries from before state-16, have none
      [%x %session who=@ key=@ %stamps from=@ ~]
    =/  who  (slaw %p who.pole)
    =/  key  (slaw %uv key.pole)
    =/  fro  (de-seq:lib from.pole)
    ?:  |(?=(~ who) ?=(~ key) ?=(~ fro))  [~ ~]
    =/  m=(map @ud @da)  (~(gut by stamps) [(need who) (need key)] ~)
    :^  ~  ~  %json
    !>  ^-  json
    :-  %a
    %+  turn
      %+  sort
        (skim ~(tap by m) |=([seq=@ud *] (gte seq (need fro))))
      |=([a=[@ud *] b=[@ud *]] (lth -.a -.b))
    |=  [seq=@ud at=@da]
    ^-  json
    %-  pairs:enjs:format
    ~[['seq' (numb:enjs:format seq)] ['at' (numb:enjs:format (da-unix-ms:lib at))]]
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
      ?~  p.sign
        =^  cards  state  (restore-mirror:hc s)
        [cards this]
      =^  cards  state  (fail-mirror:hc s 'host refused subscription')
      [cards this]
    ::
        %kick
      ::  a kick is the host dropping our feed (a clogged queue, a
      ::  restart), not the session ending: keep the mirror as it is and
      ::  watch again after a pause, so a peer that keeps kicking cannot
      ::  make us loop
      =/  cur  (~(get by mirrored) s)
      ?~  cur  `this
      ?:  (finished:hc status.u.cur)  `this
      :_  this
      [%pass [%sess-retry i.t.wire i.t.t.wire ~] %arvo %b %wait (add now.bowl ~s2)]~
    ::
        %fact
      ?:  =(%json p.cage.sign)
        ::  a host's git state and attention for the session (+side-fact);
        ::  other JSON on the feed (none from a host today) is not ours
        =/  sd  (de-side:lib !<(json q.cage.sign))
        ?~  sd  `this
        ?.  (mirror-feed:hc s sid.u.sd)  `this
        :-  ~
        %_  this
          git-state  (git-into:hc git-state s git.u.sd)
          attention  (attention-into:hc attention s attention.u.sd)
        ==
      ?.  =(%reins-update p.cage.sign)  `this
      =/  hup  !<(update:reins q.cage.sign)
      ?.  (mirror-feed:hc s sid.hup)  `this
      =^  cards  state  (mirror-event:hc hup)
      [cards this]
    ::
        %poke-ack  `this
    ==
  ::
      [%tasks @ ~]
    ::  wire keyed by host @p: ignore stale traffic (e.g. a kick from an
    ::  old host during re-designation) that isn't the current task-host.
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ::  compare against a local copy so the ?= narrowing doesn't pin
    ::  state.task-host (the %fact branch reassigns state via =^).
    =/  th  task-host
    ?.  ?&(?=(^ th) =(u.who u.th))  `this
    ?-    -.sign
        %watch-ack
      ?^  p.sign
        ::  task-host genuinely refused: clear the mirror
        %-  (slog 'reins: task-host refused subscription' ~)
        =/  keep  stuck:hc
        =/  kept  (skim ~(tap by results) |=([id=task-id:reins *] (~(has by keep) id)))
        `this(tasks keep, results (malt kept))
      ::  accepted: the host's on-watch replay re-facts every LIVE task as a
      ::  snapshot, but a %delete we missed while kicked is never replayed —
      ::  snapshots only upsert, so a stale mirror would keep ghost tasks
      ::  forever. fact %removed for everything we hold and clear; the replay
      ::  that follows this ack repopulates ship AND client with the real list.
      ::  (a task of ours that failed to move to it stays ours, in the list)
      =/  keep  stuck:hc
      =/  kept  (skim ~(tap by results) |=([id=task-id:reins *] (~(has by keep) id)))
      :_  this(tasks keep, results (malt kept))
      %+  turn  (skip ~(tap in ~(key by tasks)) |=(id=task-id:reins (~(has by keep) id)))
      |=  id=task-id:reins
      (emit-task:hc [%removed id])
    ::
        %kick
      ::  a kick is usually a transient drop (host restart / ames blip), not a
      ::  permanent loss. re-subscribe and keep the current mirror until the
      ::  re-watch either replays a fresh list or its watch-ack nacks (clearing
      ::  above). blanking on every kick stranded controllers on an empty list.
      ::  after a pause, as the device feeds: a host that keeps kicking (one
      ::  crashing on our watch, say) cannot make us loop
      :_  this
      [%pass [%tasks-retry i.t.wire ~] %arvo %b %wait (add now.bowl ~s10)]~
    ::
        %fact
      ?:  =(%json p.cage.sign)
        ::  a task's result (a host older than v0.2.18 sends none)
        =/  r  (de-result-fact:lib !<(json q.cage.sign))
        ::  results follow the tasks: one for a task we do not hold is stale
        ?.  ?&(?=(^ r) (~(has by tasks) -.u.r))  `this
        :_  this(results (~(put by results) u.r))
        [%give %fact ~[/tasks] %json !>((en-result-fact:lib u.r))]~
      ?.  =(%reins-task-update p.cage.sign)  `this
      =^  cards  state  (mirror-task:hc !<(task-update:reins q.cage.sign))
      [cards this]
    ::
        %poke-ack  `this
    ==
  ::
      [%task-tick @ ~]
    ::  our task host's schedule; traffic from any other ship is stale
    =/  who  (slaw %p i.t.wire)
    =/  th  task-host
    ?.  ?&(?=(^ who) ?=(^ th) =(u.who u.th))  `this
    ?-    -.sign
        %poke-ack  `this
        %watch-ack
      ::  an older host has no /task-tick: its controllers show no schedule
      ?~  p.sign  `this
      ((slog 'reins: task host sends no schedule (older desk)' ~) `this)
        %kick
      :_  this
      [%pass [%task-tick-retry i.t.wire ~] %arvo %b %wait (add now.bowl ~s10)]~
        %fact
      ?.  =(%json p.cage.sign)  `this
      =/  t  (de-tick:lib !<(json q.cage.sign))
      ?~  t  `this
      `this(host-ticks (~(put by host-ticks) u.th u.t))
    ==
  ::
      [%task ~]
    ::  ack for a mutation we forwarded to the task-host (route-task-do). task
    ::  mutations are fire-and-forget across ships — the host's /tasks feed is
    ::  the source of truth, so there is no optimistic local state to roll back
    ::  on a nack. surface a rejection in the log instead of letting it fall
    ::  through to default-agent unremarked.
    ?+    -.sign  `this
        %poke-ack
      ?~  p.sign  `this                       ::  host applied it
      ((slog leaf+"reins: task-host rejected forwarded mutation" u.p.sign) `this)
    ==
  ::
      [%designate @ ~]
    ::  a ship we make (or unmake) task host answers, in the order we asked
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?.  ?=(%poke-ack -.sign)  `this
    =/  q  (~(gut by outbox) u.who ~)
    =/  tag=@ta  ?~(q %unknown i.q)
    =.  outbox  ?:(?=(?(~ [* ~]) q) (~(del by outbox) u.who) (~(put by outbox) u.who t.q))
    =^  cards  state  (designated:hc u.who tag p.sign)
    [cards this]
  ::
      [%move @ @ ~]
    ::  the new host's answer to a task we moved to it
    =/  id  (slaw %uv i.t.wire)
    =/  who  (slaw %p i.t.t.wire)
    ?~  id  `this
    ?~  who  `this
    ?.  ?=(%poke-ack -.sign)  `this
    =^  cards  state  (moved:hc u.id u.who p.sign)
    [cards this]
  ::
      [%qsend @ @ @ ~]
    ::  a remote host's answer to a queued message's delivery
    ?.  ?=(%poke-ack -.sign)  `this
    =/  who  (slaw %p i.t.wire)
    =/  key  (slaw %uv i.t.t.wire)
    =/  id   (slaw %uv i.t.t.t.wire)
    ?:  |(?=(~ who) ?=(~ key) ?=(~ id))  `this
    =^  cards  state  (delivered:hc [u.who u.key] u.id p.sign)
    [cards this]
  ::
      [%inject @ @ ~]
    ::  a remote host's answer to a send-now turn: refused (an older host),
    ::  it goes back to the head of the queue
    =/  who  (slaw %p i.t.wire)
    =/  key  (slaw %uv i.t.t.wire)
    ?:  |(?=(~ who) ?=(~ key))  `this
    =/  s=sid:reins  [u.who u.key]
    ?.  ?=(%poke-ack -.sign)  `this
    =/  q  (~(gut by injecting) s ~)
    ?~  q  `this
    =.  injecting  ?~(t.q (~(del by injecting) s) (~(put by injecting) s t.q))
    ?~  p.sign  `this
    %-  (slog leaf+"reins: the host refused a send-now turn; it is queued again" ~)
    =.  queues  (~(put by queues) s [i.q (~(gut by queues) s ~)])
    [~[(queue-fact:hc s)] this]
  ::
      [%move-drop @ ~]
    ::  the old host's answer to dropping a task that moved; one it no
    ::  longer has is as good as dropped
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    =/  txt  (nack-text:hc p.sign)
    ?:  (lien (fall p.sign ~) |=(t=tank ?=(^ (find "no such task" ~(ram re t)))))  `this
    =/  why  (crip "a moved task ({(trip i.t.wire)}) is still on its old host: {txt}")
    %-  (slog leaf+"reins: {(trip why)}" ~)
    `this(task-notes (add-note:hc (slaw %uv i.t.wire) why))
  ::
      [%forget ~]
    ::  ack for asking a host to drop a session we forgot (before the
    ::  wire named it). an older host nacks the unknown command; our copy
    ::  is gone either way.
    ?+    -.sign  `this
        %poke-ack
      ?~  p.sign  `this
      ((slog leaf+"reins: host kept a forgotten session" ~) `this)
    ==
  ::
      [%forget @ @ @ @ ~]
    ::  as above, for the nth ask. a host refuses a session still live
    ::  (its end, sent with the first ask, has not landed yet): ask again
    ::  after a pause, a few times
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    =/  n  (slaw %ud i.t.t.t.t.wire)
    =/  live=?
      (lien u.p.sign |=(t=tank ?=(^ (find "session-live" ~(ram re t)))))
    ?.  &(live ?=(^ n) (lth +(u.n) max-forget-asks:hc))
      ((slog leaf+"reins: host kept a forgotten session" ~) `this)
    :_  this
    [%pass [%forget-retry t.wire] %arvo %b %wait (add now.bowl ~s5)]~
  ::
      [%login @ @ ~]
    ::  a host's refusal of a login (only its owner may send one, and
    ::  its harness must be up) is that account's result there, so the
    ::  Accounts screen shows it failed
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    =/  host  (slaw %p i.t.wire)
    =/  account  (slaw %t i.t.t.wire)
    ?:  |(?=(~ host) ?=(~ account))  `this
    =/  txt=tape  (zing (turn u.p.sign |=(t=tank ~(ram re t))))
    =/  why=@t
      ?^  (find "owner-only" txt)  'refused: only the machine\'s owner may log in'
      ?^  (find "harness-down" txt)  'refused: the harness is down'
      'refused by the host'
    =/  lr=login-result:reins  [u.account | why now.bowl]
    =/  mine  (~(gut by logins) u.host *(map @t login-result:reins))
    `this(logins (~(put by logins) u.host (~(put by mine) u.account lr)))
  ::
      [%conn @ @ ~]
    ::  a host's refusal of a connection request (only its owner may
    ::  send one, and its harness must be up): the connection's status
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    =/  host  (slaw %p i.t.wire)
    =/  id  (slaw %uv i.t.t.wire)
    ?:  |(?=(~ host) ?=(~ id))  `this
    =/  cur  (~(get by connections) u.id)
    ?~  cur  `this
    ?.  =(host.u.cur u.host)  `this
    =/  c=connection:reins
      u.cur(status %failing, detail (conn-refusal:hc u.p.sign), checked now.bowl)
    `this(connections (~(put by connections) u.id c))
  ::
      [%conn-watch @ @ ~]
    ::  a host's refusal to watch an inbox: an older desk, or not ours
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    ((slog 'reins: a host refused to watch an inbox' ~) `this)
  ::
      [%owners @ ~]
    ::  a machine's answer to an owners change we sent: a refusal is
    ::  logged
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    ((slog 'reins: a machine refused an owners change' u.p.sign) `this)
  ::
      [%copy @ ~]
    ::  a ship's answer to the copy we sent it
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    ((slog 'reins: a copy was refused' u.p.sign) `this)
  ::
      [%device-do ~]
    ::  our controller's answer to a CLI request: a refusal is logged; the
    ::  CLI waiting on it times out and says so
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    ((slog 'reins: the controller refused the CLI request' u.p.sign) `this)
  ::
      [%device-do %retry @ ~]
    ::  a start sent with its parent (protocol 21) to a controller whose
    ::  protocol we did not know: an older desk refuses the fourth field,
    ::  so the same start goes again without it
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    =/  re=[to=ship three=[%start @ta @t @t]]
      ;;  [to=ship three=[%start @ta @t @t]]
      (cue (slav %uw i.t.t.wire))
    %-  (slog 'reins: a start with a parent was refused, retrying without it' u.p.sign)
    :_  this
    [%pass /device-do %agent [to.re %reins] %poke %reins-device-do !>(three.re)]~
  ::
      [%forget-end ~]
    ::  ack for ending a live session we forgot: the forget asks after it
    ::  say whether the host let it go
    `this
  ::
      [%reap ~]
    ::  ack for a best-effort orphan reap (fail-mirror unbind sends %end-session
    ::  in case the start-session landed late). a nack is EXPECTED when the
    ::  start truly never landed (%no-such-session) — swallow either way.
    ?+    -.sign  `this
        %poke-ack  `this
    ==
  ::
      [%alert %trunk @ ~]
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    ((slog 'reins: watchdog trunk alert nacked' u.p.sign) `this)
  ::
      [%alert %push @ ~]
    ?.  ?=(%poke-ack -.sign)  `this
    ?~  p.sign  `this
    ((slog 'reins: watchdog push alert nacked' u.p.sign) `this)
  ::
      [%inv @ ~]
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?+    -.sign  `this
        %fact
      ?.  =(%reins-inventory p.cage.sign)  `this
      ?.  (~(has by devices) u.who)  `this  ::  in-flight fact after disallow
      =/  inv  !<(inventory-update:reins q.cage.sign)
      =.  devices  (~(put by devices) u.who [%.y harness.inv])
      ::  a nacked /rep watch (device on an old desk) is never retried by
      ::  itself; an inventory fact proves the device is up, so try again
      [(watch-missing:hc u.who ~[%rep %hel %ver]) this]
    ::
        %kick
      ::  as the other feeds: unknown until it answers again, and watched
      ::  again after a pause, so a peer that keeps kicking cannot loop us
      ?.  (~(has by devices) u.who)  `this
      :_  this(devices (~(put by devices) u.who [%.n %unknown]))
      [%pass [%inv-retry i.t.wire ~] %arvo %b %wait (add now.bowl ~s10)]~
    ::
        %watch-ack
      ?~  p.sign  `this
      `this(devices (~(put by devices) u.who [%.n %unknown]))
    ==
  ::
      [%rep @ ~]
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?+    -.sign  `this
        %fact
      ?.  (~(has by devices) u.who)  `this  ::  in-flight fact after disallow
      ::  a /report fact is a host-report, or a %json login-verification
      ::  result (secret-free): mirror the latter into our logins map
      ?:  =(%json p.cage.sign)
        =/  jon  !<(json q.cage.sign)
        ::  the windows its report could not carry (+report-cards), its own
        =/  wf  (de-windows-fact:lib jon)
        ?^  wf
          ?.  =(-.u.wf u.who)  `this
          =/  hr  (~(get by reports) u.who)
          ?~  hr  `this
          `this(reports (~(put by reports) u.who (merge-windows:lib u.hr +.u.wf)))
        ::  a connection's check on that machine, for one we keep there
        =/  cf  (de-conn-fact:lib jon)
        ?^  cf
          ?.  =(-.u.cf u.who)  `this
          =/  cr=conn-result:reins  +.u.cf
          =/  up  (apply-conn-result:lib connections u.who cr now.bowl)
          ?~  up  `this
          `this(connections (~(put by connections) id.cr u.up))
        ::  a connection's activity or new mail on that machine
        =/  ce  (de-conn-event-fact:lib jon)
        ?^  ce
          ?.  =(-.u.ce u.who)  `this
          =^  cards  state  (take-conn-report:hc u.who +.u.ce)
          [cards this]
        =/  lr  (de-login-fact:lib jon)
        ?~  lr  `this
        =/  who-m  -.u.lr
        ::  a device reports only its own login result; it may not assert another
        ::  ship's into our Accounts view
        ?.  =(who-m u.who)  `this
        =/  res    +.u.lr
        =/  mine  (~(gut by logins) who-m *(map @t login-result:reins))
        `this(logins (~(put by logins) who-m (~(put by mine) account.res res)))
      ?.  =(%reins-report p.cage.sign)  `this
      =.  reports  (~(put by reports) u.who !<(host-report:reins q.cage.sign))
      =^  sc  state  advance-all-sheets:hc
      [sc this]
    ::
        %kick
      ?.  (~(has by devices) u.who)  `this
      ::  re-watch after a pause, not at once: a peer that keeps kicking
      ::  (crashing on our facts, say) would otherwise loop forever
      :_  this
      [%pass [%rep-retry i.t.wire ~] %arvo %b %wait (add now.bowl ~s10)]~
    ::
        %watch-ack
      ?~  p.sign  `this
      ((slog leaf+"reins: {(scow %p u.who)} has no /report (old desk?)" ~) `this)
    ==
  ::
      [%hel @ ~]
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?+    -.sign  `this
        %fact
      ?.  (~(has by devices) u.who)  `this  ::  in-flight fact after disallow
      ::  who owns the machine (protocol 21) or watchdog heartbeat (protocol 22)
      ?:  =(%json p.cage.sign)
        =/  jon=json  !<(json q.cage.sign)
        =/  ov  (de-owners-fact:lib jon)
        ?^  ov  `this(peers (~(put by peers) u.who u.ov))
        =/  wr  (de-watchdog-fact:lib jon)
        ?~  wr  `this
        =^  cards  state  (take-watchdog-report:hc u.who u.wr)
        [cards this]
      ?.  =(%reins-health p.cage.sign)  `this
      =/  h  !<(health:reins q.cage.sign)
      =/  us  usage:(~(gut by reports) u.who *host-report:reins)
      =.  health   (~(put by health) u.who h)
      =.  history  (sample-into:hc u.who (sample-of:lib h us now.bowl))
      =^  cards  state  (take-host-beat:hc u.who)
      [cards this]
    ::
        %kick
      ?.  (~(has by devices) u.who)  `this
      :_  this
      [%pass [%hel-retry i.t.wire ~] %arvo %b %wait (add now.bowl ~s10)]~
    ::
        %watch-ack
      ?~  p.sign  `this
      ((slog leaf+"reins: {(scow %p u.who)} has no /health (old desk?)" ~) `this)
    ==
  ::
      [%ver @ ~]
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?+    -.sign  `this
        %fact
      ?.  =(%reins-version p.cage.sign)  `this
      ?.  (~(has by devices) u.who)  `this  ::  in-flight fact after disallow
      `this(versions (~(put by versions) u.who !<(version-info:reins q.cage.sign)))
    ::
        %kick
      ?.  (~(has by devices) u.who)  `this
      :_  this
      [%pass [%ver-retry i.t.wire ~] %arvo %b %wait (add now.bowl ~s10)]~
    ::
        %watch-ack
      ?~  p.sign  `this
      ((slog leaf+"reins: {(scow %p u.who)} has no /version (old desk?)" ~) `this)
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
      :_  this(harness %up)
      rewatch-local:hc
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
      =+  [cards st gs at lg]=(handle-harness:hc u.txt)
      =.  state  st
      =.  git-state  gs
      =.  attention  at
      =.  logins  lg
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
    ::  only a device we still watch goes offline: one retired or
    ::  disallowed meanwhile is not put back
    =?  devices  (~(has by devices) ship.u.pend)
      (~(put by devices) ship.u.pend [%.n %unknown])
    ?~  sid.u.pend  `this
    =^  cards  state  (fail-mirror:hc u.sid.u.pend 'host unreachable (timeout)')
    [cards this]
  ?:  ?=([%settle @ @ ~] wire)
    ::  an idle stood: the session's queue goes on (+queue-on-event)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    =/  key  (slaw %uv i.t.t.wire)
    ?:  |(?=(~ who) ?=(~ key))  `this
    =^  cards  state  (try-deliver:hc [u.who u.key])
    [cards this]
  ?:  ?=([%deliver @ @ @ ~] wire)
    ::  a queued message's delivery timer (+try-deliver)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    =/  key  (slaw %uv i.t.t.wire)
    =/  id   (slaw %uv i.t.t.t.wire)
    ?:  |(?=(~ who) ?=(~ key) ?=(~ id))  `this
    =^  cards  state  (deliver-timeout:hc [u.who u.key] u.id)
    [cards this]
  ?:  ?=([%forget-retry @ @ @ @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  host  (slaw %p i.t.wire)
    =/  who  (slaw %p i.t.t.wire)
    =/  key  (slaw %uv i.t.t.t.wire)
    =/  n  (slaw %ud i.t.t.t.t.wire)
    ?:  |(?=(~ host) ?=(~ who) ?=(~ key) ?=(~ n))  `this
    [[(ask-forget:hc u.host [u.who u.key] +(u.n))]~ this]
  ?:  ?=([%sess-retry @ @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    =/  key  (slaw %uv i.t.t.wire)
    ?:  |(?=(~ who) ?=(~ key))  `this
    =/  s=sid:reins  [u.who u.key]
    =/  cur  (~(get by mirrored) s)
    ?~  cur  `this
    ?:  (finished:hc status.u.cur)  `this
    ?:  (~(has by wex.bowl) [[%sess i.t.wire i.t.t.wire ~] host.u.cur %reins])  `this
    [[(rewatch-mirror:hc u.cur)]~ this]
  ?:  ?=([%inv-retry @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?.  (~(has by devices) u.who)  `this    ::  disallowed meanwhile
    [(watch-missing:hc u.who ~[%inv]) this]
  ?:  ?=([%tasks-retry @ ~] wire)
    ::  a kicked task feed, watched again if it is still our host's
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    ?.  ?&(?=(^ who) =(task-host who))  `this
    ?.  (follows:hc u.who)  `this            ::  disallowed meanwhile
    ?:  (~(has by wex.bowl) [[%tasks i.t.wire ~] u.who %reins])  `this
    [[%pass [%tasks i.t.wire ~] %agent [u.who %reins] %watch /tasks]~ this]
  ?:  ?=([%task-tick-retry @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    ?.  ?&(?=(^ who) =(task-host who))  `this
    ?.  (follows:hc u.who)  `this            ::  disallowed meanwhile
    ?:  (~(has by wex.bowl) [[%task-tick i.t.wire ~] u.who %reins])  `this
    [[%pass [%task-tick i.t.wire ~] %agent [u.who %reins] %watch /task-tick]~ this]
  ?:  ?=([%rep-retry @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?.  (~(has by devices) u.who)  `this    ::  disallowed meanwhile
    ?:  (~(has by wex.bowl) [[%rep i.t.wire ~] u.who %reins])  `this
    [[(watch-report:hc u.who)]~ this]
  ?:  ?=([%hel-retry @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?.  (~(has by devices) u.who)  `this
    ?:  (~(has by wex.bowl) [[%hel i.t.wire ~] u.who %reins])  `this
    [[(watch-health:hc u.who)]~ this]
  ?:  ?=([%ver-retry @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    ?~  who  `this
    ?.  (~(has by devices) u.who)  `this
    ?:  (~(has by wex.bowl) [[%ver i.t.wire ~] u.who %reins])  `this
    [[(watch-version:hc u.who)]~ this]
  ?:  ?=([%tick ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    ?^  error.sign
      ::  a behn wake error must NOT kill the loop: skip this beat's work
      ::  but re-arm, or the consumed timer is gone and we never tick again.
      =^  cards  state  arm-tick:hc
      ((slog 'reins: tick wake error, re-arming' ~) [cards this])
    =^  cards  state  tick-wake:hc
    [cards this]
  ?:  ?=([%sweep ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    ::  forget finished sessions idle past +sweep-age, then wait for
    ::  tomorrow's (a wake error skips today's, never the loop)
    =^  cards  state
      ?^  error.sign  `state
      (handle-admin:hc [%forget-finished `sweep-age:hc])
    :_  this(git-state live-git:hc, attention live-attention:hc)
    (weld cards arm-sweep:hc)
  ?:  ?=([%schedule ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =.  sched-timer  ~                        ::  consumed either way
    ?^  error.sign
      ::  as the tick: a wake error must not end the schedules, re-arm
      =^  cards  state  arm-sched:hc
      ((slog 'reins: schedule wake error, re-arming' ~) [cards this])
    =^  cards  state  sched-wake:hc
    [cards this]
  ?:  ?=([%eyre %hook ~] wire)
    ?.  ?=([%eyre %bound *] sign)  `this
    ?:  accepted.sign  `this
    ((slog 'reins: eyre would not bind /apps/reins/hook' ~) `this)
  ?:  ?=([%sched-clear @ @ ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  who  (slaw %p i.t.wire)
    =/  key  (slaw %uv i.t.t.wire)
    ?:  |(?=(~ who) ?=(~ key))  `this
    =^  cards  state  (sched-clear:hc [u.who u.key])
    [cards this]
  ?:  ?=([%watchdog ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =/  prev-due=(unit @da)  watch-timer
    =.  watch-timer  ~
    ?^  error.sign
      =^  cards  state  arm-watchdog:hc
      ((slog 'reins: watchdog wake error, re-arming' ~) [cards this])
    =^  cards  state  (watch-wake:hc prev-due)
    [cards this]
  ?:  ?=([%sheet-sync ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =.  sheet-timer  ~
    ?^  error.sign
      =^  cards  state  arm-sheet-timer:hc
      ((slog 'reins: sheet-sync wake error, re-arming' ~) [cards this])
    =^  cards  state  sheet-sync-wake:hc
    [cards this]
  ?:  ?=([%sheet-patch ~] wire)
    ?.  ?=([%behn %wake *] sign)  `this
    =.  sheet-patch-timer  ~
    ?^  error.sign
      =^  cards  state  arm-sheet-patch:hc
      ((slog 'reins: sheet-patch wake error, re-arming' ~) [cards this])
    =^  cards  state  sheet-patch-wake:hc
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
::  +is-owner: an owner of the machine: this ship, a ship in the owners
::  (protocol 21), or, with no owners set, its only allowed ship. who is
::  src.bowl (or our.bowl locally), never anything in a poke
::
++  is-owner
  |=  who=ship
  ^-  ?
  ?|  =(our.bowl who)
      (~(has in owners) who)
      &(=(~ owners) =(allow (sy ~[who])))
  ==
::  +owner-view-of: who owns a machine with these owners and allowed
::  ships: this ship; the owners (protocol 21) or, with none set, the
::  only allowed ship; the rest of those allowed only run sessions
::
++  owner-view-of
  |=  [os=(set ship) al=(set ship)]
  ^-  owner-view:reins
  =/  rem=(set ship)
    ?.  =(~ os)  (~(del in os) our.bowl)
    ?.  ?=([@ ~] ~(tap in al))  ~
    al
  [(~(put in rem) our.bowl) (~(dif in al) rem)]
::  +owner-view-now: those, as the machine stands
::
++  owner-view-now
  ^-  owner-view:reins
  (owner-view-of owners allow)
::  +remote-owners: the owners besides this ship
::
++  remote-owners
  ^-  (set ship)
  (~(del in owners:owner-view-now) our.bowl)
::  +owner-cards: the owners as they stand, for each /health watcher
::
++  owner-cards
  ^-  (list card)
  [%give %fact ~[/health] %json !>((en-owners-fact:lib owner-view-now))]~
::  +owner-change: change this machine's owners. an owner is allowed too,
::  so %own allows. with no owners set, %own first makes the only allowed
::  ship an owner, so adding one never takes ownership from it. refused
::  when it would leave none besides this ship while two or more ships
::  are allowed (nobody could then log in an account or add a connection)
::
++  owner-change
  |=  act=owner-act:reins
  ^-  (quip card _state)
  ?-    -.act
      %own
    ?:  =(ship.act our.bowl)  `state
    =/  base=(set ship)  ?:(=(~ owners) remote-owners owners)
    =.  owners  (~(put in base) ship.act)
    =.  allow   (~(put in allow) ship.act)
    [owner-cards state]
  ::
      %disown
    ?:  =(ship.act our.bowl)
      ~|('reins: the machine\'s own ship is always an owner' !!)
    ?.  (~(has in remote-owners) ship.act)  `state
    ?:  =(~ owners)
      ~|  'reins: it is the only allowed ship; disallow it instead'
      !!
    =/  left=(set ship)  (~(del in owners) ship.act)
    ?:  =(~ left)
      ~|  (owners-first allow ship.act)
      !!
    =.  owners  left
    [owner-cards state]
  ==
::  +owners-first: the refusal for a change that would leave no owner:
::  which ship to add first
::
++  owners-first
  |=  [al=(set ship) gone=ship]
  ^-  @t
  =/  rest=(list ship)  ~(tap in (~(del in al) gone))
  ?~  rest
    'reins: it is the only allowed ship; disallow it instead'
  %-  crip
  "reins: that would leave no owner; add one first, such as {(scow %p i.rest)}"
::  +task-ok: may [from] add or change a task for [dev]? a task drives
::  its device with our standing there, so another ship may only target
::  us (it is allowed here) or itself; our owner and the ship that made
::  us task host (an owner, see %reins-designate) may target any
::
++  task-ok
  |=  [from=ship dev=ship]
  ^-  ?
  ?|  (is-owner from)
      =(designated-by `from)
      =(dev our.bowl)
      =(dev from)
  ==
::  +sess-path: subscription path for a session
::
++  sess-path
  |=  s=sid:reins
  ^-  path
  /session/(scot %p controller.s)/(scot %uv key.s)
::  +sess-paths: every path a session's live facts go to: the base path
::  and each /from variant someone is subscribed on (gall delivers a fact
::  only to the exact paths it names)
::
++  sess-paths
  |=  s=sid:reins
  ^-  (list path)
  =/  base  (sess-path s)
  =/  from=(list path)
    %+  murn  ~(val by sup.bowl)
    |=  [* p=path]
    ?.  ?&(=(4 (lent p)) =(base (scag 3 p)))  ~
    `p
  [base ~(tap in (silt from))]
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
  ::  a terminal status finishes it; a running one after that (a harness
  ::  that resumed it after a restart) revives it
  =/  next=sess-status:reins  (revived status.u.cur e)
  =/  fin=(unit @da)
    ?:  =(next status.u.cur)  finished.u.cur
    ?:  ?=(?(%done %failed %killed) next)  `now.bowl
    ?:  ?=(?(%running %starting) next)  ~
    finished.u.cur
  =/  new=session:reins
    %_  u.cur
      log       (keep-log agent-id.u.cur [[seq (kept-event:lib agent-id.u.cur e)] log.u.cur])
      next-seq  +(seq)
      finished  fin
      status    next
    ==
  =.  state  state(hosted (~(put by hosted) s new), meta (touch-meta s e), spend (spend-into s e), labels (label-into s e))
  =.  stamps  (stamp-entry new seq)
  =^  qc  state  (queue-on-event s e)
  =^  rc  state  (result-on-event s e)
  =^  shc  state  (sheet-on-event s e)
  =^  fc  state  (request-on-event s e)
  =^  sc  state  (sched-on-event s e)
  :_  state
  [[%give %fact (sess-paths s) %reins-update !>(upd)] :(weld qc rc shc fc sc)]
::  +keep-log: a session keeps its newest 5.000 entries, so a long one
::  cannot grow the ship's state without end; a shell keeps only its last
::  200, so what was typed and printed there does not stay on the ship.
::  5.000 is many hours of turns, and every reader copes with a log that
::  starts later than seq 0: a watch or /log read from an older seq gets
::  what is left, the client's backfill skips to the oldest kept, the
::  turn state reads only the newest 500 and the turn mark is kept apart
::  (+queue-on-event)
::
::  trimming walks the whole log, so it is done only when the newest
::  entry's seq is a multiple of a tenth of the cap: in between a log
::  grows up to that tenth past it, and an entry costs nothing
::
++  keep-log
  |=  [agent=@ta l=(list [@ud event:reins])]
  ^+  l
  ?.  (trim-due agent ?~(l 0 -.i.l))  l
  (scag (log-cap agent) l)
::  +log-cap: how many entries a session of this agent keeps
::
++  log-cap
  |=  agent=@ta
  ^-  @ud
  ?:(=(%shell agent) 200 5.000)
::  +trim-due: is a log whose newest entry is at seq trimmed now
::
++  trim-due
  |=  [agent=@ta seq=@ud]
  ^-  ?
  =(0 (mod seq (div (log-cap agent) 10)))
::  +stamp-entry: a session's stamps with its entry at seq entering its
::  log now, and, when its log was just trimmed (+keep-log), without
::  those of the entries it lost: so they are walked only as often as
::  the log, and never outgrow it
::
++  stamp-entry
  |=  [ses=session:reins seq=@ud]
  ^+  stamps
  =/  m=(map @ud @da)  (~(put by (~(gut by stamps) sid.ses ~)) seq now.bowl)
  =?  m  &((trim-due agent-id.ses seq) ?=(^ log.ses))
    =/  oldest=@ud  -:(rear log.ses)
    (malt (skim ~(tap by m) |=([n=@ud *] (gte n oldest))))
  (~(put by stamps) sid.ses m)
::  +touch-meta: a session moved now; one without meta gains empty values.
::  the first logged user turn becomes its title (only parsed while the
::  title is still empty).
::
++  touch-meta
  |=  [s=sid:reins e=event:reins]
  ^+  meta
  =/  m=sess-meta:reins  (~(gut by meta) s [*@t *@t *@t *@t now.bowl *@t])
  ::  a helper's turns are not words to title it by (a handoff's carry a
  ::  transcript)
  =/  ses  (session-of s)
  ::  nor are a shell's commands
  =/  helper=?  ?~(ses | |((helper-agent:lib agent-id.u.ses) =(%shell agent-id.u.ses)))
  =?  title.m  ?&(=('' title.m) ?=(%output -.e) !helper)
    (fall (turn-title:lib content.e) title.m)
  ::  the harness's label for it (protocol 16) replaces any title but one
  ::  given by hand (+label-of, kept by +label-into). lifecycle, reconnect,
  ::  and metadata housekeeping (+quiet-event:lib) never bump active, so
  ::  background updates and host reboots do not mark read sessions unread
  =/  lab  ?.(helper (label-of e) ~)
  =?  title.m  ?&(?=(^ lab) !(~(has in titled) s))  u.lab
  ::  a scheduled run that went on with another account is that account's
  =/  acc=(unit @t)
    ?.  ?=(%output -.e)  ~
    ?.  (starts-with:lib '{"account":' content.e)  ~
    (turn-account:lib content.e)
  =?  account.m  ?=(^ acc)  u.acc
  ?:  (quiet-event:lib e)  (~(put by meta) s m)
  (~(put by meta) s m(active now.bowl))
::  +spend-into: an %output carrying {sessionSpend} sets the session's
::  cumulative spend; any other event leaves it as it was (an older
::  harness never sends it, so spend stays zero). the harness writes the
::  block as an object of that one key, so an output not starting so is
::  passed by without parsing its JSON (this runs on every output)
::
++  spend-into
  |=  [s=sid:reins e=event:reins]
  ^+  spend
  ?.  ?=(%output -.e)  spend
  ?.  (starts-with:lib '{"sessionSpend":' content.e)  spend
  =/  sp  (turn-spend:lib content.e)
  ?~  sp  spend
  (~(put by spend) s u.sp)
::  +mode-meta: remember a requested permission mode as the session's mode
::
++  mode-meta
  |=  [s=sid:reins mode=@t]
  ^+  meta
  ?.  (~(has by meta) s)  meta
  (~(jab by meta) s |=(m=sess-meta:reins m(mode mode)))
::  +label-of: the harness's label in an event, if it is one. cheap
::  check first: this runs on every output
::
++  label-of
  |=  e=event:reins
  ^-  (unit @t)
  ?.  ?=(%output -.e)  ~
  ?.  (starts-with:lib '{"sessionTitle":' content.e)  ~
  (turn-label:lib content.e)
::  +label-into: a session's label is kept as it comes, whether or not it
::  is the title now, so a name given by hand can be taken off again
::
++  label-into
  |=  [s=sid:reins e=event:reins]
  ^+  labels
  =/  lab  (label-of e)
  ?~  lab  labels
  (~(put by labels) s u.lab)
::  +hand-titled: the sessions renamed by hand after a rename of [s]: a
::  name keeps the harness's labels off it, an empty one lets them back.
::  a session we do not know is never listed
::
++  hand-titled
  |=  [s=sid:reins title=@t]
  ^+  titled
  ?.  (~(has by meta) s)  titled
  ?:(=('' title) (~(del in titled) s) (~(put in titled) s))
::  +title-meta: rename a session, overriding its first-turn title; an
::  empty name gives it its label back, if the harness made one
::
++  title-meta
  |=  [s=sid:reins title=@t]
  ^+  meta
  ?.  (~(has by meta) s)  meta
  =/  new=@t  ?.(=('' title) title (~(gut by labels) s ''))
  (~(jab by meta) s |=(m=sess-meta:reins m(title new)))
::  +own-report: this ship's report, with its current agent list
::
++  own-report
  ^-  host-report:reins
  own(agents inventory)
::  +report-cards: our report to /report watchers: as every desk's mark
::  reads it, then the windows an older one could not, as %json
::
++  report-cards
  |=  paths=(list path)
  ^-  (list card)
  =/  hr  own-report
  :-  [%give %fact paths %reins-report !>((report-for-old:lib hr))]
  =/  wf  (en-windows-fact:lib our.bowl hr)
  ?~  wf  ~
  [%give %fact paths %json !>(u.wf)]~
::  +watch-report: subscribe to a device's /report
::
++  watch-report
  |=  who=ship
  ^-  card
  [%pass [%rep (scot %p who) ~] %agent [who %reins] %watch /report]
::  +sample-into: the history with a machine's sample added (+add-sample)
::
++  sample-into
  |=  [who=ship s=sample:reins]
  ^+  history
  (~(put by history) who (add-sample:lib (~(gut by history) who ~) s))
::  +watch-health: subscribe to a device's /health
::
++  watch-health
  |=  who=ship
  ^-  card
  [%pass [%hel (scot %p who) ~] %agent [who %reins] %watch /health]
::  +watch-version: subscribe to a device's /version
::
++  watch-version
  |=  who=ship
  ^-  card
  [%pass [%ver (scot %p who) ~] %agent [who %reins] %watch /version]
::  +watch-feed: subscribe to one of a device's feeds, by its wire tag
::
++  watch-feed
  |=  [tag=?(%inv %rep %hel %ver) who=ship]
  ^-  card
  ?-  tag
    %inv  [%pass [%inv (scot %p who) ~] %agent [who %reins] %watch /inventory]
    %rep  (watch-report who)
    %hel  (watch-health who)
    %ver  (watch-version who)
  ==
::  +watch-missing: watch each of these feeds of a device we do not hold
::
++  watch-missing
  |=  [who=ship tags=(list ?(%inv %rep %hel %ver))]
  ^-  (list card)
  %+  murn  tags
  |=  tag=?(%inv %rep %hel %ver)
  ?:  (~(has by wex.bowl) [[tag (scot %p who) ~] who %reins])  ~
  `(watch-feed tag who)
::  +own-version: our desk protocol (always this desk's) and our harness's
::  version as its last hello gave it
::
++  own-version
  ^-  version-info:reins
  =/  v  (~(get by versions) our.bowl)
  [protocol:lib ?~(v ~ harness.u.v)]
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
::  +handle-harness: parse + dispatch one harness envelope. returns the git
::  map alongside state (F2): a %status event may carry a cwd git state to
::  record transiently, keyed by sid; it is threaded back and kept outside
::  the saved state (see the =| git-state map).
::
++  handle-harness
  |=  txt=@t
  ^-  [(list card) _state _git-state _attention _logins]
  =/  env  (de-env:lib txt)
  ?~  env  ((slog 'reins: bad harness envelope' ~) [~ state git-state attention logins])
  ?.  =(1 v.u.env)
    ((slog 'reins: unsupported envelope version' ~) [~ state git-state attention logins])
  ?.  =('event' kind.u.env)  [~ state git-state attention logins]
  =/  hev  (de-h-event:lib body.u.env)
  ?~  hev  ((slog 'reins: bad harness event' ~) [~ state git-state attention logins])
  ::  F2: a %status event may carry the cwd git state; record it transiently
  ::  keyed by sid, but only for a session we host. an older harness omits it
  =?  git-state  ?=([%status *] u.hev)
    ?.  (~(has by hosted) sid.u.hev)  git-state
    (git-into git-state sid.u.hev git.u.hev)
  ::  F3: a %status event may carry an explicit needs-attention reason — set it
  ::  when non-empty, clear it (a turn started) when ''. only for a session we
  ::  host. an older harness omits the field entirely (unit stays ~)
  =?  attention  ?=([%status *] u.hev)
    ?.  (~(has by hosted) sid.u.hev)  attention
    (attention-into attention sid.u.hev attention.u.hev)
  ::  and both go to the session's watchers, its controller's mirror
  ::  among them, beside the status (+side-fact)
  =/  side=(list card)
    ?.  ?=([%status *] u.hev)  ~
    ?.  (~(has by hosted) sid.u.hev)  ~
    ?:  &(?=(~ git.u.hev) ?=(~ attention.u.hev))  ~
    [(side-fact sid.u.hev git.u.hev attention.u.hev)]~
  =^  cards=(list card)  state
    ^-  (quip card _state)
    ?-    -.u.hev
      %hello
    =.  harness    %up
    =.  inventory  agents.hello.u.hev
    =.  versions   (~(put by versions) our.bowl [protocol:lib harness.hello.u.hev])
    =/  live-set  (~(gas in *(set sid:reins)) live.hello.u.hev)
    ::  reconcile: the daemon is the source of truth for live processes
    =/  all  ~(tap by hosted)
    =|  cards=(list card)
    |-
    ?~  all
      ::  a session the harness runs that we do not host (one it resumed
      ::  after we forgot it, say) is ended there: nothing else could
      =/  strays=(list card)
        %+  turn  (skip live.hello.u.hev |=(x=sid:reins (~(has by hosted) x)))
        |=(x=sid:reins (spit-req (en-harness-req:lib [%end-session x])))
      ::  sheet cards waiting on our harness advance now
      =^  sh  state  advance-all-sheets
      :_  state
      :+  fact-inventory
        [%give %fact ~[/version] %reins-version !>(own-version)]
      :(weld cards strays sh)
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
    =^  c1  state  (emit-event sid.u.hev [%output content.u.hev])
    ::  completion contract: a local (hosted) loop session reports done here
    =^  c2  state  (check-task-done sid.u.hev [%output content.u.hev])
    [(weld c1 c2) state]
  ::
      %permission-request
    (emit-event sid.u.hev [%permission-request [req-id tool input]:u.hev])
  ::
      %status
    =/  ev=event:reins  [%status [status detail]:u.hev]
    ::  one that only carries git state or attention is no transcript
    ::  entry: what it carries is kept above and goes out as a side fact
    ?:  (signal-status:lib ev)  [side state]
    =^  sc  state  (emit-event sid.u.hev ev)
    [(weld sc side) state]
  ::
      %error
    %-  (slog leaf+"reins: harness error {(trip msg.u.hev)}" ~)
    ::  one about a session we host that never started (a duplicate, an
    ::  unknown agent, a refused start) fails it, so its controller and
    ::  clients see why instead of a start that never ends
    ?~  sid.u.hev  `state
    =/  cur  (~(get by hosted) u.sid.u.hev)
    ?.  ?&(?=(^ cur) ?=(%starting status.u.cur))  `state
    (emit-event u.sid.u.hev [%status %failed msg.u.hev])
  ::
      %do
    ::  the CLI on this machine: its controller starts or drives the
    ::  session (protocol 19)
    (route-device-do device-do.u.hev)
  ::
      %report
    ::  a login-verification result is handled outside this =^ block (it
    ::  updates the transient logins map, not state); nothing to do here
    ?:  ?=(%login -.report.u.hev)  `state
    ::  so is a connection's check, below
    ?:  ?=(?(%connection %conn-audit %conn-mail %watchdog) -.report.u.hev)  `state
    =.  own  (apply-report:lib own report.u.hev now.bowl)
    =/  hl  (health-of:lib body.u.env now.bowl)
    =?  health  ?=(^ hl)  (~(put by health) our.bowl u.hl)
    =?  history  ?=(^ hl)
      (sample-into our.bowl (sample-of:lib u.hl usage.own now.bowl))
    =^  sh  state
      ?.  ?=(%projects -.report.u.hev)  `state
      advance-all-sheets
    :_  state
    ;:  weld
      (report-cards ~[/report])
      ?~(hl ~ [%give %fact ~[/health] %reins-health !>(u.hl)]~)
      sh
    ==
    ==
  ::  a login-verification result: fold it into the transient logins map for
  ::  our own machine and fact it on /report (controllers mirror it), so the
  ::  Accounts screen sees it right after a /login. the result holds no token.
  ::  a connection's check: ours to keep when we keep it here, and
  ::  facted on /report for the controller that does. it holds no secret
  ?:  ?=([%report %connection *] u.hev)
    =/  cr=conn-result:reins  +.report.u.hev
    =/  up  (apply-conn-result:lib connections our.bowl cr now.bowl)
    =?  connections  ?=(^ up)  (~(put by connections) id.cr u.up)
    =/  fact=card
      [%give %fact ~[/report] %json !>((en-conn-fact:lib our.bowl cr))]
    [(snoc cards fact) state git-state attention logins]
  ::  a connection's activity, or a watched inbox's new mail: the same.
  ::  kept here for one we keep, else facted for the controller that does
  ?:  ?=([%report %conn-audit *] u.hev)
    =/  au=conn-audit:reins  +.report.u.hev
    ?:  (~(has by connections) id.au)
      [cards (take-conn-audit our.bowl au) git-state attention logins]
    =/  fact=card
      [%give %fact ~[/report] %json !>((en-conn-audit-fact:lib our.bowl au))]
    [(snoc cards fact) state git-state attention logins]
  ?:  ?=([%report %conn-mail *] u.hev)
    =/  ml=conn-mail:reins  +.report.u.hev
    ?:  (~(has by connections) id.ml)
      =^  more  state  (take-conn-mail our.bowl ml)
      [(weld cards more) state git-state attention logins]
    =/  fact=card
      [%give %fact ~[/report] %json !>((en-conn-mail-fact:lib our.bowl ml))]
    [(snoc cards fact) state git-state attention logins]
  ?:  ?=([%report %watchdog *] u.hev)
    =/  wr=watchdog-report:reins  +.report.u.hev
    =/  cur=watch-host:reins  (~(gut by watch-hosts) our.bowl default-watch-host:lib)
    =/  iv=@dr  ?:(=(0 interval.wr) interval.cur (mul ~s1 (max 10 interval.wr)))
    =/  nxt=watch-host:reins
      :*  ?:(=('' name.wr) name.cur name.wr)
          role.wr
          enabled.cur
          iv
          miss-after.cur
          remind.cur
          `now.bowl
          host-down.cur
          down-since.cur
          host-alerted.cur
          host-last-alert.cur
          checks.wr
          alerts.cur
          host-mute.cur
          check-mutes.cur
      ==
    =.  watch-hosts  (~(put by watch-hosts) our.bowl nxt)
    =/  fact=card
      [%give %fact ~[/health] %json !>((en-watchdog-fact:lib wr))]
    [(snoc cards fact) state git-state attention logins]
  ?.  ?=([%report %login *] u.hev)
    [cards state git-state attention logins]
  =/  lr=login-result:reins  +.report.u.hev(at now.bowl)
  =/  mine  (~(gut by logins) our.bowl *(map @t login-result:reins))
  =.  logins  (~(put by logins) our.bowl (~(put by mine) account.lr lr))
  =/  fact=card
    [%give %fact ~[/report] %json !>((en-login-fact:lib our.bowl lr))]
  [(snoc cards fact) state git-state attention logins]
::  +load: take a saved state of any version into the current one, and
::  set up what a fresh agent core needs (the lick socket, the watches a
::  reload may have lost, the timers). +on-load and %restore-state both
::  come here, so a restored state gets exactly what an upgrade does
::
++  load
  |=  old=versioned-state
  ^-  (quip card _state)
  =/  spin=(list card)  [%pass /lick %arvo %l %spin /'reins.sock']~
  =/  was-9=?  ?=(?(%9 %10 %11 %12 %13 %14 %15 %16 %17 %18 %19 %20 %21 %22 %23 %24 %25 %26) -.old)
  =.  state
    ?:  ?=(%26 -.old)  old
    ::  state-26 adds workstream sheets, unified task-meta, and sheet timers
    :^  %26  ~  ~
    :^  ~  ~  ~
    =<  +
    ^-  state-25
    ?:  ?=(%25 -.old)  old
    ::  state-25 adds starred sessions, none on migrate
    :+  %25  ~
    =<  +
    ^-  state-24
    ?:  ?=(%24 -.old)  old
    ::  state-24 adds cleared-session snapshots, none on migrate
    :+  %24  ~
    =<  +
    ^-  state-23
    ?:  ?=(%23 -.old)  old
    ::  state-23 adds fleet watchdog hosts, timer and startup grace
    :^  %23  ~  ~
    :-  `(add now.bowl ~m3)
    =<  +
    ^-  state-22
    ?:  ?=(%22 -.old)  old
    ::  state-22 adds the read marks, none on migrate
    :+  %22  ~
    =<  +
    ^-  state-21
    ?:  ?=(%21 -.old)  old
    ::  state-21 adds the owners, what machines say of theirs, and the
    ::  copy acceptance: none on migrate, so the old owner rule holds
    :^  %21  ~  ~
    :-  ~
    =<  +
    ^-  state-20
    ?:  ?=(%20 -.old)  old
    ::  state-20 adds service connections, none on migrate
    :^  %20  ~  *conn-side:reins
    =<  +
    ^-  state-19
    ?:  ?=(%19 -.old)  old
    ::  state-19 adds each schedule's book, none on migrate
    :+  %19  ~
    =<  +
    ^-  state-18
    ?:  ?=(%18 -.old)  old
    ::  state-18 adds each machine's state, set below
    :+  %18  ~
    =<  +
    ^-  state-17
    ?:  ?=(%17 -.old)  old
    ::  state-17 adds each session's label and the sessions renamed by
    ::  hand, none on migrate
    :^  %17  ~  ~
    =<  +
    ^-  state-16
    ?:  ?=(%16 -.old)  old
    ::  state-16 adds each entry's time, none on migrate
    :+  %16  ~
    =<  +
    ^-  state-15
    ?:  ?=(%15 -.old)  old
    ::  state-15 adds each mirror's skew, none on migrate
    :+  %15  ~
    =<  +
    ^-  state-14
    ?:  ?=(%14 -.old)  old
    ::  state-14 adds feature requests, none on migrate
    :+  %14  ~
    =<  +
    ^-  state-13
    ?:  ?=(%13 -.old)  old
    ::  state-13 adds scheduled runs and their timer, none on migrate
    :^  %13  ~  ~
    =<  +
    ^-  state-12
    ?:  ?=(%12 -.old)  old
    ::  state-12 (F1) adds each session's cumulative spend, empty on migrate
    :+  %12  ~
    =<  +
    ^-  state-11
    ?:  ?=(%11 -.old)  old
    :+  %11  ~
    =<  +
    ^-  state-10
    ?:  ?=(%10 -.old)  old
    :+  %10  ~
    =<  +
    ^-  state-9
    ?:  ?=(%9 -.old)  old
    :^  %9  ~  ~
    :+  ~  ~
    =<  +
    ^-  state-8
    ?:  ?=(%8 -.old)  old
    :-  %8
    :^  ~  ~  ~
    :+  ~  ~
    =<  +
    ^-  state-7
    ?:  ?=(%7 -.old)  old
    :-  %7
    :-  ~
    ?:  ?=(%6 -.old)  +.old
    :-  ~
    ?:  ?=(%5 -.old)  +.old
    =/  s4=state-4
    ?-    -.old
        %4  old
        %3
      =/  up
        |=  hr=host-report-3:reins
        ^-  host-report:reins
        hr(projects (turn projects.hr |=(p=project-info-3:reins [name.p path.p branch.p dirty.p ahead.p behind.p *@da])))
      old(- %4, own (up own.old), reports (~(run by reports.old) up))
        %2
      :*  %4
          allow.old  harness.old  inventory.old  hosted.old
          devices.old  mirrored.old  pending.old
          task-host.old  tick.old  tasks.old  tick-timer.old
          *host-report:reins  ~
      ==
    ::
        %1
      :*  %4
          allow.old  harness.old  inventory.old  hosted.old
          devices.old  mirrored.old  pending.old
          task-host.old  tick.old  tasks.old
          ~  *host-report:reins  ~
      ==
    ::
        %0
      :*  %4
          allow.old  harness.old  inventory.old  hosted.old
          devices.old  mirrored.old  pending.old
          ~  ~  ~  ~  *host-report:reins  ~
      ==
    ==
    [~ +.s4]
  ::  older states never watched /report: subscribe on every known device.
  ::  /inventory, /health and /version are re-watched on any reload
  ::  wherever they are not held, so health shows after an upgrade without
  ::  waiting for a hello, and a device whose kick fell in a reload is back
  =/  known  ~(tap in ~(key by devices))
  ::  state 18 is new: every device we watch is active
  =?  dev-states  !?=(?(%18 %19 %20 %21 %22 %23 %24 %25 %26) -.old)
    (~(run by devices) |=(* `device-state:reins`%active))
  ::  state 9 is new: each session's turn mark, read from its log once
  =?  turns  !was-9
    %-  ~(gas by *(map sid:reins [mark=?(%working %idle %unknown) at=@da]))
    %+  murn  (weld ~(val by hosted) ~(val by mirrored))
    |=  ses=session:reins
    ^-  (unit [sid:reins [?(%working %idle %unknown) @da]])
    =/  k  (log-mark:lib log.ses)
    ?^  k  `[sid.ses [u.k `@da`0]]
    ::  none at all (an older harness, or no turn yet): a running session
    ::  is taken as idle, as it was before the queue
    ?.  ?=(%running status.ses)  ~
    `[sid.ses [%idle `@da`0]]
  ::  state 17 is new: a session renamed by hand before labels came keeps
  ::  its name (+hand-named), so the first label does not take it
  =?  titled  !?=(?(%17 %18 %19 %20 %21 %22 %23 %24 %25 %26) -.old)
    %-  ~(gas in *(set sid:reins))
    %+  murn  (weld ~(val by hosted) ~(val by mirrored))
    |=  ses=session:reins
    ^-  (unit sid:reins)
    =/  m  (~(get by meta) sid.ses)
    ?~  m  ~
    ?.  (hand-named log.ses title.u.m)  ~
    `sid.ses
  ::  state 15 is new: each mirror's skew, from its log (+old-skew), and
  ::  before the rewatches below, which ask the host from it
  =?  skew  !?=(?(%15 %16 %17 %18 %19 %20 %21 %22 %23 %24 %25 %26) -.old)
    %-  ~(gas by *(map sid:reins @ud))
    %+  murn  ~(val by mirrored)
    |=  ses=session:reins
    ^-  (unit [sid:reins @ud])
    =/  n  (old-skew log.ses)
    ?:(=(0 n) ~ `[sid.ses n])
  =/  rewatch=(list card)
    ;:  weld
      ?:(?=(?(%3 %4 %5 %6 %7 %8 %9 %10 %11 %12 %13 %14 %15 %16 %17 %18 %19 %20 %21 %22 %23 %24 %25 %26) -.old) ~ (turn known watch-report))
      ^-  (list card)
      (zing (turn known |=(w=ship (watch-missing w ~[%inv %hel %ver]))))
      ::  a mirror cut off by a kick may still run on its host: watch again,
      ::  unless its feed is still held (a second watch is not unique)
      %+  murn  ~(val by mirrored)
      |=  ses=session:reins
      ?.  ?=(%unreachable status.ses)  ~
      =/  w=wire  [%sess (scot %p controller.sid.ses) (scot %uv key.sid.ses) ~]
      ?:  (~(has by wex.bowl) [w host.ses %reins])  ~
      `(rewatch-mirror ses)
    ==
  ::  re-arm the periodic loop across the upgrade. for %0/%2 this rests the
  ::  tracked deadline (if any) and waits afresh — exactly one timer. a %1 ship
  ::  that armed /tick without tracking its deadline (a private intermediate
  ::  build) can leave one untracked behn timer we can't %rest; it self-heals
  ::  to one timer after its next wake (every wake funnels through arm-tick,
  ::  which cancels the tracked timer and never re-tracks the orphan), and
  ::  last-prompted dedups any double-fire inside one interval.
  ::  state 23 is new: seed watchdog entries from any known device health,
  ::  and always grant a short grace period on reload so a controller restart
  ::  never false-pages for silent hosts before their next heartbeat lands
  =.  watch-grace  `(add now.bowl ~m3)
  =?  watch-hosts  !?=(?(%23 %24 %25 %26) -.old)
    %-  ~(gas by *(map ship watch-host:reins))
    %+  murn  ~(tap by devices)
    |=  [s=ship *]
    ^-  (unit [ship watch-host:reins])
    =/  h  (~(get by health) s)
    ?~  h  ~
    =/  dw=watch-host:reins  default-watch-host:lib
    `[s dw(last-beat `at.u.h)]
  ::  state 26 is new: populate task-meta for all existing tasks and migrate
  ::  all existing requests into unified tasks + task-meta (source=%request)
  =?  state  !?=(%26 -.old)  migrate-to-26
  =^  tcards  state  arm-tick
  ::  and the schedules' timer: a reload starts none, so wait afresh
  =^  scards  state  arm-sched
  ::  and the watchdog timer: active whenever we watch any device
  =^  wcards  state  arm-watchdog
  ::  and the sheet periodic sync + patch timers
  =^  shcards  state  arm-sheet-timer
  =^  spcards  state  arm-sheet-patch
  [:(weld spin rewatch tcards scards wcards shcards spcards watch-tick [bind-hook arm-sweep]) state]
::  +restore: put back a state from /x/export (%restore-state). data is
::  that jam; it goes through +load as a saved state would. a jam that
::  does not cue, or a state that fits no known version, crashes the
::  poke, so the state held now is kept. +load re-arms the timers from
::  the restored state, whose deadlines are not the live ones, so the
::  live tick and schedule timers are rested first or they would orphan
::
++  restore
  |=  data=@
  ^-  (quip card _state)
  =/  noun  (mole |.((cue data)))
  ?~  noun
    ~|  'reins: restore data is not a jammed noun; state kept'
    ~|  %reins-restore-bad-jam
    !!
  =/  old  ((soft versioned-state) u.noun)
  ?~  old
    ~|  'reins: restore data does not fit any known state; state kept'
    ~|  %reins-restore-bad-state
    !!
  =/  rest=(list card)
    ;:  weld
      ?~(tick-timer ~ [%pass /tick %arvo %b %rest u.tick-timer]~)
      ?~(sched-timer ~ [%pass /schedule %arvo %b %rest u.sched-timer]~)
      ?~(watch-timer ~ [%pass /watchdog %arvo %b %rest u.watch-timer]~)
      ?~(sheet-timer ~ [%pass /sheet-sync %arvo %b %rest u.sheet-timer]~)
      ?~(sheet-patch-timer ~ [%pass /sheet-patch %arvo %b %rest u.sheet-patch-timer]~)
    ==
  =^  cards  state  (load u.old)
  [(weld rest cards) state]
::  +handle-admin: local admin poke — controller-side cluster management
::
++  handle-admin
  |=  act=admin:reins
  ^-  (quip card _state)
  ?-    -.act
      %allow
    ::  with no owners set the only allowed ship is the owner: write that
    ::  down first, so allowing another ship does not take it away
    =?  owners  &(=(~ owners) !=(~ remote-owners))  remote-owners
    =.  allow  (~(put in allow) ship.act)
    [owner-cards state]
  ::
      %own
    (owner-change act)
  ::
      %disown
    (owner-change act)
  ::
      %owners-on
    ?:  =(host.act our.bowl)  (owner-change act.act)
    ::  a machine we control: its owner (we must be one) acts there
    :_  state
    [%pass /owners/(scot %p host.act) %agent [host.act %reins] %poke %reins-owners !>(act.act)]~
  ::
      %accept-copy
    ::  arm one copy, from one ship, for the next hour
    `state(accept `[from.act (add now.bowl ~h1)])
  ::
      %copy-to
    ::  send our copy: both ships act here, the receiver armed it first
    :_  state
    [%pass /copy/(scot %p ship.act) %agent [ship.act %reins] %poke %reins-copy !>(copy-out)]~
  ::
      %disallow
    ::  taking out the last explicit owner would hand the machine to
    ::  whoever stays allowed (the empty-owners rule), so another is owned
    ::  first
    ?:  ?&  (~(has in owners) ship.act)
            =(~ (~(del in owners) ship.act))
            (gte ~(wyt in (~(del in allow) ship.act)) 1)
        ==
      ~|((owners-first allow ship.act) !!)
    =/  leave=(list card)
      ?.  (~(has by devices) ship.act)  ~
      :~  [%pass [%inv (scot %p ship.act) ~] %agent [ship.act %reins] %leave ~]
          [%pass [%rep (scot %p ship.act) ~] %agent [ship.act %reins] %leave ~]
          [%pass [%hel (scot %p ship.act) ~] %agent [ship.act %reins] %leave ~]
          [%pass [%ver (scot %p ship.act) ~] %agent [ship.act %reins] %leave ~]
      ==
    =.  state
      %_  state
        allow    (~(del in allow) ship.act)
        owners   (~(del in owners) ship.act)
        peers    (~(del by peers) ship.act)
        devices  (~(del by devices) ship.act)
        dev-states  (~(del by dev-states) ship.act)
        watch-hosts  (~(del by watch-hosts) ship.act)
        reports  (~(del by reports) ship.act)
        health   (~(del by health) ship.act)
        history  (~(del by history) ship.act)
        versions  (~(del by versions) ship.act)
      ==
    =^  wcards  state  arm-watchdog
    :_  state
    ::  who still owns us is told to the others, as it changed
    ;:  weld  leave  wcards
      ^-  (list card)
      =/  v  (owner-view-of owners allow)
      [%give %fact ~[/health] %json !>((en-owners-fact:lib v))]~
      ^-  (list card)
      %+  murn  ~(tap by sup.bowl)
      |=  [=duct [=ship =path]]
      ^-  (unit card)
      ?.  =(ship ship.act)  ~
      `[%give %kick ~[path] `ship]
    ==
  ::
      %watch-device
    ::  idempotent re-sync: a known device gets back any watch it lost
    =/  cards=(list card)  (watch-missing ship.act ~[%inv %rep %hel %ver])
    ?:  (~(has by devices) ship.act)
      =^  wcards  state  arm-watchdog
      [(weld cards wcards) state]
    =.  devices     (~(put by devices) ship.act [%.n %unknown])
    =.  dev-states  (~(put by dev-states) ship.act %active)
    =^  wcards  state  arm-watchdog
    [(weld cards wcards) state]
  ::
  ::  task-manager admin: designate who owns the synced task list.
  ::  remote host → subscribe to its /tasks and /task-tick, and tell it to
  ::  host (with our tick); off a remote → leave it and ask it to stand
  ::  down. the tasks move with the host (+move-tasks).
      %set-task-host
    ?:  =(task-host host.act)  `state       ::  no-op
    =/  old  task-host
    =/  new  host.act
    =/  rem  |=(h=(unit ship) ?~(h | !=(u.h our.bowl)))
    =/  leave=(list card)
      ?~  old  ~
      ?:  =(u.old our.bowl)  ~               ::  we were host: nothing to leave
      ::  wire keyed by old host @p (see on-agent [%tasks @ ~])
      :~  [%pass [%tasks (scot %p u.old) ~] %agent [u.old %reins] %leave ~]
          [%pass [%task-tick (scot %p u.old) ~] %agent [u.old %reins] %leave ~]
      ==
    ::  it stands down only if we made it host
    =^  down  state
      ?.  ?&((rem old) ?=(^ old))  `state
      (send-designate u.old %down [%stand-down ~])
    =/  watch=(list card)
      ?~  new  ~
      ?:  =(u.new our.bowl)  ~               ::  we are host: no subscription
      ::  wire keyed by new host @p; the tasks follow once it agrees to host
      :~  [%pass [%tasks (scot %p u.new) ~] %agent [u.new %reins] %watch /tasks]
          [%pass [%task-tick (scot %p u.new) ~] %agent [u.new %reins] %watch /task-tick]
      ==
    =^  be  state
      ?.  ?&((rem new) ?=(^ new))  `state
      (send-designate u.new %be [%be-host tick])
    ::  changes held for a host that never agreed are not sent: say so
    =/  lost=@ud  ?~(waiting 0 (lent dos.u.waiting))
    =?  task-notes  (gth lost 0)
      (add-note ~ (crip "{<lost>} task change(s) were not sent: the host changed before it agreed to host"))
    =.  waiting  ?.(?&((rem new) ?=(^ new)) ~ `[u.new ~])
    ::  M7: moving task-host away from us archives active sheets cleanly
    =^  acards  state
      ?.  &(=(old `our.bowl) !=(new `our.bowl))  `state
      archive-all-sheets
    =^  mcards  state  (move-tasks old new)
    =.  task-host  new
    ::  host designation changed → (dis)arm the loop accordingly
    =^  tcards  state  arm-tick
    [:(weld leave down watch be acards mcards tcards) state]
  ::
      %set-tick
    =.  tick  interval.act
    =^  cards  state  arm-tick
    ::  a remote host keeps its own tick: it goes there too
    =/  th  task-host
    ?.  ?&(?=(^ th) !=(u.th our.bowl))  [cards state]
    =^  more  state  (send-designate u.th %tick [%set-tick interval.act])
    [(weld cards more) state]
  ::
  ::  clear every finished session we control, or only those idle longer
  ::  than older (by last activity, else start)
      %forget-finished
    =/  cut=(unit @da)  ?~(older.act ~ `(sub now.bowl u.older.act))
    =/  all=(list session:reins)
      %+  weld  ~(val by mirrored)
      (skim ~(val by hosted) |=(x=session:reins =(controller.sid.x our.bowl)))
    =/  old
      %+  skim  all
      |=  x=session:reins
      ?.  (finished status.x)  |
      ?:  (~(has in starred) sid.x)  |
      ?~  cut  &
      =/  at=@da  ?~(m=(~(get by meta) sid.x) created.x active.u.m)
      (lth at u.cut)
    =|  cards=(list card)
    |-
    ?~  old  [cards state(cleared prune-cleared)]
    =^  caz  state  (forget-do host.i.old sid.i.old)
    $(old t.old, cards (weld cards caz))
  ::
  ::  an update is an update-harness session on the machine, so it rides
  ::  the session routing and its permission checks (the host takes it
  ::  only from an allowed controller) and streams its progress like any
  ::  session; no new command tag
      %update-harness
    =/  opts=@t  (en:json:html (pairs:enjs:format ~[['force' b+force.act]]))
    (handle-do [ship.act %start-session [our.bowl key.act] %update-harness '' opts])
  ::
  ::  put back a state from /x/export: a backup taken before a deploy
      %restore-state
    (restore data.act)
  ::
  ::  pause, drain or resume a machine: one we watch, or ourselves. it
  ::  only stops new work landing there (+state-of); a machine made
  ::  active again takes the requests that waited for it
      %set-device-state
    ?.  |(=(ship.act our.bowl) (~(has by devices) ship.act))
      ~|('reins: no such device' !!)
    =.  dev-states  (~(put by dev-states) ship.act state.act)
    ?.  ?=(%active state.act)  `state
    advance-all-sheets
  ::
  ::  star or unstar a session (state-25): pinned in the app, synced live
  ::  on /sessions, and protected from forget-finished / 30-day sweeps
      %set-starred
    =/  here  |=(s=sid:reins |((~(has by hosted) s) (~(has by mirrored) s)))
    ?.  (here sid.act)  `state
    =/  had=?  (~(has in starred) sid.act)
    =.  starred
      ?:(starred.act (~(put in starred) sid.act) (~(del in starred) sid.act))
    =.  starred  (~(gas in *(set sid:reins)) (skim ~(tap in starred) here))
    ?:  =(had starred.act)  `state
    [[%give %fact ~[/sessions] %json !>((en-starred:lib sid.act starred.act))]~ state]
  ::
  ::  retire a machine: it leaves the device list as a disallow takes
  ::  it, and our mirrors of its sessions are forgotten (+forget, so our
  ::  clients hear of each on /sessions; a mirror is only our view, and
  ::  the machine is asked nothing). refused while a session mirrored
  ::  here is not finished or a task for it is open, unless forced (a
  ::  machine that will not answer), which cancels those tasks. refused,
  ::  forced or not, while it is our task host: the list lives there, so
  ::  another host is chosen first (%set-task-host moves the tasks)
  ::
  ::  nothing may start there again: its schedules are turned off and its
  ::  requests stopped, each saying why (+retire-work), before anything
  ::  else, so that no queue moves on to it inside this poke; the queues
  ::  go on, to other machines, only once it is no device (+start-refusal)
      %forget-device
    ?:  =(ship.act our.bowl)  ~|('reins: this ship cannot be retired' !!)
    ?.  (~(has by devices) ship.act)  ~|('reins: no such device' !!)
    ?:  =(task-host `ship.act)
      ~|('reins: this machine is the task host; choose another task host first' !!)
    =/  mine=(list session:reins)
      (skim ~(val by mirrored) |=(x=session:reins =(host.x ship.act)))
    =/  open=(list task:reins)
      %+  skim  ~(val by tasks)
      |=(t=task:reins &(?=(%open status.t) =(device.assignee.t ship.act)))
    ?:  &(!force.act (lien mine |=(x=session:reins !(finished status.x))))
      ~|('reins: the machine still has live sessions' !!)
    ?:  &(!force.act ?=(^ open))
      ~|('reins: the machine still has open tasks' !!)
    =^  apps=(list @t)  state  (retire-work ship.act)
    =^  tc  state  (retire-tasks open)
    =^  fc  state
      =|  cards=(list card)
      |-  ^-  (quip card _state)
      ?~  mine  [cards state]
      =^  caz  state  (forget sid.i.mine)
      $(mine t.mine, cards (weld cards caz))
    ::  a command still awaiting its answer would, timing out, fail a
    ::  mirror that is gone (+on-arvo): its timer is rested and it is
    ::  dropped
    =/  pend=(list [k=@uv =ship sid=(unit sid:reins) deadline=@da])
      (skim ~(tap by pending) |=([@uv s=ship *] =(s ship.act)))
    =/  rests=(list card)
      %+  turn  pend
      |=  [k=@uv * * deadline=@da]
      ^-  card
      [%pass [%timeout (scot %uv k) ~] %arvo %b %rest deadline]
    =.  pending
      (malt (skip ~(tap by pending) |=([@uv s=ship *] =(s ship.act))))
    ::  a retired machine is not an owner: take it out first, so the
    ::  guard in %disallow cannot hold the retirement back
    =.  owners  (~(del in owners) ship.act)
    =^  dc  state  $(act [%disallow ship.act])
    =^  sc  state  arm-sched
    =^  nc  state  (next-requests apps)
    [:(weld tc fc rests dc sc nc) state]
  ==
::  +retire-work: what would start on a machine being retired never does:
::  each schedule aimed at it is turned off, kept for its prompt (edited
::  to another machine, it can be turned on again), and each request
::  queued or running for it stops. both say why. gives those requests'
::  apps, whose queues move on once the machine is gone
::
++  retire-work
  |=  who=ship
  ^-  [(list @t) _state]
  =.  schedules
    %-  ~(run by schedules)
    |=  sc=schedule:reins
    ?.  =(host.target.sc who)  sc
    =/  s=sid:reins  ?~(last.sc [our.bowl 0v0] sid.u.last.sc)
    sc(enabled |, last `[now.bowl s 'turned off: its machine was retired'])
  =/  hit=(list request:reins)
    %+  skim  ~(val by requests)
    |=  r=request:reins
    ?&  ?=(?(%queued %running) status.r)
        ?=(^ run.r)
        =(host.u.run.r who)
    ==
  =.  requests
    %-  ~(gas by requests)
    (turn hit |=(r=request:reins [id.r r(status %stopped, note 'its machine was retired')]))
  :_  state
  (turn hit |=(r=request:reins app.r))
::  +known-host: a machine sessions may start on from here: ours, or a
::  device we watch. one retired or disallowed is neither
::
++  known-host
  |=  who=ship
  ^-  ?
  |(=(who our.bowl) (~(has by devices) who))
::  +follows: a ship whose task feed we go on watching: ours, a device,
::  or one we allow. a task host disallowed since (which a retire is
::  refused for, a plain disallow not) is not watched again
::
++  follows
  |=  who=ship
  ^-  ?
  |((known-host who) (~(has in allow) who))
::  +held-refusal: why [agent] may not start on [host] for its state, ~
::  when it may: nothing new starts on a paused or draining machine but
::  what places no work there (+runs-held:lib)
::
::  the state is this ship's own word: a pause set on one controller is
::  not known to another controller of the same machine, nor to a task
::  host that is not that controller, and each follows its own
::
++  held-refusal
  |=  [host=ship agent=@ta]
  ^-  (unit @t)
  ?:  ?=(%watcher (role-of host))
    `'reins: watcher-only host does not run interactive sessions'
  ?:  (runs-held:lib agent)  ~
  =/  st  (state-of host)
  ?-  st
    %active    ~
    %paused    `'reins: the machine is paused; resume it first'
    %draining  `'reins: the machine is draining; resume it first'
  ==
::  +start-refusal: why a session of [agent] may not start on [host], ~
::  when it may. a host that is neither ours nor a watched device takes
::  none: a stale client, a schedule, a request or a re-opened task must
::  not bring a retired machine back as a mirror and a pending command
::
++  start-refusal
  |=  [host=ship agent=@ta]
  ^-  (unit @t)
  ?.  (known-host host)  `'reins: the machine is not a device here; add it first'
  (held-refusal host agent)
::  +state-of: a machine's state; one we hold none for is active
::
++  state-of
  |=  who=ship
  ^-  device-state:reins
  (~(gut by dev-states) who %active)
::  +retire-tasks: a retired machine's open tasks are cancelled: by us
::  when the list is ours (their sessions, on a machine we no longer
::  reach, are not asked to end), else by their host
::
++  retire-tasks
  |=  open=(list task:reins)
  ^-  (quip card _state)
  =/  th  task-host
  =/  remote=?  ?&(?=(^ th) !=(u.th our.bowl))
  =|  cards=(list card)
  |-
  ?~  open  [cards state]
  =/  t  i.open
  ?:  remote
    =^  c  state  (route-task-do [%set-status id.t %cancelled])
    $(open t.open, cards (weld cards c))
  =^  rc  state
    ?~  session.t  `state
    (put-result id.t u.session.t %cancelled)
  =/  nt=task:reins  t(status %cancelled, session ~)
  =.  tasks  (~(put by tasks) id.t nt)
  $(open t.open, cards :(weld cards rc [(emit-task [%snapshot nt])]~))
::  +finished: a status a session we HOST can be forgotten at. orphaned and
::  unreachable may yet come back (a harness resuming it, a host back on
::  the network), so a host keeps them: forgetting one would leave its
::  process running unseen. a controller may still drop its mirror of such
::  a session (see +forget), since a mirror is only a view.
::
++  finished
  |=  st=sess-status:reins
  ?=(?(%done %failed %killed) st)
::  +revived: the status a session takes from event e. a running or
::  starting status brings back only a failed or orphaned session (one its
::  harness resumed); a done or killed one stays ended. a status that only
::  carries git state or attention (+signal-status) moves nothing: its
::  running is no word on the session
::
++  revived
  |=  [cur=sess-status:reins e=event:reins]
  ^-  sess-status:reins
  ?.  ?=(%status -.e)  cur
  ?:  (signal-status:lib e)  cur
  ?:  &(?=(?(%running %starting) status.e) ?=(?(%done %killed) cur))  cur
  status.e
::  +forget: drop a session we hold, hosted or mirrored: kick its
::  subscribers, fact it on /sessions, and leave a mirror's feed. refused
::  (crash, so a poke nacks) for an unknown session, or a live one we HOST
::  (dropping it would leave its process running unseen). a mirror is only
::  our view of a session another ship hosts, so we may drop it at any
::  status: this lets a controller clear an unreachable remote session
::  whose host may never come back. the host still keeps its own copy.
::
++  max-cleared  50
++  cleared-ttl  ~d7
++  prune-cleared
  ^-  (list cleared-sess:reins)
  %+  scag  max-cleared
  %+  skim  cleared
  |=  c=cleared-sess:reins
  !(gth now.bowl (add cleared.c cleared-ttl))
::  +record-cleared: snapshot a session we controlled before +forget
::  drops it; skips helpers, shells, and sessions with no text turns
::
++  record-cleared
  |=  ses=session:reins
  ^+  cleared
  ?.  =(controller.sid.ses our.bowl)  cleared
  ?:  (skip-clear-agent:lib agent-id.ses)  cleared
  =/  turns=(list cleared-turn:reins)  (cleared-turns:lib log.ses)
  ?~  turns  cleared
  =/  m=sess-meta:reins
    (fall (~(get by meta) sid.ses) [*@t *@t *@t *@t created.ses *@t])
  =/  cs=cleared-sess:reins
    :*  sid.ses
        host.ses
        agent-id.ses
        cwd.ses
        status.ses
        project.m
        title.m
        opts.m
        created.ses
        (max created.ses active.m)
        now.bowl
        next-seq.ses
        (~(get by git-state) sid.ses)
        turns
    ==
  =/  rest=(list cleared-sess:reins)
    (skim cleared |=(c=cleared-sess:reins !=(sid.c sid.ses)))
  %+  scag  max-cleared
  %+  skim  `(list cleared-sess:reins)`[cs rest]
  |=  c=cleared-sess:reins
  !(gth now.bowl (add cleared.c cleared-ttl))
::
++  forget
  |=  s=sid:reins
  ^-  (quip card _state)
  (forget-as s &)
::
++  forget-as
  |=  [s=sid:reins keep=?]
  ^-  (quip card _state)
  =/  h  (~(get by hosted) s)
  =/  mi  (~(get by mirrored) s)
  =/  ses  ?^(h h mi)
  ?~  ses  ~|(%no-such-session !!)
  ?:  &(?=(^ h) !(finished status.u.ses))  ~|(%session-live !!)
  =?  cleared  keep  (record-cleared u.ses)
  =/  leave=(list card)
    ?~  mi  ~
    [%pass [%sess (scot %p controller.s) (scot %uv key.s) ~] %agent [host.u.mi %reins] %leave ~]~
  =/  gone=json  (pairs:enjs:format ~[['forgotten' [%a ~[(en-sid:lib s)]]]])
  =.  queues  (~(del by queues) s)
  =.  delivering  (~(del by delivering) s)
  =.  injecting  (~(del by injecting) s)
  =.  turns  (~(del by turns) s)
  ::  (its git-state and attention, kept outside state, are dropped by
  ::  the poke that forgot it: +live-git)
  =.  spend  (~(del by spend) s)
  =.  skew  (~(del by skew) s)
  =.  stamps  (~(del by stamps) s)
  ::  its (now empty) queue to our clients, before its paths are kicked
  =/  qf=card  (queue-fact s)
  =.  hosted  (~(del by hosted) s)
  =.  mirrored  (~(del by mirrored) s)
  =.  meta  (~(del by meta) s)
  =.  titled  (~(del in titled) s)
  =.  starred  (~(del in starred) s)
  =.  labels  (~(del by labels) s)
  ::  a request it ran can never finish now: it stops, and its app's
  ::  queue goes on
  =/  ran=(list request:reins)
    (skim ~(val by requests) |=(r=request:reins &(?=(%running status.r) =(`s sid.r))))
  =^  rc  state  (stop-requests ran 'its session was forgotten')
  :_  state
  :*  qf
      [%give %kick (sess-paths s) ~]
      [%give %fact ~[/sessions] %json !>(gone)]
      (weld leave rc)
  ==
::  +live-git, +live-attention: the transient maps, which hold only
::  sessions we host or mirror, without any we no longer do (one
::  forgotten)
::
++  live-git
  ^+  git-state
  (malt (skim ~(tap by git-state) |=([s=sid:reins *] ?=(^ (session-of s)))))
::
++  live-attention
  ^+  attention
  (malt (skim ~(tap by attention) |=([s=sid:reins *] ?=(^ (session-of s)))))
::  +live-logins: the login results of our own machine and of the devices
::  we watch, without those of one we no longer do (one retired)
::
++  live-logins
  ^+  logins
  %-  malt
  %+  skim  ~(tap by logins)
  |=([s=ship *] |(=(s our.bowl) (~(has by devices) s)))
::  +git-into: a session's git state as a status event or a side fact
::  gave it; ~ (an older harness, or none to give) leaves it as it was
::
++  git-into
  |=  [m=_git-state s=sid:reins g=(unit git-state:reins)]
  ^+  git-state
  ?~  g  m
  (~(put by m) s u.g)
::  +attention-into: a session's needs-attention reason set, or cleared
::  by '' (a turn started); ~ leaves it as it was
::
++  attention-into
  |=  [m=_attention s=sid:reins a=(unit @t)]
  ^+  attention
  ?~  a  m
  ?:  =('' u.a)  (~(del by m) s)
  (~(put by m) s u.a)
::  +side-fact: a hosted session's git state and attention, to its
::  watchers. a %json fact, not a mark of its own: a controller whose
::  desk lacks a mark crashes on the fact (gall cannot validate it) and
::  is kicked, while an older one ignores %json on a session feed (it
::  takes only %reins-update), as our clients do (no seq)
::
++  side-fact
  |=  [s=sid:reins g=(unit git-state:reins) a=(unit @t)]
  ^-  card
  [%give %fact (sess-paths s) %json !>((en-side:lib s g a))]
::  +forget-do: a client clears a session: ours to forget only if we
::  control it (a mirror is always ours). one we control on another host
::  is dropped there too. the host refuses to forget a live session, so
::  one our mirror has not seen finish is ended there first; until its
::  end lands the host refuses the forget, which we ask again (/forget)
::
++  forget-do
  |=  [host=ship s=sid:reins]
  ^-  (quip card _state)
  (forget-do-as host s &)
::
++  forget-do-as
  |=  [host=ship s=sid:reins keep=?]
  ^-  (quip card _state)
  ?.  |(=(controller.s our.bowl) (~(has by mirrored) s))
    ~|(%not-our-session !!)
  =/  mi  (~(get by mirrored) s)
  =^  cards  state  (forget-as s keep)
  ?~  mi  [cards state]
  ?:  =(host.u.mi our.bowl)  [cards state]
  =/  end=(list card)
    ?:  (finished status.u.mi)  ~
    :_  ~
    :*  %pass  /forget-end  %agent  [host.u.mi %reins]
        %poke  %reins-command  !>(`command:reins`[%end-session s])
    ==
  [:(weld cards end ~[(ask-forget host.u.mi s 0)]) state]
::  +ask-forget: ask a session's host to forget it, the nth time
::
++  ask-forget
  |=  [host=ship s=sid:reins n=@ud]
  ^-  card
  =/  =wire  /forget/(scot %p host)/(scot %p controller.s)/(scot %uv key.s)/(scot %ud n)
  [%pass wire %agent [host %reins] %poke %reins-command !>(`command:reins`[%forget-session s])]
::  +max-forget-asks: how many times a host is asked to forget a session
::  it still runs, ~s5 apart, before we give up and say so
::
++  max-forget-asks  12
::  +handle-command: host role — a command for a session we host
::
++  handle-command
  |=  [from=ship cmd=command:reins]
  ^-  (quip card _state)
  ::  the machine's owner: this ship, or its only allowed ship. from is
  ::  src.bowl (or our.bowl locally), never anything in the command.
  =/  owner=?  (is-owner from)
  ::  login carries no sid: forward the setup-token straight to the local
  ::  harness over lick. the token is a secret: never stored in state, never
  ::  scried, never logged. the harness verifies it and reports the result.
  ::  it changes the machine's accounts: only the owner
  ?:  ?=(%login -.cmd)
    ?.  owner
      ~|  %owner-only  !!
    ?.  ?=(%up harness)
      ~|  %harness-down  !!
    [[(spit-req (en-harness-req:lib cmd)) ~] state]
  ::  a service connection's secret, or a check or removal of one
  ::  (protocol 20): as login, owner only, straight to the harness
  ?:  ?=(?(%connection-put %connection-check %connection-remove %connection-watch) -.cmd)
    ?.  owner
      ~|  %owner-only  !!
    ?.  ?=(%up harness)
      ~|  %harness-down  !!
    [[(spit-req (en-harness-req:lib cmd)) ~] state]
  =/  s=sid:reins
    ?-  -.cmd
      %start-session      sid.cmd
      %send-turn          sid.cmd
      %answer-permission  sid.cmd
      %end-session        sid.cmd
      %set-mode           sid.cmd
      %set-model          sid.cmd
      %set-title          sid.cmd
      %forget-session     sid.cmd
      %inject-turn        sid.cmd
      %interrupt          sid.cmd
    ==
  ?>  =(controller.s from)                ::  only your own sessions
  ?:  ?=(%forget-session -.cmd)  (forget s)
  ::  a rename is desk-only: set the title, spit nothing to the harness
  ?:  ?=(%set-title -.cmd)
    [~ state(meta (title-meta s title.cmd), titled (hand-titled s title.cmd))]
  ?-    -.cmd
      %start-session
    ?<  (~(has by hosted) sid.cmd)
    ::  paused or draining, we take no new work, from our own client or
    ::  from another controller (which does not know our state: it is
    ::  kept here, and the nack tells it)
    =/  held  (held-refusal our.bowl agent-id.cmd)
    ?^  held  ~|(u.held !!)
    ::  a forced update ends every controller's sessions here: only the
    ::  owner may force one
    ?.  |(!(update-forced:lib agent-id.cmd opts.cmd) owner)
      ~|  %update-force-refused  !!
    ::  harness settings change harness.json: only the owner, and the
    ::  harness is told so (an older desk never says it, and is refused)
    =/  config=?  =(%harness-config agent-id.cmd)
    ?:  &(config !owner)
      ~|  %owner-only  !!
    ?.  ?=(%up harness)
      ~|  %harness-down  !!                ::  nack → controller sees failure
    =/  new=session:reins
      [sid.cmd our.bowl agent-id.cmd cwd.cmd %starting now.bowl ~ ~ 0]
    =.  meta  (~(put by meta) sid.cmd (start-meta:lib opts.cmd now.bowl))
    :_  state(hosted (~(put by hosted) sid.cmd new))
    ::  an owner start with connection grants says so too (protocol 20):
    ::  the harness keeps a start's grants only from the owner
    =/  own=?  &(owner |(config (has-grants:lib opts.cmd)))
    [(spit-req (with-owner:lib (en-harness-req:lib cmd) own))]~
  ::
      *
    ?.  (~(has by hosted) s)
      ~|  %no-such-session  !!
    ::  =(), not ?=: narrowing harness would break the =^ on state below
    ?.  =(%up harness)
      ~|  %harness-down  !!
    =/  req=card  (spit-req (en-harness-req:lib cmd))
    =?  meta  ?=(%set-mode -.cmd)  (mode-meta s mode.cmd)
    ?.  ?=(?(%send-turn %inject-turn) -.cmd)  [~[req] state]
    ::  log the user's turn first, so it sits before the agent's reply
    =^  cards  state  (emit-event s [%output (user-turn:lib text.cmd (lent images.cmd))])
    [(snoc cards req) state]
  ==
::  +owner-ship: where a CLI start with no parent session goes: the
::  machine's only owner besides this ship, else this ship
::
++  owner-ship
  ^-  ship
  =/  os  ~(tap in remote-owners)
  ?:  ?=([@ ~] os)  i.os
  our.bowl
::  +start-ship: where a CLI start goes (protocol 21): the controller of
::  the session it ran in, when that ship is allowed, else +owner-ship.
::  two owners cannot both be the owner, so the session says which
::
++  start-ship
  |=  parent=(unit sid:reins)
  ^-  ship
  ?~  parent  owner-ship
  ::  the parent comes from the CLI's own environment: it must be a
  ::  session this machine hosts, or it is ignored
  ?.  (~(has by hosted) u.parent)  owner-ship
  ?.  (allowed controller.u.parent)  owner-ship
  controller.u.parent
::  +copy-out: what we copy to another ship: our feature requests,
::  schedules and connection records, as they are. secrets are not in
::  state: they stay in the harness by id
::
++  copy-out
  ^-  copy:reins
  :+  ~(val by requests)
    ~(val by schedules)
  ~(val by connections)
::  +take-copy: the copy we armed (%accept-copy) from this ship, once and
::  within the hour. what we already hold by id or name is left as it is
::  and reported; a copied schedule arrives off, so two ships never fire
::  it twice; a request arrives held; a connection arrives unchecked
::
++  take-copy
  |=  [from=ship cp=copy:reins]
  ^-  (quip card _state)
  =/  acc  accept
  ?~  acc  ~|('reins: not accepting a copy' !!)
  ?.  =(from.u.acc from)  ~|('reins: not accepting a copy from that ship' !!)
  ?:  (gth now.bowl until.u.acc)
    ::  lapsed: clear the arm, and say so (a nack would undo the clearing)
    ((slog 'reins: the copy came too late, the arm has lapsed' ~) `state(accept ~))
  =.  accept  ~
  ::  a copy is bounded, and a record of a machine we do not know is left
  =.  requests.cp     (scag 500 requests.cp)
  =.  schedules.cp    (scag 500 schedules.cp)
  =.  connections.cp  (scag 500 connections.cp)
  =^  sk-r  requests
    =/  rs  requests.cp
    =|  sk=(list @t)
    |-  ^-  [(list @t) _requests]
    ?~  rs  [sk requests]
    ?:  (~(has by requests) id.i.rs)
      $(rs t.rs, sk [(cat 3 'request ' (scot %uv id.i.rs)) sk])
    =.  requests
      (~(put by requests) id.i.rs i.rs(status %held, queued ~, run ~, sid ~, note ''))
    $(rs t.rs)
  =^  sk-s  schedules
    =/  ss  schedules.cp
    =|  sk=(list @t)
    |-  ^-  [(list @t) _schedules]
    ?~  ss  [sk schedules]
    ?:  ?|  (~(has by schedules) id.i.ss)
            (lien ~(val by schedules) |=(o=schedule:reins =(name.o name.i.ss)))
        ==
      $(ss t.ss, sk [(cat 3 'schedule ' name.i.ss) sk])
    =.  schedules  (~(put by schedules) id.i.ss i.ss(enabled |, last ~))
    $(ss t.ss)
  =^  sk-c  connections
    =/  cs  connections.cp
    =|  sk=(list @t)
    |-  ^-  [(list @t) _connections]
    ?~  cs  [sk connections]
    ?.  |(=(host.i.cs our.bowl) (~(has by devices) host.i.cs))
      $(cs t.cs, sk [(cat 3 'connection (unknown machine) ' name.i.cs) sk])
    ?:  ?|  (~(has by connections) id.i.cs)
            (lien ~(val by connections) |=(o=connection:reins =(name.o name.i.cs)))
        ==
      $(cs t.cs, sk [(cat 3 'connection ' name.i.cs) sk])
    =.  connections
      (~(put by connections) id.i.cs i.cs(status %unknown, detail 'copied', checked *@da))
    $(cs t.cs)
  =/  skipped=(list @t)  :(weld (flop sk-r) (flop sk-s) (flop sk-c))
  =/  sum=tape
    ;:  weld
      "reins: copy from {(scow %p from)}: "
      "{(a-co:co (sub (lent requests.cp) (lent sk-r)))} requests held, "
      "{(a-co:co (sub (lent schedules.cp) (lent sk-s)))} schedules (off), "
      "{(a-co:co (sub (lent connections.cp) (lent sk-c)))} connections"
    ==
  =/  note=(list tank)
    ?~  skipped  [leaf+sum]~
    :~  leaf+sum
        leaf+"reins: copy skipped, already here: {(trip (rap 3 (join ', ' skipped)))}"
    ==
  =^  sc  state  arm-sched
  [sc ((slog note) state)]
::  +route-device-do: our harness asks for a session (the reins CLI). a
::  start goes to our owner, the rest to the session's controller; one
::  that is us takes it here. a refusal there nacks, and is only logged
::  here: the CLI times out and says so
::
++  route-device-do
  |=  d=device-do:reins
  ^-  (quip card _state)
  =/  to=ship
    ?-  -.d
      %start      (start-ship parent.d)
      %send       controller.sid.d
      %interrupt  controller.sid.d
      %end        controller.sid.d
    ==
  ?:  =(to our.bowl)
    =/  r  (mule |.((handle-device-do our.bowl d)))
    ?-  -.r
      %&  p.r
      %|  ((slog 'reins: the CLI request was refused' p.r) `state)
    ==
  ::  protocol 20 desks know a start as three fields and nack a fourth.
  ::  send the old shape when there is no parent or the controller's desk
  ::  is known to be older than 21. when its protocol is not known, send
  ::  the new shape and, if it is refused, the old one (see the
  ::  /device-do/retry wire). +mar/reins/device-do reads either shape
  ::
  ?.  ?=(%start -.d)
    [[%pass /device-do %agent [to %reins] %poke %reins-device-do !>(d)]~ state]
  =/  three  [%start agent-id.d cwd.d opts.d]
  =/  pr=@ud  (proto-of to)
  ?:  |(?=(~ parent.d) &(!=(0 pr) (lth pr 21)))
    [[%pass /device-do %agent [to %reins] %poke %reins-device-do !>(three)]~ state]
  =/  w=path
    ?:  (gte pr 21)  /device-do
    /device-do/retry/(scot %uw (jam [to three]))
  [[%pass w %agent [to %reins] %poke %reins-device-do !>(d)]~ state]
::  +proto-of: the desk protocol a ship last reported, 0 if unknown
::
++  proto-of
  |=  who=ship
  ^-  @ud
  =/  v  (~(get by versions) who)
  ?~  v  0
  protocol.u.v
::  +handle-device-do: controller role, for a device's harness (from is
::  src.bowl, the host). a start mints the sid here, so the session is
::  ours like one our client started, and shows in the app; its opts
::  may carry a title. the rest drive a session we control that from
::  hosts, as our client would
::
++  handle-device-do
  |=  [from=ship d=device-do:reins]
  ^-  (quip card _state)
  ?:  ?=(%start -.d)
    =/  s=sid:reins  [our.bowl (sham [eny.bowl now.bowl from cwd.d])]
    =^  cards  state  (handle-do [from %start-session s agent-id.d cwd.d opts.d])
    =/  j  (de:json:html opts.d)
    =/  title=@t
      ?.  ?=([~ %o *] j)  ''
      (fall (so-at:lib p.u.j 'title') '')
    ?:  =('' title)  [cards state]
    [cards state(meta (title-meta s title), titled (hand-titled s title))]
  =/  s=sid:reins
    ?-  -.d
      %send       sid.d
      %interrupt  sid.d
      %end        sid.d
    ==
  ?>  =(controller.s our.bowl)
  =/  ses  (session-of s)
  ?~  ses  ~|('reins: no such session' !!)
  ?>  =(host.u.ses from)                  ::  only one it hosts
  ?-  -.d
    %send       (handle-queue [%send s text.d ~ | ''])
    %interrupt  (handle-do [from %interrupt s])
    %end        (handle-do [from %end-session s])
  ==
::  +handle-do: local poke (client/dojo), controller role. a session
::  start is refused (crash, so the poke nacks with the reason) on a host
::  that is not ours or a device, or that is paused or draining
::  (+start-refusal). only a start: a session that already runs there is
::  sent turns, ended and driven as ever
::
++  handle-do
  |=  d=do:reins
  ^-  (quip card _state)
  =/  why=(unit @t)
    ?.  ?=(%start-session -.cmd.d)  ~
    (start-refusal host.d agent-id.cmd.d)
  ?^  why  ~|(u.why !!)
  (drive d)
::  +drive: +handle-do without its check of the host, for a start whose
::  caller made its own (+prompt-task)
::
++  drive
  |=  d=do:reins
  ^-  (quip card _state)
  ::  a connection goes through %reins-connection, which keeps it
  ?:  ?=(?(%connection-put %connection-check %connection-remove %connection-watch) -.cmd.d)
    ~|('reins: use %reins-connection' !!)
  ::  a start gets the connection grants for its project on its host,
  ::  and only those: whatever its opts said is replaced (protocol 20)
  =?  cmd.d  ?=(%start-session -.cmd.d)
    cmd.d(opts (with-grants:lib opts.cmd.d host.d ~(val by connections)))
  ?:  ?=(%forget-session -.cmd.d)  (forget-do host.d sid.cmd.d)
  ::  login has no session: handle locally, or poke the host (its result
  ::  comes back as a fact on the host's /report, a refusal as a nack on
  ::  /login, which names the host and account)
  ?:  ?=(%login -.cmd.d)
    ?:  =(host.d our.bowl)  (handle-command our.bowl cmd.d)
    :_  state
    =/  =wire  /login/(scot %p host.d)/(scot %t account.cmd.d)
    [%pass wire %agent [host.d %reins] %poke %reins-command !>(cmd.d)]~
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
      %set-mode           sid.cmd
      %set-model          sid.cmd
      %set-title          sid.cmd
      %inject-turn        sid.cmd
      %interrupt          sid.cmd
    ==
  =/  req-key=@uv  (sham [eny.bowl now.bowl key.s])
  ::  images take time to cross ames: ~s15 more per image
  =/  deadline
    %+  add  now.bowl
    ?.  ?=(%send-turn -.cmd)  ~s30
    (add ~s30 (mul ~s15 (lent images.cmd)))
  =/  cards=(list card)
    :~  :*  %pass  [%cmd (scot %uv req-key) ~]  %agent  [host.d %reins]
            %poke  %reins-command  !>(cmd)
        ==
        [%pass [%timeout (scot %uv req-key) ~] %arvo %b %wait deadline]
    ==
  =.  pending  (~(put by pending) req-key [host.d `s deadline])
  =?  meta  ?=(%set-mode -.cmd)  (mode-meta s mode.cmd)
  =?  meta  ?=(%set-title -.cmd)  (title-meta s title.cmd)
  =?  titled  ?=(%set-title -.cmd)  (hand-titled s title.cmd)
  ?.  ?=(%start-session -.cmd)
    [cards state]
  =.  meta  (~(put by meta) s (start-meta:lib opts.cmd now.bowl))
  =.  mirrored
    %+  ~(put by mirrored)  s
    [s host.d agent-id.cmd cwd.cmd %starting now.bowl ~ ~ 0]
  :_  state
  :_  cards
  :*  %pass  [%sess (scot %p controller.s) (scot %uv key.s) ~]
      %agent  [host.d %reins]
      %watch  (sess-path s)
  ==
::  +mirror-feed: is a fact on a mirror's feed, the [%sess who key] wire
::  for [s], about the session [about] it names, ours to apply? only one
::  for that very session, from the ship that hosts it: a fact that names
::  another session, or comes from another ship, is dropped
::
++  mirror-feed
  |=  [s=sid:reins about=sid:reins]
  ^-  ?
  =/  cur  (~(get by mirrored) s)
  ?~  cur  |
  ?:  &(=(about s) =(src.bowl host.u.cur))  &
  %-  (slog leaf+"reins: a fact on {(trip (scot %uv key.s))}'s feed from {(scow %p src.bowl)} names another session or host; dropped" ~)
  |
::  +mirror-event: controller side — apply a remote update + re-fact locally
::
++  mirror-event
  |=  hup=update:reins
  ^-  (quip card _state)
  =/  old  (~(get by mirrored) sid.hup)
  ?~  old  `state
  ::  any fact proves the feed up: an unreachable mirror (one a timeout
  ::  failed before its host's late ack) is back at what it was before,
  ::  told to our clients by an entry of our own, as +restore-mirror
  ::  does, which shifts the host's event one further
  =^  oc=(list card)  state
    ?.  ?=(%unreachable status.u.old)  `state
    (restored sid.hup (pre-unreachable log.u.old))
  =/  cur=session:reins  (~(got by mirrored) sid.hup)
  ::  the host's seq, shifted past our own entries (+skew-of)
  =/  upd=update:reins  hup(seq (add seq.hup (skew-of sid.hup)))
  ?:  (lth seq.upd next-seq.cur)            ::  replay: already have it
    [oc state]
  %-  ?.  (gth seq.upd next-seq.cur)  same
      (slog 'reins: seq gap on mirror' ~)
  =/  new=session:reins
    %_  cur
      log       (keep-log agent-id.cur [[seq.upd (kept-event:lib agent-id.cur event.upd)] log.cur])
      next-seq  +(seq.upd)
      status    (revived status.cur event.upd)
    ==
  =.  mirrored  (~(put by mirrored) sid.upd new)
  ::  its time is when we received it, not when its host logged it
  =.  stamps  (stamp-entry new seq.upd)
  =.  meta  (touch-meta sid.upd event.upd)
  =.  labels  (label-into sid.upd event.upd)
  =.  spend  (spend-into sid.upd event.upd)
  ::  completion contract: a REMOTE loop session's output reaches the
  ::  task-host here, as a fact on its mirror.
  =^  dc  state  (check-task-done sid.upd event.upd)
  =^  qc  state  (queue-on-event sid.upd event.upd)
  =^  rc  state  (result-on-event sid.upd event.upd)
  =^  shc  state  (sheet-on-event sid.upd event.upd)
  =^  fc  state  (request-on-event sid.upd event.upd)
  =^  sc  state  (sched-on-event sid.upd event.upd)
  :_  state
  %+  weld  oc
  ^-  (list card)
  :-  [%give %fact (sess-paths sid.upd) %reins-update !>(upd)]
  :(weld dc qc rc shc fc sc)
::  +skew-of: how many of a mirror's log entries are our own
::
++  skew-of
  |=  s=sid:reins
  ^-  @ud
  (~(gut by skew) s 0)
::  +old-skew: a pre-15 mirror's skew, from its log. our own entries
::  (+own-entry) took the seq the host's next event then came at, and
::  that event was dropped as a replay, so a host event logged after
::  them is at its host's own seq: they shift nothing. only those after
::  its newest host event do, as the host has not yet sent their seqs:
::  count those. a log trimmed (+keep-log) keeps its newest entries, so
::  these are lost only if more than its cap of them trail it, when the
::  skew comes out at the cap and that many of the host's next events
::  are taken for replays
::
++  old-skew
  |=  log=(list [@ud e=event:reins])
  ^-  @ud
  =|  n=@ud
  |-
  ?~  log  n
  ?.  (own-entry e.i.log)  n
  $(log t.log, n +(n))
::  +hand-named: whether [title] was given by hand, as far as a session's
::  log (newest first) can say: it is not what the first user turn would
::  have made it. only a whole log tells: one trimmed at its start says
::  nothing, and its title is left to the labels
::
++  hand-named
  |=  [log=(list [seq=@ud e=event:reins]) title=@t]
  ^-  ?
  ?:  =('' title)  |
  =/  old=(list [seq=@ud e=event:reins])  (flop log)
  ?.  ?&(?=(^ old) =(0 seq.i.old))  |
  =/  rest=(list [seq=@ud e=event:reins])  old
  |-
  ?~  rest  &                                 ::  no user turn made it
  =/  t  ?.(?=(%output -.e.i.rest) ~ (turn-title:lib content.e.i.rest))
  ?~  t  $(rest t.rest)
  !=(u.t title)
::  +own-entry: an entry only a mirror logs, never its host: an
::  unreachable (+fail-mirror), or a status of 'feed restored'
::  (+restored); a host's statuses come from its harness or say
::  'harness disconnected', 'lost on harness restart' or 're-attached'
::
++  own-entry
  |=  e=event:reins
  ^-  ?
  ?.  ?=(%status -.e)  |
  |(?=(%unreachable status.e) =('feed restored' detail.e))
::  +pre-unreachable: the status a mirror had before it went unreachable,
::  its newest other status logged; running when it has none (a mirror
::  logs none of its own until its host's first). a done or killed one
::  stays ended
::
++  pre-unreachable
  |=  log=(list [@ud e=event:reins])
  ^-  sess-status:reins
  |-
  ?~  log  %running
  =/  e  e.i.log
  ?.  ?&(?=(%status -.e) !?=(%unreachable status.e))  $(log t.log)
  status.e
::  +session-of: a session we host or mirror
::
++  session-of
  |=  s=sid:reins
  ^-  (unit session:reins)
  =/  h  (~(get by hosted) s)
  ?^(h h (~(get by mirrored) s))
::  +queue-fact: a session's queue to our clients, on /queue and its paths
::
++  queue-fact
  |=  s=sid:reins
  ^-  card
  [%give %fact [/queue (sess-paths s)] %json !>((en-queue:lib s (~(gut by queues) s ~) (in-flight s) (held s)))]
::  +max-queue, +max-text: a session's queue holds 20 messages at most,
::  and a message 32 KB at most
::
++  max-queue  20
++  max-text   32.768
::  +busy-turn: a turn is in flight, of unknown state, or not told yet
::  (no mark is never taken for idle), or a delivery is pending: a send
::  now then joins the running turn
::
++  busy-turn
  |=  ses=session:reins
  ^-  ?
  =/  t  (~(get by turns) sid.ses)
  ?|  ?=(~ t)
      !?=(%idle mark.u.t)
      (~(has by delivering) sid.ses)
  ==
::  +in-flight: the id of a session's delivery its host has not acked
::  (and not given up on: lost, it is back in the queue for clients)
::
++  in-flight
  |=  s=sid:reins
  ^-  (unit @uv)
  =/  d  (~(get by delivering) s)
  ?~  d  ~
  ?:  |(acked.u.d lost.u.d)  ~
  `id.queued.u.d
::  +held: the id of a session's delivery that got no answer (lost)
::
++  held
  |=  s=sid:reins
  ^-  (unit @uv)
  =/  d  (~(get by delivering) s)
  ?~  d  ~
  ?.  lost.u.d  ~
  `id.queued.u.d
::  +turn-mark: a session's last turn mark from its harness, for its
::  /x/sessions row; ~ for one with none but the idle a first run is
::  taken as (at 0, see +queue-on-event), whose row reads its log
::
++  turn-mark
  |=  s=sid:reins
  ^-  (unit ?(%working %idle %unknown))
  =/  t  (~(get by turns) s)
  ?~  t  ~
  ?:  =(`@da`0 at.u.t)  ~
  `mark.u.t
::  +needs-of: a session's needs-attention reason (F3), or ~ when none is
::  warranted. the explicit reason the agent raised (transient attention map)
::  wins; else derived, storage-free: a failed or killed last turn, or a queued
::  message its host got no answer for (held). recomputed each render
::
++  needs-of
  |=  s=sid:reins
  ^-  (unit @t)
  ?^  ex=(~(get by attention) s)  `u.ex
  ::  a scheduled run's report, or its third failure in a row
  ?^  rn=(routine-need s)  rn
  =/  cur  (~(get by hosted) s)
  ?:  ?&(?=(^ cur) ?=(?(%failed %killed) status.u.cur))  `'turn failed'
  ::  held is ours as its controller, for a session we host or mirror
  ?.  =(~ (held s))  `'queued message undelivered'
  ~
::  +unlose: a lost delivery's message deleted or sent now from the queue:
::  the queue is no longer held for its answer
::
++  unlose
  |=  [s=sid:reins id=@uv]
  ^+  delivering
  =/  d  (~(get by delivering) s)
  ?.  ?&(?=(^ d) lost.u.d =(id.queued.u.d id))  delivering
  (~(del by delivering) s)
::  +drop-queued: a session's queue without message id
::
++  drop-queued
  |=  [s=sid:reins id=@uv]
  ^+  queues
  =/  l  (skip (~(gut by queues) s ~) |=(m=queued:reins =(id.m id)))
  ?~(l (~(del by queues) s) (~(put by queues) s l))
::  +to-head: a message (back) at the head of its session's queue
::
++  to-head
  |=  [s=sid:reins m=queued:reins]
  ^+  queues
  =/  l  (skip (~(gut by queues) s ~) |=(n=queued:reins =(id.n id.m)))
  (~(put by queues) s [m l])
::  +handle-queue: a send for a session we control (it joins the queue,
::  which goes on at once if it can), queue edits, and send now (into the
::  running turn). refusals start with "reins-queue:", for the client
::
++  handle-queue
  |=  q=queue-do:reins
  ^-  (quip card _state)
  ?:  ?=(%adopt -.q)  (adopt from.q to.q)
  =/  fly  (in-flight sid.q)
  =/  pick
    |=  [s=sid:reins id=@uv]
    ^-  [queued:reins (list queued:reins)]
    ?:  =(fly `id)  ~|('reins-queue: that message is being sent' !!)
    =/  l  (~(gut by queues) s ~)
    =/  hit  (skim l |=(m=queued:reins =(id.m id)))
    ?~  hit  ~|('reins-queue: that message is not queued (sent already?)' !!)
    [i.hit (skip l |=(m=queued:reins =(id.m id)))]
  ::  (queues passed in: a gate made here would see them as they were)
  =/  keep
    |=  [qs=(map sid:reins (list queued:reins)) s=sid:reins l=(list queued:reins)]
    ?~(l (~(del by qs) s) (~(put by qs) s l))
  ?-    -.q
      %send
    ?>  =(controller.sid.q our.bowl)
    =/  ses  (session-of sid.q)
    ?~  ses  ~|('reins-queue: no such session' !!)
    ?.  (lte (met 3 text.q) max-text)  ~|('reins-queue: a message is 32 KB at most' !!)
    ?:  now.q  (send-now u.ses text.q images.q cid.q)
    (enqueue sid.q [(sham [eny.bowl sid.q text.q]) text.q images.q now.bowl cid.q])
  ::
      %edit
    =/  [m=queued:reins *]  (pick sid.q id.q)
    ?:  &(=('' text.q) ?=(~ images.m))  ~|('reins-queue: a message needs text or an image' !!)
    ?.  (lte (met 3 text.q) max-text)  ~|('reins-queue: a message is 32 KB at most' !!)
    =/  l  (~(gut by queues) sid.q ~)
    =.  queues  (keep queues sid.q (turn l |=(n=queued:reins ?.(=(id.n id.q) n n(text text.q)))))
    [~[(queue-fact sid.q)] state]
  ::
      %delete
    =/  [* rest=(list queued:reins)]  (pick sid.q id.q)
    =.  queues  (keep queues sid.q rest)
    =.  delivering  (unlose sid.q id.q)
    =^  dc  state  (try-deliver sid.q)
    [[(queue-fact sid.q) dc] state]
  ::
      %move
    =/  [m=queued:reins rest=(list queued:reins)]  (pick sid.q id.q)
    ::  the one being sent stays first
    =/  at  (max ?~(fly 0 1) (min to.q (lent rest)))
    =.  queues  (keep queues sid.q (weld (scag at rest) [m (slag at rest)]))
    [~[(queue-fact sid.q)] state]
  ::
      %now
    =/  [m=queued:reins rest=(list queued:reins)]  (pick sid.q id.q)
    =/  ses  (session-of sid.q)
    ?~  ses  ~|('reins-queue: no such session' !!)
    =.  queues  (keep queues sid.q rest)
    =.  delivering  (unlose sid.q id.q)
    =^  c  state  (send-now u.ses text.m images.m cid.m)
    [[(queue-fact sid.q) c] state]
  ==
::  +enqueue: a message joins the end of its session's queue, and the
::  queue goes on if it can. a client's retry of a send (its cid already
::  queued, or being delivered) changes nothing: the queue is given again
::
++  enqueue
  |=  [s=sid:reins m=queued:reins]
  ^-  (quip card _state)
  =/  l  (~(gut by queues) s ~)
  =/  d  (~(get by delivering) s)
  ?:  ?&  !=('' cid.m)
          ?|  (lien l |=(n=queued:reins =(cid.n cid.m)))
              ?&(?=(^ d) =(cid.queued.u.d cid.m))
      ==  ==
    [~[(queue-fact s)] state]
  ?:  (gte (lent l) max-queue)  ~|('reins-queue: the queue is full (20 at most)' !!)
  =.  queues  (~(put by queues) s (snoc l m))
  =^  dc  state  (try-deliver s)
  [[(queue-fact s) dc] state]
::  +nudge: a task's nudge goes through the queue like any send, so it
::  never runs beside another turn; one already waiting is not queued
::  again, and a full queue skips it
::
++  nudge
  |=  [s=sid:reins text=@t]
  ^-  (quip card _state)
  =/  l  (~(gut by queues) s ~)
  ?:  (lien l |=(m=queued:reins =(text.m text)))  `state
  ?:  (gte (lent l) max-queue)  `state
  (enqueue s [(sham [eny.bowl s text]) text ~ now.bowl ''])
::  +adopt: a restarted session takes over the old one's queue
::
++  adopt
  |=  [from=sid:reins to=sid:reins]
  ^-  (quip card _state)
  ?>  =(controller.to our.bowl)
  =/  l  (~(gut by queues) from ~)
  =.  queues  (~(del by queues) from)
  =.  delivering  (~(del by delivering) from)
  =/  all  (weld (~(gut by queues) to ~) l)
  ?:  (gth (lent all) max-queue)  ~|('reins-queue: the queue is full (20 at most)' !!)
  =.  queues  ?~(all (~(del by queues) to) (~(put by queues) to all))
  =^  dc  state  (try-deliver to)
  [:(weld ~[(queue-fact from) (queue-fact to)] dc) state]
::  +send-now: into the running turn (inject) while one is busy, else at
::  the head of the queue, to go as soon as the session may take it. a
::  remote host gets it on its own wire, so an older host's refusal
::  neither fails the session nor loses the message
::
++  send-now
  |=  [ses=session:reins text=@t images=(list image:reins) cid=@t]
  ^-  (quip card _state)
  =/  s  sid.ses
  =/  m=queued:reins  [(sham [eny.bowl s text]) text images now.bowl cid]
  ?.  (busy-turn ses)
    =/  l  (~(gut by queues) s ~)
    ?:  (gte (lent l) max-queue)  ~|('reins-queue: the queue is full (20 at most)' !!)
    =.  queues  (~(put by queues) s [m l])
    =^  dc  state  (try-deliver s)
    [[(queue-fact s) dc] state]
  ?:  =(host.ses our.bowl)
    ?.  =(%up harness)  ~|('reins-queue: the harness is down' !!)
    (handle-command our.bowl [%inject-turn s text images])
  =.  injecting  (~(put by injecting) s (snoc (~(gut by injecting) s ~) m))
  :_  state
  :~  :*  %pass  [%inject (scot %p controller.s) (scot %uv key.s) ~]  %agent  [host.ses %reins]
          %poke  %reins-command  !>(`command:reins`[%inject-turn s text images])
  ==  ==
::  +try-deliver: every delivery goes through here. the oldest queued
::  message goes as the next turn when the session runs, its last turn
::  mark is idle (or unknown) and has stood ~s2 (a kill sends idle, then its end, and
::  the end must win), and no delivery is pending. no mark yet is not
::  idle. an idle that has not stood yet sets the timer that comes back
::
++  try-deliver
  |=  s=sid:reins
  ^-  (quip card _state)
  ?.  =(controller.s our.bowl)  `state
  =/  q  (~(gut by queues) s ~)
  ?~  q  `state
  ?:  (~(has by delivering) s)  `state
  =/  ses  (session-of s)
  ?~  ses  `state
  ?.  ?=(?(%running %starting) status.u.ses)  `state
  =/  t  (~(get by turns) s)
  ?~  t  `state
  ::  unknown too: the harness runs one prompt at a time, so one handed
  ::  over in an unknown turn waits there, and a stale mark holds nothing
  ?:  ?=(%working mark.u.t)  `state
  =/  ready=@da  (add at.u.t ~s2)
  ?:  (lth now.bowl ready)
    :_  state
    [%pass /settle/(scot %p controller.s)/(scot %uv key.s) %arvo %b %wait ready]~
  (deliver u.ses i.q)
::  +deliver: hand a session's oldest queued message to its host as the
::  next turn. a local host takes it at once, so it leaves the queue; a
::  remote host's ack takes it off (a nack, or no answer before the
::  timer, leaves it first in the queue). the timer also frees the queue
::  when a turn never starts (a /model, a cap's refusal)
::
++  deliver
  |=  [ses=session:reins m=queued:reins]
  ^-  (quip card _state)
  =/  s  sid.ses
  =/  timer=card
    :*  %pass  /deliver/(scot %p controller.s)/(scot %uv key.s)/(scot %uv id.m)
        %arvo  %b  %wait  (add now.bowl (add ~m1 (mul ~s15 (lent images.m))))
    ==
  ?:  =(host.ses our.bowl)
    ?.  =(%up harness)  `state                ::  it waits for the harness
    =.  queues  (drop-queued s id.m)
    =.  delivering  (~(put by delivering) s [m & | |])
    =^  c  state  (handle-command our.bowl [%send-turn s text.m images.m])
    [(weld c ~[(queue-fact s) timer]) state]
  =.  delivering  (~(put by delivering) s [m | | |])
  :_  state
  :~  :*  %pass  /qsend/(scot %p controller.s)/(scot %uv key.s)/(scot %uv id.m)
          %agent  [host.ses %reins]
          %poke  %reins-command  !>(`command:reins`[%send-turn s text.m images.m])
      ==
      (queue-fact s)
      timer
  ==
::  +delivered: a remote host's answer to a delivery. an ack takes the
::  message off the queue (a late one too); a nack leaves it at the head
::
++  delivered
  |=  [s=sid:reins id=@uv err=(unit tang)]
  ^-  (quip card _state)
  =/  d  (~(get by delivering) s)
  ?~  err
    =.  queues  (drop-queued s id)
    ?.  ?&(?=(^ d) =(id.queued.u.d id))  [~[(queue-fact s)] state]
    =.  delivering  (~(put by delivering) s u.d(acked &, lost |))
    [~[(queue-fact s)] state]
  %-  (slog leaf+"reins: the host refused a queued message; it waits at the head of the queue" u.err)
  ?.  ?&(?=(^ d) =(id.queued.u.d id))  `state
  =.  delivering  (~(del by delivering) s)
  =.  queues  (to-head s queued.u.d)
  [~[(queue-fact s)] state]
::  +deliver-timeout: a delivery whose turn has not begun is given up on.
::  unacked, it is back at the head (lost): it may yet have landed, so it
::  is not sent again by itself, and the queue waits for the host's late
::  answer (or for it to be deleted or sent now). acked (the host took it
::  as no turn), the next goes. one whose turn ran is left be
::
++  deliver-timeout
  |=  [s=sid:reins id=@uv]
  ^-  (quip card _state)
  =/  d  (~(get by delivering) s)
  ?~  d  `state
  ?.  =(id.queued.u.d id)  `state
  ?:  |(worked.u.d lost.u.d)  `state
  ?.  acked.u.d
    %-  (slog leaf+"reins: a queued message got no answer from its host; it waits at the head of the queue" ~)
    =.  delivering  (~(put by delivering) s u.d(lost &))
    =.  queues  (to-head s queued.u.d)
    [~[(queue-fact s)] state]
  =.  delivering  (~(del by delivering) s)
  (try-deliver s)
::  +queue-on-event: a session's turn moved. each mark is kept, with when
::  it came; a session's first run counts as idle (no turn yet). a
::  delivered message's turn works, then its idle frees the next; a
::  session's end keeps its queue (not delivered), and a delivery whose
::  turn never began goes back to the head
::
++  queue-on-event
  |=  [s=sid:reins e=event:reins]
  ^-  (quip card _state)
  =/  mark=(unit ?(%working %idle %unknown))
    ?.  ?=(%output -.e)  ~
    ?:  =('{"turn":"working"}' content.e)  `%working
    ?:  =('{"turn":"idle"}' content.e)  `%idle
    ?:  =('{"turn":"unknown"}' content.e)  `%unknown
    ~
  =?  turns  ?=(^ mark)  (~(put by turns) s [u.mark now.bowl])
  =?  turns  ?&(?=(%status -.e) ?=(%running status.e) !(~(has by turns) s))
    (~(put by turns) s [%idle `@da`0])
  ?.  =(controller.s our.bowl)  `state
  ?:  ?=(%status -.e)
    ::  a session that runs (again) takes up its queue
    ?:  ?=(?(%running %starting) status.e)  (try-deliver s)
    ?.  (finished status.e)  `state
    =/  d  (~(get by delivering) s)
    =.  delivering  (~(del by delivering) s)
    ?.  ?&(?=(^ d) !worked.u.d)  `state
    =.  queues  (to-head s queued.u.d)
    [~[(queue-fact s)] state]
  ?~  mark  `state
  =/  d  (~(get by delivering) s)
  ?-    u.mark
      %working
    ?~  d  `state
    `state(delivering (~(put by delivering) s u.d(worked &)))
  ::
      ?(%idle %unknown)
    ?:  ?&(?=(^ d) !worked.u.d)  `state       ::  its turn has not begun
    =.  delivering  (~(del by delivering) s)
    (try-deliver s)
  ==
::  +rewatch-mirror: watch a mirror's host feed from the first entry we lack
::
++  rewatch-mirror
  |=  ses=session:reins
  ^-  card
  =/  s  sid.ses
  ::  from the host's own seq: ours less the entries that are our own
  =/  from=@ud  (sub next-seq.ses (min next-seq.ses (skew-of s)))
  =/  =path
    ?:  =(0 from)  (sess-path s)
    (weld (sess-path s) /(scot %ud from))
  [%pass [%sess (scot %p controller.s) (scot %uv key.s) ~] %agent [host.ses %reins] %watch path]
::  +restore-mirror: a feed watched again after a kick: an unreachable
::  mirror goes back to the status it had before. a host that already
::  ended sends nothing new to say so, so not always %running
::
++  restore-mirror
  |=  s=sid:reins
  ^-  (quip card _state)
  =/  cur  (~(get by mirrored) s)
  ?~  cur  `state
  ?.  ?=(%unreachable status.u.cur)  `state
  (restored s (pre-unreachable log.u.cur))
::  +restored: log and fact our own 'feed restored' status for a mirror,
::  now at st: an entry its host never had, so one more of skew
::
++  restored
  |=  [s=sid:reins st=sess-status:reins]
  ^-  (quip card _state)
  =/  cur  (~(get by mirrored) s)
  ?~  cur  `state
  =/  seq  next-seq.u.cur
  =/  ev=event:reins  [%status st 'feed restored']
  =/  new=session:reins
    u.cur(log [[seq ev] log.u.cur], next-seq +(seq), status st)
  :_  %_  state
        mirrored  (~(put by mirrored) s new)
        stamps    (stamp-entry new seq)
        meta      (touch-meta s ev)
        skew      (~(put by skew) s +((skew-of s)))
      ==
  [%give %fact (sess-paths s) %reins-update !>(`update:reins`[s seq ev])]~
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
  ::  a loop-driven task whose remote start-session never landed (host down /
  ::  rejected) is bound to this now-failed sid. unbind it so the next tick
  ::  re-mints + re-starts rather than nudging a session that doesn't exist.
  ::  ONLY when the session never got past %starting: a transient failure of an
  ::  already-running session must keep its binding, or the next tick mints a
  ::  duplicate session and two agents drive the one task. fact the unbound task
  ::  so /tasks subscribers drop the stale sid too (not just our local copy).
  ::
  ::  %starting-at-failure does NOT prove the start never landed: the 30s
  ::  timeout is local (ames can deliver the poke later), and a kick can race
  ::  the first status fact. so alongside the unbind, send a best-effort
  ::  %end-session reap to the assignee device — if the start lands late the
  ::  orphan is killed; if it never landed the reap nacks %no-such-session and
  ::  the [%reap ~] arm swallows it. (mirrored sids only exist for REMOTE
  ::  hosts, so the reap never routes into our own handle-command.)
  =/  unbind=?  ?=(%starting status.u.cur)
  =/  task-cards=(list card)
    ?.  unbind  ~
    %-  zing
    %+  turn
      (skim ~(val by tasks) |=(t=task:reins =(`s session.t)))
    |=  t=task:reins
    ^-  (list card)
    :~  (emit-task [%snapshot t(session ~)])
        :*  %pass  /reap  %agent  [device.assignee.t %reins]
            %poke  %reins-command  !>(`command:reins`[%end-session s])
        ==
    ==
  =.  tasks
    ?.  unbind  tasks
    %-  ~(urn by tasks)
    |=  [* t=task:reins]
    ?:(=(`s session.t) t(session ~) t)
  :_  %_  state
        mirrored  (~(put by mirrored) s new)
        stamps    (stamp-entry new seq)
        meta      (touch-meta s [%status %unreachable why])
        skew      (~(put by skew) s +((skew-of s)))
      ==
  :-  [%give %fact (sess-paths s) %reins-update !>(upd)]
  task-cards
::  +check-task-done: completion contract: the agent's text carrying its
::  task's own token (+said-done) from a session bound to an %open task
::  flips that task %done via the existing (tested) mutation path:
::  teardown + unbind + snapshot.
::
::    host-only: the assignee device sees the same output for sessions it
::    hosts, and may mirror the task list, but mutations belong to the host
::    (which observes remote assignees' output through its session mirror).
::    ponytail: an agent that ECHOES the token completes the task early;
::    prompt wording guards it, an MCP tool is the upgrade path.
::
++  check-task-done
  |=  [s=sid:reins e=event:reins]
  ^-  (quip card _state)
  =/  th  task-host                          ::  local copy: don't pin state
  ?.  ?&(?=(^ th) =(our.bowl u.th))  `state
  ?.  ?=(%output -.e)  `state
  ::  this runs on every output: the cheap checks first, so most outputs
  ::  (from no task's session, or without the token) never parse JSON
  =/  hit=(unit task:reins)
    =/  all  ~(val by tasks)
    |-  ^-  (unit task:reins)
    ?~  all  ~
    ?:  ?&(?=(%open status.i.all) =(`s session.i.all))  `i.all
    $(all t.all)
  ?~  hit  `state
  ::  its own token in the agent's own words (a user turn, the loop's own
  ::  prompt, quotes it; a tool result may hold anything)
  =/  ses  (session-of s)
  ?.  (said-done:lib content.e id.u.hit ?~(ses ~ log.u.ses))  `state
  ::  finishing it records the result (+handle-task-do)
  (handle-task-do our.bowl [%set-status id.u.hit %done])
::  +result-on-event: on the task host, a session bound to a task that
::  ends leaves the task its result. finishing a task (a done token or by
::  hand) records it and unbinds the task first, so the kill that ends
::  its session leaves none.
::
++  result-on-event
  |=  [s=sid:reins e=event:reins]
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)  `state
  ?.  ?=([%status ?(%done %failed %killed) *] e)  `state
  =/  hit  (skim ~(val by tasks) |=(t=task:reins =(`s session.t)))
  ?~  hit  `state
  (put-result id.i.hit s status.e)
::  +put-result: keep a task's result, with its session's last agent
::  text, and tell /tasks
::
++  put-result
  |=  [id=task-id:reins s=sid:reins st=?(%done %failed %killed %cancelled)]
  ^-  (quip card _state)
  =/  ses  (session-of s)
  =/  r=task-result:reins
    [s st ?~(ses '' (fall (last-text:lib log.u.ses) '')) now.bowl]
  :_  state(results (~(put by results) id r))
  [%give %fact ~[/tasks] %json !>((en-result-fact:lib id r))]~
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
    ::  host only: the authoritative list and its loop live here, so a non-host
    ::  must not accrue stray tasks
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    ::  a task's item and nudges are prompts: never commands for a shell,
    ::  nor for a helper (an update, a handoff, settings)
    ?:  =(%shell agent.assignee.act)  ~|('reins: a task may not use the shell' !!)
    ?.  (task-agent:lib agent.assignee.act)  ~|('reins: a task may not use that agent' !!)
    ?.  (task-ok from device.assignee.act)  ~|('reins: not your device to task' !!)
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
    =/  mt=task-meta:reins  (default-task-meta:lib new)
    =.  tasks      (~(put by tasks) id new)
    =.  task-meta  (~(put by task-meta) id mt)
    :_  state
    ~[(emit-task [%snapshot new]) (emit-meta id mt)]
  ::
      %add-card
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    ?:  =(%shell agent.assignee.act)  ~|('reins: a task may not use the shell' !!)
    ?.  (task-agent:lib agent.assignee.act)  ~|('reins: a task may not use that agent' !!)
    ?.  (task-ok from device.assignee.act)  ~|('reins: not your device to task' !!)
    =/  rop=@t  (trim-ws:lib opts.act)
    =/  op=@t   ?:(=('' rop) '{}' rop)
    ?.  ?&  (gth (met 3 item.act) 0)
            (lte (met 3 item.act) 32.768)
            (lte (met 3 op) 4.096)
            ?=([~ %o *] (de:json:html op))
        ==
      ~|('reins: invalid card fields' !!)
    =/  id=task-id:reins
      (sham [eny.bowl now.bowl %card project.act title.act item.act ~(wyt by tasks)])
    =/  tst=task-status:reins  ?:(ready.act %open %parked)
    =/  new=task:reins
      :*  id
          project.act
          item.act
          assignee.act
          cwd.act
          tst
          now.bowl
          from
          ~
          ~
      ==
    =/  mt=task-meta:reins
      :*  %manual
          ~
          ''
          (cut-chars:lib title.act 200)
          100
          0
          !ready.act
          ready.act
          %.n
          ~
          ~
          %.n
          %.n
          %.n
          %.n
          op
          ?:(ready.act `now.bowl ~)
          ''
          %.y
          ''
          %.n
      ==
    =.  tasks      (~(put by tasks) id new)
    =.  task-meta  (~(put by task-meta) id mt)
    :_  state
    ~[(emit-task [%snapshot new]) (emit-meta id mt)]
  ::
      %edit
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    =/  cur  (~(get by tasks) id.act)
    ?~  cur  ~|('reins: no such task' !!)
    ?:  =(%shell agent.assignee.act)  ~|('reins: a task may not use the shell' !!)
    ?.  (task-agent:lib agent.assignee.act)  ~|('reins: a task may not use that agent' !!)
    ?.  (task-ok from device.assignee.u.cur)  ~|('reins: not your device to task' !!)
    ?.  (task-ok from device.assignee.act)  ~|('reins: not your device to task' !!)
    =/  rop=@t  (trim-ws:lib opts.act)
    =/  op=@t   ?:(=('' rop) '{}' rop)
    ?.  ?&  (gth (met 3 item.act) 0)
            (lte (met 3 item.act) 32.768)
            (lte (met 3 op) 4.096)
            ?=([~ %o *] (de:json:html op))
        ==
      ~|('reins: invalid card fields' !!)
    =/  mt=task-meta:reins  (meta-of id.act u.cur)
    ?:  &(started.mt !=(op opts.mt))
      ~|('reins: cannot edit opts on a started task' !!)
    ::  once started, frozen-spec and execution item remain immutable;
    ::  editing never implicitly alters ready/draft/status
    =/  new=task:reins
      %=  u.cur
        project   project.act
        item      ?:(started.mt item.u.cur item.act)
        assignee  assignee.act
        cwd       cwd.act
      ==
    =/  nmt=task-meta:reins
      mt(title (cut-chars:lib title.act 200), opts op)
    =.  tasks      (~(put by tasks) id.act new)
    =.  task-meta  (~(put by task-meta) id.act nmt)
    :_  state
    ~[(emit-task [%snapshot new]) (emit-meta id.act nmt)]
  ::
      %set-ready
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    =/  cur  (~(get by tasks) id.act)
    ?~  cur  ~|('reins: no such task' !!)
    ?.  (task-ok from device.assignee.u.cur)  ~|('reins: not your device to task' !!)
    =/  mt=task-meta:reins  (meta-of id.act u.cur)
    =/  new=task:reins
      ?:  started.mt  u.cur
      ?:  ready.act
        ?:(?=(%parked status.u.cur) u.cur(status %open) u.cur)
      ?:(?=(%open status.u.cur) u.cur(status %parked) u.cur)
    =/  nmt=task-meta:reins
      ?:  started.mt  mt
      =/  nnote=@t
        ?:  &(ready.act =(note.mt 'copied row: confirm and set Ready again'))  ''
        note.mt
      %=  mt
        ready         ready.act
        draft         !ready.act
        queued-at     ?:(ready.act ?~(queued-at.mt `now.bowl queued-at.mt) ~)
        owner-parked  ?:(ready.act %.n ?:(?=(^ sheet.mt) %.y owner-parked.mt))
        note          nnote
      ==
    =.  tasks      (~(put by tasks) id.act new)
    =.  task-meta  (~(put by task-meta) id.act nmt)
    =^  dc  state
      ?~  sheet.nmt  `state
      (mark-sheet-dirty u.sheet.nmt)
    =^  ac  state
      ?.  &(?=(^ sheet.nmt) ready.act !started.nmt)  `state
      (advance-sheet u.sheet.nmt)
    [:(weld ~[(emit-task [%snapshot new]) (emit-meta id.act nmt)] dc ac) state]
  ::
      %set-priority
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    =/  cur  (~(get by tasks) id.act)
    ?~  cur  ~|('reins: no such task' !!)
    ?.  (task-ok from device.assignee.u.cur)  ~|('reins: not your device to task' !!)
    ?.  &((gth priority.act 0) (lte priority.act 9.999))
      ~|('reins: priority must be 1..9999' !!)
    =/  mt=task-meta:reins  (meta-of id.act u.cur)
    =/  nmt=task-meta:reins  mt(priority priority.act)
    =.  task-meta  (~(put by task-meta) id.act nmt)
    [[(emit-meta id.act nmt)]~ state]
  ::
      %set-status
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    =/  cur  (~(get by tasks) id.act)
    ?~  cur  ~|('reins: no such task' !!)    ::  unknown id → nack
    ?.  (task-ok from device.assignee.u.cur)  ~|('reins: not your device to task' !!)
    ::  finishing a task with a live session tears it down AND unbinds it, so a
    ::  re-opened task re-mints a fresh session next tick (not a dead sid) and a
    ::  later %delete won't re-issue end-session for an already-ended session.
    =/  done=?  ?=(?(%done %cancelled) status.act)
    =/  new=task:reins
      ?:  &(done ?=(^ session.u.cur))  u.cur(status status.act, session ~)
      u.cur(status status.act)
    =.  tasks  (~(put by tasks) id.act new)
    =/  mt=task-meta:reins  (meta-of id.act u.cur)
    =/  nmt=task-meta:reins
      ?:  ?=(%open status.act)
        ::  M4: explicit reopen ALWAYS sets ready=%.y and draft=%.n;
        ::  started governs only frozen-spec immutability
        =/  nnote=@t
          ?:  =(note.mt 'copied row: confirm and set Ready again')  ''
          note.mt
        %=  mt
          ready         %.y
          draft         %.n
          owner-parked  %.n
          queued-at     ?~(queued-at.mt `now.bowl queued-at.mt)
          note          nnote
        ==
      ?:  &(!started.mt ?=(%parked status.act))
        %=  mt
          ready         %.n
          draft         %.y
          queued-at     ~
          owner-parked  ?:(?=(^ sheet.mt) %.y owner-parked.mt)
        ==
      mt
    =.  task-meta  (~(put by task-meta) id.act nmt)
    ::  the session it ends is its result, not the run before it
    =^  rc  state
      ?.  ?&(?=(?(%done %cancelled) status.act) ?=(^ session.u.cur))  `state
      (put-result id.act u.session.u.cur status.act)
    =^  ec  state
      ?:  ?&(done ?=(^ session.u.cur))
        (end-task-session device.assignee.u.cur u.session.u.cur)
      ::  parking it stops what its session is doing; the session stays,
      ::  bound, for when the task is open again
      ?:  ?&(?=(%parked status.act) ?=(^ session.u.cur))
        (park-task-session u.cur u.session.u.cur)
      `state
    =^  dc  state
      ?~  sheet.nmt  `state
      (mark-sheet-dirty u.sheet.nmt)
    ::  slot handoff: moving a sheet card to Done/Cancelled/Parked (or Open)
    ::  immediately advances the workstream scheduler
    =^  ac  state
      ?~  sheet.nmt  `state
      (advance-sheet u.sheet.nmt)
    [:(weld rc ec ~[(emit-task [%snapshot new]) (emit-meta id.act nmt)] dc ac) state]
  ::
      %move
    ::  a task moving here on a host change: only to a host, never a shell
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    ?:  =(%shell agent.assignee.task.act)  ~|('reins: a task may not use the shell' !!)
    ?.  (task-agent:lib agent.assignee.task.act)  ~|('reins: a task may not use that agent' !!)
    ?.  (task-ok from device.assignee.task.act)  ~|('reins: not your device to task' !!)
    ::  a repeat replaces it
    =/  t=task:reins  task.act(session ~)             ::  our loop starts it afresh
    =/  mt=task-meta:reins  (meta-of id.t t)
    =.  tasks      (~(put by tasks) id.t t)
    =.  task-meta  (~(put by task-meta) id.t mt)
    :_  state
    ~[(emit-task [%snapshot t]) (emit-meta id.t mt)]
  ::
      %prompt-now
    ::  host only: the loop and its sessions live here
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    =/  cur  (~(get by tasks) id.act)
    ?~  cur  ~|('reins: no such task' !!)
    ?.  ?=(%open status.u.cur)  ~|('reins: task is not open' !!)
    ?:  =(%shell agent.assignee.u.cur)  ~|('reins: a task may not use the shell' !!)
    ?.  (task-ok from device.assignee.u.cur)  ~|('reins: not your device to task' !!)
    =/  mt=task-meta:reins  (meta-of id.act u.cur)
    ::  explicit human readiness gate: never start a draft/unready card
    ?:  |(!ready.mt draft.mt)
      ~|('reins: draft task is not ready' !!)
    ::  for an unstarted or reopened unbound sheet card, route through workstream concurrency
    ?:  &(?=(^ sheet.mt) |(!started.mt ?=(~ session.u.cur)))
      ?.  id-confirmed.mt
        ~|('reins: waiting for sheet ID confirmation' !!)
      (advance-sheet u.sheet.mt)
    ::  a double tap (or two clients) must not prompt twice: 30 s apart at least
    ?:  ?&  ?=(^ last-prompted.u.cur)
            (gte now.bowl u.last-prompted.u.cur)
            (lth (sub now.bowl u.last-prompted.u.cur) ~s30)
        ==
      ~|('reins: just prompted' !!)
    ::  no session to nudge, and none may start on its machine (unless cwd is
    ::  empty and prompt-task will resolve host+cwd via fleet dispatch)
    =/  has-cwd=?  !=('' (trim-ws:lib cwd.u.cur))
    ?:  ?&(has-cwd ?=(~ (task-bound u.cur)) !?=(%active (state-of device.assignee.u.cur)))
      ~|('reins: the machine is paused; resume it or reassign the task' !!)
    ?:  ?&(has-cwd ?=(~ (task-bound u.cur)) !(task-host-reaches device.assignee.u.cur))
      ~|('reins: the machine is not a device here; add it or reassign the task' !!)
    (prompt-task u.cur)
  ::
      %delete
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    =/  cur  (~(get by tasks) id.act)
    ?~  cur  ~|('reins: no such task' !!)
    ?.  (task-ok from device.assignee.u.cur)  ~|('reins: not your device to task' !!)
    =/  mt=task-meta:reins  (meta-of id.act u.cur)
    ::  M5: deleting a sheet-backed card on a live (non-archived) sheet cancels
    ::  and hides it, recording its short-id in deleted-ids so future syncs
    ::  absorb the row instead of re-minting and re-running it
    =/  live-sh=(unit sheet:reins)
      ?.  ?=(%sheet source.mt)  ~
      ?~  sheet.mt  ~
      =/  sh  (~(get by sheets) u.sheet.mt)
      ?:  &(?=(^ sh) !?=(%archived status.u.sh))  sh
      ~
    ?^  live-sh
      =/  nt=task:reins  u.cur(status %cancelled, session ~)
      =/  nmt=task-meta:reins  mt(hidden %.y, ready %.n, queued-at ~)
      =.  tasks      (~(put by tasks) id.act nt)
      =.  task-meta  (~(put by task-meta) id.act nmt)
      =?  sheets  !=('' short-id.mt)
        (~(put by sheets) id.u.live-sh u.live-sh(deleted-ids (~(put in deleted-ids.u.live-sh) short-id.mt)))
      =^  ec  state
        ?~  session.u.cur  `state
        (end-task-session device.assignee.u.cur u.session.u.cur)
      =^  dc  state  (mark-sheet-dirty id.u.live-sh)
      =^  ac  state  (advance-sheet id.u.live-sh)
      [:(weld ec ~[(emit-task [%snapshot nt]) (emit-meta id.act nmt)] dc ac) state]
    =.  tasks      (~(del by tasks) id.act)
    =.  task-meta  (~(del by task-meta) id.act)
    =.  results    (~(del by results) id.act)
    ::  deleting a task with a live session → tear the session down
    =^  ec  state
      ?~  session.u.cur  `state
      (end-task-session device.assignee.u.cur u.session.u.cur)
    =^  ac  state
      ?~  sheet.mt  `state
      (advance-sheet u.sheet.mt)
    [:(weld ec [(emit-task [%removed id.act])]~ ac) state]
  ==
::  +task-status: a task as the tasks scry shows it: with its next run
::  (open tasks, while our tick is armed), its bound session's state, and
::  additive unified Kanban metadata (protocol 23)
::
++  task-status
  |=  t=task:reins
  ^-  json
  =/  [tk=(unit @dr) nx=(unit @da)]  schedule
  =/  next=(unit @da)
    ?.  &(?=(%open status.t) ?=(^ tk))  ~
    (next-run:lib last-prompted.t u.tk nx)
  =/  ses  ?~(session.t ~ (session-of u.session.t))
  =/  info=(unit [@t @t @da])
    ?~  ses  ~
    =/  mt  (~(get by meta) sid.u.ses)
    :-  ~
    :+  `@t`status.u.ses
      ?~(mt '' title.u.mt)
    ?~(mt created.u.ses (max created.u.ses active.u.mt))
  ::  held: open, on our list, with no session to nudge, and its machine
  ::  is paused or draining, so our loop starts it none (+prompt-task)
  =/  held=(unit device-state:reins)
    ?.  &(?=(%open status.t) =(task-host `our.bowl))  ~
    ?^  (task-bound t)  ~
    =/  st  (state-of device.assignee.t)
    ?:(?=(%active st) ~ `st)
  =/  tm=task-meta:reins  (meta-of id.t t)
  %:  with-task-meta:lib
    (en-task-status:lib t next info (~(get by results) id.t) held)
    tm
    (sheet-name-of sheet.tm)
  ==
::  +route-task-do: controller role — apply locally if host, else forward
::
++  route-task-do
  |=  act=task-do:reins
  ^-  (quip card _state)
  ?~  task-host  ~|('reins: no task-host set' !!)
  ?<  ?&(?=(%add -.act) !(task-agent:lib agent.assignee.act))
  ?<  ?&(?=(%add-card -.act) !(task-agent:lib agent.assignee.act))
  ?<  ?&(?=(%edit -.act) !(task-agent:lib agent.assignee.act))
  ?:  =(u.task-host our.bowl)
    (handle-task-do our.bowl act)           ::  we own the list
  ::  a new host that has not agreed yet would take it as a non-host and
  ::  then drop it on becoming host: hold it until it agrees (+designated)
  ?:  ?&(?=(^ waiting) =(host.u.waiting u.task-host))
    `state(waiting `[u.task-host (snoc dos.u.waiting act)])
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
  =?  results    ?=(%removed -.upd)  (~(del by results) id.upd)
  =?  task-meta  ?=(%removed -.upd)  (~(del by task-meta) id.upd)
  :_  state(tasks new-tasks)
  [(emit-task upd)]~                         ::  re-fact to local /tasks watchers
::  +arm-tick: (re)arm the single periodic /tick behn timer.
::
::    cancels the prior /tick wait (tracked deadline) then, if we own the
::    task list and a tick is set, schedules the next wake. exactly one
::    live timer: every arming path (admin, on-load, wake) funnels here.
::
++  arm-tick
  ^-  (quip card _state)
  =/  rest=(list card)
    ?~  tick-timer  ~                         ::  nothing outstanding
    [%pass /tick %arvo %b %rest u.tick-timer]~
  ?.  ?&(?=(^ task-host) =(our.bowl u.task-host) ?=(^ tick))
    [(snoc rest (give-tick ~ ~)) state(tick-timer ~)]   ::  disarmed: cancel only
  ::  floor the interval: a ~s0 tick arms at `now`, which behn fires at once,
  ::  re-arming at `now` again every event — a wake storm. any positive wait
  ::  avoids it; ~s1 is the smallest that does and leaves real intervals be.
  =/  deadline=@da  (add now.bowl (max u.tick ~s1))
  =/  wait=card  [%pass /tick %arvo %b %wait deadline]
  [(weld rest ~[wait (give-tick tick `deadline)]) state(tick-timer `deadline)]
::  +send-designate: poke a ship we make (or unmake) task host, on one
::  wire per ship so the pokes arrive in order; the tag (be, down, tick)
::  waits in outbox for its answer
::
++  send-designate
  |=  [who=ship tag=@ta d=designate:reins]
  ^-  (quip card _state)
  :_  state(outbox (~(put by outbox) who (snoc (~(gut by outbox) who ~) tag)))
  :~  :*  %pass  [%designate (scot %p who) ~]  %agent  [who %reins]
          %poke  %reins-designate  !>(d)
  ==  ==
::  +add-note: a task-host problem for the app, newest first, last 10
::
++  add-note
  |=  [id=(unit task-id:reins) note=@t]
  ^+  task-notes
  (scag 10 `_task-notes`[[now.bowl id note] task-notes])
::  +nack-text: a nack's first line
::
++  nack-text
  |=  t=(unit tang)
  ^-  tape
  ?~  t  ""
  ?~  u.t  "refused"
  ~(ram re i.u.t)
::  +stuck: our tasks that failed to move: they stay in our list
::
++  stuck
  ^-  (map task-id:reins task:reins)
  %-  ~(gas by *(map task-id:reins task:reins))
  %+  murn  ~(tap by moves)
  |=  [id=task-id:reins mv=task-move:reins]
  ?.  ?&(?=(~ from.mv) ?=(^ why.mv))  ~
  `[id task.mv]
::  +move-card: send a task to its new host
::
++  move-card
  |=  [who=ship t=task:reins]
  ^-  card
  :*  %pass  [%move (scot %uv id.t) (scot %p who) ~]  %agent  [who %reins]
      %poke  %reins-task  !>(`task-do:reins`[%move t])
  ==
::  +drop-card: drop a task that moved from the host it left
::
++  drop-card
  |=  [who=ship id=task-id:reins]
  ^-  card
  :*  %pass  [%move-drop (scot %uv id) ~]  %agent  [who %reins]
      %poke  %reins-task  !>(`task-do:reins`[%delete id])
  ==
::  +move-tasks: on a host change the tasks move. a list we hold as host
::  (or with no host) goes to a new remote once it agrees to host
::  (+designated), each task kept in moves until the new host takes it
::  (+moved). a remote's list, which we only mirror, is never promoted to
::  ours as it stands (it would drive another ship's assignees unasked):
::  it moves, each task added on the new host and then dropped from the
::  old. every task still on its way (or stuck) goes to the new host too,
::  and comes to us when we host again. our clients see each change.
::
++  move-tasks
  |=  [old=(unit ship) new=(unit ship)]
  ^-  (quip card _state)
  =/  rem=?  ?~(old | !=(u.old our.bowl))
  =/  from=(unit ship)  ?:(rem old ~)
  =/  held=(list task:reins)  ~(val by tasks)
  =/  all=(list [id=task-id:reins mv=task-move:reins])  ~(tap by moves)
  =/  gone=(list card)
    (turn held |=(t=task:reins (emit-task [%removed id.t])))
  ?~  new
    ::  no host: a mirror goes, our own list stays
    ?.  rem  `state
    [gone state(tasks ~)]
  ?.  =(u.new our.bowl)
    ::  to a remote: every non-hidden held task, and every one still on its way
    ::  (M7: never move hidden archived/deleted sheet cards to a new task host)
    =/  more=(list [task-id:reins task-move:reins])
      %+  murn  held
      |=  t=task:reins
      ?:  hidden:(meta-of id.t t)  ~
      `[id.t [u.new from t(session ~) ~]]
    =/  retry=(list [task-id:reins task-move:reins])
      %+  turn  all
      |=  [id=task-id:reins mv=task-move:reins]
      [id mv(to u.new, why ~)]
    :-  gone
    state(tasks ~, moves (~(gas by *(map task-id:reins task-move:reins)) (weld more retry)))
  ::  to us: a remote's tasks become ours and are dropped there, and so
  ::  is every task on its way, from wherever it still is
  =/  took=(list task:reins)
    ?.  rem  held
    (turn held |=(t=task:reins t(session ~)))
  =/  back=(list task:reins)  (turn all |=([* mv=task-move:reins] task.mv(session ~)))
  =/  kept=(map task-id:reins task:reins)
    %-  ~(gas by *(map task-id:reins task:reins))
    (turn (weld took back) |=(t=task:reins [id.t t]))
  =/  olds=(list [ship task-id:reins])
    %+  weld
      ?~(from ~ (turn held |=(t=task:reins [u.from id.t])))
    (murn all |=([id=task-id:reins mv=task-move:reins] ?~(from.mv ~ `[u.from.mv id])))
  =/  drops=(list card)
    (turn ~(tap in (~(gas in *(set [ship task-id:reins])) olds)) |=([w=ship id=task-id:reins] (drop-card w id)))
  =/  shown=(list card)
    (turn ~(val by kept) |=(t=task:reins (emit-task [%snapshot t])))
  [(weld drops shown) state(tasks kept, moves ~)]
::  +designated: a ship's answer to being made (or unmade) task host, or
::  to our tick
::
++  designated
  |=  [who=ship tag=@ta nack=(unit tang)]
  ^-  (quip card _state)
  =/  ours=?  =(task-host `who)
  ?^  nack
    =/  what
      ?+  tag  "take our tick"
        %be    "be the task host"
        %down  "stand down as task host"
      ==
    =/  why  (crip "{(scow %p who)} refused to {what} (an older desk?): {(nack-text nack)}")
    %-  (slog leaf+"reins: {(trip why)}" ~)
    =.  task-notes  (add-note ~ why)
    ?.  ?&(=(%be tag) ours)  `state
    ::  no host there: the tasks for it fail (ours stay in our list), and
    ::  changes held for it are not sent
    =/  lost=@ud  ?~(waiting 0 (lent dos.u.waiting))
    =?  task-notes  (gth lost 0)
      (add-note ~ (crip "{<lost>} task change(s) were not sent: {(scow %p who)} did not agree to host"))
    =.  waiting  ~
    =.  moves
      %-  ~(run by moves)
      |=  mv=task-move:reins
      ?.  &(=(to.mv who) ?=(~ why.mv))  mv
      mv(why `'the new host refused to host')
    =/  back  stuck
    :-  (turn ~(val by back) |=(t=task:reins (emit-task [%snapshot t])))
    state(tasks (~(uni by tasks) back))
  ?.  ?&(=(%be tag) ours)  `state
  ::  it hosts: its designation problems are over; send it the tasks
  ::  waiting for it and the changes held for it
  =.  task-notes  (skip task-notes |=([* id=(unit task-id:reins) *] ?=(~ id)))
  ::  (one it refused before, say while it stood down, goes again)
  =.  moves  (~(run by moves) |=(mv=task-move:reins ?.(=(to.mv who) mv mv(why ~))))
  =/  sends=(list card)
    %+  murn  ~(val by moves)
    |=  mv=task-move:reins
    ?.  =(to.mv who)  ~
    `(move-card who task.mv)
  =/  held=(list task-do:reins)
    ?.  ?&(?=(^ waiting) =(host.u.waiting who))  ~
    dos.u.waiting
  =.  waiting  ~
  :_  state
  %+  weld  sends
  %+  turn  held
  |=  act=task-do:reins
  ^-  card
  [%pass /task %agent [who %reins] %poke %reins-task !>(act)]
::  +moved: the new host took a task (drop it from the old) or did not.
::  an answer from a ship the task no longer goes to is stale
::
++  moved
  |=  [id=task-id:reins who=ship nack=(unit tang)]
  ^-  (quip card _state)
  =/  mv  (~(get by moves) id)
  ?~  mv  `state
  ?.  =(to.u.mv who)  `state
  ?^  nack
    =/  why  (crip "task '{(trip item.task.u.mv)}' was not moved to {(scow %p who)}: {(nack-text nack)}")
    %-  (slog leaf+"reins: {(trip why)}" ~)
    =.  moves  (~(put by moves) id u.mv(why `why))
    =.  task-notes  (add-note `id why)
    ::  a task of ours stays in our list
    ?^  from.u.mv  `state
    :_  state(tasks (~(put by tasks) id task.u.mv))
    [(emit-task [%snapshot task.u.mv])]~
  =.  moves  (~(del by moves) id)
  =.  task-notes  (skip task-notes |=([* i=(unit task-id:reins) *] =(i `id)))
  ::  it is on our host now: mirror it at once, so a switch before its
  ::  fact arrives still finds it
  ::  (only if the host has not told us of it since: its word is newer)
  =/  show=?  ?&(=(task-host `who) !(~(has by tasks) id))
  =?  tasks  show  (~(put by tasks) id task.u.mv)
  =/  told=(list card)  ?.(show ~ [(emit-task [%snapshot task.u.mv])]~)
  ?~  from.u.mv  [told state]
  [(snoc told (drop-card u.from.u.mv id)) state]
::  +handle-designate: a controller makes us task host (keeping whether we
::  were our own host already, so it can neither undo that nor change our
::  tick), stands us down (only its own designation; the list goes), or
::  sets our tick (only the ship that made us host)
::
++  handle-designate
  |=  [from=ship d=designate:reins]
  ^-  (quip card _state)
  ?-    -.d
      %be-host
    ::  a host drives sessions on other machines with our standing there:
    ::  only our owner may make us one (its designation then lets it stand
    ::  us down and set our tick, +task-ok)
    ?.  (is-owner from)  ~|('reins: only the owner may make us task host' !!)
    =/  own=?  ?&(=(task-host `our.bowl) ?=(~ designated-by))
    =^  c1  state  become-host
    =?  tick  ?&(?=(^ tick.d) !own)  tick.d
    =.  designated-by  ?:(own ~ `from)
    =^  c2  state  arm-tick
    [(weld c1 c2) state]
  ::
      %stand-down
    ?.  =(designated-by `from)  `state
    =^  ac  state  archive-all-sheets
    =^  c1  state  drop-list
    =.  designated-by  ~
    =.  task-host  ~
    =^  c2  state  arm-tick
    [:(weld ac c1 c2) state]
  ::
      %set-tick
    ?.  =(task-host `our.bowl)  ~|('reins: not the task host' !!)
    ?.  =(designated-by `from)  ~|('reins: not designated by you' !!)
    =.  tick  interval.d
    arm-tick
  ==
::  +become-host: we host our own tasks. a list we only mirrored stays
::  with its host (dropped here); with no host before, the list is ours
::
++  become-host
  ^-  (quip card _state)
  =/  th  task-host
  ?:  =(th `our.bowl)  `state
  =/  leave=(list card)
    ?~  th  ~
    :~  [%pass [%tasks (scot %p u.th) ~] %agent [u.th %reins] %leave ~]
        [%pass [%task-tick (scot %p u.th) ~] %agent [u.th %reins] %leave ~]
    ==
  =.  task-host  `our.bowl
  ::  no host before: the list is ours, and stays
  ?~  th  [leave state]
  =^  gone  state  drop-list
  [(weld leave gone) state]
::  +drop-list: drop our task list: each task leaves our clients, and a
::  session bound to one that we can end is ended, so it does not run on
::  beside the one its next host starts
::
++  drop-list
  ^-  (quip card _state)
  =/  all=(list task:reins)  ~(val by tasks)
  =/  gone=(list card)  (turn all |=(t=task:reins (emit-task [%removed id.t])))
  =.  tasks  ~
  =.  task-meta  ~
  =.  results  ~
  =|  ends=(list card)
  |-
  ?~  all  [(weld gone ends) state]
  =/  s  session.i.all
  ?~  s  $(all t.all)
  =^  c  state  (end-task-session device.assignee.i.all u.s)
  $(all t.all, ends (weld ends c))
::  +end-task-session: end a task's session where we can: one we control,
::  on another device, or on ours while our harness is up and still hosts
::  it. one we cannot end is gone, or went with our harness, and ending it
::  would crash (%no-such-session, %harness-down) and fail the task change
::
++  end-task-session
  |=  [dev=ship s=sid:reins]
  ^-  (quip card _state)
  ?.  ?&  =(controller.s our.bowl)
          ?|  !=(dev our.bowl)
              ?&(=(%up harness) (~(has by hosted) s))
      ==  ==
    `state
  (handle-do [dev %end-session s])
::  +park-task-session: a parked task's session stops driving it: its
::  nudge still waiting in the queue is taken back (the one being sent
::  stays), and the turn it is in is interrupted. the session lives on.
::
++  park-task-session
  |=  [t=task:reins s=sid:reins]
  ^-  (quip card _state)
  =/  nd   (task-nudge:lib t)
  =/  fly  (in-flight s)
  =/  l    (~(gut by queues) s ~)
  =/  gone  (skim l |=(m=queued:reins &(=(text.m nd) !=(fly `id.m))))
  =/  rest  (skip l |=(m=queued:reins &(=(text.m nd) !=(fly `id.m))))
  =.  queues  ?~(rest (~(del by queues) s) (~(put by queues) s rest))
  ::  one that was held as lost no longer holds the queue (as +unlose)
  =/  d  (~(get by delivering) s)
  =/  held=?
    ?&  ?=(^ d)  lost.u.d
        (lien gone |=(m=queued:reins =(id.m id.queued.u.d)))
    ==
  =?  delivering  held  (~(del by delivering) s)
  =^  dc  state  ?.(held `state (try-deliver s))
  =/  qc=(list card)  ?:(=(l rest) dc [(queue-fact s) dc])
  ::  as +end-task-session: only a session we control, on a host that
  ::  can hear it; and only one that may be in a turn
  =/  ses  (session-of s)
  =/  dev=ship  device.assignee.t
  ?.  ?&  ?=(^ ses)
          ?=(?(%starting %running) status.u.ses)
          =(controller.s our.bowl)
          ?|  !=(dev our.bowl)
              ?&(=(%up harness) (~(has by hosted) s))
      ==  ==
    [qc state]
  =^  ic  state  (handle-do [dev %interrupt s])
  [(weld qc ic) state]
::  +give-tick: tell our controllers our schedule (/task-tick)
::
++  give-tick
  |=  [tk=(unit @dr) nx=(unit @da)]
  ^-  card
  [%give %fact ~[/task-tick] %json !>((en-tick:lib tk nx))]
::  +own-tick: our schedule as the host, or none
::
++  own-tick
  ^-  [(unit @dr) (unit @da)]
  ?.  =(task-host `our.bowl)  [~ ~]
  [tick tick-timer]
::  +schedule: the task host's schedule: ours when we are it, else what it
::  last told us (none from an older host)
::
++  schedule
  ^-  [(unit @dr) (unit @da)]
  ?~  task-host  [~ ~]
  ?:  =(u.task-host our.bowl)  [tick tick-timer]
  (~(gut by host-ticks) u.task-host [~ ~])
::  +watch-tick: (re)watch a remote task host's schedule; a reload starts
::  with none, and the host re-sends it on watch
::
++  watch-tick
  ^-  (list card)
  ?~  task-host  ~
  ?:  =(u.task-host our.bowl)  ~
  =/  w=wire  [%task-tick (scot %p u.task-host) ~]
  :~  [%pass w %agent [u.task-host %reins] %leave ~]
      [%pass w %agent [u.task-host %reins] %watch /task-tick]
  ==
::  +en-opts: session opts JSON for a model — {"model": <model>}
::
::  and the task it is for, {"task": <id>}, so a harness can tell
++  en-opts
  |=  [model=@t id=task-id:reins]
  ^-  @t
  %-  en:json:html
  [%o (malt ~[['model' [%s model]] ['task' [%s (scot %uv id)]]])]
::  +tick-wake: periodic loop body — prompt each due open task, then re-arm.
::
++  tick-wake
  ^-  (quip card _state)
  ::  local copies so the guard's ?= narrowing doesn't pin state's legs
  ::  (arm-tick reassigns state below, which needs the un-narrowed types).
  =/  th  task-host
  =/  tk  tick
  ?.  ?&(?=(^ th) =(our.bowl u.th) ?=(^ tk))
    arm-tick                                  ::  disarmed: cancel, don't loop
  =/  iv=@dr  u.tk
  =/  due=(list task:reins)
    %+  skim  ~(val by tasks)
    |=  t=task:reins
    =/  mt=task-meta:reins  (meta-of id.t t)
    ?&  ?=(%open status.t)
        ::  never bypass explicit human readiness
        ready.mt
        !draft.mt
        ::  sheet cards start ONLY through +advance-sheet (respecting
        ::  workstream concurrency); tick-wake only nudges already-started
        ::  sheet cards that still have a live bound session
        ?|  ?=(~ sheet.mt)
            &(started.mt ?=(^ (task-bound t)))
        ==
        ::  ponytail: skip a due task whose assignee is THIS ship while the
        ::  local harness is down — driving it hits ~| %harness-down !! in
        ::  handle-command, which rolls back the whole wake (state + re-arm)
        ::  and the consumed behn timer is gone, killing the loop forever.
        ::  leaving it out of `due` keeps it %open with last-prompted intact,
        ::  so it retries next tick; other due tasks still run; re-arm fires.
        ::  only covers the local-harness-down crash — broader per-task
        ::  failure isolation can come later if other crash sources appear.
        ?!  ?&(!=('' (trim-ws:lib cwd.t)) =(our.bowl device.assignee.t) ?=(%down harness))
        (task-agent:lib agent.assignee.t)      ::  never driven (+prompt-task)
        ?|  ?=(~ last-prompted.t)
            ::  guard the sub underflow: a future last-prompted (clock skew /
            ::  a stamp minted on another ship) is treated as not-yet-due, never
            ::  a crash that would consume the timer and kill the loop.
            ?&  (gte now.bowl u.last-prompted.t)
                (gte (sub now.bowl u.last-prompted.t) iv)
    ==  ==  ==
  =|  cards=(list card)
  |-
  ?~  due
    =^  sh  state  advance-all-sheets
    =^  rc  state  arm-tick                   ::  re-arm the recurring chain
    [:(weld cards sh rc) state]
  =^  caz  state  (prompt-task i.due)
  $(due t.due, cards (weld cards caz))
::  +task-bound: the session a task's next prompt nudges, or ~ when it
::  would start a new one
::
++  task-bound
  |=  t=task:reins
  ^-  (unit sid:reins)
  =/  host=ship  device.assignee.t
  ::  a bound session that has terminally died (harness restart marks hosted
  ::  sessions %failed; a remote host facts %failed/%killed) must not be nudged
  ::  forever — treat it as unbound so this wake mints a fresh session. no reap
  ::  needed: terminal status means the process is already gone. %unreachable
  ::  and %starting stay bound (transient: ames retries / start in flight).
  ?~  session.t  ~
  =/  ses  (session-of u.session.t)
  ?~  ses
    ::  gone from both maps. a local assignee's session lives in `hosted`, so
    ::  its absence means it is truly gone — re-mint it. sending to a sid the
    ::  host no longer has crashes %no-such-session, rolling back the whole
    ::  tick-wake and dropping the recurring timer (all scheduling dies). a
    ::  remote assignee we only mirror, so keep the binding and assume the
    ::  session is still in flight on its own host.
    ?:  =(host our.bowl)  ~
    session.t
  ?:  ?=(?(%done %failed %killed %orphaned) status.u.ses)  ~
  session.t
::  +task-host-reaches: may our task loop start a session on [host]? ours
::  or a device we watch. a host another ship designated serves that
::  controller's list, and the devices are the controller's to know, not
::  ours, so there any machine may be driven, as before machine states
::
++  task-host-reaches
  |=  host=ship
  ^-  ?
  |(?=(^ designated-by) (known-host host))
::  +prompt-task: drive the assignee for one due task (host role, in-core).
::
::    no bound session → mint a sid, start the session + send the item.
::    bound session → nudge the item again. records last-prompted, facts
::    a fresh snapshot. all session traffic routes through handle-do.
::
++  prompt-task
  |=  t=task:reins
  ^-  (quip card _state)
  ::  a shell task (from a desk before 0.2.11) is never driven
  ?:  =(%shell agent.assignee.t)
    ((slog leaf+"reins: task {<id.t>} uses the shell, skipped" ~) `state)
  ::  nor one for a helper (from a desk before the agent list)
  ?.  (task-agent:lib agent.assignee.t)
    ((slog leaf+"reins: task {<id.t>} uses agent {<agent.assignee.t>}, skipped" ~) `state)
  =/  bound=(unit sid:reins)  (task-bound t)
  ?~  bound
    =/  mt=task-meta:reins  (meta-of id.t t)
    ::  Minor 7: if a migrated/manual task has empty cwd, resolve [host cwd]
    ::  from fleet dispatch for project.t, or hold with a clear note
    =/  resolved=(each [=ship cwd=@t] @t)
      ?:  !=('' (trim-ws:lib cwd.t))
        [%& device.assignee.t cwd.t]
      =/  proj=@t  (trim-ws:lib project.t)
      ?:  =('' proj)
        [%| 'missing project or working directory; edit task to set cwd']
      =/  ranked=(list machine-rank:reins)
        (rank-machines:lib proj dispatchable-hosts)
      ?~  ranked
        [%| (cat 3 'no active machine has project ' proj)]
      [%& ship.i.ranked path.i.ranked]
    ?:  ?=(%| -.resolved)
      ?:  =(note.mt p.resolved)  `state
      =/  nmt=task-meta:reins  mt(note p.resolved)
      =.  task-meta  (~(put by task-meta) id.t nmt)
      [[(emit-meta id.t nmt)]~ state]
    =/  [host=ship cwd=@t]  p.resolved
    ::  a new session is never started on a machine that is paused or
    ::  draining: the task stays open and unprompted, and its card says
    ::  why (+task-status), until the machine is active or it is reassigned
    ?.  ?=(%active (state-of host))  `state
    ::  nor on one that is no device of ours (retired, say, and the task
    ::  re-opened): it stays open and unprompted until it is reassigned
    ?.  (task-host-reaches host)
      %-  (slog leaf+"reins: task {<id.t>} is for {(scow %p host)}, not a device here; skipped" ~)
      `state
    =/  s=sid:reins
      [our.bowl (sham [eny.bowl now.bowl id.t ~(wyt by hosted) ~(wyt by mirrored)])]
    =/  opts=@t
      =/  base=(unit json)  (de:json:html opts.mt)
      ?.  ?=([~ %o *] base)  (en-opts model.assignee.t id.t)
      =/  m=(map @t json)  p.u.base
      =.  m  (~(put by m) 'model' s+model.assignee.t)
      =.  m  (~(put by m) 'task' s+(scot %uv id.t))
      (en:json:html [%o m])
    ::  ponytail: both handle-do drives mint the same req-key (same eny/now/key.s),
    ::  so the second put overwrites the first in `pending`. intentional and harmless
    ::  because start-session and send-turn share host+sid+deadline; acks are
    ::  idempotent. salt the key with a nonce if independent timeout tracking is
    ::  ever needed.
    ::  +drive, not +handle-do: the host was checked just above
    =^  c1  state  (drive [host %start-session s agent.assignee.t cwd opts])
    ::  first prompt: freeze spec permanently on start + completion contract
    =/  nnote=@t
      ?:  =('' (trim-ws:lib cwd.t))  ''
      note.mt
    =/  nmt=task-meta:reins
      ?:  started.mt  mt(note nnote)
      mt(started %.y, frozen-spec `item.t, note nnote)
    =/  nt=task:reins
      %=  t
        assignee       [host agent.assignee.t model.assignee.t]
        cwd            cwd
        session        `s
        last-prompted  `now.bowl
      ==
    =/  first=@t
      ?:  =('' title.nmt)  (task-first-prompt:lib nt)
      (sheet-task-prompt:lib nt nmt)
    =^  c2  state  (handle-do [host %send-turn s first ~])
    =.  tasks      (~(put by tasks) id.t nt)
    =.  task-meta  (~(put by task-meta) id.t nmt)
    [:(weld c1 c2 ~[(emit-task [%snapshot nt]) (emit-meta id.t nmt)]) state]
  ::  bound live session: a short status-check nudge, not a cold re-issue of
  ::  the full item (which caused from-scratch re-work every tick)
  ::  a session we control and know takes it through its queue, so it
  ::  never runs beside another turn
  =^  c1  state
    ?:  ?&(=(controller.u.bound our.bowl) ?=(^ (session-of u.bound)))
      (nudge u.bound (task-nudge:lib t))
    (handle-do [device.assignee.t %send-turn u.bound (task-nudge:lib t) ~])
  =/  nt=task:reins  t(last-prompted `now.bowl)
  =.  tasks  (~(put by tasks) id.t nt)
  [(weld c1 [(emit-task [%snapshot nt])]~) state]
::  scheduled runs (protocol 13)
::
::  +handle-schedule: our own client adds, edits, removes, toggles or runs
::  a schedule; every change re-arms the one timer for the soonest
::
++  handle-schedule
  |=  sd=schedule-do:reins
  ^-  (quip card _state)
  =/  last-at
    |=  sc=schedule:reins
    ^-  (unit @da)
    ?~(last.sc ~ `at.u.last.sc)
  ?-    -.sd
      %add
    =/  id=@uv  (sham [eny.bowl now.bowl %schedule])
    ?.  (cadence-fits cadence.sd)  ~|('reins: no such mail connection' !!)
    =/  sc=schedule:reins
      :*  id  name.sd  &  target.sd  cadence.sd  tz.sd
          (sched-next:lib cadence.sd tz.sd ~ now.bowl)  ~
      ==
    =.  schedules  (~(put by schedules) id sc)
    ::  a new schedule asks for quiet runs (protocol 18)
    =/  bk=sched-book:reins  (book-in:lib books id)
    =.  books  (~(put by books) id bk(quiet &))
    =.  state  (event-set sc &)
    arm-sched
  ::
      %edit
    =/  old  (~(get by schedules) id.sd)
    ?~  old  ~|  %no-such-schedule  !!
    ?.  (cadence-fits cadence.sd)  ~|('reins: no such mail connection' !!)
    =/  sc=schedule:reins
      %=  u.old
        name     name.sd
        target   target.sd
        cadence  cadence.sd
        tz       tz.sd
        next     (sched-next:lib cadence.sd tz.sd (last-at u.old) now.bowl)
      ==
    =.  schedules  (~(put by schedules) id.sd sc)
    =.  state  (event-set sc !=(cadence.u.old cadence.sd))
    arm-sched
  ::
      %remove
    =.  schedules  (~(del by schedules) id.sd)
    =.  books  (~(del by books) id.sd)
    =.  hooks.cx  (~(del by hooks.cx) id.sd)
    =.  seen.cx  (~(del by seen.cx) id.sd)
    =.  hook-wait.cx  (~(del by hook-wait.cx) id.sd)
    arm-sched
  ::
      %rotate-hook
    =/  old  (~(get by schedules) id.sd)
    ?~  old  ~|  %no-such-schedule  !!
    ?.  ?=(%hook -.cadence.u.old)  ~|('reins: that schedule has no webhook' !!)
    `state(hooks.cx (~(put by hooks.cx) id.sd (mint-hook id.sd)))
  ::
      %quiet
    ?.  (~(has by schedules) id.sd)  ~|  %no-such-schedule  !!
    =/  bk=sched-book:reins  (book-in:lib books id.sd)
    =.  books  (~(put by books) id.sd bk(quiet quiet.sd))
    `state
  ::
      %toggle
    =/  old  (~(get by schedules) id.sd)
    ?~  old  ~|  %no-such-schedule  !!
    ::  turned back on, it waits for its next time from now: a long-off
    ::  schedule never fires at once for the time it missed
    =/  nx=@da
      ?.  enabled.sd  next.u.old
      (sched-next:lib cadence.u.old tz.u.old (last-at u.old) now.bowl)
    =.  schedules  (~(put by schedules) id.sd u.old(enabled enabled.sd, next nx))
    ::  an event while it was off is never run for: it starts from now
    =?  state  enabled.sd  (event-set u.old(enabled &) &)
    arm-sched
  ::
      %run-now
    =/  old  (~(get by schedules) id.sd)
    ?~  old  ~|  %no-such-schedule  !!
    =^  cards  state  (fire-sched u.old | '')
    =^  more  state  arm-sched
    [(weld cards more) state]
  ==
::  +sweep-age: a finished session idle this long is forgotten, its log
::  with it. Claude Code deletes a transcript after 30 days, so by then
::  the session could not be resumed anyway.
::
++  sweep-age  ~d30
::  +arm-sweep: the daily /sweep timer, at the next midnight UTC. the
::  deadline is fixed by the day, so resting it first leaves one timer
::  however many loads arm it
::
++  arm-sweep
  ^-  (list card)
  =/  at=@da  (add (sub now.bowl (mod now.bowl ~d1)) ~d1)
  :~  [%pass /sweep %arvo %b %rest at]
      [%pass /sweep %arvo %b %wait at]
  ==
::  +arm-sched: one behn timer, for the soonest enabled schedule; none when
::  there is none. rests the one before. never in the past: a ~s1 floor, as
::  +arm-tick, so an overdue one wakes at once without a wake storm
::
++  arm-sched
  ^-  (quip card _state)
  =/  rest=(list card)
    ?~  sched-timer  ~
    [%pass /schedule %arvo %b %rest u.sched-timer]~
  =/  soon=(unit @da)
    %+  roll  ~(val by schedules)
    |=  [sc=schedule:reins acc=(unit @da)]
    ?.  enabled.sc  acc
    ?:  (sched-event:lib cadence.sc)  acc
    ?~(acc `next.sc `(min u.acc next.sc))
  ?~  soon  [rest state(sched-timer ~)]
  =/  at=@da  (max u.soon (add now.bowl ~s1))
  [(snoc rest [%pass /schedule %arvo %b %wait at]) state(sched-timer `at)]
::  +sched-wake: fire every enabled schedule that is due, then re-arm
::
++  sched-wake
  ^-  (quip card _state)
  =/  due=(list schedule:reins)
    %+  skim  ~(val by schedules)
    |=(sc=schedule:reins &(enabled.sc !(sched-event:lib cadence.sc) (lte next.sc now.bowl)))
  =|  cards=(list card)
  |-
  ?~  due
    =^  more  state  arm-sched
    [(weld cards more) state]
  =^  fc  state  (fire-sched i.due & '')
  $(due t.due, cards (weld cards fc))
::  +fire-sched: start a fresh session for [sc] and send its prompt, as
::  +prompt-task starts a task's. [advance]: a due fire moves next on (a
::  missed fire is skipped, never queued); run-now leaves it. a fire that
::  can't start (our harness down, a crash starting it) is recorded on the
::  schedule and never takes the timer down with it. [why]: what set off
::  an event's run, after its prompt ('' for none)
::
++  fire-sched
  |=  [sc=schedule:reins advance=? why=@t]
  ^-  (quip card _state)
  =/  tg  target.sc
  =/  s=sid:reins  [our.bowl (sham [eny.bowl now.bowl id.sc last.sc])]
  =/  nx=@da
    ?.  advance  next.sc
    (sched-next:lib cadence.sc tz.sc `now.bowl now.bowl)
  =/  bk=sched-book:reins  (book-in:lib books id.sc)
  ::  a fire that does not start is a run of its own, at once
  =/  note
    |=  [st=_state oc=?(%failed %skipped) why=@t]
    ^-  _state
    =.  state  st(schedules (~(put by schedules.st) id.sc sc(next nx)))
    (put-run id.sc [now.bowl s oc why])
  ::  the last run still going: this one is skipped, never run beside it.
  ::  one whose session is gone or ended is over (+sched-on-event missed
  ::  its end) and frees the schedule
  =?  bk  ?&(?=(^ live.bk) !(running-sid sid.u.live.bk))  bk(live ~)
  =.  books  (~(put by books) id.sc bk)
  ?^  live.bk
    [~ (note state %skipped 'skipped: the last run is still going')]
  ?:  &(=(our.bowl host.tg) ?=(%down harness))
    [~ (note state %skipped 'skipped: the harness is down')]
  ::  nor does one start on a machine that is paused or draining
  ?.  ?=(%active (state-of host.tg))
    [~ (note state %skipped 'skipped: the machine is paused')]
  ::  nor on one that is no device of ours (retired or disallowed)
  ?.  (known-host host.tg)
    [~ (note state %skipped 'skipped: the machine is not a device here')]
  =/  r
    %-  mule
    |.
    ^-  (quip card _state)
    =^  c1  state  (handle-do [host.tg %start-session s agent.tg cwd.tg opts.tg])
    =/  pr=@t  (sched-prompt:lib (event-prompt:lib prompt.tg why) quiet.bk)
    =^  c2  state  (handle-do [host.tg %send-turn s pr ~])
    [(weld c1 c2) state]
  ?-  -.r
    %|  [~ (note state %failed 'failed to start')]
  ::
      %&
    =/  st=_state  +.p.r
    =.  schedules.st
      (~(put by schedules.st) id.sc sc(next nx, last `[now.bowl s 'started']))
    =.  books.st  (~(put by books.st) id.sc bk(live `[s now.bowl |]))
    [-.p.r st]
  ==
::  +running-sid: a session we host or mirror that has not ended
::
++  running-sid
  |=  s=sid:reins
  ^-  ?
  =/  ses  (session-of s)
  ?~  ses  |
  !(finished status.u.ses)
::  +put-run: keep a schedule's run, newest first, as its last fire too.
::  a failure adds one to its streak, a reported or quiet run ends it; a
::  skip leaves it. a run in flight that this one ends is over (never
::  by a skip, which only ever stands beside it). flags
::  and endings whose sessions are gone are dropped
::
++  put-run
  |=  [id=@uv r=sched-run:reins]
  ^-  _state
  =/  bk=sched-book:reins  (book-in:lib books id)
  =?  live.bk  ?&(?=(^ live.bk) =(sid.u.live.bk sid.r) !?=(%skipped outcome.r))  ~
  =.  runs.bk  (scag max-runs:lib `(list sched-run:reins)`[r runs.bk])
  =.  streak.bk
    ?-  outcome.r
      %failed    +(streak.bk)
      %skipped   streak.bk
      ?(%reported %quiet)  0
    ==
  =.  flags.bk  (sy (skim ~(tap in flags.bk) |=(f=sid:reins ?=(^ (session-of f)))))
  =.  ending.bk  (sy (skim ~(tap in ending.bk) |=(f=sid:reins ?=(^ (session-of f)))))
  =.  books  (~(put by books) id bk)
  =/  sc  (~(get by schedules) id)
  ?~  sc  state
  state(schedules (~(put by schedules) id u.sc(last `[at.r sid.r (run-result:lib r)])))
::  +sched-of: the schedule whose run in flight is session [s]
::
++  sched-of
  |=  s=sid:reins
  ^-  (unit [id=@uv bk=sched-book:reins])
  =/  l  ~(tap by books)
  |-
  ?~  l  ~
  ?:  ?&(?=(^ live.q.i.l) =(s sid.u.live.q.i.l))  `i.l
  $(l t.l)
::  +sched-on-event: a scheduled run's session moved. its run is over at
::  the first idle (or unknown) mark after its prompt began working, or
::  when the session ends. the run is recorded (+end-run). apart from a
::  run: a session's next turn beginning takes down its routine flag,
::  and a quiet run's session that ended is cleared, a moment later
::  (+on-arvo /sched-clear), outside this event
::
++  sched-on-event
  |=  [s=sid:reins e=event:reins]
  ^-  (quip card _state)
  ?.  =(controller.s our.bowl)  `state
  =/  mark=(unit ?(%working %idle %unknown))
    ?.  ?=(%output -.e)  ~
    ?:  =('{"turn":"working"}' content.e)  `%working
    ?:  =('{"turn":"idle"}' content.e)  `%idle
    ?:  =('{"turn":"unknown"}' content.e)  `%unknown
    ~
  =/  ended=?  ?&(?=(%status -.e) (finished status.e))
  ?:  &(?=(~ mark) !ended)  `state
  ::  a turn beginning in a session answers its routine flag
  =?  books  =(`%working mark)
    %-  ~(run by books)
    |=  bk=sched-book:reins
    ?.  (~(has in flags.bk) s)  bk
    bk(flags (~(del in flags.bk) s))
  ::  an ended session a quiet run left is cleared
  =/  clear=(list card)
    ?.  ended  ~
    ?.  (lien ~(val by books) |=(bk=sched-book:reins (~(has in ending.bk) s)))  ~
    =/  =wire  /sched-clear/(scot %p controller.s)/(scot %uv key.s)
    [%pass wire %arvo %b %wait (add now.bowl ~s1)]~
  =/  hit  (sched-of s)
  ?~  hit  [clear state]
  =/  lv  (need live.bk.u.hit)
  ?:  =(`%working mark)
    =.  books  (~(put by books) id.u.hit bk.u.hit(live `lv(worked &)))
    [clear state]
  ::  an idle before its prompt began is the session's start, not the end
  ?:  &(!ended !worked.lv)  [clear state]
  =/  failed=?  ?&(ended ?=([%status ?(%failed %killed) *] e))
  =^  ec  state  (end-run id.u.hit s failed)
  ::  an event that came while it ran runs now
  =^  pc  state  (fire-events ~[id.u.hit])
  [:(weld clear ec pc) state]
::  +end-run: record a scheduled run that is over, from its session's
::  last text: failed when its session failed; else quiet when the
::  schedule asks for quiet runs and the text is the marker, and then
::  its session is ended to be cleared; else reported. a report is
::  news, not a request: the app shows its session unread until it is
::  read. only a third failure in a row flags its session as needing
::  you (+routine-need)
::
++  end-run
  |=  [id=@uv s=sid:reins failed=?]
  ^-  (quip card _state)
  =/  bk=sched-book:reins  (book-in:lib books id)
  =/  ses  (session-of s)
  =/  tx=@t  ?~(ses '' (fall (last-text:lib log.u.ses) ''))
  =/  oc=run-outcome:reins
    ?:  failed  %failed
    ?:  &(quiet.bk (is-silent:lib tx))  %quiet
    %reported
  =.  state  (put-run id [now.bowl s oc tx])
  =.  bk  (book-in:lib books id)
  ?-    oc
      %skipped  `state
  ::
      %reported  `state
  ::
      %failed
    ?.  =(3 streak.bk)  `state
    `state(books (~(put by books) id bk(flags (~(put in flags.bk) s))))
  ::
      %quiet
    =.  books  (~(put by books) id bk(ending (~(put in ending.bk) s)))
    ?~  ses  `state
    =/  r
      %-  mule  |.
      (handle-do [host.u.ses %end-session s])
    ?:  ?=(%| -.r)  `state
    p.r
  ==
::  +routine-need: a scheduled run's session as needing you, until its
::  next turn begins: 'routine failing: <name>' at a third failure in a
::  row ('routine: <name>' for a flag an older desk left on a report)
::
++  routine-need
  |=  s=sid:reins
  ^-  (unit @t)
  =/  l  ~(tap by books)
  |-
  ?~  l  ~
  ?.  (~(has in flags.q.i.l) s)  $(l t.l)
  =/  sc  (~(get by schedules) p.i.l)
  =/  nm=@t  ?~(sc 'a schedule' name.u.sc)
  =/  rn=(list sched-run:reins)  (skim runs.q.i.l |=(r=sched-run:reins =(sid.r s)))
  ?:  ?=(~ rn)  `(cat 3 'routine: ' nm)
  ?:  ?=(%failed outcome.i.rn)  `(cat 3 'routine failing: ' nm)
  `(cat 3 'routine: ' nm)
::  +sched-clear: clear a quiet run's ended session, as a client would
::
++  sched-clear
  |=  s=sid:reins
  ^-  (quip card _state)
  =.  books
    %-  ~(run by books)
    |=  bk=sched-book:reins
    bk(ending (~(del in ending.bk) s))
  ?~  (session-of s)  `state
  =/  r  (mule |.((forget-do-as our.bowl s |)))
  ?:  ?=(%| -.r)
    ((slog 'reins: a quiet run\'s session could not be cleared' ~) `state)
  p.r
::  feature requests (protocol 14)
::
::  +handle-request: our own client writes, edits, starts and orders its
::  requests. a start queues it; its app's queue moves (+next-request)
::
++  handle-connection
  |=  d=connection-do:reins
  ^-  (quip card _state)
  ?:  ?=(%put -.d)
    =/  cur  (~(get by connections) id.d)
    ?:  &(?=(^ cur) |(!=(host.u.cur host.d) !=(kind.u.cur kind.d)))
      ~|('reins: a connection keeps its host and kind; remove it and add it again' !!)
    ?.  |(=(host.d our.bowl) (~(has by devices) host.d))
      ~|('reins: that is not one of our machines' !!)
    ::  new: read only by default, sends ask first, the allowlist empty
    =/  c=connection:reins
      ?^  cur  u.cur(name name.d, status %unknown, detail 'checking')
      =/  cf=(set conn-scope:reins)
        ?:(?=(%secret kind.d) ~ (sy `(list conn-scope:reins)`~[%send]))
      [id.d name.d kind.d host.d '' ~ cf ~ %unknown 'checking' *@da]
    =^  cards  c  (conn-cmd c [%connection-put id.d kind.d fields.d])
    [cards state(connections (~(put by connections) id.d c))]
  ::  id sits at a different axis in [%check id] than in [%grant id ..]
  =/  id=@uv
    ?-  -.d
      %grant    id.d
      %confirm  id.d
      %allow    id.d
      %rename   id.d
      %check    id.d
      %remove   id.d
    ==
  =/  cur  (~(get by connections) id)
  ?~  cur  ~|('reins: no such connection' !!)
  =/  c=connection:reins  u.cur
  =/  keep  |=(n=connection:reins state(connections (~(put by connections) id n)))
  ?-    -.d
      %grant
    ?.  (scopes-fit:lib kind.c scopes.d)
      ~|('reins: a secret takes only use, and a mail account never' !!)
    =/  g
      ?:  =(~ scopes.d)  (~(del by grants.c) project.d)
      (~(put by grants.c) project.d scopes.d)
    `(keep c(grants g))
  ::
    %confirm  `(keep c(confirm scopes.d))
    %allow    `(keep c(allow allow.d))
    %rename   `(keep c(name name.d))
  ::
      %check
    =^  cards  c  (conn-cmd c [%connection-check id])
    [cards (keep c(detail ?:(=(%failing status.c) detail.c 'checking')))]
  ::
      %remove
    ::  the metadata goes either way; the host deletes the secret (and a
    ::  Gmail one revokes it) when it can
    =.  log.cx  (~(del by log.cx) id)
    =.  marks.cx  (~(del by marks.cx) id)
    [-:(conn-cmd c [%connection-remove id]) state(connections (~(del by connections) id))]
  ==
::  connection events (protocol 20)
::
::  +take-conn-report: a connection's activity or new mail from its host
::  [who], for one we keep there
::
++  take-conn-report
  |=  [who=ship r=report:reins]
  ^-  (quip card _state)
  ?:  ?=(%conn-audit -.r)  `(take-conn-audit who +.r)
  ?:  ?=(%conn-mail -.r)  (take-conn-mail who +.r)
  `state
::  +take-conn-audit: one entry of its activity log, named for the run
::  or session it came from
::
++  take-conn-audit
  |=  [who=ship a=conn-audit:reins]
  ^-  _state
  =/  c  (~(get by connections) id.a)
  ?~  c  state
  ?.  =(host.u.c who)  state
  =/  hit  (sched-of sid.a)
  =/  nm=@t
    ?~  hit  (~(gut by labels) sid.a '')
    =/  sc  (~(get by schedules) id.u.hit)
    ?~(sc '' (cat 3 'schedule: ' name.u.sc))
  =/  e=conn-event:reins  [now.bowl sid.a nm tool.a outcome.a note.a]
  =/  l=(list conn-event:reins)  (~(gut by log.cx) id.a ~)
  state(log.cx (~(put by log.cx) id.a (scag max-log:lib `(list conn-event:reins)`[e l])))
::  +take-conn-mail: a watched inbox's new mark. a schedule waiting on
::  it that has seen none takes this one as its start; the rest run
::
++  take-conn-mail
  |=  [who=ship m=conn-mail:reins]
  ^-  (quip card _state)
  =/  c  (~(get by connections) id.m)
  ?~  c  `state
  ?.  =(host.u.c who)  `state
  ?.  (~(has in watched.cx) id.m)  `state
  =.  marks.cx  (~(put by marks.cx) id.m mark.m)
  =/  on=(list schedule:reins)
    %+  skim  ~(val by schedules)
    |=(sc=schedule:reins =([%mail id.m] cadence.sc))
  =.  seen.cx
    %+  roll  on
    |=  [sc=schedule:reins sn=_seen.cx]
    ?:  (~(has by sn) id.sc)  sn
    (~(put by sn) id.sc mark.m)
  (fire-events (turn on |=(sc=schedule:reins id.sc)))
::  +event-why: what an event schedule would run for now, if anything:
::  a webhook call held for it, or mail newer than it has seen
::
++  event-why
  |=  sc=schedule:reins
  ^-  (unit @t)
  ?.  enabled.sc  ~
  ?+    -.cadence.sc  ~
    %hook  (~(get by hook-wait.cx) id.sc)
  ::
      %mail
    =/  mk  (~(get by marks.cx) id.cadence.sc)
    =/  sn  (~(get by seen.cx) id.sc)
    ?:  |(?=(~ mk) ?=(~ sn))  ~
    ?:  =(u.mk u.sn)  ~
    =/  c  (~(get by connections) id.cadence.sc)
    `(mail-why:lib ?~(c 'a connection' name.u.c))
  ==
::  +fire-events: run each of these schedules an event waits for. one
::  whose last run still goes waits for its end (+sched-on-event)
::
++  fire-events
  |=  ids=(list @uv)
  ^-  (quip card _state)
  =|  cards=(list card)
  |-
  ?~  ids  [cards state]
  =/  sc  (~(get by schedules) i.ids)
  ?~  sc  $(ids t.ids)
  =/  why  (event-why u.sc)
  ?~  why  $(ids t.ids)
  =/  bk=sched-book:reins  (book-in:lib books id.u.sc)
  ?:  ?&(?=(^ live.bk) (running-sid sid.u.live.bk))  $(ids t.ids)
  =?  seen.cx  ?=(%mail -.cadence.u.sc)
    (~(put by seen.cx) id.u.sc (~(got by marks.cx) id.cadence.u.sc))
  =.  hook-wait.cx  (~(del by hook-wait.cx) id.u.sc)
  =^  fc  state  (fire-sched u.sc | u.why)
  $(ids t.ids, cards (weld cards fc))
::  +event-set: a schedule saved, or turned on: it runs for events from
::  now. [fresh]: its cadence is new, or it was off. a mail one starts
::  from the inbox's mark, a webhook one gets a token if it has none;
::  one that is neither keeps no event state
::
++  event-set
  |=  [sc=schedule:reins fresh=?]
  ^-  _state
  =?  hook-wait.cx  fresh  (~(del by hook-wait.cx) id.sc)
  =.  hooks.cx
    ?.  ?=(%hook -.cadence.sc)  (~(del by hooks.cx) id.sc)
    ?:  (~(has by hooks.cx) id.sc)  hooks.cx
    (~(put by hooks.cx) id.sc (mint-hook id.sc))
  ?.  ?=(%mail -.cadence.sc)  state(seen.cx (~(del by seen.cx) id.sc))
  ?.  fresh  state
  =/  mk  (~(get by marks.cx) id.cadence.sc)
  ?~  mk  state(seen.cx (~(del by seen.cx) id.sc))
  state(seen.cx (~(put by seen.cx) id.sc u.mk))
::  +cadence-fits: a mail cadence names a mail connection we keep
::
++  cadence-fits
  |=  c=cadence:reins
  ^-  ?
  ?.  ?=(%mail -.c)  &
  =/  cn  (~(get by connections) id.c)
  ?&(?=(^ cn) !?=(%secret kind.u.cn))
::  +mint-hook: a schedule's webhook token, unguessable
::
++  mint-hook
  |=  id=@uv
  ^-  @uv
  (sham [eny.bowl now.bowl id %hook (~(get by hooks.cx) id)])
::  +sync-watch: ask each host to watch the inboxes an enabled schedule
::  waits on, and to stop watching the rest. a gone inbox's mark goes
::
++  sync-watch
  ^-  (quip card _state)
  =/  want=(set @uv)
    %-  silt
    %+  murn  ~(val by schedules)
    |=  sc=schedule:reins
    ^-  (unit @uv)
    ?.  enabled.sc  ~
    ?.  ?=(%mail -.cadence.sc)  ~
    ?.  (cadence-fits cadence.sc)  ~
    `id.cadence.sc
  =/  ch=(list [@uv ?])
    %+  weld
      (turn ~(tap in (~(dif in want) watched.cx)) |=(i=@uv [i &]))
    (turn ~(tap in (~(dif in watched.cx) want)) |=(i=@uv [i |]))
  =.  marks.cx
    %-  ~(rep in (~(dif in watched.cx) want))
    |=([i=@uv m=_marks.cx] (~(del by m) i))
  =.  watched.cx  want
  :_  state
  %-  zing
  %+  turn  ch
  |=  [i=@uv on=?]
  =/  c  (~(get by connections) i)
  ?~(c ~ (watch-cmd u.c on))
::  +watch-cmd: a watch request to the connection's host: here, straight
::  to the harness when it is up (+rewatch-local sends it again when it
::  comes up); elsewhere, a poke
::
++  watch-cmd
  |=  [c=connection:reins on=?]
  ^-  (list card)
  =/  cmd=command:reins  [%connection-watch id.c on]
  ?.  =(host.c our.bowl)
    =/  =wire  /conn-watch/(scot %p host.c)/(scot %uv id.c)
    [%pass wire %agent [host.c %reins] %poke %reins-command !>(cmd)]~
  ?.  ?=(%up harness)  ~
  [(spit-req (en-harness-req:lib cmd)) ~]
::  +rewatch-local: the harness came up: each inbox we watch on it again
::
++  rewatch-local
  ^-  (list card)
  %-  zing
  %+  turn  ~(tap in watched.cx)
  |=  i=@uv
  =/  c  (~(get by connections) i)
  ?~  c  ~
  ?.  =(host.u.c our.bowl)  ~
  [(spit-req (en-harness-req:lib [%connection-watch i &])) ~]
::  +bind-hook: eyre sends us /apps/reins/hook/<token>
::
++  bind-hook
  ^-  card
  [%pass /eyre/hook %arvo %e %connect [~ /apps/reins/hook] dap.bowl]
::  +hook-max: the most a webhook's body may be
::
++  hook-max  65.536
::  +handle-hook: a POST to /apps/reins/hook/<token>: the schedule with
::  that token runs (or runs after its live run), its prompt carrying the
::  request as untrusted. 202 when taken; 404 for no such webhook or one
::  turned off; 405 for another method; 413 for a body over hook-max
::
++  handle-hook
  |=  [eid=@ta req=inbound-request:eyre]
  ^-  (quip card _state)
  =/  give
    |=  [code=@ud msg=@t]
    ^-  (list card)
    =/  pax=path  /http-response/[eid]
    =/  hd=response-header:http  [code ~[['content-type' 'text/plain']]]
    =/  dat=(unit octs)  `(as-octs:mimes:html msg)
    :~  [%give %fact ~[pax] %http-response-header !>(hd)]
        [%give %fact ~[pax] %http-response-data !>(dat)]
        [%give %kick ~[pax] ~]
    ==
  =/  u=tape  (trip url.request.req)
  =/  q  (find "?" u)
  =/  p=tape  ?~(q u (scag u.q u))
  =/  pre=tape  "/apps/reins/hook/"
  =/  tok=(unit @uv)
    ?.  =(pre (scag (lent pre) p))  ~
    (slaw %uv (crip (slag (lent pre) p)))
  =/  hit=(unit schedule:reins)
    ?~  tok  ~
    =/  l  ~(tap by hooks.cx)
    |-  ^-  (unit schedule:reins)
    ?~  l  ~
    ?.  =(u.tok q.i.l)  $(l t.l)
    =/  sc  (~(get by schedules) p.i.l)
    ?~  sc  ~
    ?.  &(enabled.u.sc ?=(%hook -.cadence.u.sc))  ~
    sc
  ?~  hit  [(give 404 'no such webhook') state]
  ?.  =(%'POST' method.request.req)  [(give 405 'POST only') state]
  =/  bod=octs  (fall body.request.req [0 ''])
  ?:  (gth p.bod hook-max)  [(give 413 'too large') state]
  =/  hd=(list [k=@t v=@t])
    %+  murn  header-list.request.req
    |=  [k=@t v=@t]
    =/  lk=@t  (crip (cass (trip k)))
    ?.  (~(has in hook-headers:lib) lk)  ~
    `[lk (cut-chars:lib v 300)]
  =.  hook-wait.cx
    (~(put by hook-wait.cx) id.u.hit (hook-why:lib hd (end [3 p.bod] q.bod)))
  =^  cards  state  (fire-events ~[id.u.hit])
  [(weld (give 202 'accepted') cards) state]
::  +conn-cmd: a connection request to the machine that holds it. here,
::  at once (a refusal marks it failing); elsewhere, a poke whose nack
::  does (+on-agent's /conn wire)
::
++  conn-cmd
  |=  [c=connection:reins cmd=command:reins]
  ^-  [(list card) connection:reins]
  ?.  =(host.c our.bowl)
    :_  c
    =/  =wire  /conn/(scot %p host.c)/(scot %uv id.c)
    [%pass wire %agent [host.c %reins] %poke %reins-command !>(cmd)]~
  =/  r  (mule |.((handle-command our.bowl cmd)))
  ?-  -.r
    %&  [-.p.r c]
    %|  [~ c(status %failing, detail (conn-refusal p.r), checked now.bowl)]
  ==
::  +conn-refusal: why a connection request was refused, from its trace
::
++  conn-refusal
  |=  tan=tang
  ^-  @t
  =/  txt=tape  (zing (turn tan |=(t=tank ~(ram re t))))
  ?^  (find "owner-only" txt)  'refused: only the machine\'s owner may hold a connection'
  ?^  (find "harness-down" txt)  'refused: the harness is down'
  'refused by the host'
::
++  handle-request
  |=  rd=request-do:reins
  ^-  (quip card _state)
  =/  got
    |=  id=@uv
    ^-  request:reins
    ~|  %no-such-request
    (~(got by requests) id)
  ?-    -.rd
      %add
    ::  unique even for two in one event's entropy: salted with what it is
    =/  id=@uv  (sham [eny.bowl now.bowl %request app.rd text.rd ~(wyt by requests)])
    =.  requests
      (~(put by requests) id [id app.rd text.rd %held now.bowl ~ ~ ~ ''])
    `state
  ::
      %edit
    =/  r  (got id.rd)
    ?.  ?=(?(%held %queued %stopped %done) status.r)  ~|  %request-running  !!
    =.  requests  (~(put by requests) id.rd r(app app.rd, text text.rd))
    ::  a queued one moved to another app may start there at once
    ?:  |(=(app.r app.rd) !?=(%queued status.r))  `state
    (next-request app.rd)
  ::
      %remove
    =/  r  (got id.rd)
    ?:  ?=(%running status.r)  ~|  %request-running  !!
    =.  requests  (~(del by requests) id.rd)
    `state
  ::
      %start
    =/  r  (got id.rd)
    ?.  ?=(?(%held %stopped %done) status.r)  ~|  %request-not-held  !!
    ?.  (known-host host.run.rd)
      ~|('reins: the machine is not a device here; add it first' !!)
    =.  requests
      (~(put by requests) id.rd r(status %queued, queued `now.bowl, run `run.rd, sid ~, note ''))
    (next-request app.r)
  ::
      %unqueue
    =/  r  (got id.rd)
    ?.  ?=(%queued status.r)  ~|  %request-not-queued  !!
    =.  requests  (~(put by requests) id.rd r(status %held, queued ~))
    `state
  ::
      %move
    ::  swap queue places with the next one up (or down) among its app's
    ::  queued requests
    =/  r  (got id.rd)
    ?.  ?=(%queued status.r)  ~|  %request-not-queued  !!
    ?>  ?=(^ queued.r)
    =/  peers=(list request:reins)
      %+  sort
        %+  skim  ~(val by requests)
        |=(o=request:reins &(=(app.o app.r) ?=(%queued status.o) ?=(^ queued.o)))
      |=([a=request:reins b=request:reins] (lth (need queued.a) (need queued.b)))
    =/  at=(unit @ud)  (find ~[r] peers)
    ?~  at  `state
    =/  to=(unit @ud)
      ?:  up.rd  ?:(=(0 u.at) ~ `(dec u.at))
      ?:(=(+(u.at) (lent peers)) ~ `+(u.at))
    ?~  to  `state
    =/  o  (snag u.to peers)
    =.  requests  (~(put by requests) id.r r(queued queued.o))
    =.  requests  (~(put by requests) id.o o(queued queued.r))
    `state
  ::
      %stop
    =/  r  (got id.rd)
    ?.  ?=(%running status.r)  ~|  %request-not-running  !!
    ?>  &(?=(^ sid.r) ?=(^ run.r))
    ::  one whose session is gone (forgotten, or never there) has no end
    ::  to wait for: it stops now
    =/  ses  (session-of u.sid.r)
    ?:  |(?=(~ ses) (finished status.u.ses))
      (stop-requests ~[r] 'stopped')
    ::  its session's end finishes it (+request-on-event) and moves the queue
    (handle-do [host.u.run.r %end-session u.sid.r])
  ==
::  +stop-requests: these requests stop, with a note, and each of their
::  apps' queues goes on
::
++  stop-requests
  |=  [rs=(list request:reins) why=@t]
  ^-  (quip card _state)
  =.  requests
    %-  ~(gas by requests)
    (turn rs |=(r=request:reins [id.r r(status %stopped, note why)]))
  (next-requests (turn rs |=(r=request:reins app.r)))
::  +queued-apps: every app with a request waiting in its queue
::
++  queued-apps
  ^-  (list @t)
  %+  murn  ~(val by requests)
  |=(r=request:reins ?.(?=(%queued status.r) ~ `app.r))
::  +next-requests: each app's queue goes on (+next-request)
::
++  next-requests
  |=  apps=(list @t)
  ^-  (quip card _state)
  =/  todo  ~(tap in (silt apps))
  =|  cards=(list card)
  |-
  ?~  todo  [cards state]
  =^  c  state  (next-request i.todo)
  $(todo t.todo, cards (weld cards c))
::  +next-request: if [app] has nothing running, start its first queued
::  request: a fresh session there, sent the request (+request-prompt). a
::  start that can't happen (our harness down, a crash) leaves it queued
::  with a note, never takes the poke down with it
::
++  next-request
  |=  app=@t
  ^-  (quip card _state)
  =/  mine  (skim ~(val by requests) |=(r=request:reins =(app app.r)))
  ?:  (lien mine |=(r=request:reins ?=(%running status.r)))  `state
  =/  waiting=(list request:reins)
    %+  sort  (skim mine |=(r=request:reins &(?=(%queued status.r) ?=(^ queued.r) ?=(^ run.r))))
    |=([a=request:reins b=request:reins] (lth (need queued.a) (need queued.b)))
  ?~  waiting  `state
  =/  r  i.waiting
  =/  rn  (need run.r)
  =/  s=sid:reins  [our.bowl (sham [eny.bowl now.bowl id.r])]
  ::  one for a machine that is no device of ours (disallowed since it
  ::  was queued) can never start: it stops, saying so, and the next one
  ::  queued has its turn
  ?.  (known-host host.rn)
    =.  requests
      (~(put by requests) id.r r(status %stopped, note 'the machine is not a device here'))
    $
  ?:  &(=(our.bowl host.rn) ?=(%down harness))
    `state(requests (~(put by requests) id.r r(note 'waiting: the harness is down')))
  ::  nor on a machine that is paused or draining: it starts when the
  ::  machine is active again (%set-device-state)
  ?.  ?=(%active (state-of host.rn))
    `state(requests (~(put by requests) id.r r(note 'waiting: the machine is paused')))
  =/  res
    %-  mule
    |.
    ^-  (quip card _state)
    =^  c1  state  (handle-do [host.rn %start-session s agent.rn cwd.rn opts.rn])
    =^  c2  state  (handle-do [host.rn %send-turn s (request-prompt:lib r) ~])
    [(weld c1 c2) state]
  ?-  -.res
    %|  `state(requests (~(put by requests) id.r r(note 'failed to start; still queued')))
      %&
    =/  st  +.p.res
    [-.p.res st(requests (~(put by requests.st) id.r r(status %running, sid `s, note '')))]
  ==
::  +request-on-event: a running request's session said it is done (the
::  done token in its output), or ended. either finishes it, ending the
::  session when it said done, and its app's queue moves on
::
++  request-on-event
  |=  [s=sid:reins e=event:reins]
  ^-  (quip card _state)
  =/  hit=(list request:reins)
    (skim ~(val by requests) |=(r=request:reins &(?=(%running status.r) =(`s sid.r))))
  ?~  hit  `state
  =/  r  i.hit
  ?:  ?=(%output -.e)
    =/  ses  (session-of s)
    ?.  (said-done:lib content.e id.r ?~(ses ~ log.u.ses))  `state
    =.  requests  (~(put by requests) id.r r(status %done, note 'done'))
    =^  c1  state
      ?~  run.r  `state
      (handle-do [host.u.run.r %end-session s])
    =^  c2  state  (next-request app.r)
    [(weld c1 c2) state]
  ?.  ?=([%status ?(%done %failed %killed) *] e)  `state
  =/  why=@t
    ?-  status.e
      %done    'its session ended without saying it was done'
      %failed  (crip "its session failed: {(trip detail.e)}")
      %killed  'its session was stopped'
    ==
  =.  requests  (~(put by requests) id.r r(status %stopped, note why))
  (next-request app.r)
::  fleet watchdog (protocol 22)
::
::  +role-of: a ship's role (%host by default, %watcher when non-dispatchable)
::
++  role-of
  |=  who=ship
  ^-  host-role:reins
  role:(~(gut by watch-hosts) who default-watch-host:lib)
::
++  roles-map
  ^-  (map ship host-role:reins)
  (~(run by watch-hosts) |=(w=watch-host:reins role.w))
::  +arm-watchdog: keep one /watchdog behn timer running every ~s30 whenever
::  we watch any device; rest it when we watch none
::
++  arm-watchdog
  ^-  (quip card _state)
  =/  rest=(list card)
    ?~(watch-timer ~ [%pass /watchdog %arvo %b %rest u.watch-timer]~)
  ?:  =(0 ~(wyt by devices))
    [rest state(watch-timer ~)]
  =/  due=@da  (add now.bowl ~s30)
  :_  state(watch-timer `due)
  (snoc rest [%pass /watchdog %arvo %b %wait due])
::  +alert-tag: reins-health-<host>-<check>
::
++  alert-tag
  |=  [who=ship w=watch-host:reins chk=@t]
  ^-  @t
  =/  hs=@t  (slug-cord:lib (host-label:lib who name.w))
  =/  cs=@t  (slug-cord:lib chk)
  (end [3 200] (cat 3 'reins-health-' (cat 3 hs (cat 3 '-' cs))))
::  +emit-alert: send owner alert to Talon (%trunk) and web push (%grubbery)
::
++  emit-alert
  |=  [tag=@t title=@t body=@t seq=@ud]
  ^-  (list card)
  =/  t=@t  (end [3 200] tag)
  =/  h=@t  (end [3 400] title)
  =/  b=@t  (end [3 1.000] body)
  =/  chan=@ta  (crip "reins-wd-{(a-co:co (cut 3 [0 4] eny.bowl))}-{(a-co:co seq)}")
  =/  push-pay=*  [%send [~ ~ ~ [h b ~ `'/apps/reins' `t]] (mix eny.bowl seq)]
  =/  grub-cmd=[@ta %poke path @ta @tas *]
    [chan %poke /sys/push %'main.push-state' %push-action push-pay]
  :~  :*  %pass  [%alert %trunk chan ~]
          %agent  [our.bowl %trunk]  %poke  %trunk-action
          !>([%push-notice-as `@t`'reins' t h b `json`~])
      ==
      :*  %pass  [%alert %push chan ~]
          %agent  [our.bowl %grubbery]  %poke  %grub-cmd
          !>(grub-cmd)
      ==
  ==
::  +take-host-beat: record a fresh heartbeat from watched device [who],
::  clearing host-down and firing one Recovered alert if host-down had alerted
::
++  take-host-beat
  |=  who=ship
  ^-  (quip card _state)
  =/  w=watch-host:reins  (prune-mutes:lib (~(gut by watch-hosts) who default-watch-host:lib) now.bowl)
  =/  cards=(list card)
    ?.  host-alerted.w  ~
    =/  lbl=@t  (host-label:lib who name.w)
    =/  dur=@t  (fmt-duration:lib (sub now.bowl (fall down-since.w now.bowl)))
    %:  emit-alert
      (alert-tag who w 'heartbeat')
      (crip "Recovered: {(trip lbl)}")
      (crip "{(trip lbl)} is back online (outage {(trip dur)})")
      0
    ==
  =/  nw=watch-host:reins
    :*  name.w  role.w  enabled.w  interval.w  miss-after.w  remind.w
        `now.bowl  %.n  ~  %.n  ~
        checks.w  alerts.w  host-mute.w  check-mutes.w
    ==
  [cards state(watch-hosts (~(put by watch-hosts) who nw))]
::  +take-watchdog-report: process a /health watchdog fact from watched device
::  [who]: updates host beat/role/checks and applies debounce + recovery rules
::
++  take-watchdog-report
  |=  [who=ship wr=watchdog-report:reins]
  ^-  (quip card _state)
  =^  hcards  state  (take-host-beat who)
  =/  w=watch-host:reins  (~(gut by watch-hosts) who default-watch-host:lib)
  =/  old-iv=@dr  interval.w
  =/  new-iv=@dr  ?:(=(0 interval.wr) old-iv (mul ~s1 (max 10 interval.wr)))
  ::  if miss-after was the default 3x interval, scale it with interval
  =/  new-miss=@dr
    ?:  =(miss-after.w (mul 3 old-iv))  (mul 3 new-iv)
    miss-after.w
  =.  w
    :*  ?:(=('' name.w) name.wr name.w)
        role.wr
        enabled.w
        new-iv
        new-miss
        remind.w
        last-beat.w
        host-down.w
        down-since.w
        host-alerted.w
        host-last-alert.w
        checks.wr
        alerts.w
        host-mute.w
        check-mutes.w
    ==
  =/  lbl=@t  (host-label:lib who name.w)
  =/  cs=(list check-result:reins)  checks.wr
  =|  nalerts=(map @t check-alert:reins)
  =|  acards=(list card)
  =/  seq=@ud  1
  |-  ^-  (quip card _state)
  ?~  cs
    =/  fw=watch-host:reins
      :*  name.w  role.w  enabled.w  interval.w  miss-after.w  remind.w
          last-beat.w  host-down.w  down-since.w  host-alerted.w  host-last-alert.w
          checks.w  nalerts  host-mute.w  check-mutes.w
      ==
    =.  watch-hosts  (~(put by watch-hosts) who fw)
    [(weld hcards acards) state]
  =/  c=check-result:reins  i.cs
  =/  ca=check-alert:reins  (~(gut by alerts.w) id.c default-check-alert:lib)
  ?:  ?=(%ok status.c)
    ?.  alerted.ca
      $(cs t.cs)
    =/  dur=@t  (fmt-duration:lib (sub now.bowl (fall since.ca now.bowl)))
    =/  rc=(list card)
      %:  emit-alert
        (alert-tag who w id.c)
        (crip "Recovered: {(trip lbl)} {(trip name.c)}")
        (crip "{(trip name.c)} is ok ({(trip detail.c)}; outage {(trip dur)})")
        seq
      ==
    $(cs t.cs, acards (weld acards rc), seq +(seq))
  ::  non-ok (%warn or %fail): increment debounce streak
  =/  ns=@ud  +(streak.ca)
  =/  sn=@da  (fall since.ca now.bowl)
  =/  sev=check-sev:reins  (eff-check-sev:lib c)
  =/  muted=?  (is-check-muted:lib w id.c now.bowl)
  =/  fire=?
    ?&  enabled.w
        !muted
        (gte ns 2)
        ?|  !alerted.ca
            &(?=(%critical sev) !=([~ %critical] alert-sev.ca))
        ==
    ==
  ?.  fire
    =/  nca=check-alert:reins  ca(streak ns, since `sn)
    $(cs t.cs, nalerts (~(put by nalerts) id.c nca))
  =/  tag-word=tape  ?:(?=(%critical sev) "CRITICAL" "WARN")
  =/  fc=(list card)
    %:  emit-alert
      (alert-tag who w id.c)
      (crip "{tag-word}: {(trip lbl)} {(trip name.c)}")
      (crip "{(trip name.c)} {(trip `@t`status.c)}: {(trip detail.c)}")
      seq
    ==
  =/  nca=check-alert:reins  [ns `sn %.y `sev `now.bowl]
  $(cs t.cs, nalerts (~(put by nalerts) id.c nca), acards (weld acards fc), seq +(seq))
::  +watch-wake: periodic /watchdog behn tick on controller. checks dead-man's
::  switch silence, critical repeat reminders, and newly unmuted failing checks
::
++  watch-wake
  |=  prev-due=(unit @da)
  ^-  (quip card _state)
  ::  a large gap past our scheduled wake means this controller was down or
  ::  paused: grant a fresh 3m grace window so hosts can report before paging
  =?  watch-grace  &(?=(^ prev-due) (gth now.bowl (add u.prev-due ~m2)))
    `(add now.bowl ~m3)
  =?  watch-grace  &(?=(^ watch-grace) (gte now.bowl u.watch-grace))
    ~
  =/  in-grace=?  ?=(^ watch-grace)
  =/  entries=(list [s=ship w=watch-host:reins])  ~(tap by watch-hosts)
  =|  out=(list card)
  =/  seq=@ud  100
  |-  ^-  (quip card _state)
  ?~  entries
    =^  acards  state  arm-watchdog
    [(weld out acards) state]
  =/  [who=ship raw=watch-host:reins]  i.entries
  ?.  &(enabled.raw (~(has by devices) who))
    $(entries t.entries)
  =/  w=watch-host:reins  (prune-mutes:lib raw now.bowl)
  =/  lbl=@t  (host-label:lib who name.w)
  ::  1. Host dead-man's switch (missing heartbeat)
  =/  [hcards=(list card) nw=watch-host:reins nseq=@ud]
    ^-  [(list card) watch-host:reins @ud]
    ?:  |(in-grace ?=(~ last-beat.w))  [~ w seq]
    ?.  (gte now.bowl (add u.last-beat.w miss-after.w))  [~ w seq]
    =/  ds=@da  (fall down-since.w u.last-beat.w)
    =/  w1=watch-host:reins
      :*  name.w  role.w  enabled.w  interval.w  miss-after.w  remind.w
          last-beat.w  %.y  `ds  host-alerted.w  host-last-alert.w
          checks.w  alerts.w  host-mute.w  check-mutes.w
      ==
    ?:  (is-check-muted:lib w1 'heartbeat' now.bowl)  [~ w1 seq]
    =/  dur=@t  (fmt-duration:lib (sub now.bowl ds))
    ?.  host-alerted.w1
      =/  c=(list card)
        %:  emit-alert
          (alert-tag who w1 'heartbeat')
          (crip "CRITICAL: {(trip lbl)} DOWN")
          (crip "No heartbeat from {(trip lbl)} for {(trip dur)}")
          seq
        ==
      =/  w2=watch-host:reins
        :*  name.w1  role.w1  enabled.w1  interval.w1  miss-after.w1  remind.w1
            last-beat.w1  host-down.w1  down-since.w1  %.y  `now.bowl
            checks.w1  alerts.w1  host-mute.w1  check-mutes.w1
        ==
      [c w2 +(seq)]
    ?.  &(?=(^ host-last-alert.w1) (gte now.bowl (add u.host-last-alert.w1 remind.w1)))
      [~ w1 seq]
    =/  c=(list card)
      %:  emit-alert
        (alert-tag who w1 'heartbeat')
        (crip "STILL DOWN: {(trip lbl)}")
        (crip "No heartbeat from {(trip lbl)} for {(trip dur)}")
        seq
      ==
    =/  w2=watch-host:reins
      :*  name.w1  role.w1  enabled.w1  interval.w1  miss-after.w1  remind.w1
          last-beat.w1  host-down.w1  down-since.w1  host-alerted.w1  `now.bowl
          checks.w1  alerts.w1  host-mute.w1  check-mutes.w1
      ==
    [c w2 +(seq)]
  =.  w  nw
  =.  out  (weld out hcards)
  =.  seq  nseq
  ::  2. Local checks: fire if mute just expired, or repeat critical reminders
  =/  [ccards=(list card) calerts=(map @t check-alert:reins) cseq=@ud]
    ?:  host-down.w  [~ alerts.w seq]
    =/  cs=(list check-result:reins)  checks.w
    =/  am=(map @t check-alert:reins)  alerts.w
    =|  cc=(list card)
    =/  sq=@ud  seq
    |-  ^-  [(list card) (map @t check-alert:reins) @ud]
    ?~  cs  [cc am sq]
    =/  c=check-result:reins  i.cs
    ?:  ?=(%ok status.c)  $(cs t.cs)
    =/  ca=check-alert:reins  (~(gut by am) id.c default-check-alert:lib)
    ?:  |((lth streak.ca 2) (is-check-muted:lib w id.c now.bowl))
      $(cs t.cs)
    =/  sev=check-sev:reins  (eff-check-sev:lib c)
    ?.  alerted.ca
      =/  tag-word=tape  ?:(?=(%critical sev) "CRITICAL" "WARN")
      =/  fc=(list card)
        %:  emit-alert
          (alert-tag who w id.c)
          (crip "{tag-word}: {(trip lbl)} {(trip name.c)}")
          (crip "{(trip name.c)} {(trip `@t`status.c)}: {(trip detail.c)}")
          sq
        ==
      =/  nca=check-alert:reins  ca(alerted %.y, alert-sev `sev, last-alert `now.bowl)
      $(cs t.cs, cc (weld cc fc), am (~(put by am) id.c nca), sq +(sq))
    ?.  ?&  ?=(%critical sev)
            ?=(^ last-alert.ca)
            (gte now.bowl (add u.last-alert.ca remind.w))
        ==
      $(cs t.cs)
    =/  dur=@t  (fmt-duration:lib (sub now.bowl (fall since.ca now.bowl)))
    =/  rc=(list card)
      %:  emit-alert
        (alert-tag who w id.c)
        (crip "STILL FAILING: {(trip lbl)} {(trip name.c)}")
        (crip "{(trip name.c)} still failing for {(trip dur)}: {(trip detail.c)}")
        sq
      ==
    =/  nca=check-alert:reins  ca(last-alert `now.bowl)
    $(cs t.cs, cc (weld cc rc), am (~(put by am) id.c nca), sq +(sq))
  =/  fw=watch-host:reins
    :*  name.w  role.w  enabled.w  interval.w  miss-after.w  remind.w
        last-beat.w  host-down.w  down-since.w  host-alerted.w  host-last-alert.w
        checks.w  calerts  host-mute.w  check-mutes.w
    ==
  =.  watch-hosts  (~(put by watch-hosts) who fw)
  $(entries t.entries, out (weld out ccards), seq cseq)
::  +handle-watchdog-do: configure host watchdog settings or mute/unmute
::
++  handle-watchdog-do
  |=  act=watchdog-do:reins
  ^-  (quip card _state)
  ?-    -.act
      %configure
    =/  w=watch-host:reins  (~(gut by watch-hosts) ship.act default-watch-host:lib)
    =/  nw=watch-host:reins
      :*  (fall name.act name.w)
          (fall role.act role.w)
          (fall enabled.act enabled.w)
          (fall interval.act interval.w)
          (fall miss-after.act miss-after.w)
          (fall remind.act remind.w)
          last-beat.w
          host-down.w
          down-since.w
          host-alerted.w
          host-last-alert.w
          checks.w
          alerts.w
          host-mute.w
          check-mutes.w
      ==
    =.  watch-hosts  (~(put by watch-hosts) ship.act nw)
    arm-watchdog
  ::
      %mute
    =/  w=watch-host:reins  (~(gut by watch-hosts) ship.act default-watch-host:lib)
    =/  until=(unit @da)  (bind duration.act |=(d=@dr (add now.bowl d)))
    =/  hm=(unit (unit @da))  ?~(check.act `until host-mute.w)
    =/  cm=(map @t (unit @da))
      ?~(check.act check-mutes.w (~(put by check-mutes.w) u.check.act until))
    =/  nw=watch-host:reins
      :*  name.w  role.w  enabled.w  interval.w  miss-after.w  remind.w
          last-beat.w  host-down.w  down-since.w  host-alerted.w  host-last-alert.w
          checks.w  alerts.w  hm  cm
      ==
    `state(watch-hosts (~(put by watch-hosts) ship.act nw))
  ::
      %unmute
    =/  w=watch-host:reins  (~(gut by watch-hosts) ship.act default-watch-host:lib)
    =/  hm=(unit (unit @da))  ?~(check.act ~ host-mute.w)
    =/  cm=(map @t (unit @da))
      ?~(check.act check-mutes.w (~(del by check-mutes.w) u.check.act))
    =/  nw=watch-host:reins
      :*  name.w  role.w  enabled.w  interval.w  miss-after.w  remind.w
          last-beat.w  host-down.w  down-since.w  host-alerted.w  host-last-alert.w
          checks.w  alerts.w  hm  cm
      ==
    `state(watch-hosts (~(put by watch-hosts) ship.act nw))
  ==
::  unified kanban board & collaborative lattice sheets (protocol 23)
::
::  +meta-of: look up task-meta for [id], falling back to synthesized default
::
++  meta-of
  |=  [id=task-id:reins t=task:reins]
  ^-  task-meta:reins
  (~(gut by task-meta) id (default-task-meta:lib t))
::  +sheet-name-of: look up sheet display name if [sid] is present
::
++  sheet-name-of
  |=  sid=(unit sheet-id:reins)
  ^-  (unit @t)
  ?~  sid  ~
  (bind (~(get by sheets) u.sid) |=(s=sheet:reins name.s))
::  +emit-meta-only: /tasks %json meta fact targeted to current watch (~)
::
++  emit-meta-only
  |=  [id=task-id:reins m=task-meta:reins]
  ^-  card
  [%give %fact ~ %json !>((en-meta-fact:lib id m (sheet-name-of sheet.m)))]
::  +emit-meta: broadcast /tasks %json meta fact to all /tasks watchers
::
++  emit-meta
  |=  [id=task-id:reins m=task-meta:reins]
  ^-  card
  [%give %fact ~[/tasks] %json !>((en-meta-fact:lib id m (sheet-name-of sheet.m)))]
::  +lattice-connected: live from sup.bowl whether our own ship watches /sheets
::
++  lattice-connected
  ^-  ?
  %+  lien  ~(val by sup.bowl)
  |=  [who=ship p=path]
  &(=(our.bowl who) =(/sheets p))
::  +emit-sheets: emit a %json intent fact on /sheets
::
++  emit-sheets
  |=  jon=json
  ^-  card
  [%give %fact ~[/sheets] %json !>(jon)]
::  +emit-sheets-many: emit a single intent as-is, or wrap 2+ intents into
::  one {"type":"batch","items":[...],"at":...} %fact so Grubbery's
::  single-slot subscription file never drops earlier intents in one event
::
++  emit-sheets-many
  |=  items=(list json)
  ^-  (list card)
  ?~  items  ~
  ?~  t.items  [(emit-sheets i.items)]~
  [(emit-sheets (en-sheets-batch:lib items now.bowl))]~
::  +migrate-to-26: populate task-meta for all existing tasks and migrate
::  all existing requests into unified tasks + task-meta (clearing requests)
::
++  migrate-to-26
  ^-  _state
  ::  1. populate task-meta for every existing task
  =/  tm=(map task-id:reins task-meta:reins)
    %+  roll  ~(tap by tasks)
    |=  [[id=task-id:reins t=task:reins] acc=_task-meta]
    ?:  (~(has by acc) id)  acc
    (~(put by acc) id (default-task-meta:lib t))
  ::  2. on a non-host controller (task-host is another ship), clear legacy
  ::  requests so hidden queued requests can never run (M2)
  ?.  |(?=(~ task-host) =(task-host `our.bowl))
    state(task-meta tm, requests ~)
  =/  rs=(list request:reins)  ~(val by requests)
  ::  M1: if task-host was ~ and legacy requests exist, claim task-host = `our.bowl
  =/  th=(unit ship)
    ?:  &(?=(~ task-host) ?=(^ rs))  `our.bowl
    task-host
  =/  ts=(map task-id:reins task:reins)  tasks
  =/  tm2=(map task-id:reins task-meta:reins)  tm
  |-  ^-  _state
  ?~  rs  state(task-host th, tasks ts, task-meta tm2, requests ~)
  =/  r=request:reins  i.rs
  =/  dev=ship  ?~(run.r our.bowl host.u.run.r)
  =/  ag=@ta    ?~(run.r %claude-code agent.u.run.r)
  =/  cw=@t     ?~(run.r '' cwd.u.run.r)
  =/  op=@t     ?~(run.r '{}' opts.u.run.r)
  =/  md=@t
    ?~  run.r  ''
    =/  pj=(unit json)  (de:json:html opts.u.run.r)
    ?.  ?=([~ %o *] pj)  ''
    (fall (so-at:lib p.u.pj 'model') '')
  ::  M3: %queued requests migrate safely as %parked drafts so tick-wake
  ::  cannot collide multiple queued requests in the same checkout
  =/  tst=task-status:reins
    ?-  status.r
      %held     %parked
      %queued   %parked
      %running  %open
      %done     %done
      %stopped  %parked
    ==
  =/  drf=?  ?=(?(%held %queued) status.r)
  =/  rdy=?  ?=(?(%running %done) status.r)
  =/  str=?  ?=(?(%running %done %stopped) status.r)
  =/  frz=(unit @t)  ?:(str `text.r ~)
  =/  ses=(unit sid:reins)  ?:(?=(%running status.r) sid.r ~)
  =/  qat=(unit @da)  ?:(?=(?(%held %queued) status.r) ~ queued.r)
  =/  lp=(unit @da)   ?:(str `(fall queued.r created.r) ~)
  =/  nt-note=@t
    ?:  ?=(%queued status.r)
      'migrated from feature requests queue; mark Ready to run'
    note.r
  =/  t=task:reins
    [id.r app.r text.r [dev ag md] cw tst created.r our.bowl lp ses]
  =/  m=task-meta:reins
    :*  %request  ~  ''  ''  100  0
        drf  rdy  str  frz  ~
        %.n  %.n  %.n  %.n  op  qat  nt-note
        %.y  ''  %.n
    ==
  $(rs t.rs, ts (~(put by ts) id.r t), tm2 (~(put by tm2) id.r m))
::  +add-legacy-request: backward-compat %reins-request %add -> parked draft card
::
++  add-legacy-request
  |=  [app=@t text=@t]
  ^-  (quip card _state)
  =?  task-host  ?=(~ task-host)  `our.bowl
  ?.  =(task-host `our.bowl)
    ~|('reins: not the task host' !!)
  =/  id=task-id:reins  (sham [eny.bowl now.bowl %request app text ~(wyt by tasks)])
  =/  new=task:reins
    :*  id
        app
        text
        [our.bowl %claude-code '']
        ''
        %parked
        now.bowl
        our.bowl
        ~
        ~
    ==
  =/  mt=task-meta:reins
    :*  %request
        ~
        ''
        ''
        100
        0
        %.y
        %.n
        %.n
        ~
        ~
        %.n
        %.n
        %.n
        %.n
        '{}'
        ~
        ''
        %.y
        ''
        %.n
    ==
  =.  tasks      (~(put by tasks) id new)
  =.  task-meta  (~(put by task-meta) id mt)
  :_  state
  ~[(emit-task [%snapshot new]) (emit-meta id mt)]
::  +arm-sheet-timer: ~m2 periodic safety-net sync while any non-archived sheet exists
::
++  arm-sheet-timer
  ^-  (quip card _state)
  =/  rest=(list card)
    ?~(sheet-timer ~ [%pass /sheet-sync %arvo %b %rest u.sheet-timer]~)
  =/  has-live=?
    ?&  =(task-host `our.bowl)
        (lien ~(val by sheets) |=(s=sheet:reins !?=(%archived status.s)))
    ==
  ?.  has-live
    [rest state(sheet-timer ~)]
  =/  due=@da  (add now.bowl ~m2)
  [(snoc rest [%pass /sheet-sync %arvo %b %wait due]) state(sheet-timer `due)]
::  +arm-sheet-patch: ~s3 debounce timer while any sheet is in sheet-dirty
::
++  arm-sheet-patch
  ^-  (quip card _state)
  =/  rest=(list card)
    ?~(sheet-patch-timer ~ [%pass /sheet-patch %arvo %b %rest u.sheet-patch-timer]~)
  ?:  |(!=(task-host `our.bowl) =(~ sheet-dirty))
    [rest state(sheet-patch-timer ~)]
  =/  due=@da  (add now.bowl ~s3)
  [(snoc rest [%pass /sheet-patch %arvo %b %wait due]) state(sheet-patch-timer `due)]
::  +archive-all-sheets: archive every non-archived sheet, emit unwatch-sheet,
::  hide sheet cards, and rest sheet timers (M7: leaving task-host role)
::
++  archive-all-sheets
  ^-  (quip card _state)
  =/  live=(list sheet:reins)
    (skip ~(val by sheets) |=(s=sheet:reins ?=(%archived status.s)))
  ?:  =(~ live)  `state
  =/  live-ids=(set sheet-id:reins)
    (silt (turn live |=(s=sheet:reins id.s)))
  =.  sheets
    %-  ~(run by sheets)
    |=(s=sheet:reins ?:(?=(%archived status.s) s s(status %archived, archived `now.bowl)))
  =.  sheet-dirty  ~
  =/  updates=(list [tid=task-id:reins nt=(unit task:reins) nm=task-meta:reins])
    %+  murn  ~(tap by tasks)
    |=  [tid=task-id:reins t=task:reins]
    =/  m  (meta-of tid t)
    ?.  &(?=(^ sheet.m) (~(has in live-ids) u.sheet.m))  ~
    ::  M7: park unstarted open sheet cards as drafts so they can never revive
    ?:  &(!started.m ?=(%open status.t))
      `[tid `t(status %parked) m(hidden %.y, draft %.y, ready %.n, queued-at ~)]
    `[tid ~ m(hidden %.y)]
  =/  task-updates=(list [tid=task-id:reins nt=task:reins])
    %+  murn  updates
    |=  [tid=task-id:reins nt=(unit task:reins) *]
    ?~(nt ~ `[tid u.nt])
  =/  meta-updates=(list [tid=task-id:reins nm=task-meta:reins])
    (turn updates |=([tid=task-id:reins * nm=task-meta:reins] [tid nm]))
  =.  tasks      (~(gas by tasks) task-updates)
  =.  task-meta  (~(gas by task-meta) meta-updates)
  =/  tcards=(list card)
    (turn task-updates |=([* nt=task:reins] (emit-task [%snapshot nt])))
  =/  mcards=(list card)
    (turn meta-updates |=([tid=task-id:reins nm=task-meta:reins] (emit-meta tid nm)))
  =/  unwatches=(list card)
    %-  emit-sheets-many
    (turn live |=(s=sheet:reins (en-unwatch-sheet:lib id.s page.s now.bowl)))
  =^  tc  state  arm-sheet-timer
  =^  pc  state  arm-sheet-patch
  [:(weld unwatches tcards mcards tc pc) state]
::  +mark-sheet-dirty: queue [sid] for debounced ~s3 patch-sheet emission
::
++  mark-sheet-dirty
  |=  sid=sheet-id:reins
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)  `state
  =/  sh  (~(get by sheets) sid)
  ?~  sh  `state
  ?.  ?=(%active status.u.sh)  `state
  =.  sheet-dirty  (~(put in sheet-dirty) sid)
  ?^  sheet-patch-timer  `state
  =/  due=@da  (add now.bowl ~s3)
  [[%pass /sheet-patch %arvo %b %wait due]~ state(sheet-patch-timer `due)]
::  +sheet-sync-wake: periodic safety-net sync + scheduler recovery
::
++  sheet-sync-wake
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)
    arm-sheet-timer
  =/  intents=(list json)
    %+  murn  ~(val by sheets)
    |=  s=sheet:reins
    ^-  (unit json)
    ?-    status.s
        %creating
      ::  M8: retry lost create-sheet instead of sync-request
      `(en-create-sheet:lib id.s page.s name.s now.bowl)
    ::
        %active
      `(en-sync-request:lib id.s page.s now.bowl)
    ::
        %error
      ::  M8 / Lattice M3: never sync a sheet whose create never succeeded
      ?:  &(?=(~ last-sync.s) =(0 rev.s))  ~
      `(en-sync-request:lib id.s page.s now.bowl)
    ::
        %archived
      ~
    ==
  =/  syncs=(list card)  (emit-sheets-many intents)
  =^  ac  state  advance-all-sheets
  =^  tc  state  arm-sheet-timer
  [:(weld syncs ac tc) state]
::  +sheet-patch-wake: flush debounced patch-sheet intents with CAS baseRev
::
++  sheet-patch-wake
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)
    `state(sheet-dirty ~)
  =/  ids=(list sheet-id:reins)  ~(tap in sheet-dirty)
  =.  sheet-dirty  ~
  =/  intents=(list json)
    %+  murn  ids
    |=  sid=sheet-id:reins
    ^-  (unit json)
    =/  sh  (~(get by sheets) sid)
    ?.  &(?=(^ sh) ?=(%active status.u.sh))  ~
    =/  rows=(list [row=@ud cid=@t status=@t notes=@t])
      %+  sort
        %+  murn  ~(tap by tasks)
        |=  [tid=task-id:reins t=task:reins]
        =/  m  (meta-of tid t)
        ?.  ?&  =(sheet.m `sid)
                !hidden.m
                !removed-from-sheet.m
                (gte row-order.m 2)
            ==
          ~
        `[row-order.m short-id.m (sheet-status-label t m) (sheet-notes-label tid t m)]
      |=  [a=[row=@ud *] b=[row=@ud *]]
      (lth row.a row.b)
    ?~  rows  ~
    `(en-patch-sheet:lib id.u.sh page.u.sh rev.u.sh rows now.bowl)
  [(emit-sheets-many intents) state]
::  +sheet-status-label: Kanban state string written to sheet Status column
::
++  sheet-status-label
  |=  [t=task:reins m=task-meta:reins]
  ^-  @t
  %+  clean-sheet-cell:lib
    ?-    status.t
      %done       'Done'
      %cancelled  'Cancelled'
        %parked
      ?:(draft.m 'Draft' 'Parked')
        %open
      ?.  started.m  'Queued'
      ?~  session.t  'Queued'
      =/  ses  (session-of u.session.t)
      ?~  ses  'Working'
      ?:  |(?=(^ (needs-of sid.u.ses)) ?=(?(%failed %killed %orphaned %unreachable) status.u.ses))
        'Needs you'
      ?:  ?=(%starting status.u.ses)  'Working'
      ?.  ?=(%running status.u.ses)  'Review'
      =/  tm  (turn-mark sid.u.ses)
      ?~  tm  'Working'
      ?:(?=(%idle u.tm) 'Review' 'Working')
    ==
  64
::  +sheet-notes-label: operational feedback string for sheet Notes column
::
++  sheet-notes-label
  |=  [tid=task-id:reins t=task:reins m=task-meta:reins]
  ^-  @t
  %+  clean-sheet-cell:lib
    ?.  =('' note.m)  note.m
    ?:  &(?=(%open status.t) ?=(^ session.t))
      =/  na  (needs-of u.session.t)
      ?^  na  (cut-chars:lib u.na 200)
      =/  gi  (~(get by git-state) u.session.t)
      ?~  gi  ''
      ?:  (starts-with:lib 'task/' branch.u.gi)
        (cat 3 'branch: ' branch.u.gi)
      ''
    ?:  ?=(%done status.t)
      =/  res  (~(get by results) tid)
      ?~  res  ''
      (cut-chars:lib text.u.res 200)
    ''
  1.000
::  +sheet-counts: live card counts [active queued drafts done] for one sheet
::
++  sheet-counts
  |=  sid=sheet-id:reins
  ^-  [active=@ud queued=@ud drafts=@ud done=@ud]
  %+  roll  ~(tap by tasks)
  |=  [[tid=task-id:reins t=task:reins] [ac=@ud qu=@ud dr=@ud dn=@ud]]
  =/  m  (meta-of tid t)
  ?.  =(sheet.m `sid)  [ac qu dr dn]
  ?:  ?=(%done status.t)  [ac qu dr +(dn)]
  ?:  &(?=(%open status.t) started.m ?=(^ session.t))  [+(ac) qu dr dn]
  ?:  &(?=(%open status.t) ready.m !draft.m !removed-from-sheet.m !hidden.m)
    [ac +(qu) dr dn]
  ?:  &(?=(%parked status.t) draft.m !removed-from-sheet.m !hidden.m)
    [ac qu +(dr) dn]
  [ac qu dr dn]
::  +en-sheets-now: /x/sheets payload with live latticeConnected + counts
::
++  en-sheets-now
  ^-  json
  %+  en-sheets:lib  lattice-connected
  %+  turn  ~(val by sheets)
  |=  s=sheet:reins
  =/  [ac=@ud qu=@ud dr=@ud dn=@ud]  (sheet-counts id.s)
  [s ac qu dr dn]
::  +sheet-on-event: mark a task's sheet dirty when its session changes state
::
++  sheet-on-event
  |=  [s=sid:reins e=event:reins]
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)  `state
  =/  relevant=?
    ?-    -.e
      %permission-request  %.y
      %status              %.y
        %output
      ?|  =('{"turn":"idle"}' content.e)
          =('{"turn":"working"}' content.e)
      ==
    ==
  ?.  relevant  `state
  =/  hit=(list [tid=task-id:reins t=task:reins])
    (skim ~(tap by tasks) |=([* t=task:reins] =(`s session.t)))
  ?~  hit  `state
  =/  m  (meta-of tid.i.hit t.i.hit)
  ?~  sheet.m  `state
  (mark-sheet-dirty u.sheet.m)
::  +handle-sheet-do: owner %reins-sheet poke handler
::
++  handle-sheet-do
  |=  act=sheet-do:reins
  ^-  (quip card _state)
  ?-    -.act
      %create
    =/  nm=@t  (trim-ws:lib name.act)
    ?.  &((gth (met 3 nm) 0) (lte (met 3 nm) 120))
      ~|('reins: invalid sheet name' !!)
    ?.  &((gte concurrency.act 1) (lte concurrency.act 32))
      ~|('reins: concurrency must be 1..32' !!)
    ?.  (task-agent:lib agent.defaults.act)
      ~|('reins: sheet agent must be a coding agent' !!)
    ?:  ?&  ?=(^ host.defaults.act)
            |(!(known-host u.host.defaults.act) ?=(%watcher (role-of u.host.defaults.act)))
        ==
      ~|('reins: sheet host must be a known non-watcher machine' !!)
    =?  task-host  ?=(~ task-host)  `our.bowl
    ?.  =(task-host `our.bowl)
      ~|('reins: sheets require this ship as task host' !!)
    =/  id=sheet-id:reins  (sham [eny.bowl now.bowl %sheet nm ~(wyt by sheets)])
    =/  used=(set @t)
      (silt (turn ~(val by sheets) |=(s=sheet:reins page.s)))
    =/  page=@t  (sheet-page:lib nm used)
    =/  sh=sheet:reins
      :*  id
          nm
          page
          %creating
          concurrency.act
          defaults.act
          0
          now.bowl
          ~
          ''
          ~
          ~
      ==
    =.  sheets  (~(put by sheets) id sh)
    =^  tc  state  arm-sheet-timer
    :_  state
    [(emit-sheets (en-create-sheet:lib id page nm now.bowl)) tc]
  ::
      %update
    =/  cur  (~(get by sheets) id.act)
    ?~  cur  ~|('reins: no such sheet' !!)
    ?:  ?=(%archived status.u.cur)  ~|('reins: sheet is archived' !!)
    =/  nm=@t  (trim-ws:lib name.act)
    ?.  &((gth (met 3 nm) 0) (lte (met 3 nm) 120))
      ~|('reins: invalid sheet name' !!)
    ?.  &((gte concurrency.act 1) (lte concurrency.act 32))
      ~|('reins: concurrency must be 1..32' !!)
    ?.  (task-agent:lib agent.defaults.act)
      ~|('reins: sheet agent must be a coding agent' !!)
    ?:  ?&  ?=(^ host.defaults.act)
            |(!(known-host u.host.defaults.act) ?=(%watcher (role-of u.host.defaults.act)))
        ==
      ~|('reins: sheet host must be a known non-watcher machine' !!)
    ::  N3: updating a sheet whose initial create failed recomputes page from
    ::  the updated name, resets to %creating, and retries create-sheet
    =/  retry-create=?
      &(?=(%error status.u.cur) ?=(~ last-sync.u.cur) =(0 rev.u.cur))
    =/  npage=@t
      ?.  retry-create  page.u.cur
      =/  used=(set @t)
        %-  silt
        %+  murn  ~(val by sheets)
        |=(s=sheet:reins ?:(=(id.s id.act) ~ `page.s))
      (sheet-page:lib nm used)
    =/  upd=sheet:reins
      ?.  retry-create
        u.cur(name nm, concurrency concurrency.act, defaults defaults.act)
      %=  u.cur
        name         nm
        page         npage
        status       %creating
        last-error   ''
        concurrency  concurrency.act
        defaults     defaults.act
      ==
    =.  sheets  (~(put by sheets) id.act upd)
    ::  Minor 4: propagate updated default project to unstarted sheet cards
    ::  whose raw sheet Project cell (row-project) is blank, before advancing
    =/  def-proj=@t  (fall project.defaults.act '')
    =/  proj-updates=(list [tid=task-id:reins nt=task:reins])
      %+  murn  ~(tap by tasks)
      |=  [tid=task-id:reins t=task:reins]
      =/  m  (meta-of tid t)
      ?.  ?&  =(sheet.m `id.act)
              ?=(%sheet source.m)
              !started.m
              !removed-from-sheet.m
              =('' row-project.m)
              !=(project.t def-proj)
          ==
        ~
      `[tid t(project def-proj)]
    =.  tasks  (~(gas by tasks) proj-updates)
    =/  pcards=(list card)
      (turn proj-updates |=([* nt=task:reins] (emit-task [%snapshot nt])))
    ?:  retry-create
      =^  tc  state  arm-sheet-timer
      :_  state
      :(weld ~[(emit-sheets (en-create-sheet:lib id.act npage nm now.bowl))] pcards tc)
    ?.  ?=(%active status.upd)  [pcards state]
    =^  ac  state  (advance-sheet id.act)
    [(weld pcards ac) state]
  ::
      %sync
    =/  cur  (~(get by sheets) id.act)
    ?~  cur  ~|('reins: no such sheet' !!)
    ?:  ?=(%archived status.u.cur)  ~|('reins: sheet is archived' !!)
    ?:  ?=(%creating status.u.cur)
      :_  state
      [(emit-sheets (en-create-sheet:lib id.act page.u.cur name.u.cur now.bowl))]~
    ?:  &(?=(%error status.u.cur) ?=(~ last-sync.u.cur) =(0 rev.u.cur))
      ~|('reins: sheet creation failed; rename or archive it' !!)
    :_  state
    [(emit-sheets (en-sync-request:lib id.act page.u.cur now.bowl))]~
  ::
      %archive
    =/  cur  (~(get by sheets) id.act)
    ?~  cur  ~|('reins: no such sheet' !!)
    ?:  ?=(%archived status.u.cur)  `state
    =/  arc=sheet:reins  u.cur(status %archived, archived `now.bowl)
    =.  sheets       (~(put by sheets) id.act arc)
    =.  sheet-dirty  (~(del in sheet-dirty) id.act)
    ::  hide all cards belonging to this sheet automatically without killing running sessions
    =/  hidden-updates=(list [tid=task-id:reins nm=task-meta:reins])
      %+  murn  ~(tap by tasks)
      |=  [tid=task-id:reins t=task:reins]
      =/  m  (meta-of tid t)
      ?.  =(sheet.m `id.act)  ~
      `[tid m(hidden %.y)]
    =.  task-meta  (~(gas by task-meta) hidden-updates)
    =/  mcards=(list card)
      (turn hidden-updates |=([tid=task-id:reins nm=task-meta:reins] (emit-meta tid nm)))
    =^  tc  state  arm-sheet-timer
    =^  pc  state  arm-sheet-patch
    :_  state
    [(emit-sheets (en-unwatch-sheet:lib id.act page.u.cur now.bowl)) :(weld mcards tc pc)]
  ::
      %ack-spec-edit
    =/  cur  (~(get by tasks) task.act)
    ?~  cur  ~|('reins: no such task' !!)
    =/  m  (meta-of task.act u.cur)
    ::  Minor 6: spawn=%.y requires an unacknowledged spec edit
    ?:  &(spawn.act !spec-edited.m)
      ~|('reins: no unacknowledged spec edit to spawn from' !!)
    =/  nnote=@t
      ?:  spawn.act  'Follow-up draft created'
      ?:  =(note.m 'Spec edited in sheet after work started; flagged for follow-up')
        ''
      note.m
    =/  nm=task-meta:reins
      m(spec-edited %.n, spec-edit-acked %.y, note nnote)
    =.  task-meta  (~(put by task-meta) task.act nm)
    =^  dc  state
      ?~  sheet.nm  `state
      (mark-sheet-dirty u.sheet.nm)
    ?.  spawn.act
      [[(emit-meta task.act nm) dc] state]
    ::  Minor 6: link spawned follow-up draft to active parent sheet so it obeys
    ::  workstream concurrency once marked Ready (source=%manual, id-confirmed=%.y)
    =/  parent-sheet=(unit sheet-id:reins)
      ?~  sheet.m  ~
      =/  sh  (~(get by sheets) u.sheet.m)
      ?:  &(?=(^ sh) !?=(%archived status.u.sh))  sheet.m
      ~
    =/  fspec=@t  (fall sheet-spec.m item.u.cur)
    =/  ftitle=@t
      ?:  =('' title.m)  'Follow-up'
      (cut-chars:lib (cat 3 'Follow-up: ' title.m) 200)
    =/  nid=task-id:reins  (sham [eny.bowl now.bowl %followup task.act ~(wyt by tasks)])
    =/  nt=task:reins
      :*  nid
          project.u.cur
          fspec
          assignee.u.cur
          cwd.u.cur
          %parked
          now.bowl
          our.bowl
          ~
          ~
      ==
    =/  nmt=task-meta:reins
      :*  %manual
          parent-sheet
          ''
          ftitle
          priority.m
          0
          %.y
          %.n
          %.n
          ~
          ~
          %.n
          %.n
          %.n
          %.n
          opts.m
          ~
          ''
          %.y
          project.u.cur
          %.n
      ==
    =.  tasks      (~(put by tasks) nid nt)
    =.  task-meta  (~(put by task-meta) nid nmt)
    :_  state
    :(weld ~[(emit-meta task.act nm) (emit-task [%snapshot nt]) (emit-meta nid nmt)] dc)
  ==
::  +handle-sheet-bridge: owner %json bridge poke from same-ship Lattice
::
++  handle-sheet-bridge
  |=  br=sheet-bridge:reins
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)  `state
  =/  cur  (~(get by sheets) id.br)
  ?~  cur  `state
  ?:  ?=(%archived status.u.cur)  `state
  ?-    -.br
      %created
    ::  monotonic rev: ignore stale replayed created reply below current rev
    ?:  (lth rev.br rev.u.cur)  `state
    =/  upd=sheet:reins
      u.cur(page page.br, rev rev.br, status %active, last-sync `now.bowl, last-error '')
    =.  sheets  (~(put by sheets) id.br upd)
    arm-sheet-timer
  ::
      %error
    =/  upd=sheet:reins
      u.cur(status %error, last-error (cut-chars:lib detail.br 300))
    `state(sheets (~(put by sheets) id.br upd))
  ::
      %patched
    ::  ignore stale out-of-order patched replies below current rev
    ?:  (lth rev.br rev.u.cur)  `state
    ::  do not let %patched clear a C1-guard %error; %error recovers via valid %rows
    =/  upd=sheet:reins
      ?:  ?=(%error status.u.cur)
        u.cur(rev rev.br, last-sync `now.bowl)
      u.cur(rev rev.br, status %active, last-sync `now.bowl, last-error '')
    =.  sheets  (~(put by sheets) id.br upd)
    ::  Lattice C2 / N2: confirm newly minted non-hidden blank-ID cards in this sheet and advance
    =/  confirmed=(list [tid=task-id:reins nm=task-meta:reins])
      %+  murn  ~(tap by tasks)
      |=  [tid=task-id:reins t=task:reins]
      =/  m  (meta-of tid t)
      ?.  &(=(sheet.m `id.br) !id-confirmed.m !hidden.m)  ~
      `[tid m(id-confirmed %.y)]
    =.  task-meta  (~(gas by task-meta) confirmed)
    =/  mcards=(list card)
      (turn confirmed |=([tid=task-id:reins nm=task-meta:reins] (emit-meta tid nm)))
    =^  ac  state  (advance-sheet id.br)
    [(weld mcards ac) state]
  ::
      %rows
    (reconcile-sheet id.br rev.br rows.br)
  ::
      %stale
    ::  CAS mismatch: re-reconcile cleanly against Lattice's latest rev + rows
    ::  so collaborator edits are never lost and needed Reins patches re-queue
    (reconcile-sheet id.br rev.br rows.br)
  ==
::  +reconcile-sheet: merge incoming Lattice rows into board state
::
++  reconcile-sheet
  |=  [sid=sheet-id:reins rev=@ud rows=(list sheet-row:reins)]
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)  `state
  =/  sh  (~(get by sheets) sid)
  ?~  sh  `state
  ?:  ?=(%archived status.u.sh)  `state
  ::  monotonic rev: ignore stale out-of-order rows payloads
  ?:  (lth rev rev.u.sh)  `state
  ::  filter empty padding rows (both Title and Spec blank)
  =/  non-empty-rows=(list sheet-row:reins)
    %+  skim  rows
    |=(rw=sheet-row:reins !&(=('' (trim-ws:lib title.rw)) =('' (trim-ws:lib spec.rw))))
  ::  C1: mass-deletion guard: if payload has zero data rows while this sheet
  ::  still has live non-hidden sheet cards, refuse to reconcile and set %error
  =/  live-count=@ud
    %-  lent
    %+  skim  ~(tap by tasks)
    |=  [tid=task-id:reins t=task:reins]
    =/  m  (meta-of tid t)
    &(=(sheet.m `sid) ?=(%sheet source.m) !hidden.m !removed-from-sheet.m)
  ?:  &(?=(~ non-empty-rows) (gth live-count 0))
    =/  err-sh=sheet:reins
      u.sh(status %error, last-error 'empty sheet payload; check header row')
    `state(sheets (~(put by sheets) sid err-sh))
  =/  cur-sh=sheet:reins
    u.sh(rev rev, last-sync `now.bowl, last-error '', status %active)
  =.  sheets  (~(put by sheets) sid cur-sh)
  ::  index existing cards in this sheet by short-id.
  ::  C1: include removed-from-sheet cards that already started or completed so
  ::  a temporarily missing row that reappears reconnects safely without re-running.
  =/  [by-short=(map @t task-id:reins) used-shorts=(set @t)]
    %+  roll  ~(tap by tasks)
    |=  [[tid=task-id:reins t=task:reins] [bm=(map @t task-id:reins) us=(set @t)]]
    =/  m  (meta-of tid t)
    ?.  =(sheet.m `sid)  [bm us]
    =?  us  !=('' short-id.m)  (~(put in us) short-id.m)
    ?:  =('' short-id.m)  [bm us]
    ?:  &(removed-from-sheet.m !started.m !?=(%done status.t))  [bm us]
    [(~(put by bm) short-id.m tid) us]
  =.  used-shorts  (~(uni in used-shorts) deleted-ids.cur-sh)
  ::  M6 / N6 Pass 1: group non-empty rows by trimmed non-empty ID (excluding deleted-ids)
  ::  in sheet order, choosing a single canonical winner row per known ID:
  ::  - started cards: prefer matching frozen-spec (tie-broken by row-order),
  ::    then stored row-order, then first row
  ::  - unstarted cards: prefer stored row-order, then frozen-spec, then first row
  ::  All non-winning rows sharing a known ID go into dup-rows.
  =/  id-groups=(map @t (list sheet-row:reins))
    %+  roll  (flop non-empty-rows)
    |=  [rw=sheet-row:reins acc=(map @t (list sheet-row:reins))]
    =/  cid=@t  (trim-ws:lib id.rw)
    ?:  |(=('' cid) (~(has in deleted-ids.cur-sh) cid))  acc
    (~(put by acc) cid `(list sheet-row:reins)`[rw (~(gut by acc) cid ~)])
  =/  [winner-by-row=(map @ud task-id:reins) dup-rows=(set @ud)]
    %+  roll  ~(tap by id-groups)
    |=  [[cid=@t rws=(list sheet-row:reins)] [wm=(map @ud task-id:reins) ds=(set @ud)]]
    =/  all-rws=(list sheet-row:reins)  rws
    ?~  rws  [wm ds]
    =/  hit=(unit task-id:reins)  (~(get by by-short) cid)
    ?~  hit
      ::  unknown ID: if repeated, mark copies beyond first as dup-rows
      ?~  t.rws  [wm ds]
      =/  rest-rows=(list @ud)  (turn `(list sheet-row:reins)`t.rws |=(r=sheet-row:reins row.r))
      [wm (~(gas in ds) rest-rows)]
    =/  tid=task-id:reins  u.hit
    =/  cur=task:reins     (~(got by tasks) tid)
    =/  m=task-meta:reins  (meta-of tid cur)
    =/  by-ord=(list sheet-row:reins)
      (skim all-rws |=(r=sheet-row:reins =(row.r row-order.m)))
    =/  by-spec=(list sheet-row:reins)
      ?~  frozen-spec.m  ~
      =/  ft=@t  (trim-ws:lib u.frozen-spec.m)
      (skim all-rws |=(r=sheet-row:reins =((trim-ws:lib spec.r) ft)))
    =/  win-row=@ud
      ?:  started.m
        =/  all-spec=(list sheet-row:reins)  by-spec
        ?^  by-spec
          =/  spec-ord=(list sheet-row:reins)
            (skim all-spec |=(r=sheet-row:reins =(row.r row-order.m)))
          ?^  spec-ord  row.i.spec-ord
          row.i.by-spec
        ?^  by-ord  row.i.by-ord
        row.i.rws
      ?^  by-ord   row.i.by-ord
      ?^  by-spec  row.i.by-spec
      row.i.rws
    =/  others=(list @ud)
      %+  murn  all-rws
      |=(r=sheet-row:reins ?:(=(row.r win-row) ~ `row.r))
    [(~(put by wm) win-row tid) (~(gas in ds) others)]
  =/  winner-tids=(set task-id:reins)
    (silt ~(val by winner-by-row))
  ::  helper: strip removed-from-sheet suffix on safe reappearance
  =/  clean-removed-note
    |=  n=@t
    ^-  @t
    ?:  =('Removed from source sheet' n)  ''
    =/  suf=tape  "; Removed from source sheet"
    =/  t=tape    (trip n)
    =/  lt=@ud    (lent t)
    =/  ls=@ud    (lent suf)
    ?:  &((gte lt ls) =(suf (slag (sub lt ls) t)))
      (crip (scag (sub lt ls) t))
    n
  ::  N5 / N2 / Lattice R2 N5: build O(n) [title trimmed-spec] indices once:
  ::  - unconf-idx: unconfirmed sheet cards (!id-confirmed, !removed-from-sheet),
  ::    including hidden deleted unconfirmed cards (N2) so reappearing blank-ID
  ::    rows are absorbed instead of re-minted
  ::  - started-idx: non-hidden started/done sheet cards not matched by ID in
  ::    Pass 1 (including removed-from-sheet), so a cleared ID cell reattaches
  ::    and writes back the original short-id instead of re-running finished work
  =/  unconf-idx=(map [@t @t] (list [tid=task-id:reins ord=@ud]))
    %+  roll  ~(tap by tasks)
    |=  $:  [tid=task-id:reins t=task:reins]
            ui=(map [@t @t] (list [tid=task-id:reins ord=@ud]))
        ==
    =/  m  (meta-of tid t)
    ?.  &(=(sheet.m `sid) ?=(%sheet source.m) !id-confirmed.m !removed-from-sheet.m)
      ui
    =/  k=[@t @t]  [title.m (trim-ws:lib item.t)]
    (~(put by ui) k [[tid row-order.m] (~(gut by ui) k ~)])
  =/  started-idx=(map [@t @t] (list [tid=task-id:reins ord=@ud]))
    %+  roll  ~(tap by tasks)
    |=  $:  [tid=task-id:reins t=task:reins]
            si=(map [@t @t] (list [tid=task-id:reins ord=@ud]))
        ==
    =/  m  (meta-of tid t)
    ?.  ?&  =(sheet.m `sid)
            ?=(%sheet source.m)
            |(started.m ?=(%done status.t))
            !hidden.m
            !(~(has in winner-tids) tid)
        ==
      si
    =/  k=[@t @t]  [title.m (trim-ws:lib (fall frozen-spec.m item.t))]
    (~(put by si) k [[tid row-order.m] (~(gut by si) k ~)])
  ::  helper: O(1) bucket lookup in [idx], skipping [seen] and preferring [rw-num]
  =/  pick-cand
    |=  $:  idx=(map [@t @t] (list [tid=task-id:reins ord=@ud]))
            seen=(set task-id:reins)
            rw-num=@ud
            key=[@t @t]
        ==
    ^-  (unit task-id:reins)
    =/  cands=(list [tid=task-id:reins ord=@ud])
      %+  skip  (~(gut by idx) key ~)
      |=([tid=task-id:reins *] (~(has in seen) tid))
    =/  all-cands=(list [tid=task-id:reins ord=@ud])  cands
    ?~  cands  ~
    =/  exact=(list [tid=task-id:reins ord=@ud])
      (skim all-cands |=([* ord=@ud] =(ord rw-num)))
    ?^  exact  `tid.i.exact
    `tid.i.cands
  ::  helper: cons changed task/meta facts onto reversed out list (O(n), M9)
  =/  cons-changed
    |=  $:  out=(list card)
            tid=task-id:reins
            old-t=task:reins
            new-t=task:reins
            old-m=task-meta:reins
            new-m=task-meta:reins
        ==
    ^-  (list card)
    =?  out  !=(new-t old-t)  [(emit-task [%snapshot new-t]) out]
    =?  out  !=(new-m old-m)  [(emit-meta tid new-m) out]
    out
  ::  Pass 2: apply all non-empty rows in order
  =/  step1
    =/  ts=_tasks  tasks
    =/  tm=_task-meta  task-meta
    =/  us=(set @t)  used-shorts
    =|  seen-tasks=(set task-id:reins)
    =|  bindings=(list [tid=task-id:reins rep=sheet-row:reins])
    =|  out=(list card)
    =/  dirty=?  %.n
    =/  idx=@ud  0
    =/  rem=(list sheet-row:reins)  non-empty-rows
    |-
    ^-  $:  ts=_tasks
            tm=_task-meta
            seen=(set task-id:reins)
            binds=(list [tid=task-id:reins rep=sheet-row:reins])
            out=(list card)
            dirty=?
        ==
    ?~  rem  [ts tm seen-tasks bindings out dirty]
    =/  rw=sheet-row:reins  i.rem
    =/  next
      ^-  $:  ts=_tasks
              tm=_task-meta
              us=(set @t)
              seen=(set task-id:reins)
              binds=(list [tid=task-id:reins rep=sheet-row:reins])
              out=(list card)
              dirty=?
          ==
      =/  is-ready=?  (parse-ready:lib ready.rw)
      =/  prio=@ud    (parse-priority:lib priority.rw)
      =/  rproj=@t    (trim-ws:lib project.rw)
      =/  eff-proj=@t  ?:(!=('' rproj) rproj (fall project.defaults.cur-sh ''))
      =/  rtitle=@t   (cut-chars:lib (trim-ws:lib title.rw) 200)
      =/  cell-id=@t  (trim-ws:lib id.rw)
      ::  M5 / N1: absorb rows carrying a short-id previously deleted by the owner
      ?:  &(!=('' cell-id) (~(has in deleted-ids.cur-sh) cell-id))
        =/  del-tid=(unit task-id:reins)  (~(get by by-short) cell-id)
        =/  [ntm=_task-meta nout=(list card)]
          ?~  del-tid  [tm out]
          =/  cur=(unit task:reins)  (~(get by ts) u.del-tid)
          ?~  cur  [tm out]
          =/  dm=task-meta:reins  (~(gut by tm) u.del-tid (default-task-meta:lib u.cur))
          ?:  =(row-order.dm row.rw)  [tm out]
          =/  ndm=task-meta:reins  dm(row-order row.rw)
          [(~(put by tm) u.del-tid ndm) [(emit-meta u.del-tid ndm) out]]
        :*  ts
            ntm
            us
            ?~(del-tid seen-tasks (~(put in seen-tasks) u.del-tid))
            bindings
            nout
            dirty
        ==
      ::  Known winner row matched in Pass 1
      =/  win=(unit task-id:reins)  (~(get by winner-by-row) row.rw)
      ?^  win
        =/  tid=task-id:reins  u.win
        =/  cur=task:reins     (~(got by ts) tid)
        =/  m=task-meta:reins  (~(gut by tm) tid (default-task-meta:lib cur))
        =/  reattached=?       removed-from-sheet.m
        =/  base-m=task-meta:reins
          ?.  reattached  m(id-confirmed %.y)
          m(id-confirmed %.y, removed-from-sheet %.n, note (clean-removed-note note.m))
        =/  [nt=task:reins nm=task-meta:reins]
          ?.  started.base-m
            ::  unstarted: update fields; respect owner-parked hold (Minor 3)
            =/  eff-ready=?
              ?:  !is-ready  %.n
              !owner-parked.base-m
            =/  next-op=?
              ?:  !is-ready  %.n
              owner-parked.base-m
            =/  tst=task-status:reins
              ?:  &(eff-ready ?=(%parked status.cur))  %open
              ?:  &(!eff-ready ?=(%open status.cur))   %parked
              status.cur
            =/  qat=(unit @da)
              ?:  eff-ready  ?~(queued-at.base-m `now.bowl queued-at.base-m)
              ~
            :-  cur(project eff-proj, item spec.rw, status tst)
            %=  base-m
              title         rtitle
              priority      prio
              row-order     row.rw
              ready         eff-ready
              draft         !eff-ready
              queued-at     qat
              row-project   rproj
              owner-parked  next-op
            ==
          ::  already started or completed: NEVER alter frozen-spec, item, status, ready, or draft
          =/  fspec=@t  (fall frozen-spec.base-m item.cur)
          =/  same=?    =((trim-ws:lib spec.rw) (trim-ws:lib fspec))
          ?:  same
            =/  nnote=@t
              ?:  =(note.base-m 'Spec edited in sheet after work started; flagged for follow-up')
                ''
              note.base-m
            :-  cur
            base-m(row-order row.rw, title rtitle, sheet-spec ~, spec-edited %.n, note nnote)
          ::  spec differs from frozen-spec: flag for follow-up, NEVER inject into session
          =/  already-acked=?  &(spec-edit-acked.base-m =(`spec.rw sheet-spec.base-m))
          ?:  already-acked
            [cur base-m(row-order row.rw, title rtitle)]
          :-  cur
          %=  base-m
            row-order        row.rw
            title            rtitle
            sheet-spec       `spec.rw
            spec-edited      %.y
            spec-edit-acked  %.n
            note             'Spec edited in sheet after work started; flagged for follow-up'
          ==
        :*  (~(put by ts) tid nt)
            (~(put by tm) tid nm)
            us
            (~(put in seen-tasks) tid)
            [[tid rw] bindings]
            (cons-changed out tid cur nt m nm)
            dirty
        ==
      ::  Duplicate copy-pasted ID row (M6) or blank/unknown ID row (C2 / N2 / N5)
      =/  is-dup=?  (~(has in dup-rows) row.rw)
      =/  rkey=[@t @t]  [rtitle (trim-ws:lib spec.rw)]
      ::  Before minting a new card, match an existing unconfirmed card in this sheet
      ::  by (title, trimmed-spec), preferring row-order, to survive CAS stale races
      ::  and absorb deleted unconfirmed cards (C2 / N2 / N5)
      =/  unconf=(unit task-id:reins)
        (pick-cand unconf-idx seen-tasks row.rw rkey)
      ?^  unconf
        =/  tid=task-id:reins  u.unconf
        =/  cur=task:reins     (~(got by ts) tid)
        =/  m=task-meta:reins  (~(gut by tm) tid (default-task-meta:lib cur))
        ::  N2: hidden deleted unconfirmed card -> absorb without re-minting or running
        ?:  hidden.m
          =/  [ntm=_task-meta nout=(list card)]
            ?:  =(row-order.m row.rw)  [tm out]
            =/  nm=task-meta:reins  m(row-order row.rw)
            [(~(put by tm) tid nm) [(emit-meta tid nm) out]]
          [ts ntm us (~(put in seen-tasks) tid) bindings nout dirty]
        =/  [nt=task:reins nm=task-meta:reins]
          ?:  is-dup
            :-  cur(project eff-proj, item spec.rw, status %parked)
            %=  m
              title         rtitle
              priority      prio
              row-order     row.rw
              draft         %.y
              ready         %.n
              queued-at     ~
              row-project   rproj
              owner-parked  is-ready
              note          'copied row: confirm and set Ready again'
            ==
          =/  eff-ready=?
            ?:  !is-ready  %.n
            !owner-parked.m
          =/  next-op=?
            ?:  !is-ready  %.n
            owner-parked.m
          =/  tst=task-status:reins
            ?:  &(eff-ready ?=(%parked status.cur))  %open
            ?:  &(!eff-ready ?=(%open status.cur))   %parked
            status.cur
          =/  qat=(unit @da)
            ?:  eff-ready  ?~(queued-at.m `now.bowl queued-at.m)
            ~
          :-  cur(project eff-proj, item spec.rw, status tst)
          %=  m
            title         rtitle
            priority      prio
            row-order     row.rw
            ready         eff-ready
            draft         !eff-ready
            queued-at     qat
            row-project   rproj
            owner-parked  next-op
          ==
        :*  (~(put by ts) tid nt)
            (~(put by tm) tid nm)
            us
            (~(put in seen-tasks) tid)
            [[tid rw] bindings]
            (cons-changed out tid cur nt m nm)
            %.y
        ==
      ::  Lattice R2 N5: blank-ID row matching an unmatched started/done card by
      ::  (title, frozen-spec) reattaches and writes back original short-id
      =/  reattach=(unit task-id:reins)
        ?.  &(!is-dup =('' cell-id))  ~
        (pick-cand started-idx seen-tasks row.rw rkey)
      ?^  reattach
        =/  tid=task-id:reins  u.reattach
        =/  cur=task:reins     (~(got by ts) tid)
        =/  m=task-meta:reins  (~(gut by tm) tid (default-task-meta:lib cur))
        =/  base-m=task-meta:reins
          ?.  removed-from-sheet.m  m
          m(removed-from-sheet %.n, note (clean-removed-note note.m))
        =/  nnote=@t
          ?:  =(note.base-m 'Spec edited in sheet after work started; flagged for follow-up')
            ''
          note.base-m
        =/  nm=task-meta:reins
          %=  base-m
            row-order    row.rw
            title        rtitle
            sheet-spec   ~
            spec-edited  %.n
            note         nnote
          ==
        :*  (~(put by ts) tid cur)
            (~(put by tm) tid nm)
            us
            (~(put in seen-tasks) tid)
            [[tid rw] bindings]
            (cons-changed out tid cur cur m nm)
            %.y
        ==
      ::  Mint fresh card: unconfirmed (id-confirmed=%.n) until Lattice confirms ID!
      ::  M6: duplicate copies ALWAYS mint as %parked drafts regardless of Ready cell.
      =/  tid=task-id:reins
        (sham [eny.bowl now.bowl %sheet-row sid row.rw idx title.rw spec.rw])
      =/  short=@t       (short-card-id:lib tid us)
      =/  eff-ready=?    ?:(is-dup %.n is-ready)
      =/  tst=task-status:reins  ?:(eff-ready %open %parked)
      =/  nt=task:reins
        :*  tid
            eff-proj
            spec.rw
            [(fall host.defaults.cur-sh our.bowl) agent.defaults.cur-sh model.defaults.cur-sh]
            ''
            tst
            now.bowl
            our.bowl
            ~
            ~
        ==
      =/  nm=task-meta:reins
        :*  %sheet
            `sid
            short
            rtitle
            prio
            row.rw
            !eff-ready
            eff-ready
            %.n
            ~
            ~
            %.n
            %.n
            %.n
            %.n
            '{}'
            ?:(eff-ready `now.bowl ~)
            ?:(is-dup 'copied row: confirm and set Ready again' '')
            %.n
            rproj
            ?:(is-dup is-ready %.n)
        ==
      :*  (~(put by ts) tid nt)
          (~(put by tm) tid nm)
          (~(put in us) short)
          (~(put in seen-tasks) tid)
          [[tid rw] bindings]
          [(emit-meta tid nm) (emit-task [%snapshot nt]) out]
          %.y
      ==
    %=  $
      rem         t.rem
      idx         +(idx)
      ts          ts.next
      tm          tm.next
      us          us.next
      seen-tasks  seen.next
      bindings    binds.next
      out         out.next
      dirty       dirty.next
    ==
  ::  row deletions: sheet-backed cards belonging to [sid] missing from seen.step1
  ::  (never touch %manual follow-up cards linked to the sheet, Minor 6)
  =/  step2
    =/  ts2=_tasks  ts.step1
    =/  tm2=_task-meta  tm.step1
    =/  out2=(list card)  out.step1
    =/  all=(list [tid=task-id:reins t=task:reins])  ~(tap by ts2)
    |-  ^-  [ts=_tasks tm=_task-meta out=(list card)]
    ?~  all  [ts2 tm2 out2]
    =/  tid  tid.i.all
    =/  cur  t.i.all
    =/  m  (~(gut by tm2) tid (default-task-meta:lib cur))
    ?.  ?&  =(sheet.m `sid)
            ?=(%sheet source.m)
            !(~(has in seen.step1) tid)
            !removed-from-sheet.m
        ==
      $(all t.all)
    ?.  started.m
      ::  unstarted deleted row -> cancelled + hidden
      =/  nt=task:reins  cur(status %cancelled)
      =/  nm=task-meta:reins  m(hidden %.y, removed-from-sheet %.y, ready %.n)
      %=  $
        all   t.all
        ts2   (~(put by ts2) tid nt)
        tm2   (~(put by tm2) tid nm)
        out2  (cons-changed out2 tid cur nt m nm)
      ==
    ::  started deleted row -> preserve status, session, frozen-spec, results; mark removed
    =/  nnote=@t
      ?:  =('' note.m)  'Removed from source sheet'
      (cut-chars:lib (cat 3 note.m '; Removed from source sheet') 300)
    =/  nm=task-meta:reins  m(removed-from-sheet %.y, note nnote)
    %=  $
      all   t.all
      tm2   (~(put by tm2) tid nm)
      out2  [(emit-meta tid nm) out2]
    ==
  =.  tasks      ts.step2
  =.  task-meta  tm.step2
  ::  advance workstream scheduler up to sheet concurrency
  =^  ac  state  (advance-sheet sid)
  ::  compare normalized desired Reins-owned cells (ID, Status, Notes) against
  ::  normalized reported row values so patching always converges (Minor 2)
  =/  needs-patch=?
    ?|  dirty.step1
        %+  lien  binds.step1
        |=  [tid=task-id:reins rep=sheet-row:reins]
        =/  cur  (~(get by tasks) tid)
        ?~  cur  %.n
        =/  m  (meta-of tid u.cur)
        ?|  !=(short-id.m (trim-ws:lib id.rep))
            !=((sheet-status-label u.cur m) (clean-sheet-cell:lib status.rep 64))
            !=((sheet-notes-label tid u.cur m) (clean-sheet-cell:lib notes.rep 1.000))
        ==
    ==
  =^  pc  state
    ?.  needs-patch  `state
    (mark-sheet-dirty sid)
  [:(weld (flop out.step2) ac pc) state]
::  +dispatchable-hosts: active, online, harness-up, non-watcher hosts
::
++  dispatchable-hosts
  ^-  (list [ship host-report:reins])
  =/  remote=(list [ship host-report:reins])
    %+  murn  ~(tap by reports)
    |=  [w=ship hr=host-report:reins]
    =/  d  (~(get by devices) w)
    ?.  ?&(?=(^ d) online.u.d ?=(%up harness.u.d))  ~
    `[w hr]
  =/  all=(list [w=ship hr=host-report:reins])
    ?.  ?=(%up harness)  remote
    [[our.bowl own-report] remote]
  %+  skim  all
  |=  [w=ship *]
  &(!?=(%watcher (role-of w)) ?=(%active (state-of w)))
::  +resolve-sheet-target: resolve [host cwd] or explanatory note for [proj]
::
++  resolve-sheet-target
  |=  [proj=@t d=sheet-defaults:reins hosts=(list [=ship hr=host-report:reins])]
  ^-  (each [=ship cwd=@t] @t)
  ?^  host.d
    =/  pin=ship  u.host.d
    =/  hit=(list [=ship hr=host-report:reins])
      (skim hosts |=([w=ship *] =(w pin)))
    ?~  hit  [%| 'waiting: machine unavailable']
    =/  ps=(list project-info:reins)
      (skim projects.hr.i.hit |=(p=project-info:reins =(name.p proj)))
    ?~  ps  [%| (cat 3 'no active machine has project ' proj)]
    [%& pin path.i.ps]
  =/  ranked=(list machine-rank:reins)  (rank-machines:lib proj hosts)
  ?~  ranked  [%| (cat 3 'no active machine has project ' proj)]
  [%& ship.i.ranked path.i.ranked]
::  +advance-all-sheets: run +advance-sheet across every active sheet
::
++  advance-all-sheets
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)  `state
  =/  ids=(list sheet-id:reins)
    %+  murn  ~(val by sheets)
    |=(s=sheet:reins ?.(?=(%active status.s) ~ `id.s))
  =|  out=(list card)
  |-  ^-  (quip card _state)
  ?~  ids  [out state]
  =^  c  state  (advance-sheet i.ids)
  $(ids t.ids, out (weld out c))
::  +advance-sheet: strict workstream-wide concurrency scheduler
::
++  advance-sheet
  |=  sid=sheet-id:reins
  ^-  (quip card _state)
  ?.  =(task-host `our.bowl)  `state
  =/  sh  (~(get by sheets) sid)
  ?~  sh  `state
  ?.  &(?=(%active status.u.sh) ?=(~ archived.u.sh))  `state
  ::  occupied slots = ALL open + started cards with a bound session in this sheet
  ::  across ALL projects (Working, Needs you, AND Review all hold their slot until
  ::  Done/Cancelled/Parked; a reopened started card with session=~ waits in elig)
  =/  occupied=@ud
    %-  lent
    %+  skim  ~(tap by tasks)
    |=  [tid=task-id:reins t=task:reins]
    =/  m  (meta-of tid t)
    &(=(sheet.m `sid) ?=(%open status.t) started.m ?=(^ session.t))
  =/  conc=@ud  (max 1 concurrency.u.sh)
  =/  free=@ud  ?:((gte occupied conc) 0 (sub conc occupied))
  ?:  =(0 free)  `state
  ::  eligible Ready + ID-confirmed cards in this sheet (unstarted or reopened unbound)
  =/  elig=(list [t=task:reins m=task-meta:reins])
    %+  murn  ~(tap by tasks)
    |=  [tid=task-id:reins t=task:reins]
    =/  m  (meta-of tid t)
    ?.  ?&  =(sheet.m `sid)
            ?=(%open status.t)
            ready.m
            !draft.m
            id-confirmed.m
            !hidden.m
            !removed-from-sheet.m
            |(!started.m ?=(~ session.t))
        ==
      ~
    `[t m]
  ?~  elig  `state
  ::  sort ascending by (priority, row-order, queued-at, created, id)
  =/  sorted=(list [t=task:reins m=task-meta:reins])
    %+  sort  elig
    |=  [a=[t=task:reins m=task-meta:reins] b=[t=task:reins m=task-meta:reins]]
    ?.  =(priority.m.a priority.m.b)    (lth priority.m.a priority.m.b)
    ?.  =(row-order.m.a row-order.m.b)  (lth row-order.m.a row-order.m.b)
    =/  qa=@da  (fall queued-at.m.a created.t.a)
    =/  qb=@da  (fall queued-at.m.b created.t.b)
    ?.  =(qa qb)                        (lth qa qb)
    ?.  =(created.t.a created.t.b)      (lth created.t.a created.t.b)
    (lth id.t.a id.t.b)
  =/  hosts=(list [=ship hr=host-report:reins])  dispatchable-hosts
  =|  out=(list card)
  =/  dirty=?  %.n
  |-  ^-  (quip card _state)
  ?:  |(=(0 free) ?=(~ sorted))
    =^  pc  state
      ?.  dirty  `state
      (mark-sheet-dirty sid)
    [(weld out pc) state]
  =/  [cur=task:reins m=task-meta:reins]  i.sorted
  ::  Minor 4: resolve sheet default dynamically when raw sheet Project cell is blank
  =/  eff-proj=@t
    ?:  ?=(%sheet source.m)
      ?:(!=('' row-project.m) row-project.m (fall project.defaults.u.sh ''))
    =/  rp=@t  (trim-ws:lib project.cur)
    ?:(!=('' rp) rp (fall project.defaults.u.sh ''))
  ?:  =('' eff-proj)
    =/  msg=@t  'missing project: set Project column or sheet default'
    ::  Minor 1: skip re-emitting / re-dirtying when blocked note is unchanged
    ?:  =(note.m msg)
      $(sorted t.sorted)
    =/  nm=task-meta:reins  m(note msg)
    =.  task-meta  (~(put by task-meta) id.cur nm)
    =.  out  (snoc out (emit-meta id.cur nm))
    $(sorted t.sorted, dirty %.y)
  =/  tgt  (resolve-sheet-target eff-proj defaults.u.sh hosts)
  ?:  ?=(%| -.tgt)
    ::  Minor 1: skip re-emitting / re-dirtying when blocked note is unchanged
    ?:  =(note.m p.tgt)
      $(sorted t.sorted)
    =/  nm=task-meta:reins  m(note p.tgt)
    =.  task-meta  (~(put by task-meta) id.cur nm)
    =.  out  (snoc out (emit-meta id.cur nm))
    $(sorted t.sorted, dirty %.y)
  =/  [host=ship cwd=@t]  p.tgt
  =/  opts=@t  (sheet-task-opts:lib defaults.u.sh eff-proj id.cur (gth conc 1))
  =/  s-id=sid:reins
    [our.bowl (sham [eny.bowl now.bowl %sheet-start id.cur ~(wyt by hosted) ~(wyt by mirrored)])]
  ::  preserve existing frozen-spec when restarting a reopened started card
  =/  nm=task-meta:reins
    %=  m
      started      %.y
      frozen-spec  ?~(frozen-spec.m `item.cur frozen-spec.m)
      opts         opts
      note         ''
    ==
  =/  nt=task:reins
    %=  cur
      project        eff-proj
      assignee       [host agent.defaults.u.sh model.defaults.u.sh]
      cwd            cwd
      session        `s-id
      last-prompted  `now.bowl
    ==
  =/  prompt=@t  (sheet-task-prompt:lib nt nm)
  =^  c1  state  (drive [host %start-session s-id agent.defaults.u.sh cwd opts])
  =^  c2  state  (handle-do [host %send-turn s-id prompt ~])
  =.  tasks      (~(put by tasks) id.cur nt)
  =.  task-meta  (~(put by task-meta) id.cur nm)
  =.  out  :(weld out c1 c2 ~[(emit-task [%snapshot nt]) (emit-meta id.cur nm)])
  $(sorted t.sorted, free (dec free), dirty %.y)
--
