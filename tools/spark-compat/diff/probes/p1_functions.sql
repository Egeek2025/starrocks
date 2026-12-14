# P1 functions: used by the business, rewritten by the dialect already, not yet compared with Spark (2026-12-14):
# get, now, percentile_cont. The now probes only use results that do not depend on the clock reading.
#
# get(array, index): 0-based element access; NULL out of range (never raises, also under ANSI).
p1_get_basic ||| select get(array(1, 2, 3), 0), get(array(1, 2, 3), 2), get(array('a', 'b'), 1)
p1_get_out_of_range ||| select get(array(1, 2, 3), 3), get(array(1, 2, 3), -1), get(array(), 0)
p1_get_nulls ||| select get(array(1, cast(null as int)), 1), get(cast(null as array<int>), 0), get(array(1, 2), cast(null as int))
p1_get_nested ||| select get(array(array(1, 2), array(3)), 1), get(get(array(array(1, 2), array(3)), 0), 1), get(array(named_struct('a', 1)), 0).a
p1_get_index_types ||| select get(array(10, 20, 30), cast(1 as tinyint)), get(array(10, 20, 30), cast(1 as smallint))
p1_get_bigint_index ||| select get(array(10, 20, 30), 1L)
p1_get_string_index ||| select get(array(10, 20, 30), '1')
p1_get_map ||| select get(map('a', 1), 'a')
p1_get_column ||| select id, get(array(g, id), id % 3) from diff_t where id <= 6 order by id
p1_get_typeof ||| select typeof(get(array(1, 2), 0)), typeof(get(array(1.5D), 0)), typeof(get(array(cast(1 as decimal(10,2))), 0))
#
# now(): the statement's timestamp, the same value as current_timestamp() and constant within the statement.
p1_now_typeof ||| select typeof(now()), typeof(current_timestamp()), typeof(localtimestamp())
p1_now_equals ||| select now() = current_timestamp(), date(now()) = current_date(), now() = now()
p1_now_constant ||| select count(distinct now()) from diff_t where id <= 50
p1_now_recent ||| select abs(unix_timestamp(now()) - unix_timestamp()) <= 5
p1_now_args ||| select now(1)
p1_now_args_others ||| select current_timestamp(1)
p1_localtimestamp_args ||| select localtimestamp(1)
p1_pd_function_form ||| select percentile_disc(g, 0.5) from diff_t where id <= 28
p1_now_arith ||| select now() > now() - interval 1 day, typeof(now() + interval 1 hour), typeof(date_trunc('HOUR', now()))
#
# percentile_cont(p) WITHIN GROUP (ORDER BY x): the continuous percentile (linear interpolation), DOUBLE.
p1_pc_basic ||| select percentile_cont(0.5) within group (order by g), percentile_cont(0.25) within group (order by g) from diff_t where id <= 28
p1_pc_desc ||| select percentile_cont(0.25) within group (order by g desc) from diff_t where id <= 28
p1_pc_bounds ||| select percentile_cont(0) within group (order by g), percentile_cont(1) within group (order by g) from diff_t where id <= 28
p1_pc_decimal ||| select percentile_cont(0.5) within group (order by d), typeof(percentile_cont(0.5) within group (order by d)) from diff_t where id <= 28
p1_pc_double ||| select percentile_cont(0.3) within group (order by f) from diff_t where id <= 28
p1_pc_group ||| select id % 3 k, percentile_cont(0.5) within group (order by g) from diff_t where id <= 28 group by id % 3 order by k
p1_pc_nulls_empty ||| select (select percentile_cont(0.5) within group (order by g) from diff_t where g is null), (select percentile_cont(0.5) within group (order by g) from diff_t where 1 = 0)
p1_pc_filter ||| select percentile_cont(0.5) within group (order by g) filter (where id % 2 = 0) from diff_t where id <= 28
p1_pc_window ||| select id, percentile_cont(0.5) within group (order by g) over (partition by id % 2) from diff_t where id <= 8 order by id
p1_pc_bad_percent ||| select percentile_cont(1.5) within group (order by g) from diff_t
p1_pc_bad_type ||| select percentile_cont(0.5) within group (order by s) from diff_t
p1_pc_two_items ||| select percentile_cont(0.5) within group (order by g, id) from diff_t
p1_pc_function_form ||| select percentile_cont(g, 0.5) from diff_t where id <= 28
p1_pc_vs_percentile ||| select percentile_cont(0.9) within group (order by g) = percentile(g, 0.9) from diff_t where id <= 28
p1_pc_typeof ||| select typeof(percentile_cont(0.5) within group (order by g)) from diff_t
p1_pc_date ||| select percentile_cont(0.5) within group (order by dt) from diff_t where id <= 28
p1_pc_nulls_last ||| select percentile_cont(0.5) within group (order by g desc nulls last), percentile_cont(0.5) within group (order by g asc nulls first) from diff_t where id <= 28
p1_pc_column_percent ||| select percentile_cont(id / 100) within group (order by g) from diff_t where id <= 28
p1_pc_disc ||| select percentile_disc(0.5) within group (order by g) from diff_t where id <= 28
p1_median_window ||| select id, median(g) over (partition by id % 2) from diff_t where id <= 8 order by id
#
# percentile_disc(p) WITHIN GROUP (ORDER BY x): the first value whose cumulative distribution reaches p, DOUBLE.
p1_pd_points ||| select percentile_disc(0) within group (order by g), percentile_disc(0.1) within group (order by g), percentile_disc(0.33) within group (order by g), percentile_disc(0.75) within group (order by g), percentile_disc(1) within group (order by g) from diff_t where id <= 28
p1_pd_desc ||| select percentile_disc(0.25) within group (order by g desc), percentile_disc(0.5) within group (order by g desc) from diff_t where id <= 28
p1_pd_types ||| select percentile_disc(0.5) within group (order by d), percentile_disc(0.3) within group (order by f), typeof(percentile_disc(0.5) within group (order by d)) from diff_t where id <= 28
p1_pd_even ||| select percentile_disc(0.5) within group (order by x), percentile_cont(0.5) within group (order by x) from values (1), (2), (3), (4) as t(x)
