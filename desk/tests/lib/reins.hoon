/-  sur=reins
/+  *test, reins
|%
+$  state-1-replica
  $:  %1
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
  ==
::  the completion-contract prompt builders: the first prompt carries the item
::  AND the token instruction; the nudge carries the token and the item but is
::  a different (shorter, status-check) message.
++  test-task-prompts-carry-contract
  =/  t=task:sur
    :*  `@uv`0v1  'proj'  'do the thing'  [~zod ~.echo '']  '/tmp'
        %open  `@da`~2024.1.1  ~zod  ~  ~
    ==
  =/  first  (trip (task-first-prompt:reins t))
  =/  nudge  (trip (task-nudge:reins t))
  =/  token  (trip (done-token-for:reins `@uv`0v1))
  ;:  weld
    (expect !>(?=(^ (find "do the thing" first))))
    (expect !>(?=(^ (find token first))))
    (expect !>(?=(^ (find "do the thing" nudge))))
    (expect !>(?=(^ (find token nudge))))
    (expect !>(!=(first nudge)))
    ::  its own token, not the old shared one, nor another task's
    (expect !>(?=(~ (find (trip done-token:reins) first))))
    (expect !>(!=((done-token-for:reins 0v1) (done-token-for:reins 0v2))))
  ==
::
::  a seq in a path, dotted as Hoon writes it or plain as older clients do
++  test-de-seq
  ;:  weld
    (expect-eq !>(`(unit @ud)``1.502) !>((de-seq:reins ~.1.502)))
    (expect-eq !>(`(unit @ud)``1.502) !>((de-seq:reins ~.1502)))
    (expect-eq !>(`(unit @ud)``7) !>((de-seq:reins ~.7)))
    (expect-eq !>(`(unit @ud)`~) !>((de-seq:reins ~.x2)))
  ==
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
::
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
:: an error event's sid is optional: with one it names the session,
::  without one (an older harness) it names none
++  test-de-h-event-error-sid
  =/  mk
    |=  extra=(list [@t json])
    ^-  json
    [%o (malt (weld ~[['type' [%s 'error']] ['reqId' [%s 'r1']] ['msg' [%s 'unknown agent']]] extra))]
  ;:  weld
    %+  expect-eq
      !>  `(unit h-event:reins)``[%error 'r1' 'unknown agent' `[~zod 0v1]]
      !>  (de-h-event:reins (mk ~[['sid' (en-sid:reins [~zod 0v1])]]))
    %+  expect-eq
      !>  `(unit h-event:reins)``[%error 'r1' 'unknown agent' ~]
      !>  (de-h-event:reins (mk ~))
  ==
::  F2: a %status event parses its optional git object; absent → ~
++  test-de-h-event-status-git
  =/  git=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['branch' [%s 'main']]
        ['ahead' [%n '2']]
        ['behind' [%n '0']]
        ['dirty' [%n '3']]
        ['commits' [%n '1']]
    ==
  =/  with=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['type' [%s 'status']]
        ['sid' (en-sid:reins [~zod 0v1])]
        ['status' [%s 'running']]
        ['detail' [%s 'git']]
        ['git' git]
    ==
  =/  bare=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['type' [%s 'status']]
        ['sid' (en-sid:reins [~zod 0v1])]
        ['status' [%s 'running']]
        ['detail' [%s 'turn done']]
    ==
  ;:  weld
    %+  expect-eq
      !>  `(unit h-event:reins)``[%status [~zod 0v1] %running 'git' `[branch='main' ahead=2 behind=0 dirty=3 commits=1] ~]
      !>  (de-h-event:reins with)
    %+  expect-eq
      !>  `(unit h-event:reins)``[%status [~zod 0v1] %running 'turn done' ~ ~]
      !>  (de-h-event:reins bare)
  ==
::  F3: a %status event parses its optional attention reason; absent → ~,
::  '' (a clear on turn start) → `'', a reason → that reason
++  test-de-h-event-status-attention
  =/  mk
    |=  pairs=(list [@t json])
    ^-  json
    :-  %o
    %-  malt
    %+  weld
      ^-  (list [@t json])
      :~  ['type' [%s 'status']]
          ['sid' (en-sid:reins [~zod 0v1])]
          ['status' [%s 'running']]
          ['detail' [%s 'needs-attention']]
      ==
    pairs
  ;:  weld
    %+  expect-eq
      !>  `(unit h-event:reins)``[%status [~zod 0v1] %running 'needs-attention' ~ `'stuck']
      !>  (de-h-event:reins (mk ~[['attention' [%s 'stuck']]]))
    %+  expect-eq
      !>  `(unit h-event:reins)``[%status [~zod 0v1] %running 'needs-attention' ~ `'']
      !>  (de-h-event:reins (mk ~[['attention' [%s '']]]))
    %+  expect-eq
      !>  `(unit h-event:reins)``[%status [~zod 0v1] %running 'needs-attention' ~ ~]
      !>  (de-h-event:reins (mk ~))
  ==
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
        `[%hello 1 ~['claude-code'] ~[[%claude-code 'claude-code' 'Claude Code' '{}']] ~ ~]
    !>  (de-h-event:reins body)
::
::  a start tells the harness the desk's protocol (a shell needs 10)
++  test-en-harness-req-start-carries-protocol
  =/  cmd=command:reins  [%start-session [~zod 0v1] %shell '/tmp' '{}']
  =/  jon  (en-harness-req:reins cmd)
  ?>  ?=([%o *] jon)
  %+  expect-eq
    !>  `(unit json)``(numb:enjs:format protocol:reins)
  !>  (~(get by p.jon) 'protocol')
::  a host's schedule survives the trip to its controllers; junk does not
++  test-tick-schedule-round-trips
  =/  at=@da  (unix-da:reins 1.800.000.000)
  ;:  weld
    %+  expect-eq  !>(`[`~h1 `at])
    !>((de-tick:reins (en-tick:reins `~h1 `at)))
    %+  expect-eq  !>(`[~ ~])
    !>((de-tick:reins (en-tick:reins ~ ~)))
    %+  expect-eq  !>(~)
    !>((de-tick:reins (pairs:enjs:format ~[['tick' s+'soon'] ['nextTick' ~]])))
    %+  expect-eq  !>(~)
    !>((de-tick:reins [%s 'x']))
  ==
::  a session's turn state is its last turn mark; none is unknown
++  test-turn-state
  =/  w  [%output '{"turn":"working"}']
  =/  i  [%output '{"turn":"idle"}']
  =/  t  [%output '{"text":"hi"}']
  ;:  weld
    %+  expect-eq  !>(`(unit ?)`~)
    !>((turn-state:reins ~[[1 t] [0 [%status %running '']]]))
    %+  expect-eq  !>(`(unit ?)``&)
    !>((turn-state:reins `(list [@ud event:sur])`~[[2 t] [1 w] [0 i]]))
    %+  expect-eq  !>(`(unit ?)``|)
    !>((turn-state:reins `(list [@ud event:sur])`~[[3 [%status %running 'turn done']] [2 i] [1 w]]))
    ::  a turn the harness marked unknown (silent too long) is unknown
    %+  expect-eq  !>(`(unit ?)`~)
    !>((turn-state:reins `(list [@ud event:sur])`~[[2 [%output '{"turn":"unknown"}']] [1 w]]))
  ==
::  an injected turn goes to the harness as a send with inject set
++  test-en-harness-req-inject
  =/  jon  (en-harness-req:reins [%inject-turn [~zod 0v1] 'now' ~])
  ?>  ?=([%o *] jon)
  ;:  weld
    (expect-eq !>(`(unit json)``s+'send') !>((~(get by p.jon) 'action')))
    (expect-eq !>(`(unit json)``s+'now') !>((~(get by p.jon) 'text')))
    (expect-eq !>(`(unit json)``b+&) !>((~(get by p.jon) 'inject')))
  ==
::  a client's queue pokes parse
++  test-de-seen-do
  =/  p  |=(t=@t (de-seen-do:reins (need (de:json:html t))))
  ;:  weld
    %+  expect-eq  !>(`(unit seen-do:sur)``[[~zod 0v1] 1.796.924.153])
    !>((p '{"sid":{"controller":"~zod","key":"0v1"},"active":1796924153}'))
    %+  expect-eq  !>(`(unit seen-do:sur)`~)
    !>((p '{"sid":{"controller":"~zod","key":"0v1"}}'))
    %+  expect-eq  !>(`(unit seen-do:sur)`~)
    !>((p '{"active":5}'))
  ==
++  test-de-queue-do
  =/  sj  '{"controller":"~zod","key":"0v1"}'
  =/  p  |=(t=@t (de-queue-do:reins (need (de:json:html t))))
  ;:  weld
    %+  expect-eq  !>(`(unit queue-do:sur)``[%send [~zod 0v1] 'hi' ~ & ''])
    !>((p (crip "\{\"action\":\"send\",\"sid\":{(trip sj)},\"text\":\"hi\",\"now\":true}")))
    %+  expect-eq  !>(`(unit queue-do:sur)``[%send [~zod 0v1] 'hi' ~ | 'c-7'])
    !>((p (crip "\{\"action\":\"send\",\"sid\":{(trip sj)},\"text\":\"hi\",\"cid\":\"c-7\"}")))
    %+  expect-eq  !>(`(unit queue-do:sur)``[%move [~zod 0v1] 0v7 2])
    !>((p (crip "\{\"action\":\"move\",\"sid\":{(trip sj)},\"id\":\"0v7\",\"to\":2}")))
    %+  expect-eq  !>(`(unit queue-do:sur)`~)
    !>((p '{"action":"nope"}'))
  ==
::  a queue for clients: each message's id, client id, text, image count,
::  time, and whether it is being sent
++  test-en-queue
  =/  q=(list queued:sur)  ~[[0v7 'hi' ~ ~1970.1.1 'c-1']]
  =/  j  (en-queue:reins [~zod 0v1] q `0v7 ~)
  =/  want=json
    %-  need  %-  de:json:html
    '{"sid":{"controller":"~zod","key":"0v1"},"queue":[{"id":"0v7","cid":"c-1","text":"hi","images":0,"at":0,"sending":true,"held":false}]}'
  ;:  weld
    (expect-eq !>(want) !>(j))
    ::  held: its host gave no answer, it may have landed
    =/  k  (en-queue:reins [~zod 0v1] q ~ `0v7)
    %+  expect-eq
      !>  %-  need  %-  de:json:html
          '{"sid":{"controller":"~zod","key":"0v1"},"queue":[{"id":"0v7","cid":"c-1","text":"hi","images":0,"at":0,"sending":false,"held":true}]}'
    !>(k)
  ==
++  test-en-harness-req-send
  =/  cmd=command:reins  [%send-turn [~zod 0v1] 'hello there' ~]
  =/  jon  (en-harness-req:reins cmd)
  =/  got  (de-env:reins (en-env:reins 'x' 'req' jon))
  ?>  ?=(^ got)
  =/  body  body.u.got
  ?>  ?=([%o *] body)
  ;:  weld
    %+  expect-eq
      !>  `json`[%s 'send']
    !>  (~(got by p.body) 'action')
  ::
    %+  expect-eq
      !>  `json`[%s 'hello there']
    !>  (~(got by p.body) 'text')
  ==
::
++  test-en-update-seq-text-roundtrip
  =/  u=update:sur  [[~zod 0v1] 1.000 [%output 'x']]
  =/  txt  (en:json:html (en-update:reins u))
  =/  jon  (need (de:json:html txt))
  ?>  ?=([%o *] jon)
  =/  sq  (~(got by p.jon) 'seq')
  ?>  ?=([%n *] sq)
  %+  expect-eq
    !>  `@ud`1.000
    !>  (rash p.sq dem)
::
++  test-de-h-event-drops-bad-agent-id
  =/  agent=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['id' [%s 'My Agent!']]
        ['type' [%s 'claude-code']]
        ['name' [%s 'Bad']]
        ['meta' [%s '{}']]
    ==
  =/  body=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['type' [%s 'inventory']]
        ['agents' [%a agent ~]]
    ==
  %+  expect-eq
    !>  `(unit h-event:reins)``[%inventory ~]
    !>  (de-h-event:reins body)
::
++  test-de-command-rejects-bad-agent-id
  =/  cmd=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'start-session']]
        ['sid' (en-sid:reins [~zod 0v1])]
        ['agentId' [%s 'Bad Id!']]
    ==
  %+  expect-eq
    !>  ~
    !>  (de-command:reins cmd)
::
++  test-de-h-event-rejects
  =/  unknown=json
    [%o (malt ~[['type' [%s 'nonsense']]])]
  =/  bad-sid=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['type' [%s 'output']]
        ['sid' [%s 'nope']]
        ['content' [%s 'x']]
    ==
  =/  bad-status=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['type' [%s 'status']]
        ['sid' (en-sid:reins [~zod 0v1])]
        ['status' [%s 'starting']]
    ==
  =/  bad-hello=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['type' [%s 'hello']]
        ['version' [%s '1']]
    ==
  ;:  weld
    %+  expect-eq  !>(~)
    !>  (de-h-event:reins unknown)
  ::
    %+  expect-eq  !>(~)
    !>  (de-h-event:reins bad-sid)
  ::
    %+  expect-eq  !>(~)
    !>  (de-h-event:reins bad-status)
  ::
    %+  expect-eq  !>(~)
    !>  (de-h-event:reins bad-hello)
  ==
::
++  test-de-do
  =/  s  (en-sid:reins [~zod 0v1])
  =/  start=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'start-session']]
        ['sid' s]
        ['agentId' [%s 'echo']]
    ==
  =/  no-sid=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'start-session']]
        ['agentId' [%s 'echo']]
    ==
  =/  unknown=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'frobnicate']]
        ['sid' s]
    ==
  =/  perm-yes=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'answer-permission']]
        ['sid' s]
        ['reqId' [%s 'r1']]
        ['verdict' [%s 'yes']]
    ==
  =/  perm-deny=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'answer-permission']]
        ['sid' s]
        ['reqId' [%s 'r1']]
        ['verdict' [%s 'deny']]
    ==
  =/  wrap
    |=  [host=@t cmd=json]
    ^-  json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    ~[['host' [%s host]] ['command' cmd]]
  ;:  weld
    %+  expect-eq
      !>  ^-  (unit do:sur)
          `[~tyr %start-session [~zod 0v1] ~.echo '' '{}']
    !>  (de-do:reins (wrap '~tyr' start))
  ::
    %+  expect-eq  !>(~)
    !>  (de-do:reins (wrap '~tyr' no-sid))
  ::
    %+  expect-eq  !>(~)
    !>  (de-do:reins (wrap 'xyz' start))
  ::
    %+  expect-eq  !>(~)
    !>  (de-do:reins (wrap '~tyr' unknown))
  ::
    %+  expect-eq  !>(~)
    !>  (de-do:reins (wrap '~tyr' perm-yes))
  ::
    %+  expect-eq
      !>  ^-  (unit do:sur)
          `[~tyr %answer-permission [~zod 0v1] 'r1' %deny]
    !>  (de-do:reins (wrap '~tyr' perm-deny))
  ==
::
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
::
::  owners (protocol 21): own and disown here, or on a machine we control
++  test-de-admin-owners
  =/  mk
    |=  l=(list [@t json])
    (de-admin:reins [%o (malt l)])
  ;:  weld
    %+  expect-eq  !>(`(unit admin:reins)``[%own ~tyr])
    !>((mk ~[['action' s+'own'] ['ship' s+'~tyr']]))
  ::
    %+  expect-eq  !>(`(unit admin:reins)``[%disown ~tyr])
    !>((mk ~[['action' s+'disown'] ['ship' s+'~tyr']]))
  ::
    %+  expect-eq  !>(`(unit admin:reins)``[%owners-on ~nec [%own ~tyr]])
    !>((mk ~[['action' s+'own'] ['ship' s+'~tyr'] ['host' s+'~nec']]))
  ::
    %+  expect-eq  !>(`(unit admin:reins)``[%owners-on ~nec [%disown ~tyr]])
    !>((mk ~[['action' s+'disown'] ['ship' s+'~tyr'] ['host' s+'~nec']]))
  ::
    %+  expect-eq  !>(`(unit admin:reins)``[%accept-copy ~tyr])
    !>((mk ~[['action' s+'accept-copy'] ['ship' s+'~tyr']]))
  ::
    %+  expect-eq  !>(`(unit admin:reins)``[%copy-to ~tyr])
    !>((mk ~[['action' s+'copy-to'] ['ship' s+'~tyr']]))
  ::  a bad ship or a bad host is refused
    %+  expect-eq  !>(`(unit admin:reins)`~)
    !>((mk ~[['action' s+'own'] ['ship' s+'xyz']]))
  ::
    %+  expect-eq  !>(`(unit admin:reins)`~)
    !>((mk ~[['action' s+'own'] ['ship' s+'~tyr'] ['host' s+'xyz']]))
  ==
::  the owners fact round trips, and a plain object is not one
++  test-owners-fact-round-trips
  =/  v=owner-view:sur  [(sy ~[~zod ~nec]) (sy ~[~bud])]
  ;:  weld
    %+  expect-eq  !>(`(unit owner-view:sur)``v)
    !>((de-owners-fact:reins (en-owners-fact:reins v)))
  ::
    %+  expect-eq  !>(`(unit owner-view:sur)`~)
    !>((de-owners-fact:reins (en-owner-view:reins v)))
  ::
    %+  expect-eq  !>(`(unit owner-view:sur)`~)
    !>((de-owners-fact:reins s+'x'))
  ==
::  /x/devices tells who owns each machine, null until it said
++  test-en-devices-carries-owners
  =/  v=owner-view:sur  [(sy ~[~zod ~nec]) (sy ~[~bud])]
  =/  j
    %:  en-devices:reins
      ~zod  %active  (my ~[[~nec v]])
      ~[[~nec & %up %active] [~bud | %unknown %active]]
      ~  ~
    ==
  ?>  ?=([%o *] j)
  =/  ds  (~(got by p.j) 'devices')
  ?>  ?=([%a [%o *] [%o *] ~] ds)
  ;:  weld
    %+  expect-eq  !>(`(unit json)``(en-owner-view:reins v))
    !>((~(get by p.i.p.ds) 'owners'))
  ::
    %+  expect-eq  !>(`(unit json)``~)
    !>((~(get by p.i.t.p.ds) 'owners'))
  ==
::  a harness's CLI start may name the session it ran in (protocol 21)
++  test-de-h-event-do-start-parent
  =/  mk
    |=  extra=(list [@t json])
    %-  de-h-event:reins
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :*  ['type' s+'do']  ['op' s+'start']  ['agentId' s+'echo']
        ['cwd' s+'/w']  ['opts' s+'{}']  extra
    ==
  ;:  weld
    %+  expect-eq
      !>  ^-  (unit h-event:sur)  `[%do %start ~.echo '/w' '{}' ~]
    !>((mk ~))
  ::
    %+  expect-eq
      !>  ^-  (unit h-event:sur)
          `[%do %start ~.echo '/w' '{}' `[~zod `@uv`0v5]]
    !>  %-  mk
        ~[['parent' (pairs:enjs:format ~[['controller' s+'~zod'] ['key' s+'0v5']])]]
  ::  a bad parent is no parent, not a refusal
    %+  expect-eq
      !>  ^-  (unit h-event:sur)  `[%do %start ~.echo '/w' '{}' ~]
    !>((mk ~[['parent' s+'x']]))
  ==
::  protocol 23
++  test-protocol-is-23
  (expect-eq !>(23) !>(protocol:reins))
::  a restore carries the /x/export jam as @uw; anything else is refused
++  test-de-admin-restore-state
  =/  mk
    |=  dat=json
    (pairs:enjs:format ~[['action' s+'restore-state'] ['data' dat]])
  ;:  weld
    %+  expect-eq
      !>  `(unit admin:reins)``[%restore-state (jam [%16 ~])]
      !>  (de-admin:reins (mk s+(scot %uw (jam [%16 ~]))))
  ::
    %+  expect-eq
      !>  `(unit admin:reins)`~
      !>  (de-admin:reins (mk s+'0x12'))
  ::
    %+  expect-eq
      !>  `(unit admin:reins)`~
      !>  (de-admin:reins (pairs:enjs:format ~[['action' s+'restore-state']]))
  ==
++  test-de-admin-task
  ;:  weld
    %+  expect-eq
      !>  `(unit admin:reins)``[%set-task-host `~tyr]
      !>  %-  de-admin:reins
          :-  %o
          %-  malt
          ^-  (list [@t json])
          ~[['action' [%s 'set-task-host']] ['host' [%s '~tyr']]]
  ::
    %+  expect-eq
      !>  `(unit admin:reins)``[%set-task-host ~]
      !>  %-  de-admin:reins
          :-  %o
          %-  malt
          ^-  (list [@t json])
          ~[['action' [%s 'set-task-host']] ['host' ~]]
  ::
    ::  exercises the @dr parser (slaw %dr) on a relative-date cord
    %+  expect-eq
      !>  `(unit admin:reins)``[%set-tick `~m30]
      !>  %-  de-admin:reins
          :-  %o
          %-  malt
          ^-  (list [@t json])
          ~[['action' [%s 'set-tick']] ['interval' [%s '~m30']]]
  ::
    %+  expect-eq
      !>  `(unit admin:reins)``[%set-tick ~]
      !>  %-  de-admin:reins
          :-  %o
          %-  malt
          ^-  (list [@t json])
          ~[['action' [%s 'set-tick']] ['interval' ~]]
  ::
    ::  host field required: absent → reject
    %+  expect-eq  !>(~)
    !>  (de-admin:reins [%o (malt ~[['action' [%s 'set-task-host']]])])
  ==
::
++  test-de-task-do
  =/  asg=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['device' [%s '~tyr']]
        ['agent' [%s 'echo']]
        ['model' [%s 'opus']]
    ==
  =/  add=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'add']]
        ['project' [%s 'reins']]
        ['item' [%s 'do the thing']]
        ['assignee' asg]
        ['cwd' [%s '/work']]
    ==
  =/  add-no-asg=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'add']]
        ['project' [%s 'reins']]
        ['item' [%s 'do the thing']]
        ['cwd' [%s '/work']]
    ==
  =/  set-status=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'set-status']]
        ['id' [%s (scot %uv 0v5)]]
        ['status' [%s 'done']]
    ==
  =/  set-bad=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    :~  ['action' [%s 'set-status']]
        ['id' [%s (scot %uv 0v5)]]
        ['status' [%s 'frozen']]
    ==
  =/  del=json
    :-  %o
    %-  malt
    ^-  (list [@t json])
    ~[['action' [%s 'delete']] ['id' [%s (scot %uv 0v5)]]]
  ;:  weld
    %+  expect-eq
      !>  ^-  (unit task-do:sur)
          `[%add 'reins' 'do the thing' [~tyr ~.echo 'opus'] '/work']
    !>  (de-task-do:reins add)
  ::
    %+  expect-eq  !>(~)
    !>  (de-task-do:reins add-no-asg)
  ::
    %+  expect-eq
      !>  `(unit task-do:sur)``[%set-status 0v5 %done]
    !>  (de-task-do:reins set-status)
  ::
    %+  expect-eq  !>(~)
    !>  (de-task-do:reins set-bad)
  ::
    %+  expect-eq  !>(`(unit task-status:sur)``%parked)
    !>  (de-task-status:reins 'parked')
  ::
    %+  expect-eq
      !>  `(unit task-do:sur)``[%delete 0v5]
    !>  (de-task-do:reins del)
  ==
::
++  test-en-task
  =/  t=task:sur
    :*  0v5  'reins'  'do the thing'  [~tyr ~.echo 'opus']  '/work'
        %open  ~2020.1.1  ~tyr  ~  ~
    ==
  =/  jon  (en-task:reins t)
  ?>  ?=([%o *] jon)
  =/  m  p.jon
  ;:  weld
    %+  expect-eq  !>(`json`[%s (scot %uv 0v5)])  !>((~(got by m) 'id'))
  ::
    %+  expect-eq  !>(`json`[%s 'reins'])  !>((~(got by m) 'project'))
  ::
    %+  expect-eq  !>(`json`[%s 'open'])  !>((~(got by m) 'status'))
  ::
    ::  nested assignee object
    %+  expect-eq
      !>  `json`(en-assignee:reins [~tyr ~.echo 'opus'])
    !>  (~(got by m) 'assignee')
  ::
    ::  empty units encode as json null (~)
    %+  expect-eq  !>(`json`~)  !>((~(got by m) 'lastPrompted'))
  ::
    %+  expect-eq  !>(`json`~)  !>((~(got by m) 'session'))
  ==
::
++  test-en-task-update
  =/  t=task:sur
    :*  0v5  'reins'  'do the thing'  [~tyr ~.echo 'opus']  '/work'
        %open  ~2020.1.1  ~tyr  ~  ~
    ==
  =/  snap  (en-task-update:reins [%snapshot t])
  =/  gone  (en-task-update:reins [%removed 0v5])
  ?>  ?=([%o *] snap)
  ?>  ?=([%o *] gone)
  ;:  weld
    %+  expect-eq  !>(`json`[%s 'snapshot'])  !>((~(got by p.snap) 'type'))
  ::
    %+  expect-eq  !>(`json`(en-task:reins t))  !>((~(got by p.snap) 'task'))
  ::
    %+  expect-eq  !>(`json`[%s 'removed'])  !>((~(got by p.gone) 'type'))
  ::
    %+  expect-eq  !>(`json`[%s (scot %uv 0v5)])  !>((~(got by p.gone) 'id'))
  ==
::
::  a populated state-1-replica value must round-trip through jam/cue with each
::  field landing in the expected slot — catches field reordering or type drift
::  in the replica vs the real on-load migration path.
++  test-state-1-serialization
  =/  ses=session:sur
    [[~zod 0v1] ~tyr ~.echo '/work' %running ~2020.1.1 ~ ~ 0]
  =/  tsk=task:sur
    [0v5 'reins' 'item' [~tyr ~.echo 'opus'] '/work' %open ~2020.1.1 ~tyr ~ ~]
  =/  val=state-1-replica
    :*  %1
        (sy ~[~tyr])
        %up
        ~
        (malt `(list [sid:sur session:sur])`~[[[~zod 0v1] ses]])
        `(map ship device:sur)`~
        `(map sid:sur session:sur)`~
        `(map @uv [ship=ship sid=(unit sid:sur) deadline=@da])`~
        `(unit ship)``~tyr
        `(unit @dr)``~m30
        (malt `(list [task-id:sur task:sur])`~[[0v5 tsk]])
    ==
  =/  recovered=state-1-replica  ;;(state-1-replica (cue (jam val)))
  ;:  weld
    %+  expect-eq
      !>  `(unit ship)``~tyr
      !>  task-host.recovered
  ::
    %+  expect-eq
      !>  `(unit @dr)``~m30
      !>  tick.recovered
  ::
    %+  expect-eq
      !>  (sy ~[~tyr])
      !>  allow.recovered
  ::
    %+  expect-eq
      !>  `?(%up %down)`%up
      !>  harness.recovered
  ::
    %+  expect-eq
      !>  (~(get by tasks.val) 0v5)
      !>  (~(get by tasks.recovered) 0v5)
  ==
::  every decoder answers ~ for an object missing any one field, rather
::  than crashing on a (need ~) (hoon-mutate found each of these guards
::  could be dropped with no test noticing). the full object decodes.
++  missing-each
  |=  [fields=(list [@t json]) de=$-(json *)]
  ^-  tang
  ?:  =(~ (de [%o (malt fields)]))  ~[leaf+"the full object did not decode"]
  %-  zing
  %+  turn  fields
  |=  [k=@t *]
  ?:  =(~ (de [%o (malt (skip fields |=([j=@t *] =(j k))))]))  ~
  ~[leaf+"decoded without {(trip k)}"]
++  sid-fields  ^-  (list [@t json])
  ~[['controller' [%s '~zod']] ['key' [%s '0v1']]]
++  test-de-sid-refuses-bad-values
  ;:  weld
    (missing-each sid-fields de-sid:reins)
    %+  expect-eq  !>(`(unit sid:sur)`~)
    !>((de-sid:reins [%o (malt ~[['controller' [%s 'zod']] ['key' [%s '0v1']]])]))
    %+  expect-eq  !>(`(unit sid:sur)`~)
    !>((de-sid:reins [%o (malt ~[['controller' [%s '~zod']] ['key' [%s '1']]])]))
  ==
++  test-de-agent-desc-refuses-missing-fields
  %+  missing-each
    ~[['id' [%s 'echo']] ['type' [%s 'echo']] ['name' [%s 'Echo']] ['meta' [%s '{}']]]
  de-agent-desc:reins
++  test-de-h-event-refuses-missing-fields
  =/  sid=json  [%o (malt sid-fields)]
  ;:  weld
    %+  missing-each
      ~[['type' [%s 'output']] ['sid' sid] ['content' [%s '{}']]]
    de-h-event:reins
    %+  missing-each
      :~  ['type' [%s 'permission-request']]  ['sid' sid]
          ['reqId' [%s 'r1']]  ['tool' [%s 'Bash']]  ['input' [%s '{}']]
      ==
    de-h-event:reins
    %+  missing-each
      ~[['type' [%s 'status']] ['sid' sid] ['status' [%s 'running']]]
    de-h-event:reins
  ==
++  test-de-command-refuses-missing-fields
  %+  missing-each
    :~  ['action' [%s 'answer-permission']]  ['sid' [%o (malt sid-fields)]]
        ['reqId' [%s 'r1']]  ['verdict' [%s 'allow']]
    ==
  de-command:reins
::  the harness is told allow for an allow and deny for a deny (swapping
::  them survived hoon-mutate)
++  test-en-harness-req-verdicts
  =/  verdict
    |=  v=verdict:sur
    =/  jon  (en-harness-req:reins [%answer-permission [~zod 0v1] 'r1' v])
    ?>  ?=([%o *] jon)
    (~(got by p.jon) 'verdict')
  ;:  weld
    (expect-eq !>(`json`[%s 'allow']) !>((verdict %allow)))
    (expect-eq !>(`json`[%s 'deny']) !>((verdict %deny)))
  ==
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
  =/  mj=json  machine-json
  =/  bad=json
    ?>  ?=([%o *] mj)
    [%o (~(del by p.mj) 'cores')]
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
        ['lastCommit' (numb:enjs:format 1.700.000.000)]
    ==
  =/  bad=json  (pairs:enjs:format ~[['name' s+'x']])
  =/  last=@da  (add ~1970.1.1 (mul 1.700.000.000 ~s1))
  %+  expect-eq
    !>  `[%projects ~[['personal/reins' '/home/u/software/personal/reins' 'master' | 0 2 last]]]
    !>  (de-report:reins 'projects' [%a ~[good bad]])
::  an older harness sends no lastCommit: the project still parses
++  test-de-project-info-without-last-commit
  =/  old=json
    %-  pairs:enjs:format
    :~  ['name' s+'p']  ['path' s+'/p']  ['branch' s+'m']  ['dirty' b+|]
        ['ahead' (numb:enjs:format 0)]  ['behind' (numb:enjs:format 0)]
    ==
  %+  expect-eq
    !>  `(unit project-info:sur)``['p' '/p' 'm' | 0 0 *@da]
    !>  (de-project-info:reins old)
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
::  the overage window parses, is shown to clients hyphenated as the
::  others are, never rides a %reins-report, and crosses as a windows fact
++  test-overage-window
  =/  ov=usage-window:sur  [%seven-day-overage-included 12 (add ~1970.1.1 ~d1) %allowed]
  =/  fh=usage-window:sur  [%five-hour 40 (add ~1970.1.1 ~d1) %allowed-warning]
  =/  au=account-usage:sur  ['work' ~[fh ov] (add ~1970.1.1 ~m1)]
  =/  hr=host-report:sur  [~ ~ ~ (my ~[['work' au]]) ~ ~2026.1.1]
  =/  old  (report-for-old:reins hr)
  =/  wf  (en-windows-fact:reins ~zod hr)
  =/  back  (biff wf de-windows-fact:reins)
  =/  us=json  (en-usage:reins (my ~[[~nec hr]]))
  ;:  weld
    %+  expect-eq  !>(`(unit window:sur)``%seven-day-overage-included)
    !>((de-window:reins 'seven_day_overage_included'))
    %+  expect-eq  !>(~[fh])
    !>(windows:(~(got by usage.old) 'work'))
    %+  expect-eq  !>(`(unit json)`~)
    !>((en-windows-fact:reins ~zod old))
    %+  expect-eq  !>(`(unit [ship (list account-usage:sur)])``[~zod ~[['work' ~[ov] (add ~1970.1.1 ~m1)]]])
    !>(back)
    %+  expect-eq  !>(hr)
    !>((merge-windows:reins old +:(need back)))
    %+  expect-eq  !>(&)
    !>(?=(^ (find "\"window\":\"seven-day-overage-included\"" (trip (en:json:html us)))))
  ==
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
::  fleet dispatch: scoring
::
++  proj
  |=  [dirty=? behind=@ud]
  ^-  project-info:sur
  ['personal/reins' '/p/reins' 'master' dirty 0 behind *@da]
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
  =/  a  [~nec (host ~[['personal/reins' '/p' 'master' & 3 2 *@da]] 50 100)]
  %+  expect-eq
    !>  ~['dirty' '3 unpushed' '2 behind' 'mem 50% free' 'load 25% per core']
    !>  reasons:(snag 0 (rank-machines:reins 'personal/reins' ~[a]))
::
++  test-rank-all-machines-orders-by-resources
  =/  low  [~nec (host ~ 20 100)]
  =/  hi   [~bud (host ~ 80 200)]
  =/  none  [~zod *host-report:sur]
  =/  res  (rank-all-machines:reins ~[low hi none])
  ;:  weld
    (expect-eq !>(~[~bud ~nec ~zod]) !>((turn res |=(r=machine-rank:sur ship.r))))
    (expect-eq !>('/tmp') !>(path:(snag 0 res)))
    (expect-eq !>(~['mem 80% free' 'load 50% per core']) !>(reasons:(snag 0 res)))
    (expect-eq !>(~['no machine report']) !>(reasons:(snag 2 res)))
  ==
::
++  test-general-opts-detects-flag
  ;:  weld
    (expect-eq !>(&) !>((general-opts:reins '{"general":true,"account":"work"}')))
    (expect-eq !>(|) !>((general-opts:reins '{"general":false}')))
    (expect-eq !>(|) !>((general-opts:reins '{}')))
    (expect-eq !>(|) !>((general-opts:reins 'not json')))
  ==
::
++  now  ~2026.10.12
++  win
  |=  [u=@ud s=rate-status:sur r=@da]
  ^-  usage-window:sur
  [%five-hour u r s]
++  test-rank-accounts-lowest-worst-first
  =/  us=(map @t account-usage:sur)
    %-  malt
    :~  ['a' ['a' ~[(win 60 %allowed (add now ~h1))] now]]
        ['b' ['b' ~[(win 20 %allowed (add now ~h1))] now]]
    ==
  %+  expect-eq
    !>  ~['b' 'a']
    !>  (turn (rank-accounts:reins now ~ us) |=(r=account-rank:sur account.r))
::
++  test-rank-accounts-limited-last
  =/  us=(map @t account-usage:sur)
    %-  malt
    :~  ['a' ['a' ~[(win 10 %rejected (add now ~h1))] now]]
        ['b' ['b' ~[(win 95 %allowed (add now ~h1))] now]]
    ==
  =/  r  (rank-accounts:reins now ~ us)
  ;:  weld
    (expect-eq !>(~['b' 'a']) !>((turn r |=(r=account-rank:sur account.r))))
    (expect-eq !>(&) !>(limited:(snag 1 r)))
  ==
::
++  test-rank-accounts-expired-reject
  =/  us=(map @t account-usage:sur)
    (malt ~[['a' ['a' ~[(win 100 %rejected (sub now ~h1))] now]]])
  =/  r  (snag 0 (rank-accounts:reins now ~ us))
  ;:  weld
    (expect-eq !>(|) !>(limited.r))
    (expect-eq !>(0) !>(worst.r))
  ==
::
++  test-rank-accounts-stale-and-no-data
  =/  us=(map @t account-usage:sur)
    %-  malt
    :~  ['old' ['old' ~[(win 10 %allowed (add now ~d2))] (sub now ~h7)]]
        ['hot' ['hot' ~[(win 85 %allowed (add now ~h1))] now]]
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
  =/  j  (en-dispatch:reins now ~[[~nec hr]] ~)
  ?>  ?=([%o *] j)
  ;:  weld
    (expect-eq !>(&) !>((~(has by p.j) 'projects')))
    (expect-eq !>(&) !>((~(has by p.j) 'accounts')))
    (expect-eq !>(&) !>((~(has by p.j) 'machines')))
    %+  expect-eq
      !>  `[%a ~[(pairs:enjs:format ~[['ship' s+'~nec'] ['todayCents' (numb:enjs:format 120)] ['capCents' (numb:enjs:format 500)] ['remainingCents' ~]])]]
      !>  (~(get by p.j) 'hermes')
  ==
::  permission mode toggle
++  set-mode-json
  |=  mode=@t
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['action' [%s 'set-mode']]
      ['sid' [%o (malt sid-fields)]]
      ['mode' [%s mode]]
  ==
++  test-de-command-set-mode-valid
  ;:  weld
    %+  expect-eq  !>(`(unit command:sur)``[%set-mode [~zod 0v1] 'auto'])
    !>((de-command:reins (set-mode-json 'auto')))
    %+  expect-eq  !>(`(unit command:sur)``[%set-mode [~zod 0v1] 'default'])
    !>((de-command:reins (set-mode-json 'default')))
    %+  expect-eq  !>(`(unit command:sur)``[%set-mode [~zod 0v1] 'acceptEdits'])
    !>((de-command:reins (set-mode-json 'acceptEdits')))
    %+  expect-eq  !>(`(unit command:sur)``[%set-mode [~zod 0v1] 'plan'])
    !>((de-command:reins (set-mode-json 'plan')))
  ==
++  test-de-command-set-mode-invalid
  ;:  weld
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-mode-json 'bypassPermissions')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-mode-json 'dontAsk')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-mode-json 'Auto')))
    %+  missing-each
      :~  ['action' [%s 'set-mode']]  ['sid' [%o (malt sid-fields)]]
          ['mode' [%s 'plan']]
      ==
    de-command:reins
  ==
::  session rename (v0.2.27): de-command parses set-title; a missing title
::  is refused. the title is any @t (unlike mode, no allow-list)
++  set-title-json
  |=  title=@t
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['action' [%s 'set-title']]
      ['sid' [%o (malt sid-fields)]]
      ['title' [%s title]]
  ==
++  test-de-command-set-title-valid
  ;:  weld
    %+  expect-eq  !>(`(unit command:sur)``[%set-title [~zod 0v1] 'the build'])
    !>((de-command:reins (set-title-json 'the build')))
    ::  blank is a valid command: the app reads it as a revert
    %+  expect-eq  !>(`(unit command:sur)``[%set-title [~zod 0v1] ''])
    !>((de-command:reins (set-title-json '')))
    ::  a missing title is refused
    %+  missing-each
      :~  ['action' [%s 'set-title']]  ['sid' [%o (malt sid-fields)]]
          ['title' [%s 'x']]
      ==
    de-command:reins
  ==
++  test-en-harness-req-mode
  =/  jon  (en-harness-req:reins [%set-mode [~zod 0v1] 'acceptEdits'])
  ?>  ?=([%o *] jon)
  ;:  weld
    (expect-eq !>(`json`[%s 'mode']) !>((~(got by p.jon) 'action')))
    (expect-eq !>(`json`[%s 'acceptEdits']) !>((~(got by p.jon) 'mode')))
    (expect-eq !>(`json`(en-sid:reins [~zod 0v1])) !>((~(got by p.jon) 'sid')))
  ==
::  model switch (protocol 13): de-command parses set-model, +model-ok
::  takes the aliases and claude-* ids and refuses anything else, and it
::  reaches the harness as action model
++  set-model-json
  |=  model=@t
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['action' [%s 'set-model']]
      ['sid' [%o (malt sid-fields)]]
      ['model' [%s model]]
  ==
++  test-de-command-set-model-valid
  ;:  weld
    %+  expect-eq  !>(`(unit command:sur)``[%set-model [~zod 0v1] 'opus'])
    !>((de-command:reins (set-model-json 'opus')))
    %+  expect-eq  !>(`(unit command:sur)``[%set-model [~zod 0v1] 'default'])
    !>((de-command:reins (set-model-json 'default')))
    %+  expect-eq  !>(`(unit command:sur)``[%set-model [~zod 0v1] 'claude-opus-5-5'])
    !>((de-command:reins (set-model-json 'claude-opus-5-5')))
    %+  expect-eq  !>(`(unit command:sur)``[%set-model [~zod 0v1] 'claude-sonnet-4-5[1m]'])
    !>((de-command:reins (set-model-json 'claude-sonnet-4-5[1m]')))
    %+  expect-eq  !>(`(unit command:sur)``[%set-model [~zod 0v1] 'claude-3.5'])
    !>((de-command:reins (set-model-json 'claude-3.5')))
    ::  antigravity's models
    %+  expect-eq  !>(`(unit command:sur)``[%set-model [~zod 0v1] 'gemini-4-neon-high'])
    !>((de-command:reins (set-model-json 'gemini-4-neon-high')))
    ::  64 bytes is the most
    =/  long  (crip (weld "claude-" (reap 57 'a')))
    %+  expect-eq  !>(`(unit command:sur)``[%set-model [~zod 0v1] long])
    !>((de-command:reins (set-model-json long)))
  ==
++  test-de-command-set-model-invalid
  ;:  weld
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'gpt-5')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'Opus')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'claude-')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'gemini-')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'gemini-X')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'claude-x y')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'claude-[1m]')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json (crip (weld "claude-" (reap 60 'a'))))))
    ::  the first after claude- is a letter or digit (as the harness)
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'claude-.opus')))
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>((de-command:reins (set-model-json 'claude--opus')))
    %+  missing-each
      :~  ['action' [%s 'set-model']]  ['sid' [%o (malt sid-fields)]]
          ['model' [%s 'opus']]
      ==
    de-command:reins
  ==
++  test-en-harness-req-model
  =/  jon  (en-harness-req:reins [%set-model [~zod 0v1] 'sonnet'])
  ?>  ?=([%o *] jon)
  ;:  weld
    (expect-eq !>(`json`[%s 'model']) !>((~(got by p.jon) 'action')))
    (expect-eq !>(`json`[%s 'sonnet']) !>((~(got by p.jon) 'model')))
    (expect-eq !>(`json`(en-sid:reins [~zod 0v1])) !>((~(got by p.jon) 'sid')))
  ==
::  projects: most recently active first
++  test-en-dispatch-orders-projects-by-last-activity
  =/  pr
    |=  [n=@t l=@da]
    ^-  project-info:sur
    [n '/p' 'master' | 0 0 l]
  =/  nec=host-report:sur
    %*  .  *host-report:sur
      projects  ~[(pr 'a/old' ~2026.1.1) (pr 'b/new' ~2026.3.1) (pr 'c/none' *@da)]
    ==
  ::  ~bud has a newer commit of a/old: the newest across machines counts
  =/  bud=host-report:sur
    %*(. *host-report:sur projects ~[(pr 'a/old' ~2026.5.1) (pr 'd/also-none' *@da)])
  =/  j  (en-dispatch:reins now ~[[~nec nec] [~bud bud]] ~)
  ?>  ?=([%o *] j)
  =/  ps  (~(got by p.j) 'projects')
  ?>  ?=([%a *] ps)
  =/  field
    |=  [k=@t p=json]
    ?>  ?=([%o *] p)
    (~(got by p.p) k)
  ;:  weld
    %+  expect-eq
      !>  `(list json)`~[s+'a/old' s+'b/new' s+'c/none' s+'d/also-none']
      !>  (turn p.ps |=(p=json (field 'name' p)))
    %+  expect-eq
      !>  (numb:enjs:format (div (sub ~2026.5.1 ~1970.1.1) ~s1))
      !>  (field 'lastActivity' (snag 0 p.ps))
    %+  expect-eq
      !>  (numb:enjs:format 0)
      !>  (field 'lastActivity' (snag 2 p.ps))
  ==
:::  turn images (2026-10-12 turn images spec)
::
++  turn-json
  |=  imgs=(unit json)
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  %+  weld
    ^-  (list [@t json])
    :~  ['action' [%s 'send-turn']]
        ['sid' (en-sid:reins [~zod 0v1])]
        ['text' [%s 'look']]
    ==
  ^-  (list [@t json])
  ?~(imgs ~ ~[['images' u.imgs]])
++  img-json
  |=  [mime=@t data=@t]
  ^-  json
  [%o (malt ~[['mime' [%s mime]] ['data' [%s data]]])]
++  test-de-command-send-turn-images
  =/  two=json  [%a ~[(img-json 'image/jpeg' 'AAA') (img-json 'image/png' 'BBB')]]
  ;:  weld
    %+  expect-eq
      !>  ^-  (unit command:reins)
          `[%send-turn [~zod 0v1] 'look' ~[['image/jpeg' 'AAA'] ['image/png' 'BBB']]]
      !>  (de-command:reins (turn-json `two))
    %+  expect-eq
      !>  ^-  (unit command:reins)
          `[%send-turn [~zod 0v1] 'look' ~]
      !>  (de-command:reins (turn-json ~))
  ==
::  a malformed entry and a mime outside the four allowed are dropped
++  test-de-command-drops-bad-images
  =/  mixed=json
    :-  %a
    ^-  (list json)
    :~  (img-json 'image/webp' 'W')
        [%s 'nope']
        [%o (malt ~[['mime' [%s 'image/gif']]])]
        (img-json 'image/svg+xml' 'S')
        (img-json 'text/plain' 'T')
        (img-json 'image/gif' 'G')
    ==
  ;:  weld
    %+  expect-eq
      !>  ^-  (unit command:reins)
          `[%send-turn [~zod 0v1] 'look' ~[['image/webp' 'W'] ['image/gif' 'G']]]
      !>  (de-command:reins (turn-json `mixed))
    ::  a non-array images is treated as none, not a refusal
    %+  expect-eq
      !>  ^-  (unit command:reins)
          `[%send-turn [~zod 0v1] 'look' ~]
      !>  (de-command:reins (turn-json `[%s 'x']))
  ==
++  test-en-harness-req-send-images
  =/  with  (en-harness-req:reins [%send-turn [~zod 0v1] 'hi' ~[['image/png' 'QQ']]])
  =/  without  (en-harness-req:reins [%send-turn [~zod 0v1] 'hi' ~])
  ?>  ?=([%o *] with)
  ?>  ?=([%o *] without)
  ;:  weld
    %+  expect-eq
      !>  `json`[%a ~[(img-json 'image/png' 'QQ')]]
      !>  (~(got by p.with) 'images')
    (expect-eq !>(|) !>((~(has by p.without) 'images')))
  ==
::  the logged turn carries the image count, never the data
++  test-user-turn-counts-images
  ;:  weld
    %+  expect-eq
      !>  `(unit json)``[%o (malt `(list [@t json])`~[['user' [%s 'hi']] ['images' [%n '2']]])]
      !>  (de:json:html (user-turn:reins 'hi' 2))
    %+  expect-eq
      !>  `(unit json)``[%o (malt `(list [@t json])`~[['user' [%s 'hi']] ['images' [%n '0']]])]
      !>  (de:json:html (user-turn:reins 'hi' 0))
    (expect !>((is-user-turn:reins (user-turn:reins 'hi' 1))))
  ==
:::  new project: hosts offering the new-project agent, with free memory
++  test-en-dispatch-scaffold
  =/  np=agent-desc:sur  [~.new-project 'new-project' 'New project' '{"kind":"scaffold"}']
  =/  nec=host-report:sur  %*(. (host ~ 50 100) agents ~[np])
  =/  bud=host-report:sur  %*(. *host-report:sur agents ~[np])
  =/  zod=host-report:sur  (host ~ 70 100)
  =/  j  (en-dispatch:reins now ~[[~nec nec] [~bud bud] [~zod zod]] ~)
  ?>  ?=([%o *] j)
  %+  expect-eq
    !>  ^-  (unit json)
        :-  ~
        :-  %a
        :~  (pairs:enjs:format ~[['ship' s+'~nec'] ['memFreeMb' (numb:enjs:format 50)]])
            (pairs:enjs:format ~[['ship' s+'~bud'] ['memFreeMb' ~]])
        ==
    !>  (~(get by p.j) 'scaffold')
::
::  session list (v018 part 1)
::
::  +start-meta: the start opts JSON yields project, account and mode;
::  missing or garbage opts give empty values, never a crash
++  test-start-meta-parses-opts
  =/  o=@t  '{"account":"work","project":"personal/reins","permissionMode":"plan","model":"x"}'
  ;:  weld
    %+  expect-eq
      !>  `sess-meta:sur`['personal/reins' 'work' 'plan' o ~2026.1.1 *@t]
      !>  (start-meta:reins o ~2026.1.1)
    %+  expect-eq
      !>  `sess-meta:sur`[*@t *@t *@t '{}' ~2026.1.1 *@t]
      !>  (start-meta:reins '{}' ~2026.1.1)
    %+  expect-eq
      !>  `sess-meta:sur`[*@t *@t *@t 'nope' ~2026.1.1 *@t]
      !>  (start-meta:reins 'nope' ~2026.1.1)
  ==
::  +session-title: the first logged user turn (oldest first), cut to
::  80 characters (not bytes); none gives ''
::  +turn-title: a logged user turn's text, cut to 80 characters;
::  anything else gives ~
++  test-turn-title
  =/  long=@t  (crip (reap 100 'é'))
  ;:  weld
    (expect-eq !>(`(unit @t)``'fix it') !>((turn-title:reins (user-turn:reins 'fix it' 1))))
    (expect-eq !>(*(unit @t)) !>((turn-title:reins '{"text":"x"}')))
    (expect-eq !>(*(unit @t)) !>((turn-title:reins 'not json')))
    %+  expect-eq
      !>  `(unit @t)``(crip (reap 80 'é'))
      !>  (turn-title:reins (user-turn:reins long 0))
  ==
::  +cut-chars never crashes on malformed UTF-8: it falls back to a byte
::  cut that does not end inside a multibyte sequence
++  test-cut-chars-survives-bad-utf8
  =/  bad=@t  (rap 3 (reap 50 `@`0xff))
  =/  mixed=@t  (rap 3 ~[(crip (reap 79 'a')) 'é' `@`0xff])
  ;:  weld
    (expect !>((lte (met 3 (cut-chars:reins bad 80)) 80)))
    ::  79 'a' then é (2 bytes): the cut keeps é whole or drops it
    =/  c  (cut-chars:reins mixed 80)
    %+  weld
      (expect !>((lte (met 3 c) 81)))
    (expect !>(!=(0xc3 (cut 3 [(dec (met 3 c)) 1] c))))
    (expect-eq !>('abc') !>((cut-chars:reins 'abc' 80)))
  ==
::  +en-session: a /x/sessions row carries the start options, title,
::  times as unix seconds, and last activity (the start time without meta)
++  test-en-session-row
  =/  s=session:sur
    :*  [~zod 0v1]  ~nec  ~.claude-code  '/p'  %running
        (add ~1970.1.1 ~s100)  ~
        ~[[0 %output (user-turn:reins 'fix it' 0)]]  1
    ==
  =/  m=sess-meta:sur  ['proj' 'work' 'auto' '{}' (add ~1970.1.1 ~s250) 'fix it']
  =/  g=git-state:sur  [branch='main' ahead=2 behind=0 dirty=3 commits=1]
  =/  row  (en-session:reins s `m `[usd=420.000 tokens=15.000] `g `'review this' ~)
  =/  bare  (en-session:reins s ~ ~ ~ ~ ~)
  ?>  ?=([%o *] row)
  ?>  ?=([%o *] bare)
  =/  sp  (~(get by p.row) 'spend')
  =/  sp-bare  (~(get by p.bare) 'spend')
  ?>  ?=([~ %o *] sp)
  ?>  ?=([~ %o *] sp-bare)
  =/  gi  (~(get by p.row) 'git')
  ?>  ?=([~ %o *] gi)
  =/  na  (~(get by p.row) 'needsAttention')
  ?>  ?=([~ %o *] na)
  ;:  weld
    (expect-eq !>(`[%s 'fix it']) !>((~(get by p.row) 'title')))
    ::  spend rides the row: usd micro-dollars and tokens
    (expect-eq !>(`[%n '420000']) !>((~(get by p.u.sp) 'usd')))
    (expect-eq !>(`[%n '15000']) !>((~(get by p.u.sp) 'tokens')))
    ::  without spend the row still carries a zero object (older harness)
    (expect-eq !>(`[%n '0']) !>((~(get by p.u.sp-bare) 'usd')))
    (expect-eq !>(`[%n '0']) !>((~(get by p.u.sp-bare) 'tokens')))
    (expect-eq !>(`[%s 'proj']) !>((~(get by p.row) 'project')))
    (expect-eq !>(`[%s 'work']) !>((~(get by p.row) 'account')))
    (expect-eq !>(`[%s 'auto']) !>((~(get by p.row) 'mode')))
    (expect-eq !>(`[%s '{}']) !>((~(get by p.row) 'opts')))
    (expect-eq !>(`[%n '100']) !>((~(get by p.row) 'created')))
    (expect-eq !>(`[%n '250']) !>((~(get by p.row) 'active')))
    (expect-eq !>(`[%s 'running']) !>((~(get by p.row) 'status')))
    (expect-eq !>(`[%s '~nec']) !>((~(get by p.row) 'host')))
    (expect-eq !>(`[%n '100']) !>((~(get by p.bare) 'active')))
    (expect-eq !>(`[%s '']) !>((~(get by p.bare) 'project')))
    ::  no log walk: without meta there is no title, user turn or not
    (expect-eq !>(`[%s '']) !>((~(get by p.bare) 'title')))
    ::  F2: git state rides the row — branch, ahead/behind, dirty, commits
    (expect-eq !>(`[%s 'main']) !>((~(get by p.u.gi) 'branch')))
    (expect-eq !>(`[%n '2']) !>((~(get by p.u.gi) 'ahead')))
    (expect-eq !>(`[%n '0']) !>((~(get by p.u.gi) 'behind')))
    (expect-eq !>(`[%n '3']) !>((~(get by p.u.gi) 'dirty')))
    (expect-eq !>(`[%n '1']) !>((~(get by p.u.gi) 'commits')))
    ::  without git the row carries JSON null (an older harness)
    (expect-eq !>(`~) !>((~(get by p.bare) 'git')))
    ::  F3: a needs-attention reason rides the row as {reason: ...}
    (expect-eq !>(`[%s 'review this']) !>((~(get by p.u.na) 'reason')))
    ::  without a reason the row carries JSON null
    (expect-eq !>(`~) !>((~(get by p.bare) 'needsAttention')))
  ==
::  +en-session: a row's working comes from the turn mark it is given,
::  without reading the log; with none it reads the log
++  test-en-session-working-from-the-mark
  =/  s=session:sur
    :*  [~zod 0v1]  ~nec  ~.claude-code  '/p'  %running  ~1970.1.1  ~
        ~[[0 %output '{"turn":"working"}']]  1
    ==
  =/  wk  |=(j=json ?>(?=([%o *] j) (~(get by p.j) 'working')))
  ;:  weld
    (expect-eq !>(`b+|) !>((wk (en-session:reins s ~ ~ ~ ~ `%idle))))
    (expect-eq !>(`~) !>((wk (en-session:reins s ~ ~ ~ ~ `%unknown))))
    (expect-eq !>(`b+&) !>((wk (en-session:reins s ~ ~ ~ ~ ~))))
  ==
::  +turn-spend: a {sessionSpend} output block parses to the cumulative
::  spend; any other output (an older harness) parses to ~
++  test-turn-spend
  ;:  weld
    %+  expect-eq
      !>  `(unit sess-spend:sur)``[usd=420.000 tokens=6.200]
    !>  (turn-spend:reins '{"sessionSpend":{"usd":420000,"tokens":6200}}')
    (expect-eq !>(`(unit sess-spend:sur)`~) !>((turn-spend:reins '{"text":"hi"}')))
    (expect-eq !>(`(unit sess-spend:sur)`~) !>((turn-spend:reins 'not json')))
  ==
::  fleet health (v0.2.0)
::
++  health-json
  ^-  json
  =/  mj  machine-json
  ?>  ?=([%o *] mj)
  :-  %o
  %-  ~(gas by p.mj)
  :~  ['pierMb' (numb:enjs:format 1.500)]  ['uptimeS' (numb:enjs:format 90)]
      ['comet' s+'inactive']
  ==
++  test-de-health
  %+  expect-eq
    !>  `(unit health:sur)``[100.000 210 16.000 32.000 1.500 90 'inactive' ~2026.1.1]
    !>  (de-health:reins health-json ~2026.1.1)
::  a harness older than v0.2.0 sends no health fields
++  test-de-health-old-harness
  %+  expect-eq
    !>  `(unit health:sur)`~
    !>  (de-health:reins machine-json ~2026.1.1)
::  only a machine report event carries health
++  test-health-of
  =/  ev
    |=  kind=@t
    %-  pairs:enjs:format
    :~  ['type' s+'report']  ['kind' s+kind]  ['body' health-json]
    ==
  ;:  weld
    %+  expect-eq
      !>  `(unit health:sur)``[100.000 210 16.000 32.000 1.500 90 'inactive' ~2026.1.1]
      !>  (health-of:reins (ev 'machine') ~2026.1.1)
    %+  expect-eq
      !>  `(unit health:sur)`~
      !>  (health-of:reins (ev 'projects') ~2026.1.1)
  ==
++  test-en-health
  =/  h=health:sur  [100 20 30 40 50 60 'active' (add ~1970.1.1 (mul 1.000 ~s1))]
  %+  expect-eq
    !>  %-  pairs:enjs:format
        :~  ['diskFreeMb' (numb:enjs:format 100)]  ['load1' (numb:enjs:format 20)]
            ['memFreeMb' (numb:enjs:format 30)]  ['memTotalMb' (numb:enjs:format 40)]
            ['pierMb' (numb:enjs:format 50)]  ['uptimeS' (numb:enjs:format 60)]
            ['comet' s+'active']  ['at' (numb:enjs:format 1.000)]
            ['load' [%n '0.20']]
        ==
    !>  (en-health:reins h)
::  health history (c2): one sample per 5 minutes per machine, 24 h
::
++  hs
  |=  [at=@da d=@ud]
  ^-  sample:sur
  [at d 1 ~]
++  test-add-sample-first
  %+  expect-eq
    !>  `(list sample:sur)`~[(hs ~2026.1.1 1)]
    !>  (add-sample:reins ~ (hs ~2026.1.1 1))
::  under 5 minutes after the newest: skipped; at 5 minutes: kept, newest first
++  test-add-sample-spacing
  =/  h0=(list sample:sur)  ~[(hs ~2026.1.1 1)]
  ;:  weld
    %+  expect-eq  !>(h0)
      !>  (add-sample:reins h0 (hs (add ~2026.1.1 ~m4.s59) 2))
    %+  expect-eq
      !>  `(list sample:sur)`~[(hs (add ~2026.1.1 ~m5) 2) (hs ~2026.1.1 1)]
      !>  (add-sample:reins h0 (hs (add ~2026.1.1 ~m5) 2))
  ==
::  a sample 24 h old or more is dropped
++  test-add-sample-drops-a-day-old
  =/  h0=(list sample:sur)  ~[(hs (add ~2026.1.1 ~h1) 2) (hs ~2026.1.1 1)]
  %+  expect-eq
    !>  `(list sample:sur)`~[(hs (add ~2026.1.1 ~h24) 3) (hs (add ~2026.1.1 ~h1) 2)]
    !>  (add-sample:reins h0 (hs (add ~2026.1.1 ~h24) 3))
::  a day of 5-minute samples holds at most 288
++  test-add-sample-bounded
  =/  h=(list sample:sur)
    %+  roll  (gulf 0 299)
    |=  [i=@ud h=(list sample:sur)]
    (add-sample:reins h (hs (add ~2026.1.1 (mul i ~m5)) i))
  ;:  weld
    (expect-eq !>(288) !>((lent h)))
    (expect-eq !>(299) !>(disk-free:(snag 0 h)))
  ==
::  a machine's Claude usage: its accounts' highest five-hour use, 0 for
::  a window that has reset, ~ with no five-hour window at all
++  test-usage-peak
  =/  wk=usage-window:sur  [%seven-day 90 (add now ~h1) %allowed]
  =/  one
    |=  ws=(list usage-window:sur)
    ^-  (map @t account-usage:sur)
    (my ~[['a' ['a' ws now]]])
  =/  us=(map @t account-usage:sur)
    %-  my
    :~  ['a' ['a' ~[(win 30 %allowed (add now ~h1)) wk] now]]
        ['b' ['b' ~[(win 70 %allowed (add now ~h1))] now]]
    ==
  ;:  weld
    (expect-eq !>(`(unit @ud)``70) !>((usage-peak:reins us now)))
    (expect-eq !>(`(unit @ud)`~) !>((usage-peak:reins ~ now)))
    (expect-eq !>(`(unit @ud)`~) !>((usage-peak:reins (one ~[wk]) now)))
    %+  expect-eq  !>(`(unit @ud)``0)
      !>  (usage-peak:reins (one ~[(win 70 %allowed (sub now ~s1))]) now)
  ==
::  a sample from a health and a machine's usage
++  test-sample-of
  =/  h=health:sur  [100 20 30 40 50 60 'active' ~2026.1.1]
  %+  expect-eq
    !>  `sample:sur`[now 100 30 ~]
    !>  (sample-of:reins h ~ now)
::  history on the wire: oldest first, [at disk mem usage|null]
++  test-en-history
  =/  t0  (add ~1970.1.1 (mul 1.000 ~s1))
  =/  t1  (add t0 ~m5)
  %+  expect-eq
    !>  ^-  json
        :-  %a
        :~  [%a ~[(numb:enjs:format 1.000) (numb:enjs:format 10) (numb:enjs:format 20) ~]]
            [%a ~[(numb:enjs:format 1.300) (numb:enjs:format 11) (numb:enjs:format 21) (numb:enjs:format 40)]]
        ==
    !>  (en-history:reins ~[[t1 11 21 `40] [t0 10 20 ~]])
::  /x/history: every machine's history keyed by ship, samples a day
::  old by now dropped, a machine with none left out
++  test-en-history-all
  =/  t0  (add ~1970.1.1 (mul 1.000 ~s1))
  =/  hist=(map ship (list sample:sur))
    %-  my
    :~  [~nec ~[[(add t0 ~h1) 11 21 ~] [t0 10 20 ~]]]
        [~bus ~[[t0 1 2 ~]]]
    ==
  %+  expect-eq
    !>  ^-  json
        %-  pairs:enjs:format
        :~  :-  '~nec'
            [%a ~[[%a ~[(numb:enjs:format 4.600) (numb:enjs:format 11) (numb:enjs:format 21) ~]]]]
        ==
    !>  (en-history-all:reins hist (add t0 ~h24))
::  version handshake (v0.2.0)
::
++  hello-with
  |=  harness=(unit json)
  ^-  json
  %-  pairs:enjs:format
  %+  weld
    ^-  (list [@t json])
    :~  ['type' s+'hello']  ['version' (numb:enjs:format 1)]
        ['drivers' [%a ~]]  ['agents' [%a ~]]  ['live' [%a ~]]
    ==
  ?~(harness ~ ~[['harness' u.harness]])
++  test-de-h-event-hello-harness-version
  =/  hv=json
    %-  pairs:enjs:format
    :~  ['version' s+'0.2.0']  ['sha' s+'abc1234']  ['protocol' (numb:enjs:format 9)]
    ==
  ;:  weld
    %+  expect-eq
      !>  `(unit h-event:reins)``[%hello 1 ~ ~ ~ `['0.2.0' 'abc1234' 9]]
      !>  (de-h-event:reins (hello-with `hv))
    ::  a bad harness object is dropped, not fatal
    %+  expect-eq
      !>  `(unit h-event:reins)``[%hello 1 ~ ~ ~ ~]
      !>  (de-h-event:reins (hello-with `(pairs:enjs:format ~[['version' s+'x']])))
  ==
++  test-en-harness-ver
  %+  expect-eq
    !>  %-  pairs:enjs:format
        :~  ['version' s+'0.2.0']  ['sha' s+'abc1234']  ['protocol' (numb:enjs:format 9)]
        ==
    !>  (en-harness-ver:reins ['0.2.0' 'abc1234' 9])
++  test-protocol-is-set
  (expect !>((gth protocol:reins 0)))
::  remote harness update (v0.2.0)
::
++  test-de-admin-update-harness
  =/  mk
    |=  extra=(list [@t json])
    %-  pairs:enjs:format
    (weld ~[['action' s+'update-harness'] ['ship' s+'~nec'] ['key' s+'0v1']] extra)
  ;:  weld
    %+  expect-eq
      !>  `(unit admin:sur)``[%update-harness ~nec 0v1 &]
      !>  (de-admin:reins (mk ~[['force' b+&]]))
    %+  expect-eq
      !>  `(unit admin:sur)``[%update-harness ~nec 0v1 |]
      !>  (de-admin:reins (mk ~))
    %+  expect-eq
      !>  `(unit admin:sur)`~
      !>  (de-admin:reins (pairs:enjs:format ~[['action' s+'update-harness'] ['ship' s+'~nec'] ['key' s+'bad']]))
  ==
++  test-update-forced
  ;:  weld
    (expect !>((update-forced:reins %update-harness '{"force":true}')))
    (expect !>(!(update-forced:reins %update-harness '{"force":false}')))
    (expect !>(!(update-forced:reins %update-harness '{}')))
    (expect !>(!(update-forced:reins %update-harness 'not json')))
    (expect !>(!(update-forced:reins %claude-code '{"force":true}')))
  ==
::  load1 is x100 on the wire as in the report; load is the real number
++  test-load-text
  ;:  weld
    (expect-eq !>('2.79') !>((load-text:reins 279)))
    (expect-eq !>('0.05') !>((load-text:reins 5)))
    (expect-eq !>('12.00') !>((load-text:reins 1.200)))
    (expect-eq !>('0.00') !>((load-text:reins 0)))
  ==
::  clearing finished sessions (v0.2.4)
++  test-de-command-forget-session
  %+  expect-eq  !>(`(unit command:sur)``[%forget-session [~zod 0v1]])
  !>  %-  de-command:reins
      [%o (malt `(list [@t json])`~[['action' [%s 'forget-session']] ['sid' [%o (malt sid-fields)]]])]
++  test-de-admin-forget-finished
  ;:  weld
    %+  expect-eq  !>(`(unit admin:reins)``[%forget-finished ~])
    !>  (de-admin:reins [%o (malt `(list [@t json])`~[['action' [%s 'forget-finished']]])])
    %+  expect-eq  !>(`(unit admin:reins)``[%forget-finished `~d7])
    !>  %-  de-admin:reins
        [%o (malt `(list [@t json])`~[['action' [%s 'forget-finished']] ['olderThanDays' [%n '7']]])]
    %+  expect-eq  !>(`(unit admin:reins)`~)
    !>  %-  de-admin:reins
        [%o (malt `(list [@t json])`~[['action' [%s 'forget-finished']] ['olderThanDays' [%s 'x']]])]
  ==
::  run a task now (v0.2.8)
++  test-de-task-do-prompt-now
  ;:  weld
    %+  expect-eq  !>(`(unit task-do:sur)``[%prompt-now 0v1])
    !>  (de-task-do:reins [%o (malt `(list [@t json])`~[['action' [%s 'prompt-now']] ['id' [%s '0v1']]])])
    %+  expect-eq  !>(`(unit task-do:sur)`~)
    !>  (de-task-do:reins [%o (malt `(list [@t json])`~[['action' [%s 'prompt-now']] ['id' [%s 'x']]])])
  ==
::  a task's schedule: the first tick at or after it is due again
++  test-next-run
  ;:  weld
    ::  never run: the next tick
    (expect-eq !>(`(unit @da)``~2026.1.1..00.10.00) !>((next-run:reins ~ ~m10 `~2026.1.1..00.10.00)))
    ::  run 2m before the next tick, every 10m: due 8m after it, so the tick after
    %+  expect-eq  !>(`(unit @da)``~2026.1.1..00.20.00)
    !>((next-run:reins `~2026.1.1..00.08.00 ~m10 `~2026.1.1..00.10.00))
    ::  run long ago: the next tick
    %+  expect-eq  !>(`(unit @da)``~2026.1.1..00.10.00)
    !>((next-run:reins `~2025.1.1 ~m10 `~2026.1.1..00.10.00))
    ::  no tick armed: none
    (expect-eq !>(`(unit @da)`~) !>((next-run:reins ~ ~m10 ~)))
  ==
::  a task's result text: its session's newest agent text, cut
++  test-last-text
  =/  log=(list [@ud event:sur])
    :~  [3 [%status %done '']]
        [2 [%output '{"turn":"idle"}']]
        [1 [%output '{"text":"all done"}']]
        [0 [%output '{"text":"first"}']]
    ==
  =/  long  (crip (reap 700 'a'))
  ;:  weld
    (expect-eq !>(`(unit @t)``'all done') !>((last-text:reins log)))
    (expect-eq !>(`(unit @t)`~) !>((last-text:reins ~[[0 [%output '{"user":"go","images":0}']]])))
    %+  expect-eq  !>(`(unit @ud)``600)
    !>((bind (last-text:reins ~[[0 [%output (en:json:html (pairs:enjs:format ~[['text' s+long]]))]]]) (cury met 3)))
  ==
::  a task's result survives the trip to a controller; other facts do not parse
++  test-task-result-round-trips
  =/  r=task-result:sur  [[~zod 0v2] %failed 'it broke' (unix-da:reins 1.800.000.000)]
  ;:  weld
    %+  expect-eq  !>(`(unit [task-id:sur task-result:sur])``[0v1 r(status %cancelled)])
    !>((de-result-fact:reins (en-result-fact:reins 0v1 r(status %cancelled))))
    %+  expect-eq  !>(`(unit [task-id:sur task-result:sur])``[0v1 r])
    !>((de-result-fact:reins (en-result-fact:reins 0v1 r)))
    %+  expect-eq  !>(`(unit [task-id:sur task-result:sur])`~)
    !>((de-result-fact:reins (pairs:enjs:format ~[['type' s+'snapshot']])))
  ==
::  login (v0.2.34): a {action:login, account, token} command parses, with no
::  sid, and carries the token straight through to a harness request. the
::  token is secret but the codec is pure: it just copies it.
++  test-de-command-login
  =/  jon=json
    %-  pairs:enjs:format
    :~  ['action' s+'login']  ['account' s+'work']  ['token' s+'sk-ant-oat-xyz']
    ==
  ;:  weld
    %+  expect-eq  !>(`(unit command:sur)``[%login 'work' 'sk-ant-oat-xyz'])
    !>  (de-command:reins jon)
  ::  a login missing its token does not parse
    %+  expect-eq  !>(`(unit command:sur)`~)
    !>  (de-command:reins (pairs:enjs:format ~[['action' s+'login'] ['account' s+'work']]))
  ==
++  test-en-harness-req-login
  =/  req  (en-harness-req:reins [%login 'work' 'sk-ant-oat-xyz'])
  %+  expect-eq  !>  %-  pairs:enjs:format
      :~  ['action' s+'login']  ['account' s+'work']  ['token' s+'sk-ant-oat-xyz']
      ==
  !>  req
::  a login-verification report parses to a result (at is set by the app, 0 here)
++  test-de-report-login
  =/  body=json
    (pairs:enjs:format ~[['account' s+'work'] ['loggedIn' b+&] ['detail' s+'ok']])
  %+  expect-eq  !>(`report:sur`[%login 'work' & 'ok' *@da])
  !>  (need (de-report:reins 'login' body))
::  the /report login fact round-trips: the ship rides along, the token never
++  test-login-fact-round-trips
  =/  l=login-result:sur  ['work' & 'verified' (unix-da:reins 1.800.000.000)]
  ;:  weld
    %+  expect-eq  !>(`(unit [ship login-result:sur])``[~zod l])
    !>  (de-login-fact:reins (en-login-fact:reins ~zod l))
  ::  a logged-out result round-trips too
    %+  expect-eq  !>(`(unit [ship login-result:sur])``[~nec l(ok |)])
    !>  (de-login-fact:reins (en-login-fact:reins ~nec l(ok |)))
  ::  any other json yields ~
    %+  expect-eq  !>(`(unit [ship login-result:sur])`~)
    !>  (de-login-fact:reins (pairs:enjs:format ~[['type' s+'snapshot']]))
  ==
::  scheduled runs (protocol 13): +sched-next against hand-worked dates.
::  ~2026.10.16 is a Friday; [| 240] is UTC-4, so 14:00 UTC is 10:00 there
::
++  ny  `tz:sur`[| 240]
++  test-weekday
  ;:  weld
    (expect-eq !>(5) !>((weekday:reins ~2026.10.16..14.00.00)))
    (expect-eq !>(0) !>((weekday:reins ~2024.1.7)))
    (expect-eq !>(6) !>((weekday:reins ~2024.1.6)))
  ==
++  test-sched-next-daily
  ;:  weld
    ::  9:00 has passed today (10:00 there): tomorrow 9:00, 13:00 UTC
    %+  expect-eq  !>(~2026.10.17..13.00.00)
    !>((sched-next:reins [%daily 9 0] ny ~ ~2026.10.16..14.00.00))
    ::  11:00 is still ahead today: 15:00 UTC
    %+  expect-eq  !>(~2026.10.16..15.00.00)
    !>((sched-next:reins [%daily 11 0] ny ~ ~2026.10.16..14.00.00))
    ::  22:00 there on the 16th is 02:00 UTC on the 17th: 9:00 on the 17th there
    %+  expect-eq  !>(~2026.10.17..13.00.00)
    !>((sched-next:reins [%daily 9 0] ny ~ ~2026.10.17..02.00.00))
    ::  strictly after: exactly 9:00 there fires tomorrow, not now
    %+  expect-eq  !>(~2026.10.17..13.00.00)
    !>((sched-next:reins [%daily 9 0] ny ~ ~2026.10.16..13.00.00))
    ::  east of UTC, a half-hour zone (+5:30): 14:00 UTC is 19:30 there
    %+  expect-eq  !>(~2026.10.16..14.30.00)
    !>((sched-next:reins [%daily 20 0] [& 330] ~ ~2026.10.16..14.00.00))
  ==
++  test-sched-next-hourly
  ;:  weld
    %+  expect-eq  !>(~2026.10.16..14.30.00)
    !>((sched-next:reins [%hourly 30] ny ~ ~2026.10.16..14.00.00))
    %+  expect-eq  !>(~2026.10.16..15.00.00)
    !>((sched-next:reins [%hourly 0] ny ~ ~2026.10.16..14.00.00))
    %+  expect-eq  !>(~2026.10.16..15.15.00)
    !>((sched-next:reins [%hourly 15] ny ~ ~2026.10.16..14.20.00))
  ==
++  test-sched-next-weekly
  ;:  weld
    ::  Monday 9:00 there: Monday the 19th, 13:00 UTC
    %+  expect-eq  !>(~2026.10.19..13.00.00)
    !>((sched-next:reins [%weekly 1 9 0] ny ~ ~2026.10.16..14.00.00))
    ::  Friday 9:00 has passed this Friday: next Friday
    %+  expect-eq  !>(~2026.10.23..13.00.00)
    !>((sched-next:reins [%weekly 5 9 0] ny ~ ~2026.10.16..14.00.00))
    ::  Friday 11:00 is still ahead today
    %+  expect-eq  !>(~2026.10.16..15.00.00)
    !>((sched-next:reins [%weekly 5 11 0] ny ~ ~2026.10.16..14.00.00))
  ==
++  test-sched-next-every
  ;:  weld
    ::  no last run: n hours from now
    %+  expect-eq  !>(~2026.10.16..20.00.00)
    !>((sched-next:reins [%every 6] ny ~ ~2026.10.16..14.00.00))
    ::  last run 2 h ago: 4 h from now
    %+  expect-eq  !>(~2026.10.16..18.00.00)
    !>((sched-next:reins [%every 6] ny `~2026.10.16..12.00.00 ~2026.10.16..14.00.00))
    ::  last run 7 h ago (a missed fire): skipped, n hours from now
    %+  expect-eq  !>(~2026.10.16..20.00.00)
    !>((sched-next:reins [%every 6] ny `~2026.10.16..07.00.00 ~2026.10.16..14.00.00))
  ==
::  the poke JSON
++  sched-target-json
  ^-  json
  %-  pairs:enjs:format
  :~  ['host' s+'~nec']  ['agent' s+'claude-code']  ['cwd' s+'/w/p']
      ['opts' s+'{"project":"p","account":"claude1"}']  ['prompt' s+'check the feeds']
  ==
++  sched-json
  |=  [act=@t extra=(list [@t json])]
  ^-  json
  %-  pairs:enjs:format
  ::  extra last: a later pair replaces an earlier one with its key
  %+  weld
    ^-  (list [@t json])
    :~  ['action' s+act]  ['name' s+'feeds']  ['target' sched-target-json]
        ['cadence' (pairs:enjs:format ~[['kind' s+'daily'] ['hour' (numb:enjs:format 9)] ['minute' (numb:enjs:format 0)]])]
        ['tz' (pairs:enjs:format ~[['offset' [%n '-240']]])]
    ==
  extra
++  test-de-schedule-do-add-and-edit
  =/  tg  `sched-target:sur`[~nec %claude-code '/w/p' '{"project":"p","account":"claude1"}' 'check the feeds']
  ;:  weld
    %+  expect-eq  !>(`(unit schedule-do:sur)``[%add 'feeds' tg [%daily 9 0] [| 240]])
    !>((de-schedule-do:reins (sched-json 'add' ~)))
    %+  expect-eq  !>(`(unit schedule-do:sur)``[%edit 0v7 'feeds' tg [%daily 9 0] [| 240]])
    !>((de-schedule-do:reins (sched-json 'edit' ~[['id' s+'0v7']])))
    ::  an edit must name the schedule
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((de-schedule-do:reins (sched-json 'edit' ~)))
  ==
++  test-de-schedule-do-refuses-bad-fields
  =/  with
    |=  [k=@t v=json]
    (de-schedule-do:reins (sched-json 'add' ~[[k v]]))
  =/  tgt
    |=  [k=@t v=json]
    =/  t  sched-target-json
    ?>  ?=([%o *] t)
    (pairs:enjs:format ~(tap by (~(put by p.t) k v)))
  ;:  weld
    ::  hour 24, minute 60, every 0 hours, day 7: out of range
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'cadence' (pairs:enjs:format ~[['kind' s+'daily'] ['hour' (numb:enjs:format 24)] ['minute' (numb:enjs:format 0)]])))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'cadence' (pairs:enjs:format ~[['kind' s+'hourly'] ['minute' (numb:enjs:format 60)]])))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'cadence' (pairs:enjs:format ~[['kind' s+'every'] ['hours' (numb:enjs:format 0)]])))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'cadence' (pairs:enjs:format ~[['kind' s+'weekly'] ['day' (numb:enjs:format 7)] ['hour' (numb:enjs:format 1)] ['minute' (numb:enjs:format 0)]])))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'cadence' (pairs:enjs:format ~[['kind' s+'cron']])))
    ::  a zone more than a day off
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'tz' (pairs:enjs:format ~[['offset' (numb:enjs:format 1.441)]])))
    ::  opts that are not a JSON object, an empty prompt, a bad host, an odd agent
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'target' (tgt 'opts' s+'not json')))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'target' (tgt 'prompt' s+'')))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'target' (tgt 'host' s+'nec')))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((with 'target' (tgt 'agent' s+'Claude Code')))
  ==
++  test-de-schedule-do-small-actions
  ;:  weld
    %+  expect-eq  !>(`(unit schedule-do:sur)``[%toggle 0v7 |])
    !>((de-schedule-do:reins (pairs:enjs:format ~[['action' s+'toggle'] ['id' s+'0v7'] ['enabled' b+|]])))
    %+  expect-eq  !>(`(unit schedule-do:sur)``[%remove 0v7])
    !>((de-schedule-do:reins (pairs:enjs:format ~[['action' s+'remove'] ['id' s+'0v7']])))
    %+  expect-eq  !>(`(unit schedule-do:sur)``[%run-now 0v7])
    !>((de-schedule-do:reins (pairs:enjs:format ~[['action' s+'run-now'] ['id' s+'0v7']])))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((de-schedule-do:reins (pairs:enjs:format ~[['action' s+'toggle'] ['id' s+'0v7']])))
    %+  expect-eq  !>(`(unit schedule-do:sur)``[%quiet 0v7 &])
    !>((de-schedule-do:reins (pairs:enjs:format ~[['action' s+'quiet'] ['id' s+'0v7'] ['quiet' b+&]])))
    %+  expect-eq  !>(`(unit schedule-do:sur)`~)
    !>((de-schedule-do:reins (pairs:enjs:format ~[['action' s+'quiet'] ['id' s+'0v7']])))
  ==
++  test-en-schedules-shape
  =/  sc=schedule:sur
    :*  0v7  'feeds'  &
        [~nec %claude-code '/w/p' '{}' 'go']
        [%weekly 1 9 30]  [| 240]  ~2026.10.19..13.30.00
        `[~2026.10.12..13.30.00 [~zod 0v1] 'started']
    ==
  =/  j  (en-schedules:reins ~[sc] ~)
  ?>  ?=([%a [%o *] ~] j)
  =/  o  p.i.p.j
  ;:  weld
    ::  one made before protocol 18 has no book: not quiet, no runs
    (expect-eq !>(`json`b+|) !>((~(got by o) 'quiet')))
    (expect-eq !>(`json`[%a ~]) !>((~(got by o) 'runs')))
    (expect-eq !>(`json`b+|) !>((~(got by o) 'running')))
    (expect-eq !>(`json`s+'0v7') !>((~(got by o) 'id')))
    (expect-eq !>(`json`(numb:enjs:format (da-unix:reins ~2026.10.19..13.30.00))) !>((~(got by o) 'next')))
    (expect-eq !>(`json`(pairs:enjs:format ~[['offset' [%n '-240']]])) !>((~(got by o) 'tz')))
    %+  expect-eq
      !>  `json`(pairs:enjs:format ~[['kind' s+'weekly'] ['day' (numb:enjs:format 1)] ['hour' (numb:enjs:format 9)] ['minute' (numb:enjs:format 30)]])
    !>  (~(got by o) 'cadence')
  ==
::  run outcomes (protocol 18)
++  test-en-schedules-runs
  =/  sc=schedule:sur
    :*  0v7  'feeds'  &
        [~nec %claude-code '/w/p' '{}' 'go']
        [%hourly 0]  [| 240]  ~2026.10.19..13.00.00  ~
    ==
  =/  r=sched-run:sur  [~2026.10.19..12.00.00 [~zod 0v1] %reported 'news']
  =/  bk=sched-book:sur  [& `[[~zod 0v2] ~2026.10.19..13.00.00 |] ~[r] 2 ~ ~]
  =/  j  (en-schedules:reins ~[sc] (my ~[[0v7 bk]]))
  ?>  ?=([%a [%o *] ~] j)
  =/  o  p.i.p.j
  ;:  weld
    (expect-eq !>(`json`b+&) !>((~(got by o) 'quiet')))
    (expect-eq !>(`json`b+&) !>((~(got by o) 'running')))
    (expect-eq !>(`json`(numb:enjs:format 2)) !>((~(got by o) 'streak')))
    %+  expect-eq
      !>  ^-  json
          :-  %a
          :~  %-  pairs:enjs:format
              :~  ['at' (numb:enjs:format (da-unix:reins ~2026.10.19..12.00.00))]
                  ['sid' (en-sid:reins [~zod 0v1])]
                  ['outcome' s+'reported']
                  ['text' s+'news']
          ==  ==
    !>  (~(got by o) 'runs')
  ==
++  test-is-silent
  ;:  weld
    (expect !>((is-silent:reins '[SILENT]')))
    (expect !>((is-silent:reins '`[silent]`')))
    (expect !>((is-silent:reins 'SILENT')))
    (expect !>((is-silent:reins '**[Silent]**.')))
    (expect !>((is-silent:reins 'Nothing new today.\0a\0a[SILENT]\0a')))
    (expect !>(!(is-silent:reins 'Three new posts.')))
    (expect !>(!(is-silent:reins '[SILENT] but here is a report')))
    (expect !>(!(is-silent:reins '')))
  ==
++  test-sched-prompt
  ;:  weld
    (expect-eq !>('go') !>((sched-prompt:reins 'go' |)))
    %+  expect-eq
      !>('go\0a\0aIf there is nothing worth reporting, reply with exactly [SILENT].')
    !>((sched-prompt:reins 'go' &))
  ==
++  test-run-result
  ;:  weld
    (expect-eq !>('reported') !>((run-result:reins [*@da *sid:sur %reported 'news'])))
    (expect-eq !>('quiet') !>((run-result:reins [*@da *sid:sur %quiet '[SILENT]'])))
    (expect-eq !>('skipped: the harness is down') !>((run-result:reins [*@da *sid:sur %skipped 'skipped: the harness is down'])))
    (expect-eq !>('failed') !>((run-result:reins [*@da *sid:sur %failed ''])))
  ==
::  feature requests (protocol 14)
++  req-json
  |=  l=(list [@t json])
  (de-request-do:reins (pairs:enjs:format l))
++  run-json
  ^-  json
  %-  pairs:enjs:format
  :~  ['host' s+'~nec']  ['agent' s+'claude-code']  ['cwd' s+'/w/p']  ['opts' s+'{"project":"p"}']  ==
++  test-de-request-do
  ;:  weld
    %+  expect-eq  !>(`(unit request-do:sur)``[%add 'p' 'dark mode'])
    !>((req-json ~[['action' s+'add'] ['app' s+'p'] ['text' s+'dark mode']]))
    %+  expect-eq  !>(`(unit request-do:sur)``[%edit 0v7 'p' 'better'])
    !>((req-json ~[['action' s+'edit'] ['id' s+'0v7'] ['app' s+'p'] ['text' s+'better']]))
    %+  expect-eq  !>(`(unit request-do:sur)``[%start 0v7 [~nec %claude-code '/w/p' '{"project":"p"}']])
    !>((req-json ~[['action' s+'start'] ['id' s+'0v7'] ['run' run-json]]))
    %+  expect-eq  !>(`(unit request-do:sur)``[%move 0v7 &])
    !>((req-json ~[['action' s+'move'] ['id' s+'0v7'] ['up' b+&]]))
    %+  expect-eq  !>(`(unit request-do:sur)``[%stop 0v7])
    !>((req-json ~[['action' s+'stop'] ['id' s+'0v7']]))
    ::  empty text, an edit without its id, a run whose opts are no object
    %+  expect-eq  !>(`(unit request-do:sur)`~)
    !>((req-json ~[['action' s+'add'] ['app' s+'p'] ['text' s+'']]))
    %+  expect-eq  !>(`(unit request-do:sur)`~)
    !>((req-json ~[['action' s+'edit'] ['app' s+'p'] ['text' s+'x']]))
    %+  expect-eq  !>(`(unit request-do:sur)`~)
    !>  %-  req-json
        :~  ['action' s+'start']  ['id' s+'0v7']
            ['run' (pairs:enjs:format ~[['host' s+'~nec'] ['agent' s+'claude-code'] ['cwd' s+'/w'] ['opts' s+'nope']])]
        ==
  ==
++  test-request-prompt-has-the-contract
  =/  r=request:sur  [0v1 'p' 'add dark mode' %queued ~2026.1.1 ~ ~ ~ '']
  =/  t=tape  (trip (request-prompt:reins r))
  ;:  weld
    (expect-eq !>(&) !>(=("add dark mode" (scag 13 t))))
    (expect-eq !>(&) !>(?=(^ (find (trip (done-token-for:reins 0v1)) t))))
  ==
++  test-en-requests-orders-by-app-then-queue
  =/  mk
    |=  [id=@uv app=@t q=(unit @da) c=@da]
    ^-  request:sur
    [id app 'x' ?~(q %held %queued) c q ~ ~ '']
  =/  j
    %-  en-requests:reins
    :~  (mk 0v1 'b' ~ ~2026.1.1)
        (mk 0v2 'a' `~2026.1.5 ~2026.1.1)
        (mk 0v3 'a' `~2026.1.3 ~2026.1.2)
        (mk 0v4 'a' ~ ~2026.1.4)
    ==
  ?>  ?=([%a *] j)
  =/  ids  (turn p.j |=(e=json ?>(?=([%o *] e) (~(got by p.e) 'id'))))
  (expect-eq !>(`(list json)`~[s+'0v3' s+'0v2' s+'0v4' s+'0v1']) !>(ids))
::  machine states (state-18)
++  test-de-admin-set-device-state
  =/  mk
    |=  [shp=@t sta=@t]
    %-  pairs:enjs:format
    ~[['action' s+'set-device-state'] ['ship' s+shp] ['state' s+sta]]
  ;:  weld
    %+  expect-eq  !>(`(unit admin:sur)``[%set-device-state ~nec %paused])
    !>((de-admin:reins (mk '~nec' 'paused')))
    %+  expect-eq  !>(`(unit admin:sur)``[%set-device-state ~nec %draining])
    !>((de-admin:reins (mk '~nec' 'draining')))
    %+  expect-eq  !>(`(unit admin:sur)``[%set-device-state ~nec %active])
    !>((de-admin:reins (mk '~nec' 'active')))
    ::  retired is no state: a machine is retired by forgetting it
    (expect-eq !>(`(unit admin:sur)`~) !>((de-admin:reins (mk '~nec' 'retired'))))
    (expect-eq !>(`(unit admin:sur)`~) !>((de-admin:reins (mk 'nec' 'paused'))))
    %+  expect-eq  !>(`(unit admin:sur)`~)
    !>  %-  de-admin:reins
        (pairs:enjs:format ~[['action' s+'set-device-state'] ['ship' s+'~nec']])
  ==
::
++  test-de-admin-forget-device
  =/  mk
    |=  extra=(list [@t json])
    (pairs:enjs:format (weld ~[['action' s+'forget-device']] extra))
  ;:  weld
    %+  expect-eq  !>(`(unit admin:sur)``[%forget-device ~nec |])
    !>((de-admin:reins (mk ~[['ship' s+'~nec']])))
    %+  expect-eq  !>(`(unit admin:sur)``[%forget-device ~nec &])
    !>((de-admin:reins (mk ~[['ship' s+'~nec'] ['force' b+&]])))
    (expect-eq !>(`(unit admin:sur)`~) !>((de-admin:reins (mk ~))))
    (expect-eq !>(`(unit admin:sur)`~) !>((de-admin:reins (mk ~[['ship' s+'nec']]))))
  ==
::  a project's machines, and its held ones, as ship names
++  dispatch-ships
  |=  [j=json key=@t]
  ^-  (list json)
  ?>  ?=([%o *] j)
  =/  ps  (~(got by p.j) 'projects')
  ?>  ?=([%a [%o *] ~] ps)
  =/  ms  (~(got by p.i.p.ps) key)
  ?>  ?=([%a *] ms)
  (turn p.ms |=(m=json ?>(?=([%o *] m) (~(got by p.m) 'ship'))))
::  a machine that is paused or draining is never among a project's
::  machines: it is listed as held, with its state
++  test-en-dispatch-leaves-out-held-machines
  =/  hosts  ~[[~nec (host ~[(proj | 0)] 90 0)] [~bud (host ~[(proj | 0)] 50 0)] [~zod (host ~[(proj | 0)] 10 0)]]
  =/  states=(map ship device-state:sur)  (my ~[[~nec %paused] [~zod %draining] [~bud %active]])
  =/  j  (en-dispatch:reins now hosts states)
  =/  all  (en-dispatch:reins now hosts ~)
  ?>  ?=([%o *] j)
  =/  ps  (~(got by p.j) 'projects')
  ?>  ?=([%a [%o *] ~] ps)
  =/  hs  (~(got by p.i.p.ps) 'held')
  ?>  ?=([%a [%o *] [%o *] ~] hs)
  ;:  weld
    (expect-eq !>(`(list json)`~[s+'~bud']) !>((dispatch-ships j 'machines')))
    (expect-eq !>(`(list json)`~[s+'~nec' s+'~zod']) !>((dispatch-ships j 'held')))
    (expect-eq !>(`(unit json)``s+'paused') !>((~(get by p.i.p.hs) 'state')))
    (expect-eq !>(`(unit json)``s+'draining') !>((~(get by p.i.t.p.hs) 'state')))
    (expect-eq !>(`(unit json)``s+'/p/reins') !>((~(get by p.i.p.hs) 'path')))
    ::  with no states every machine is offered and none is held
    (expect-eq !>(`(list json)`~[s+'~nec' s+'~bud' s+'~zod']) !>((dispatch-ships all 'machines')))
    (expect-eq !>(`(list json)`~) !>((dispatch-ships all 'held')))
  ==
::
++  test-active-hosts-skips-paused-and-draining
  =/  hosts  ~[[~nec (host ~ 90 0)] [~bud (host ~ 50 0)] [~zod (host ~ 10 0)]]
  =/  states=(map ship device-state:sur)  (my ~[[~nec %paused] [~zod %draining]])
  ;:  weld
    %+  expect-eq  !>(`(list ship)`~[~bud])
    !>((turn (active-hosts:reins hosts states) |=([s=ship *] s)))
    %+  expect-eq  !>(`(list ship)`~[~nec ~zod])
    !>((turn (held-hosts:reins hosts states) |=([s=ship *] s)))
  ==
::  /x/devices carries each machine's state, and our own
++  test-en-devices-carries-state
  =/  j
    %:  en-devices:reins
      ~zod  %paused  ~
      ~[[~nec & %up %draining] [~bud | %unknown %active]]
      ~  ~
    ==
  ?>  ?=([%o *] j)
  =/  ds  (~(got by p.j) 'devices')
  =/  me  (~(got by p.j) 'self')
  ?>  ?=([%a [%o *] [%o *] ~] ds)
  ?>  ?=([%o *] me)
  ;:  weld
    (expect-eq !>(`(unit json)``s+'draining') !>((~(get by p.i.p.ds) 'state')))
    (expect-eq !>(`(unit json)``s+'active') !>((~(get by p.i.t.p.ds) 'state')))
    (expect-eq !>(`(unit json)``s+'paused') !>((~(get by p.me) 'state')))
    ::  the fields an older client reads are as they were
    (expect-eq !>(`(unit json)``s+'~nec') !>((~(get by p.i.p.ds) 'ship')))
    (expect-eq !>(`(unit json)``b+&) !>((~(get by p.i.p.ds) 'online')))
    (expect-eq !>(`(unit json)``s+'up') !>((~(get by p.i.p.ds) 'harness')))
  ==
::  what may start on a paused or draining machine: the helpers that
::  place no work there and a shell, and never a handoff's or a move's
::  import or a coding agent
++  test-runs-held
  =/  yes=(list @ta)
    :~  %drain-scan  %reclaim  %update-harness  %harness-config  %changes
        %backups  %handoff-export  %handoff-move-export  %handoff-copy  %shell
    ==
  =/  no=(list @ta)  ~[%handoff-import %handoff-move-import %claude-code %hermes %echo]
  ;:  weld
    (expect-eq !>(&) !>((levy yes runs-held:reins)))
    (expect-eq !>(|) !>((lien no runs-held:reins)))
  ==
::  a task's row says what holds it, null when nothing does
++  test-en-task-status-held
  =/  t=task:sur  [0v1 'p' 'do it' [~nec %claude-code ''] '/tmp' %open ~2026.1.1 ~zod ~ ~]
  =/  held  (en-task-status:reins t ~ ~ ~ `%paused)
  =/  free  (en-task-status:reins t ~ ~ ~ ~)
  ?>  &(?=([%o *] held) ?=([%o *] free))
  ;:  weld
    (expect-eq !>(`(unit json)``s+'paused') !>((~(get by p.held) 'held')))
    (expect-eq !>(`(unit json)``~) !>((~(get by p.free) 'held')))
  ==
::  service connections (protocol 20)
::
++  dj
  |=  t=@t
  ^-  json
  (need (de:json:html t))
++  test-de-connection-do
  ;:  weld
    %+  expect-eq
      !>  `(unit connection-do:sur)``[%put 0v1a ~nec %gmail 'Work' '{}']
      !>  (de-connection-do:reins (dj '{"action":"put","id":"0v1a","host":"~nec","kind":"gmail","name":"Work","fields":"{}"}'))
    %+  expect-eq
      !>  `(unit connection-do:sur)``[%grant 0v1a '' (sy `(list conn-scope:sur)`~[%read %draft])]
      !>  (de-connection-do:reins (dj '{"action":"grant","id":"0v1a","project":"","scopes":["read","draft"]}'))
    %+  expect-eq
      !>  `(unit connection-do:sur)``[%allow 0v1a (sy ~['bob@x.com' '@corp.com' '*'])]
      !>  (de-connection-do:reins (dj '{"action":"allow","id":"0v1a","allow":[" Bob@X.com ","@corp.com","*"]}'))
    %+  expect-eq
      !>  `(unit connection-do:sur)``[%remove 0v1a]
      !>  (de-connection-do:reins (dj '{"action":"remove","id":"0v1a"}'))
    ::  an unknown kind or scope, a bad address, a bad name or id: none
    (expect-eq !>(~) !>((de-connection-do:reins (dj '{"action":"put","id":"0v1a","host":"~nec","kind":"pop3","name":"W","fields":"{}"}'))))
    (expect-eq !>(~) !>((de-connection-do:reins (dj '{"action":"grant","id":"0v1a","project":"p","scopes":["read","fly"]}'))))
    (expect-eq !>(~) !>((de-connection-do:reins (dj '{"action":"allow","id":"0v1a","allow":["bob x.com"]}'))))
    (expect-eq !>(~) !>((de-connection-do:reins (dj '{"action":"allow","id":"0v1a","allow":["no-at"]}'))))
    (expect-eq !>(~) !>((de-connection-do:reins (dj '{"action":"rename","id":"0v1a","name":""}'))))
    (expect-eq !>(~) !>((de-connection-do:reins (dj '{"action":"check","id":"zz"}'))))
  ==
++  test-de-conn-result
  ;:  weld
    %+  expect-eq
      !>  `(unit conn-result:sur)``[0v1a %ok 'connected' 'me@f.com']
      !>  (de-conn-result:reins (dj '{"id":"0v1a","status":"ok","detail":"connected","address":"me@f.com"}'))
    %+  expect-eq
      !>  `(unit conn-result:sur)``[0v1a %gone 'removed' '']
      !>  (de-conn-result:reins (dj '{"id":"0v1a","status":"gone","detail":"removed"}'))
    (expect-eq !>(~) !>((de-conn-result:reins (dj '{"id":"0v1a","status":"great"}'))))
  ==
++  test-grant-key
  ;:  weld
    (expect-eq !>(`(unit @t)``'p') !>((grant-key:reins '{"project":"p"}')))
    (expect-eq !>(`(unit @t)``'') !>((grant-key:reins '{"general":true}')))
    (expect-eq !>(`(unit @t)`~) !>((grant-key:reins '{"account":"w"}')))
    (expect-eq !>(`(unit @t)`~) !>((grant-key:reins 'not json')))
  ==
++  test-with-grants-leaves-other-opts-alone
  ;:  weld
    (expect-eq !>('not json') !>((with-grants:reins 'not json' ~zod ~)))
    (expect-eq !>('{"project":"p"}') !>((with-grants:reins '{"project":"p"}' ~zod ~)))
    (expect-eq !>('{"project":"p"}') !>((with-grants:reins '{"project":"p","connections":[1]}' ~zod ~)))
    (expect-eq !>(|) !>((has-grants:reins '{"connections":[]}')))
    (expect-eq !>(&) !>((has-grants:reins '{"connections":[{}]}')))
  ==
::  protocol 20: event cadences, secrets, activity and new mail
++  test-event-cadence-round-trip
  =/  rt  |=(c=cadence:sur (de-cadence:reins (en-cadence:reins c)))
  ;:  weld
    (expect-eq !>(`(unit cadence:sur)``[%hook ~]) !>((rt [%hook ~])))
    (expect-eq !>(`(unit cadence:sur)``[%mail 0v1a]) !>((rt [%mail 0v1a])))
    (expect-eq !>(~) !>((de-cadence:reins (dj '{"kind":"mail"}'))))
    (expect-eq !>(~) !>((de-cadence:reins (dj '{"kind":"mail","connection":"zz"}'))))
    (expect-eq !>(&) !>((sched-event:reins [%hook ~])))
    (expect-eq !>(&) !>((sched-event:reins [%mail 0v1])))
    (expect-eq !>(|) !>((sched-event:reins [%every 2])))
    (expect-eq !>(~2026.1.1) !>((sched-next:reins [%hook ~] *tz:sur ~ ~2026.1.1)))
  ==
++  test-de-schedule-do-rotate-hook
  ;:  weld
    %+  expect-eq  !>(`(unit schedule-do:sur)``[%rotate-hook 0v7])
    !>((de-schedule-do:reins (dj '{"action":"rotate-hook","id":"0v7"}')))
    (expect-eq !>(~) !>((de-schedule-do:reins (dj '{"action":"rotate-hook"}'))))
  ==
++  test-en-schedules-hooks-carries-the-token
  =/  sc=schedule:sur  *schedule:sur
  =/  j  (en-schedules-hooks:reins ~[sc(id 0v7)] ~ (my ~[[0v7 0vab]]))
  =/  t  (trip (en:json:html j))
  =/  j2  (en-schedules:reins ~[sc(id 0v7)] ~)
  ;:  weld
    (expect-eq !>(&) !>(?=(^ (find "\"hook\":\"0vab\"" t))))
    (expect-eq !>(&) !>(?=(^ (find "\"hook\":null" (trip (en:json:html j2))))))
  ==
++  test-secret-kind-and-use-scope
  ;:  weld
    (expect-eq !>(`(unit conn-kind:sur)``%secret) !>((de-conn-kind:reins 'secret')))
    (expect-eq !>(`(unit conn-scope:sur)``%use) !>((de-conn-scope:reins 'use')))
    (expect-eq !>(&) !>(?=(^ (find "use" (trip (en:json:html (en-scopes:reins (sy ~[%use]))))))))
    (expect-eq !>(&) !>((scopes-fit:reins %secret (sy ~[%use]))))
    (expect-eq !>(&) !>((scopes-fit:reins %secret ~)))
    (expect-eq !>(|) !>((scopes-fit:reins %secret (sy ~[%use %read]))))
    (expect-eq !>(&) !>((scopes-fit:reins %imap (sy ~[%read %send]))))
    (expect-eq !>(|) !>((scopes-fit:reins %gmail (sy ~[%read %use]))))
  ==
++  test-de-conn-audit
  ;:  weld
    %+  expect-eq
      !>  `(unit conn-audit:sur)``[0v1a [~zod 0v5] 'send' %denied 'to a']
      !>  %-  de-conn-audit:reins
          (dj '{"id":"0v1a","sid":{"controller":"~zod","key":"0v5"},"tool":"send","outcome":"denied","note":"to a"}')
    %+  expect-eq
      !>  `(unit conn-audit:sur)``[0v1a [~zod 0v5] 'read' %ok '']
      !>  %-  de-conn-audit:reins
          (dj '{"id":"0v1a","sid":{"controller":"~zod","key":"0v5"},"tool":"read","outcome":"ok"}')
    %+  expect-eq  !>(~)
      !>  %-  de-conn-audit:reins
          (dj '{"id":"0v1a","sid":{"controller":"~zod","key":"0v5"},"tool":"read","outcome":"great"}')
    %+  expect-eq  !>(~)
      !>  %-  de-conn-audit:reins
          (dj '{"id":"0v1a","sid":{"controller":"~zod","key":"0v5"},"outcome":"ok"}')
  ==
++  test-de-conn-mail
  ;:  weld
    %+  expect-eq  !>(`(unit conn-mail:sur)``[0v1a '42'])
    !>((de-conn-mail:reins (dj '{"id":"0v1a","mark":"42"}')))
    (expect-eq !>(~) !>((de-conn-mail:reins (dj '{"id":"0v1a","mark":"4a"}'))))
    (expect-eq !>(~) !>((de-conn-mail:reins (dj '{"id":"0v1a","mark":""}'))))
    (expect-eq !>(~) !>((de-conn-mail:reins (dj '{"mark":"4"}'))))
    (expect-eq !>(&) !>((mark-ok:reins (crip (reap 40 '9')))))
    (expect-eq !>(|) !>((mark-ok:reins (crip (reap 41 '9')))))
  ==
++  test-conn-event-fact-round-trip
  =/  au=conn-audit:sur  [0v1a [~zod 0v5] 'send' %ok 'n']
  =/  ml=conn-mail:sur  [0v1a '7']
  ;:  weld
    %+  expect-eq  !>(`(unit [ship report:sur])``[~nec %conn-audit au])
    !>((de-conn-event-fact:reins (en-conn-audit-fact:reins ~nec au)))
    %+  expect-eq  !>(`(unit [ship report:sur])``[~nec %conn-mail ml])
    !>((de-conn-event-fact:reins (en-conn-mail-fact:reins ~nec ml)))
    (expect-eq !>(~) !>((de-conn-event-fact:reins (dj '{"type":"login","ship":"~nec"}'))))
  ==
++  test-en-harness-req-connection-watch
  =/  jon  (en-harness-req:reins [%connection-watch 0v1a |])
  ?>  ?=([%o *] jon)
  ;:  weld
    (expect-eq !>(`(unit json)``s+'connection-watch') !>((~(get by p.jon) 'action')))
    (expect-eq !>(`(unit json)``s+'0v1a') !>((~(get by p.jon) 'id')))
    (expect-eq !>(`(unit json)``b+|) !>((~(get by p.jon) 'on')))
  ==
++  test-event-prompts
  =/  hw  (trip (hook-why:reins ~[['content-type' 'a/b']] 'x >>>webhook y <<<z'))
  ;:  weld
    (expect-eq !>('p') !>((event-prompt:reins 'p' '')))
    (expect-eq !>('p\0a\0aw') !>((event-prompt:reins 'p' 'w')))
    (expect-eq !>(&) !>(?=(^ (find "the Fastmail inbox" (trip (mail-why:reins 'Fastmail'))))))
    (expect-eq !>("a> >> b< <<") !>((unfence:reins "a>>> b<<<")))
    (expect-eq !>("a>b") !>((unfence:reins "a>b")))
    (expect-eq !>(&) !>(?=(^ (find "content-type: a/b" hw))))
    (expect-eq !>(&) !>(?=(^ (find "x > >>webhook y < <<z" hw))))
    (expect-eq !>(&) !>(?=(^ (find "\0a>>>webhook" hw))))
    (expect-eq !>(~) !>((find ">>>webhook y" hw)))
  ==
::  +drop-report-flags: a report's flag (left by an older desk) goes, a
::  failing run's flag stays
++  test-drop-report-flags-keeps-failures
  =/  rep=sid:sur  [~zod 0v1]
  =/  bad=sid:sur  [~zod 0v2]
  =/  bk=sched-book:sur
    :*  &  ~
        :~  [~2026.10.19..13.00.00 bad %failed '']
            [~2026.10.18..13.00.00 rep %reported 'news']
        ==
        3  (sy ~[rep bad])  ~
    ==
  =/  out  (drop-report-flags:reins (my ~[[0v9 bk]]))
  (expect-eq !>(`(set sid:sur)`(sy ~[bad])) !>(flags:(~(got by out) 0v9)))
++  test-en-seen
  =/  j=json  (en-seen:reins [~zod `@uv`0v1] 500)
  ?>  ?=([%o *] j)
  =/  inner=(unit json)  (~(get by p.j) 'seen')
  (expect-eq !>(`(unit seen-do:sur)``[[~zod `@uv`0v1] 500]) !>(?~(inner ~ (de-seen-do:reins u.inner))))
++  test-de-admin-and-en-starred
  =/  a1  (de-admin:reins (dj '{"action":"set-starred","sid":{"controller":"~zod","key":"0v1"},"starred":true}'))
  =/  a2  (de-admin:reins (dj '{"action":"set-starred","sid":{"controller":"~zod","key":"0v1"},"starred":false}'))
  =/  bad  (de-admin:reins (dj '{"action":"set-starred","sid":{"controller":"~zod","key":"0v1"}}'))
  =/  row  (with-starred:reins (dj '{"status":"running"}') &)
  =/  fact  (en-starred:reins [~zod `@uv`0v1] &)
  ?>  ?=([%o *] row)
  ?>  ?=([%o *] fact)
  ;:  weld
    (expect-eq !>(`(unit admin:sur)``[%set-starred [~zod `@uv`0v1] &]) !>(a1))
    (expect-eq !>(`(unit admin:sur)``[%set-starred [~zod `@uv`0v1] |]) !>(a2))
    (expect-eq !>(`(unit admin:sur)`~) !>(bad))
    (expect-eq !>(`(unit json)``b+&) !>((~(get by p.row) 'starred')))
    (expect-eq !>(&) !>((~(has by p.fact) 'starred')))
  ==
::  fleet watchdog (protocol 22): codecs, duration formatting, mutes, roles
++  test-watchdog-report-and-fact-round-trip
  =/  raw=json
    %-  dj
    '{"name":"beelink","role":"watcher","intervalS":60,"checks":[{"id":"ha","name":"Home Assistant","severity":"critical","status":"ok","detail":"HTTP 200","latencyMs":12}]}'
  =/  wr  (de-watchdog-report:reins raw)
  ?>  ?=(^ wr)
  =/  fact=json  (en-watchdog-fact:reins u.wr)
  ;:  weld
    (expect-eq !>('beelink') !>(name.u.wr))
    (expect-eq !>(`host-role:sur`%watcher) !>(role.u.wr))
    (expect-eq !>(60) !>(interval.u.wr))
    (expect-eq !>(1) !>((lent checks.u.wr)))
    (expect-eq !>(`(unit watchdog-report:sur)`wr) !>((de-watchdog-fact:reins fact)))
    (expect-eq !>(`(unit watchdog-report:sur)`~) !>((de-watchdog-fact:reins (dj '{"type":"owners"}'))))
  ==
++  test-de-watchdog-do
  ;:  weld
    %+  expect-eq  !>(`(unit watchdog-do:sur)``[%mute ~nec ~ `~m30])
    !>((de-watchdog-do:reins (dj '{"action":"mute","ship":"~nec","minutes":30}')))
  ::
    %+  expect-eq  !>(`(unit watchdog-do:sur)``[%mute ~nec `'ha' ~])
    !>((de-watchdog-do:reins (dj '{"action":"mute","ship":"~nec","check":"ha"}')))
  ::
    %+  expect-eq  !>(`(unit watchdog-do:sur)``[%unmute ~nec `'ha'])
    !>((de-watchdog-do:reins (dj '{"action":"unmute","ship":"~nec","check":"ha"}')))
  ::
    %+  expect-eq  !>(`(unit watchdog-do:sur)``[%configure ~nec `'beelink' `%watcher `& `~m1 `~m3 `~h1])
    !>((de-watchdog-do:reins (dj '{"action":"configure","ship":"~nec","name":"beelink","role":"watcher","enabled":true,"intervalS":60,"missAfterS":180,"remindS":3600}')))
  ==
++  test-watchdog-helpers
  =/  now=@da  ~2026.12.16..12.00.00
  =/  w=watch-host:sur  default-watch-host:reins
  =/  wm=watch-host:sur  w(host-mute ``(add now ~m10))
  =/  wc=watch-host:sur  w(check-mutes (my ~[['ha' ~] ['disk' `(add now ~m5)]]))
  ;:  weld
    (expect-eq !>('45s') !>((fmt-duration:reins ~s45)))
    (expect-eq !>('3m 12s') !>((fmt-duration:reins (add ~m3 ~s12))))
    (expect-eq !>('1h 5m') !>((fmt-duration:reins (add ~h1 ~m5))))
    (expect-eq !>('2d 3h') !>((fmt-duration:reins (add ~d2 ~h3))))
    (expect-eq !>('beelink-ha') !>((slug-cord:reins 'Beelink_HA!')))
    (expect-eq !>(%.y) !>((is-host-muted:reins wm now)))
    (expect-eq !>(%.n) !>((is-host-muted:reins wm (add now ~m11))))
    (expect-eq !>(%.y) !>((is-check-muted:reins wc 'ha' (add now ~d10))))
    (expect-eq !>(%.y) !>((is-check-muted:reins wc 'disk' now)))
    (expect-eq !>(%.n) !>((is-check-muted:reins wc 'disk' (add now ~m6))))
    (expect-eq !>(%.n) !>((is-check-muted:reins wc 'other' now)))
  ==
++  test-with-device-roles
  =/  base
    %:  en-devices:reins
      ~zod  %active  ~
      ~[[~nec & %up %active] [~bud & %up %active]]
      ~  ~
    ==
  =/  j  (with-device-roles:reins base ~zod (my ~[[~nec %watcher]]))
  ?>  ?=([%o *] j)
  =/  ds  (~(got by p.j) 'devices')
  ?>  ?=([%a [%o *] [%o *] ~] ds)
  =/  sf  (~(got by p.j) 'self')
  ?>  ?=([%o *] sf)
  ;:  weld
    (expect-eq !>(`(unit json)``s+'watcher') !>((~(get by p.i.p.ds) 'role')))
    (expect-eq !>(`(unit json)``s+'host') !>((~(get by p.i.t.p.ds) 'role')))
    (expect-eq !>(`(unit json)``s+'host') !>((~(get by p.sf) 'role')))
  ==
++  test-skip-clear-agent
  ;:  weld
    (expect-eq !>(&) !>((skip-clear-agent:reins %shell)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %drain-scan)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %handoff-export)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %handoff-import)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %update-harness)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %new-project)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %reclaim)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %changes)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %backups)))
    (expect-eq !>(&) !>((skip-clear-agent:reins %harness-config)))
    (expect-eq !>(|) !>((skip-clear-agent:reins %claude-code)))
    (expect-eq !>(|) !>((skip-clear-agent:reins %echo)))
  ==
++  test-cleared-turns
  =/  long=@t  (crip (reap 1.200 'a'))
  =/  big-json=@t  (cat 3 '{"text":"' (cat 3 long '"}'))
  ::  newest first, as session.log stores it
  =/  log=(list [seq=@ud =event:sur])
    :~  [5 %output '{"turn":"idle"}']
        [4 %output big-json]
        [3 %output '{"tool":"Bash","input":"ls"}']
        [2 %output '{"user":""}']
        [1 %status %running 'git']
        [0 %output '{"user":"fix the login bug"}']
    ==
  =/  ts  (cleared-turns:reins log)
  ::  also test the 16-turn cap
  =/  many=(list [seq=@ud =event:sur])
    %+  turn  (gulf 0 19)
    |=  i=@ud
    =/  seq=@ud  (sub 19 i)
    [seq %output '{"user":"msg"}']
  =/  capped  (cleared-turns:reins many)
  ?>  ?=([* * ~] ts)
  ;:  weld
    (expect-eq !>(0) !>(seq.i.ts))
    (expect-eq !>(`?(%user %assistant)`%user) !>(role.i.ts))
    (expect-eq !>('fix the login bug') !>(text.i.ts))
    (expect-eq !>(4) !>(seq.i.t.ts))
    (expect-eq !>(`?(%user %assistant)`%assistant) !>(role.i.t.ts))
    (expect-eq !>(1.000) !>((met 3 text.i.t.ts)))
    (expect-eq !>(16) !>((lent capped)))
    (expect-eq !>(4) !>(seq:(snag 0 capped)))
    (expect-eq !>(19) !>(seq:(snag 15 capped)))
  ==
++  test-en-cleared
  =/  t0=@da  ~2026.12.16..12.00.00
  =/  c=cleared-sess:sur
    :*  [~zod 0v5]
        ~nec
        %claude-code
        '/srv/reins'
        %done
        'reins'
        'watchdog alerts'
        '{"project":"reins"}'
        t0
        (add t0 ~m5)
        (add t0 ~m10)
        7
        `['watchdog' 2 0 1 3]
        ~[[0 %user 'add watchdog'] [4 %assistant 'done']]
    ==
  =/  j  (en-cleared:reins ~[c])
  ?>  ?=([%a [%o *] ~] j)
  =/  m  p.i.p.j
  =/  g  (~(got by m) 'git')
  ?>  ?=([%o *] g)
  =/  ts  (~(got by m) 'turns')
  ?>  ?=([%a [%o *] [%o *] ~] ts)
  ;:  weld
    (expect-eq !>(`(unit json)``s+'reins') !>((~(get by m) 'project')))
    (expect-eq !>(`(unit json)``s+'watchdog alerts') !>((~(get by m) 'title')))
    (expect-eq !>(`(unit json)``s+'watchdog') !>((~(get by p.g) 'branch')))
    (expect-eq !>(`(unit json)``s+'user') !>((~(get by p.i.p.ts) 'role')))
    (expect-eq !>(`(unit json)``s+'assistant') !>((~(get by p.i.t.p.ts) 'role')))
  ==
++  test-turn-account
  ;:  weld
    (expect-eq !>(`(unit @t)`[~ 'work']) !>((turn-account:reins '{"account":"work"}')))
    (expect-eq !>(`(unit @t)`~) !>((turn-account:reins '{"account":""}')))
    (expect-eq !>(`(unit @t)`~) !>((turn-account:reins '{"account":7}')))
    (expect-eq !>(`(unit @t)`~) !>((turn-account:reins '{"account":')))
  ==
++  test-quiet-event
  ;:  weld
    ::  +starts-with edge cases
    (expect-eq !>(|) !>((starts-with:reins 'turn ' '')))
    (expect-eq !>(|) !>((starts-with:reins 'turn ' 'tur')))
    (expect-eq !>(&) !>((starts-with:reins 'turn ' 'turn ')))
    (expect-eq !>(&) !>((starts-with:reins 'turn ' 'turn done')))
    (expect-eq !>(|) !>((starts-with:reins '{"model":' '{"models":[]}')))
    ::  lifecycle, reconnect, and metadata housekeeping are quiet
    (expect-eq !>(&) !>((quiet-event:reins [%status %orphaned 'harness disconnected'])))
    (expect-eq !>(&) !>((quiet-event:reins [%status %running 're-attached'])))
    (expect-eq !>(&) !>((quiet-event:reins [%status %running ''])))
    (expect-eq !>(&) !>((quiet-event:reins [%status %running 'ready'])))
    (expect-eq !>(&) !>((quiet-event:reins [%status %unreachable 'host refused subscription'])))
    (expect-eq !>(&) !>((quiet-event:reins [%status %running 'feed restored'])))
    (expect-eq !>(&) !>((quiet-event:reins [%status %done 'feed restored'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"sessionTitle":"Fix bug"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"sessionSpend":{"usd":10,"tokens":5}}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"turn":"idle"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"turn":"working"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"mode":"auto"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"account":"work"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"model":"claude-opus-5-5"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"effort":"high"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"commands":[{"name":"plan"}]}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"acpSession":"abc"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"claudeSession":"abc"}'])))
    (expect-eq !>(&) !>((quiet-event:reins [%output '{"note":"resumed after harness restart"}'])))
    ::  real conversation, turn ends, permissions, terminals, and warnings are not quiet
    (expect-eq !>(|) !>((quiet-event:reins [%permission-request 'r1' 'Bash' '{}'])))
    (expect-eq !>(|) !>((quiet-event:reins [%status %running 'turn done'])))
    (expect-eq !>(|) !>((quiet-event:reins [%status %running 'turn failed: error'])))
    (expect-eq !>(|) !>((quiet-event:reins [%status %done ''])))
    (expect-eq !>(|) !>((quiet-event:reins [%status %failed 'crashed'])))
    (expect-eq !>(|) !>((quiet-event:reins [%status %failed 'lost on harness restart'])))
    (expect-eq !>(|) !>((quiet-event:reins [%status %killed ''])))
    (expect-eq !>(|) !>((quiet-event:reins [%output '{"user":"hello"}'])))
    (expect-eq !>(|) !>((quiet-event:reins [%output '{"text":"hi"}'])))
    (expect-eq !>(|) !>((quiet-event:reins [%output '{"models":[]}'])))
    (expect-eq !>(|) !>((quiet-event:reins [%output '{"tool":{"id":"1","name":"Bash","input":{}}}'])))
    (expect-eq !>(|) !>((quiet-event:reins [%output '{"toolResult":{"id":"1","ok":true,"text":""}}'])))
    (expect-eq !>(|) !>((quiet-event:reins [%output '{"usage":{"inputTokens":1,"outputTokens":1}}'])))
    (expect-eq !>(|) !>((quiet-event:reins [%output '{"note":"resumed after harness restart; the last turn was interrupted; send a message to continue"}'])))
    (expect-eq !>(|) !>((quiet-event:reins [%output '{"note":"the conversation could not be resumed: started a new conversation"}'])))
  ==
::  unified kanban & collaborative lattice sheets (protocol 23)
::
++  test-parse-ready-strict-allowlist
  ;:  weld
    (expect-eq !>(&) !>((parse-ready:reins 'yes')))
    (expect-eq !>(&) !>((parse-ready:reins '  YES \0a')))
    (expect-eq !>(&) !>((parse-ready:reins 'y')))
    (expect-eq !>(&) !>((parse-ready:reins 'Y')))
    (expect-eq !>(&) !>((parse-ready:reins 'Ready')))
    (expect-eq !>(&) !>((parse-ready:reins 'TRUE')))
    (expect-eq !>(&) !>((parse-ready:reins '1')))
    (expect-eq !>(&) !>((parse-ready:reins ' x ')))
    ::  everything else MUST be false (draft)
    (expect-eq !>(|) !>((parse-ready:reins '')))
    (expect-eq !>(|) !>((parse-ready:reins '   ')))
    (expect-eq !>(|) !>((parse-ready:reins 'no')))
    (expect-eq !>(|) !>((parse-ready:reins 'false')))
    (expect-eq !>(|) !>((parse-ready:reins '0')))
    (expect-eq !>(|) !>((parse-ready:reins 'draft')))
    (expect-eq !>(|) !>((parse-ready:reins 'ready?')))
    (expect-eq !>(|) !>((parse-ready:reins 'yes please')))
    (expect-eq !>(|) !>((parse-ready:reins '2')))
  ==
++  test-parse-priority
  ;:  weld
    (expect-eq !>(10) !>((parse-priority:reins 'high')))
    (expect-eq !>(10) !>((parse-priority:reins ' HIGH ')))
    (expect-eq !>(50) !>((parse-priority:reins 'Medium')))
    (expect-eq !>(200) !>((parse-priority:reins 'low')))
    (expect-eq !>(1) !>((parse-priority:reins '1')))
    (expect-eq !>(42) !>((parse-priority:reins ' 42 ')))
    (expect-eq !>(9.999) !>((parse-priority:reins '9999')))
    (expect-eq !>(100) !>((parse-priority:reins '')))
    (expect-eq !>(100) !>((parse-priority:reins '0')))
    (expect-eq !>(100) !>((parse-priority:reins '10000')))
    (expect-eq !>(100) !>((parse-priority:reins 'urgent')))
  ==
++  test-sheet-slug-and-page
  =/  used=(set @t)  (sy ~['boards/mobile-redesign' 'boards/mobile-redesign-2'])
  ;:  weld
    (expect-eq !>('mobile-redesign') !>((sheet-slug:reins '  Mobile Redesign!! ')))
    (expect-eq !>('sheet') !>((sheet-slug:reins '---!!!---')))
    (expect-eq !>('boards/mobile-redesign') !>((sheet-page:reins 'Mobile Redesign' ~)))
    (expect-eq !>('boards/mobile-redesign-3') !>((sheet-page:reins 'Mobile Redesign' used)))
  ==
++  test-short-card-id-widens-on-collision
  =/  c4=@t  (short-card-id:reins `@uv`0v1 ~)
  =/  c6=@t  (short-card-id:reins `@uv`0v1 (sy ~[c4]))
  ;:  weld
    (expect-eq !>(6) !>((met 3 c4)))
    (expect-eq !>(8) !>((met 3 c6)))
    (expect-eq !>(&) !>((starts-with:reins 'K-' c4)))
    (expect-eq !>(&) !>((starts-with:reins 'K-' c6)))
    (expect !>(!=(c4 c6)))
  ==
++  test-de-sheet-do-and-defaults
  =/  def-j=json
    %-  pairs:enjs:format
    :~  ['project' ~]
        ['host' s+'']
        ['agent' s+'claude-code']
        ['model' s+'sonnet']
        ['mode' s+'auto']
        ['account' s+'work']
    ==
  =/  create-j=json
    %-  pairs:enjs:format
    :~  ['action' s+'create']
        ['name' s+'Sprint 1']
        ['concurrency' (numb:enjs:format 2)]
        ['defaults' def-j]
    ==
  =/  ack-j=json
    %-  pairs:enjs:format
    :~  ['action' s+'ack-spec-edit']
        ['task' s+'0v5']
        ['spawn' b+&]
    ==
  =/  bad-agent=json
    %-  pairs:enjs:format
    :~  ['action' s+'create']
        ['name' s+'Bad']
        ['concurrency' (numb:enjs:format 1)]
        ['defaults' (pairs:enjs:format ~[['agent' s+'shell']])]
    ==
  =/  bad-conc=json
    %-  pairs:enjs:format
    :~  ['action' s+'create']
        ['name' s+'Bad']
        ['concurrency' (numb:enjs:format 0)]
        ['defaults' def-j]
    ==
  ;:  weld
    %+  expect-eq
      !>  `(unit sheet-do:sur)``[%create 'Sprint 1' 2 [~ ~ %claude-code 'sonnet' 'auto' `'work']]
      !>  (de-sheet-do:reins create-j)
    %+  expect-eq
      !>  `(unit sheet-do:sur)``[%ack-spec-edit `@uv`0v5 %.y]
      !>  (de-sheet-do:reins ack-j)
    (expect-eq !>(`(unit sheet-do:sur)`~) !>((de-sheet-do:reins bad-agent)))
    (expect-eq !>(`(unit sheet-do:sur)`~) !>((de-sheet-do:reins bad-conc)))
  ==
++  test-de-sheet-bridge
  =/  created-j=json
    %-  pairs:enjs:format
    :~  ['bridge' s+'created']
        ['sheetId' s+'0v1']
        ['page' s+'boards/sprint-1']
        ['rev' (numb:enjs:format 0)]
    ==
  =/  row-j=json
    %-  pairs:enjs:format
    :~  ['row' (numb:enjs:format 2)]
        ['id' s+'']
        ['ready' s+'yes']
        ['status' s+'']
        ['project' s+'reins']
        ['title' s+'Add sheets']
        ['spec' s+'Implement collaborative sheets']
        ['priority' s+'high']
        ['notes' s+'']
    ==
  =/  stale-j=json
    %-  pairs:enjs:format
    :~  ['bridge' s+'stale']
        ['sheetId' s+'0v1']
        ['rev' (numb:enjs:format 4)]
        ['rows' a+~[row-j]]
    ==
  ;:  weld
    %+  expect-eq
      !>  `(unit sheet-bridge:sur)``[%created `@uv`0v1 'boards/sprint-1' 0]
      !>  (de-sheet-bridge:reins created-j)
    %+  expect-eq
      !>  `(unit sheet-bridge:sur)``[%stale `@uv`0v1 4 ~[[2 '' 'yes' '' 'reins' 'Add sheets' 'Implement collaborative sheets' 'high' '']]]
      !>  (de-sheet-bridge:reins stale-j)
  ==
++  test-de-task-do-extended-arms
  =/  asg=json
    (pairs:enjs:format ~[['device' s+'~zod'] ['agent' s+'claude-code'] ['model' s+'sonnet']])
  =/  add-card-j=json
    %-  pairs:enjs:format
    :~  ['action' s+'add-card']
        ['project' s+'reins']
        ['title' s+'Card title']
        ['item' s+'Do the spec']
        ['assignee' asg]
        ['cwd' s+'/srv/reins']
        ['opts' s+'{"permissionMode":"auto"}']
        ['ready' b+|]
    ==
  =/  no-ready-j=json
    %-  pairs:enjs:format
    :~  ['action' s+'add-card']
        ['project' s+'reins']
        ['item' s+'Do the spec']
        ['assignee' asg]
        ['cwd' s+'/srv/reins']
    ==
  =/  empty-opts-j=json
    %-  pairs:enjs:format
    :~  ['action' s+'add-card']
        ['project' s+'reins']
        ['title' s+'Empty opts']
        ['item' s+'Do it']
        ['assignee' asg]
        ['cwd' s+'/srv/reins']
        ['opts' s+'']
        ['ready' b+|]
    ==
  =/  edit-empty-opts-j=json
    %-  pairs:enjs:format
    :~  ['action' s+'edit']
        ['id' s+'0v5']
        ['project' s+'reins']
        ['title' s+'Edit empty']
        ['item' s+'Do it']
        ['assignee' asg]
        ['cwd' s+'/srv/reins']
        ['opts' s+'']
    ==
  =/  bad-opts-j=json
    %-  pairs:enjs:format
    :~  ['action' s+'add-card']
        ['project' s+'reins']
        ['item' s+'Do it']
        ['assignee' asg]
        ['cwd' s+'/srv/reins']
        ['opts' s+'not-json']
        ['ready' b+|]
    ==
  =/  set-ready-j=json
    (pairs:enjs:format ~[['action' s+'set-ready'] ['id' s+'0v5'] ['ready' b+&]])
  =/  set-prio-j=json
    (pairs:enjs:format ~[['action' s+'set-priority'] ['id' s+'0v5'] ['priority' (numb:enjs:format 15)]])
  ;:  weld
    %+  expect-eq
      !>  `(unit task-do:sur)``[%add-card 'reins' 'Card title' 'Do the spec' [~zod %claude-code 'sonnet'] '/srv/reins' '{"permissionMode":"auto"}' %.n]
      !>  (de-task-do:reins add-card-j)
    ::  empty "" opts normalizes to "{}" on both add-card and edit; bad JSON still rejected
    %+  expect-eq
      !>  `(unit task-do:sur)``[%add-card 'reins' 'Empty opts' 'Do it' [~zod %claude-code 'sonnet'] '/srv/reins' '{}' %.n]
      !>  (de-task-do:reins empty-opts-j)
    %+  expect-eq
      !>  `(unit task-do:sur)``[%edit `@uv`0v5 'reins' 'Edit empty' 'Do it' [~zod %claude-code 'sonnet'] '/srv/reins' '{}']
      !>  (de-task-do:reins edit-empty-opts-j)
    (expect-eq !>(`(unit task-do:sur)`~) !>((de-task-do:reins bad-opts-j)))
    ::  ready boolean is required; omitting it fails (never defaults to true)
    (expect-eq !>(`(unit task-do:sur)`~) !>((de-task-do:reins no-ready-j)))
    %+  expect-eq
      !>  `(unit task-do:sur)``[%set-ready `@uv`0v5 %.y]
      !>  (de-task-do:reins set-ready-j)
    %+  expect-eq
      !>  `(unit task-do:sur)``[%set-priority `@uv`0v5 15]
      !>  (de-task-do:reins set-prio-j)
  ==
++  test-sheet-task-opts-worktree
  =/  d=sheet-defaults:sur  [`'reins' ~ %claude-code 'sonnet' 'auto' `'work']
  =/  o1=(unit json)  (de:json:html (sheet-task-opts:reins d 'reins' `@uv`0v7 %.n))
  =/  o2=(unit json)  (de:json:html (sheet-task-opts:reins d 'reins' `@uv`0v7 %.y))
  ?>  ?=([~ %o *] o1)
  ?>  ?=([~ %o *] o2)
  ;:  weld
    (expect-eq !>(`(unit json)`~) !>((~(get by p.u.o1) 'worktree')))
    (expect-eq !>(`(unit json)``b+&) !>((~(get by p.u.o2) 'worktree')))
    (expect-eq !>(`(unit json)``s+'0v7') !>((~(get by p.u.o2) 'task')))
    (expect-eq !>(`(unit json)``s+'auto') !>((~(get by p.u.o2) 'permissionMode')))
    (expect-eq !>(`(unit json)``s+'work') !>((~(get by p.u.o2) 'account')))
  ==
++  test-en-sheets-batch
  =/  t0=@da  ~2026.12.21..12.00.00
  =/  i1=json  (en-sync-request:reins `@uv`0v1 'boards/a' t0)
  =/  i2=json  (en-sync-request:reins `@uv`0v2 'boards/b' t0)
  =/  b=json   (en-sheets-batch:reins ~[i1 i2] t0)
  ?>  ?=([%o *] b)
  =/  its  (~(got by p.b) 'items')
  ?>  ?=([%a *] its)
  ;:  weld
    (expect-eq !>(`(unit json)``s+'batch') !>((~(get by p.b) 'type')))
    (expect-eq !>(2) !>((lent p.its)))
  ==
++  test-sheet-slug-trailing-dash-and-punctuation
  =/  a47=@t  (crip (reap 47 'a'))
  =/  a48=@t  (crip (reap 48 'a'))
  =/  a50=@t  (crip (reap 50 'a'))
  ;:  weld
    ::  47 'a' + ' b' cuts at byte 48 ('-') and strips the trailing dash
    (expect-eq !>(a47) !>((sheet-slug:reins (cat 3 a47 ' b'))))
    ::  punctuation not in separator set is dropped
    (expect-eq !>('ab') !>((sheet-slug:reins 'a!b')))
    ::  max 48 bytes
    (expect-eq !>(a48) !>((sheet-slug:reins a50)))
  ==
++  test-clean-sheet-cell-strips-c0-and-clamps
  =/  dirty=@t  (crip (weld "  \1b[31mhi\0d\0a\09there\07  " ""))
  =/  long=@t   (crip (reap 1.200 'x'))
  ;:  weld
    (expect-eq !>('[31mhi\0a\09there') !>((clean-sheet-cell:reins dirty 1.000)))
    (expect-eq !>(1.000) !>((met 3 (clean-sheet-cell:reins long 1.000))))
  ==
++  test-de-sheet-bridge-row-cap-2000
  =/  row-j=json
    %-  pairs:enjs:format
    :~  ['row' (numb:enjs:format 2)]
        ['id' s+'']
        ['ready' s+'']
        ['status' s+'']
        ['project' s+'p']
        ['title' s+'T']
        ['spec' s+'S']
        ['priority' s+'']
        ['notes' s+'']
    ==
  =/  mk-rows
    |=  n=@ud
    ^-  json
    %-  pairs:enjs:format
    :~  ['bridge' s+'rows']
        ['sheetId' s+'0v1']
        ['rev' (numb:enjs:format 1)]
        ['rows' [%a (reap n row-j)]]
    ==
  ;:  weld
    (expect !>(?=(^ (de-sheet-bridge:reins (mk-rows 2.000)))))
    (expect-eq !>(`(unit sheet-bridge:sur)`~) !>((de-sheet-bridge:reins (mk-rows 2.001))))
  ==
++  test-default-task-meta-started-and-wire-fields
  =/  t0=@da  ~2026.12.21..10.00.00
  =/  t-started-parked=task:sur
    [`@uv`0v1 'p' 'item' [~zod %claude-code ''] '/p' %parked t0 ~zod `t0 ~]
  =/  t-unstarted-parked=task:sur
    [`@uv`0v2 'p' 'item' [~zod %claude-code ''] '/p' %parked t0 ~zod ~ ~]
  =/  m1=task-meta:sur  (default-task-meta:reins t-started-parked)
  =/  m2=task-meta:sur  (default-task-meta:reins t-unstarted-parked)
  =/  j1=json  (en-task-meta:reins m1 ~)
  ?>  ?=([%o *] j1)
  ;:  weld
    ::  M4: started parked task is NOT a draft
    (expect-eq !>([& | & |]) !>([started.m1 draft.m1 id-confirmed.m1 owner-parked.m1]))
    ::  unstarted parked task IS a draft
    (expect-eq !>([| & & |]) !>([started.m2 draft.m2 id-confirmed.m2 owner-parked.m2]))
    ::  additive wire fields present
    (expect-eq !>(`(unit json)``b+&) !>((~(get by p.j1) 'idConfirmed')))
    (expect-eq !>(`(unit json)``b+|) !>((~(get by p.j1) 'ownerParked')))
  ==
--
