/-  reins
/+  lib=reins
|_  act=sheet-do:reins
++  grab
  |%
  ++  noun
    |:  n=`*`*sheet-do:reins
    ^-  sheet-do:reins
    ;;(sheet-do:reins n)
  ++  json  |=(j=^json ~|('reins: bad sheet json' (need (de-sheet-do:lib j))))
  --
++  grow
  |%
  ++  noun  act
  --
++  grad  %noun
--
