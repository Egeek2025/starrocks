# DISTINCT in the Spark dialect.  sum/avg keep Spark names (spark_sum /
# spark_avg), so DISTINCT cannot be delegated to multi_distinct_*; it has to be
# removed by an explicit deduplication aggregation before the Spark aggregate
# runs.  A probe that silently aggregates the raw values (the B1 defect) differs
# from Spark whenever the input repeats a value: diff_t repeats d/g/f, and the
# last probe makes the repetition explicit.
dist_sum_dec ||| SELECT sum(DISTINCT d) s FROM diff_t
dist_avg_dec ||| SELECT avg(DISTINCT d) a FROM diff_t
dist_mixed_dec ||| SELECT count(DISTINCT d) c, sum(DISTINCT d) s, avg(DISTINCT d) a FROM diff_t
dist_grouped_dec ||| SELECT coalesce(g,-1) k, sum(DISTINCT d) s, avg(DISTINCT d) a FROM diff_t GROUP BY g ORDER BY coalesce(g,-1)
dist_grouped_mixed ||| SELECT coalesce(g,-1) k, count(DISTINCT d) c, sum(DISTINCT d) s, avg(DISTINCT d) a FROM diff_t GROUP BY g ORDER BY coalesce(g,-1)
dist_int ||| SELECT sum(DISTINCT g) s, avg(DISTINCT g) a FROM diff_t WHERE id<=28
dist_double ||| SELECT sum(DISTINCT f) s, avg(DISTINCT f) a FROM diff_t WHERE id<=28
# The review's reproducer: a DECIMAL value produced by an expression (not a
# plain column) must be deduplicated on the computed value.
dist_cast_dec ||| SELECT count(DISTINCT cast(g AS decimal(10,2))) c, sum(DISTINCT cast(g AS decimal(10,2))) s, avg(DISTINCT cast(g AS decimal(10,2))) a FROM diff_t
dist_d38 ||| SELECT sum(DISTINCT v) s, avg(DISTINCT v) a FROM diff_d38 WHERE grp=1
dist_null ||| SELECT sum(DISTINCT d) s, avg(DISTINCT d) a, count(DISTINCT d) c FROM diff_t WHERE id=11
# Repeated and NULL inputs only: without deduplication sum/avg report 6/2 while
# Spark reports 3/1.5 (NULLs ignored, 1 and 2 distinct).
dist_duplicates ||| SELECT sum(DISTINCT x) s, avg(DISTINCT x) a FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 2 UNION ALL SELECT 2) t
