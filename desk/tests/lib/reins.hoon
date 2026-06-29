/-  sur=reins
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
--
