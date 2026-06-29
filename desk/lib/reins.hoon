::  reins: pure codecs for the lick envelope and JSON wire formats
::
/-  reins
|%
::  re-export sur types so callers can say sid:reins etc.
::
+$  sid      sid:reins
+$  h-event  h-event:reins
+$  command  command:reins
+$  admin    admin:reins
::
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
::  NB: returns any version; the caller must validate v.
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
  ?.  ((sane %ta) (need id))  ~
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
    ::  malformed entries are dropped, not fatal (lenient toward the daemon)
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
::  +en-event / +en-update / +en-inventory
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
      ['seq' (numb:enjs:format seq.u)]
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
    ?.  ((sane %ta) u.ag)  ~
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
::  +de-admin: client admin poke {action, ship}
::
++  de-admin
  |=  jon=json
  ^-  (unit admin:reins)
  ?.  ?=([%o *] jon)  ~
  =/  act  (so-at p.jon 'action')
  =/  shp  (so-at p.jon 'ship')
  ?:  |(?=(~ act) ?=(~ shp))  ~
  ?~  who=(slaw %p (need shp))  ~
  ?+  (need act)  ~
    %'allow'         `[%allow u.who]
    %'disallow'      `[%disallow u.who]
    %'watch-device'  `[%watch-device u.who]
  ==
::  +en-devices: /x/devices scry body
::
++  en-devices
  |=  devs=(list [=ship online=? harness=?(%up %down %unknown)])
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :_  ~
  :-  'devices'
  :-  %a
  %+  turn  devs
  |=  [=ship online=? harness=?(%up %down %unknown)]
  ^-  json
  :-  %o
  %-  malt
  ^-  (list [@t json])
  :~  ['ship' [%s (scot %p ship)]]
      ['online' [%b online]]
      ['harness' [%s `@t`harness]]
  ==
--
