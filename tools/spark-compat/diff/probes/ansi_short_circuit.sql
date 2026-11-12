# ansi-probe/sc.sql, short-circuit probes (ansi_sc_01 .. ansi_sc_08).
# The two tables of sc-sr.sql are inlined as subqueries so the group runs on the harness dataset;
# ORDER BY adds the order that the original statements did not have.
ansi_sc_01 ||| select x from (select 0 x union all select 5) t where x <> 0 and 10 div x > 1 order by x
ansi_sc_02 ||| select x, x <> 0 and 10 div x > 1 b from (select 0 x union all select 5) t order by x
ansi_sc_03 ||| select x, x = 0 or 10 div x > 1 b from (select 0 x union all select 5) t order by x
ansi_sc_04 ||| select x, case when x = 0 then -1 when 10 div x > 1 then 1 else 0 end c from (select 0 x union all select 5) t order by x
ansi_sc_05 ||| select s, case when s rlike '^[0-9]+$' then cast(s as int) else -1 end c from (select '12' s union all select 'abc') t order by s
ansi_sc_06 ||| select s, if(s rlike '^[0-9]+$', cast(s as int), -1) c from (select '12' s union all select 'abc') t order by s
ansi_sc_07 ||| select s, coalesce(if(s = 'abc', 1, null), cast(s as int)) c from (select '12' s union all select 'abc') t order by s
ansi_sc_08 ||| select s, nvl(if(s = 'abc', 1, null), cast(s as int)) c from (select '12' s union all select 'abc') t order by s
