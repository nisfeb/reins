/-  reins
/+  lib=reins
|_  act=watchdog-do:reins
++  grab
  |%
  ++  noun
    |:  n=`*`*watchdog-do:reins
    ^-  watchdog-do:reins
    ;;(watchdog-do:reins n)
  ++  json  |=(j=^json ~|('reins: bad watchdog json' (need (de-watchdog-do:lib j))))
  --
++  grow
  |%
  ++  noun  act
  --
++  grad  %noun
--
