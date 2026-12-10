::  a device's CLI request to its controller. protocol 21 added the
::  parent of a start as a fourth field. a protocol 20 desk sends the
::  old three-field start, which reads here with no parent, and a
::  protocol 21 desk sends that same shape when it has no parent or its
::  controller is on 20, so an old controller still takes it
::
/-  reins
|_  =device-do:reins
++  grab
  |%
  ++  noun
    |=  n=$~(*device-do:reins *)
    ^-  device-do:reins
    ?:  ?=([%start @ @ @] n)
      =/  o  ;;([%start a=@ta c=@t o=@t] n)
      [%start a.o c.o o.o ~]
    (device-do:reins n)
  --
++  grow
  |%
  ++  noun  device-do
  --
++  grad  %noun
--
