# Batch 21: FLOAT/DOUBLE keys and NaN order (batch21-float-hash-group.md, audit-b21.md). diff_edges rows:
# 1 zero, 2 negzero, 3 nan, 4 posinf, 5 neginf, 6 null, 7 max, 8 min, 9 empty, 10 tiny (gen_data.py EDGE_ROWS).
# Spark: the keys of a join, GROUP BY, DISTINCT, set operation, window partition and IN subquery are normalized
# (-0.0 is 0.0, every NaN one value, NaN equals NaN); NaN sorts above every value; max/min, array_max/array_min
# treat NaN as the greatest value. The single column NOT IN subquery is a null aware anti join that keeps -0.0
# apart from 0.0 (measured on 3.5.2 and 4.2.0, audit-b21.md section 3).
#
# A. S1: joins (single key, FLOAT, two keys, EXISTS, left anti).
b21_join_double ||| select a.id, b.id from diff_edges a join diff_edges b on a.c_double = b.c_double order by a.id, b.id
b21_join_float ||| select a.id, b.id from diff_edges a join diff_edges b on a.c_float = b.c_float order by a.id, b.id
b21_join_two_keys ||| select a.id, b.id from diff_edges a join diff_edges b on a.c_double = b.c_double and a.c_float = b.c_float order by a.id, b.id
b21_join_null_safe ||| select a.id, b.id from diff_edges a join diff_edges b on a.c_double <=> b.c_double order by a.id, b.id
b21_join_left ||| select a.id, b.id from diff_edges a left join (select * from diff_edges where id in (2, 3)) b on a.c_double = b.c_double order by a.id, b.id
b21_exists ||| select id from diff_edges a where exists (select 1 from diff_edges b where b.id in (2, 3) and b.c_double = a.c_double) order by id
b21_not_exists ||| select id from diff_edges a where not exists (select 1 from diff_edges b where b.id in (2, 3) and b.c_double = a.c_double) order by id
b21_left_anti ||| select a.id from diff_edges a left anti join (select * from diff_edges where id in (2, 3)) b on a.c_double = b.c_double order by a.id
#
# B. S3: IN and NOT IN subqueries (the list forms are batch 18).
b21_in_subquery ||| select id from diff_edges where c_double in (select c_double from diff_edges where id in (2, 3)) order by id
b21_not_in_subquery ||| select id from diff_edges where c_double not in (select c_double from diff_edges where id in (2, 3)) order by id
b21_not_in_subquery_zero ||| select id from diff_edges where c_double not in (select c_double from diff_edges where id = 1) order by id
b21_not_in_subquery_float ||| select id from diff_edges where c_float not in (select c_float from diff_edges where id in (2, 3)) order by id
#
# C. S2: GROUP BY, DISTINCT, count(DISTINCT), set operations, window partition.
b21_group_double ||| select cast(k as string) s, count(*) from (select c_double k from diff_edges) t group by k order by s
b21_group_float ||| select cast(k as string) s, count(*) from (select c_float k from diff_edges) t group by k order by s
b21_group_two_keys ||| select count(*) from (select c_double, c_float from diff_edges group by c_double, c_float) t
b21_group_nan_bits ||| select cast(k as string) s, count(*) from (select if(id = 4, c_double - c_double, c_double) k from diff_edges where id in (3, 4)) t group by k order by s
b21_distinct ||| select count(*) from (select distinct c_double from diff_edges) t
b21_count_distinct ||| select count(distinct c_double), count(distinct c_float) from diff_edges
b21_count_distinct_one ||| select count(distinct c_double) from diff_edges
b21_count_distinct_nan_bits ||| select count(distinct if(id = 4, c_double - c_double, c_double)) from diff_edges where id in (3, 4)
b21_count_distinct_two ||| select count(distinct c_double, c_float) from diff_edges
b21_union ||| select cast(c_double as string) s from (select c_double from diff_edges union select c_double from diff_edges) t order by s
b21_intersect ||| select cast(c_double as string) s from (select c_double from diff_edges where id in (1, 3) intersect select c_double from diff_edges where id in (2, 3)) t order by s
b21_except ||| select cast(c_double as string) s from (select c_double from diff_edges where id in (1, 3) except select c_double from diff_edges where id in (2, 3)) t order by s
b21_window_partition ||| select id, count(*) over (partition by c_double) from diff_edges order by id
b21_window_partition_float ||| select id, count(*) over (partition by c_float) from diff_edges order by id
#
# D. T1: ORDER BY, TopN, window ORDER BY (NaN above every value, both dialects since batch 21).
b21_order_asc ||| select id from diff_edges order by c_double, id
b21_order_desc ||| select id from diff_edges order by c_double desc, id
b21_topn_asc ||| select id from diff_edges order by c_double, id limit 6
b21_topn_desc ||| select id from diff_edges order by c_double desc, id limit 3
b21_rank ||| select id, rank() over (order by c_double) from diff_edges order by id
b21_order_float ||| select id from diff_edges order by c_float desc, id
#
# E. S4, S5, T2: max/min, array_max/array_min, sort_array/array_sort.
b21_max_min ||| select max(c_double), min(c_double), max(c_float), min(c_float) from diff_edges
b21_max_min_nan_only ||| select max(c_double), min(c_double), max(c_float), min(c_float) from diff_edges where id = 3
b21_max_min_zero_nan ||| select max(c_double), min(c_double) from diff_edges where id in (1, 3)
b21_max_min_group ||| select id > 5, max(c_double), min(c_double) from diff_edges group by id > 5 order by 1
b21_max_window ||| select id, max(c_double) over (order by id rows between 1 preceding and current row) from diff_edges order by id
b21_array_max ||| select array_max(array(c_double, 1.0D)), array_min(array(c_double, 1.0D)), array_max(array(1.0D, c_double)), array_min(array(1.0D, c_double)) from diff_edges where id = 3
b21_sort_array ||| select sort_array(array(1.0D, c_double, -1.0D, 2.0D)), sort_array(array(1.0D, c_double, -1.0D), false), array_sort(array(1.0D, c_double, -1.0D)) from diff_edges where id = 3
