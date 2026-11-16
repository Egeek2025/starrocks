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
# T4: the remaining t4.sql lines (the first eight are the ansi-probe/sc.sql set above).
# ansi=true must stay silent when the invalid row is not selected, and raise when it is.
ansi_sc_09 ||| select x, x = 0 and 10 div x > 1 b from (select 0 x union all select 5) t order by x
ansi_sc_10 ||| select x, x <> 0 or 10 div x > 1 b from (select 0 x union all select 5) t order by x
ansi_sc_11 ||| select s, case when s = 'abc' then -1 when cast(s as int) > 5 then 1 else 0 end c from (select '12' s union all select 'abc') t order by s
ansi_sc_12 ||| select s, case when s = 'abc' then cast(s as int) else -1 end c from (select '12' s union all select 'abc') t order by s
ansi_sc_13 ||| select s, case s when 'abc' then -1 else cast(s as int) end c from (select '12' s union all select 'abc') t order by s
ansi_sc_14 ||| select s, if(s rlike '^[0-9]+$', -1, cast(s as int)) c from (select '12' s union all select 'abc') t order by s
ansi_sc_15 ||| select s, coalesce(cast(s as int), 0) c from (select '12' s union all select 'abc') t order by s
ansi_sc_16 ||| select x, case when x is null then 0 when 10 div x > 1 then 1 else 2 end c from (select cast(null as int) x union all select 0 union all select 5) t order by x
ansi_sc_17 ||| select x, null and 10 div x > 1 b, false and 10 div x > 1 c from (select 0 x union all select 5) t order by x
ansi_sc_18 ||| select x, if(x = 0, null, 10 div x) c from (select 0 x union all select 5) t order by x
ansi_sc_19 ||| select x, nvl2(nullif(x, 0), 10 div x, -1) c from (select 0 x union all select 5) t order by x
ansi_sc_20 ||| select sum(case when x <> 0 then 10 div x else 0 end) s from (select 0 x union all select 5) t
ansi_sc_21 ||| select x from (select 0 x union all select 5) t where case when x = 0 then false else 10 div x > 1 end order by x
ansi_sc_22 ||| select s, case when length(s) < 3 then cast(s as int) + 1 else cast(s as int) end c from (select '12' s union all select 'abc') t order by s
# N6: an empty selection must not fall back to evaluating the whole block when the branch has no slots.
# Measured on Spark 3.5.2 and 4.2.0 with ansi=true (identical): the single row cases return (5,1.0)/(5,true),
# the (0,5) case raises DIVIDE_BY_ZERO.
ansi_sc_23 ||| select x, case when x = 0 then 1 / 0 else 1 end c from (select 5 x) t
ansi_sc_24 ||| select x, case when x = 0 then 1 / 0 else 1 end c from (select 0 x union all select 5) t order by x
ansi_sc_25 ||| select x, if(x = 0, 1 / 0, 1) c from (select 5 x) t
ansi_sc_26 ||| select x, x <> 0 or 1 / 0 > 0 c from (select 5 x) t
# D6: the VALUES form of T4 rows 1 and 21. The SELECT sits directly above a VALUES relation, so there is no
# scan node and the scan-predicate split cannot help; the plan pass has to keep the guard with the raising item.
ansi_sc_27 ||| select x from values (0), (5) as t(x) where x <> 0 and 10 div x > 1 order by x
ansi_sc_28 ||| select x from values (0), (5) as t(x) where case when x = 0 then false else 10 div x > 1 end order by x
