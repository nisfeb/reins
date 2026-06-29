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
      [%watch-device =ship]
      [%set-task-host host=(unit ship)]
      [%set-tick interval=(unit @dr)]
  ==
::  task-admin: the task-manager subset of admin (Task 2 wiring)
+$  task-admin
  $%  [%set-task-host host=(unit ship)]
      [%set-tick interval=(unit @dr)]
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
::  task manager: synced to-do list across the cluster
::
::  task id: minted by the creator, unique without coordination (like sid.key)
+$  task-id  @uv
::  who a task targets: a device, an agent on it, and a model
+$  assignee  [device=ship agent=@ta model=@t]
+$  task-status  ?(%open %done %cancelled)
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
      [%set-status id=task-id status=task-status]
      [%delete id=task-id]
  ==
::  fact on /tasks, mark %reins-task-update
+$  task-update
  $%  [%snapshot =task]
      [%removed id=task-id]
  ==
--
