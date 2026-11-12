# V2: an empty grouping set over empty input.  3.5 returns no rows for
# "grouping sets (())"; 4.2 returns the single global-aggregate row.  Shapes that are
# not exactly "one () and no other GROUP BY expression" behave the same on both.
# Expected values: handbook research/evidence-p1/expected.md "V2";
# research/ansi-probe/gs.sql (v42_gs_01 .. v42_gs_10 are its lines in order).
v42_gs_empty_grouping_id ||| select count(*), grouping_id() from (select 1 a) t where 1=0 group by grouping sets (())
v42_gs_nonempty_grouping_id ||| select count(*), grouping_id() from (select 1 a) t group by grouping sets (())
v42_gs_empty_other_aggs ||| select count(*), sum(a), max(a), collect_list(a) from (select 1 a) t where 1=0 group by grouping sets (())
v42_gs_key_plus_empty_set ||| select a, count(*) from (select 1 a) t where 1=0 group by a grouping sets (())
v42_gs_01 ||| select a, count(*) from (select 1 a, 2 b) t where 1=0 group by grouping sets (())
v42_gs_02 ||| select a, count(*) from (select 1 a, 2 b) t where 1=0 group by grouping sets ((a),())
v42_gs_03 ||| select a, b, count(*) from (select 1 a, 2 b) t where 1=0 group by grouping sets ((a),(b),())
v42_gs_04 ||| select a, count(*) from (select 1 a, 2 b) t where 1=0 group by rollup(a)
v42_gs_05 ||| select a, count(*) from (select 1 a, 2 b) t where 1=0 group by cube(a)
v42_gs_06 ||| select a, b, count(*) from (select 1 a, 2 b) t where 1=0 group by rollup(a, b)
v42_gs_07 ||| select count(*), sum(b) from (select 1 a, 2 b) t where 1=0 group by grouping sets (())
v42_gs_08 ||| select count(*) from (select 1 a, 2 b) t where 1=0 group by grouping sets ((), ())
v42_gs_09 ||| select a, count(*), grouping_id() from (select 1 a, 2 b) t where 1=0 group by a grouping sets ((a),())
v42_gs_10 ||| select a, count(*) from (select 1 a, 2 b) t group by grouping sets ((a),()) order by (a is null), a
