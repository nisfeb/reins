/-  reins
|_  rep=host-report:reins
++  grab
  |%
  ::  a ship on an older desk sends projects without last; accept both
  ::  shapes so its facts still land (old entries get last=*@da)
  ++  noun
    ::  clay builds the dais by running this on its default sample
    ::  (*vale), so the default must be a valid report, not 0
    |:  n=`*`*host-report:reins
    ^-  host-report:reins
    =/  r  ;;([agents=* machine=* projects=(list *) rest=*] n)
    =/  ps=(list project-info:reins)
      %+  turn  projects.r
      |=  p=*
      ^-  project-info:reins
      ::  old: six fields, so behind (an atom) is the tail
      ?:  ?=([* * * * * @] p)
        =/  o  ;;(project-info-3:reins p)
        [name.o path.o branch.o dirty.o ahead.o behind.o *@da]
      ;;(project-info:reins p)
    ;;(host-report:reins [agents.r machine.r ps rest.r])
  --
++  grow
  |%
  ++  noun  rep
  --
++  grad  %noun
--
