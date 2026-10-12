/-  reins
|_  rep=host-report:reins
++  grab
  |%
  ::  a ship on an older desk sends projects without last; accept both
  ::  shapes so its facts still land (old entries get last=*@da)
  ++  noun
    |=  n=*
    ^-  host-report:reins
    =/  new  ((soft host-report:reins) n)
    ?^  new  u.new
    =/  old  ;;(host-report-3:reins n)
    %=  old
      projects
        %+  turn  projects.old
        |=  p=project-info-3:reins
        [name.p path.p branch.p dirty.p ahead.p behind.p *@da]
    ==
  --
++  grow
  |%
  ++  noun  rep
  --
++  grad  %noun
--
