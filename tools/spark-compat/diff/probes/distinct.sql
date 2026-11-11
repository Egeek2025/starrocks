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
# The near-maximum values (1e308 and DBL_MAX) make the sum overflow, and the overflow itself depends on the
# accumulation order, which differs between runs and engines; compare the deduplication on exact binary
# values instead. Signed zero is deliberately left out: StarRocks keeps +0.0 and -0.0 apart while Spark
# treats them as one value, a separate difference recorded in the plan (2026-11-11 review round 2, N-I4).
dist_double ||| SELECT sum(DISTINCT x) s, avg(DISTINCT x) a FROM (SELECT 1.0D x UNION ALL SELECT 1.0D UNION ALL SELECT 2.0D UNION ALL SELECT 2.0D UNION ALL SELECT 2.5D UNION ALL SELECT -2.5D) t
# The review's reproducer: a DECIMAL value produced by an expression (not a
# plain column) must be deduplicated on the computed value.
dist_cast_dec ||| SELECT count(DISTINCT cast(g AS decimal(10,2))) c, sum(DISTINCT cast(g AS decimal(10,2))) s, avg(DISTINCT cast(g AS decimal(10,2))) a FROM diff_t
dist_d38 ||| SELECT sum(DISTINCT v) s, avg(DISTINCT v) a FROM diff_d38 WHERE grp=1
dist_null ||| SELECT sum(DISTINCT d) s, avg(DISTINCT d) a, count(DISTINCT d) c FROM diff_t WHERE id=11
# Repeated and NULL inputs only: without deduplication sum/avg report 6/2 while
# Spark reports 3/1.5 (NULLs ignored, 1 and 2 distinct).
dist_duplicates ||| SELECT sum(DISTINCT x) s, avg(DISTINCT x) a FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 2 UNION ALL SELECT 2) t

# N-I5: percentile_approx(DISTINCT), scalar and array percentage, with and without GROUP BY.
dist_pct ||| SELECT percentile_approx(DISTINCT g, 0.5) a, percentile_approx(DISTINCT g, array(0.25, 0.5, 0.75), 100) b FROM diff_t
dist_pct_grouped ||| SELECT coalesce(g,-1) % 3 k, percentile_approx(DISTINCT d, 0.5) p FROM diff_t GROUP BY coalesce(g,-1) % 3 ORDER BY k
# The duplicate values must be removed; the Spark value is 2.
dist_pct_dup ||| SELECT percentile_approx(DISTINCT x, 0.5) p FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 3 UNION ALL SELECT 100 UNION ALL SELECT 100 UNION ALL SELECT 100 UNION ALL SELECT 100) t
# N-I6: the Spark dialect rejects a DISTINCT aggregate that no rule rewrote
# (Spark returns 2/3; the guard raises instead of returning 3/4).
err_distinct_unrewritten ||| SELECT count(DISTINCT x) c, sum(DISTINCT x) s FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2) t
# Signed zero: the frontend collapses the literal -0.0 to 0.0, so derive it from an expression.
# StarRocks hashes DOUBLE bit-exactly (3 distinct values here) while Spark treats +0.0 and -0.0 as one value (2),
# and the avg denominator follows the count.
dist_double_signed_zero ||| SELECT count(DISTINCT x) c, sum(DISTINCT x) s, avg(DISTINCT x) a FROM (SELECT cast(0.0 as double) x UNION ALL SELECT cast(-1.0 as double) * 0 UNION ALL SELECT cast(1.0 as double)) t
