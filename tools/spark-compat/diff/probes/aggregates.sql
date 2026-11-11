# Aggregates: DECIMAL/DOUBLE, grouped and ungrouped, two-phase, empty and
# all-NULL inputs, DECIMAL(38,0) accumulator overflow, and result schemas.
agg_ungrouped ||| SELECT sum(d) sd, avg(d) ad, sum(f) sf, avg(f) af, count(d) cd, count(*) c FROM diff_t
agg_grouped_dec ||| SELECT coalesce(g,-1) k, sum(d) s, avg(d) a FROM diff_t GROUP BY g ORDER BY coalesce(g,-1)
agg_grouped_dbl ||| SELECT coalesce(g,-1) k, sum(f) s, avg(f) a FROM diff_t GROUP BY g ORDER BY coalesce(g,-1)
agg_empty ||| SELECT sum(d) s, avg(d) a, sum(f) sf, avg(f) af, count(*) c FROM diff_t WHERE 1=0
agg_all_null ||| SELECT sum(d) s, avg(d) a, sum(f) sf, avg(f) af, count(d) c FROM diff_t WHERE id=11
agg_two_phase_dec ||| SELECT sum(x) s, avg(x) a FROM (SELECT sum(d) x FROM diff_t GROUP BY g) t
# Keep the two-phase DOUBLE probe away from the 1e308 edge rows: whether
# Spark's shuffle combines two overflowing partial sums is partition-order
# dependent, which would make the probe flaky.  Overflow is pinned separately.
agg_two_phase_dbl ||| SELECT sum(x) s, avg(x) a FROM (SELECT sum(f) x FROM diff_t WHERE f BETWEEN -1e100 AND 1e100 GROUP BY g) t
agg_double_overflow ||| SELECT sum(x) s, avg(x) a FROM (SELECT f x FROM diff_t WHERE id=5 UNION ALL SELECT f x FROM diff_t WHERE id=5) t
agg_minmax ||| SELECT min(d) md, max(d) xd, min(f) mf, max(f) xf, count(distinct g) cg FROM diff_t
agg_d38_grouped ||| SELECT grp, sum(v) s, avg(v) a, count(v) c FROM diff_d38 GROUP BY grp ORDER BY grp
agg_d38_single ||| SELECT sum(v) s, avg(v) a FROM diff_d38 WHERE grp=1
agg_d38_overflow ||| SELECT sum(v) s, avg(v) a FROM diff_d38 WHERE grp=2
agg_d38_empty ||| SELECT sum(v) s, avg(v) a FROM diff_d38 WHERE grp=99
agg_d38_all_null ||| SELECT sum(v) s, avg(v) a, count(v) c FROM diff_d38 WHERE grp=5
agg_decimal_div ||| SELECT sum(d)/count(d) v FROM diff_t
# Statistical aggregates: Spark's variance is the sample variance, and
# stddev_samp/stddev_pop/var_pop keep Spark names and semantics. A DECIMAL
# input accumulates in DOUBLE on both engines.
agg_stats_int ||| SELECT variance(g) a, stddev_samp(g) b, stddev_pop(g) c, var_pop(g) d FROM diff_t WHERE id<=28
agg_stats_dec ||| SELECT variance(d) a, stddev_samp(d) b, stddev_pop(d) c, var_pop(d) d FROM diff_t WHERE id<=28
agg_stats_grouped ||| SELECT coalesce(g,-1) k, variance(g) a, stddev_samp(g) b, stddev_pop(g) c, var_pop(g) d FROM diff_t GROUP BY g ORDER BY coalesce(g,-1)
agg_stats_empty ||| SELECT variance(g) a, stddev_samp(g) b, stddev_pop(g) c, var_pop(g) d FROM diff_t WHERE 1=0
agg_stats_all_null ||| SELECT variance(g) a, stddev_samp(g) b, stddev_pop(g) c, var_pop(g) d FROM diff_t WHERE g IS NULL
# Exact percentiles (median is percentile 0.5) and the histogram-based
# percentile_approx, whose Spark result type is the input type.
agg_percentile ||| SELECT median(g) a, percentile(g,0.25) b, percentile(g,0.5) c, percentile(g,0.9) d FROM diff_t WHERE id<=28
agg_percentile_dec ||| SELECT median(d) a, percentile(d,0.25) b, percentile(d,0.5) c FROM diff_t WHERE id<=28
agg_percentile_null ||| SELECT median(g) a, percentile(g,0.5) b, percentile_approx(g,0.5) c FROM diff_t WHERE g IS NULL
agg_percentile_empty ||| SELECT median(g) a, percentile(g,0.5) b, percentile_approx(g,0.5) c FROM diff_t WHERE 1=0
agg_approx_percentile ||| SELECT percentile_approx(g,0.5) a, percentile_approx(g,0.25) b, percentile_approx(g,0.9) c FROM diff_t WHERE id<=28
agg_approx_percentile_arg ||| SELECT percentile_approx(g,0.5,100) a FROM diff_t WHERE id<=28
agg_approx_percentile_dec ||| SELECT percentile_approx(d,0.5) a FROM diff_t WHERE id<=28
# A non-integral result isolates the type rule: Spark truncates the interpolated
# 1.5 to the INT argument type and returns 1, StarRocks returns the DOUBLE 1.5.
agg_approx_percentile_truncation ||| SELECT percentile_approx(x, 0.5) v FROM (SELECT 1 x UNION ALL SELECT 2) t
# grouping() marks the rows a GROUPING SETS clause aggregates over, so the
# NULL key group and the total row are distinguishable.
agg_grouping_sets ||| SELECT * FROM (SELECT g, grouping(g) grp, count(*) c FROM diff_t WHERE id<=28 GROUP BY GROUPING SETS ((g), ())) t ORDER BY g NULLS LAST, grp
schema_sum_dec ||| SELECT sum(d) v FROM diff_t
schema_avg_dec ||| SELECT avg(d) v FROM diff_t
schema_sum_dbl ||| SELECT sum(f) v FROM diff_t
schema_avg_dbl ||| SELECT avg(f) v FROM diff_t
# Spark's percentile_approx and percentile/median result types: the input type
# for percentile_approx (INT stays INT, DECIMAL keeps its precision and scale),
# DOUBLE for the exact percentiles.
schema_percentile_approx ||| SELECT percentile_approx(g,0.5) v FROM diff_t
schema_percentile_approx_dec ||| SELECT percentile_approx(d,0.5) v FROM diff_t WHERE 1=0
schema_percentile ||| SELECT percentile(g,0.5) v FROM diff_t
schema_median ||| SELECT median(g) v FROM diff_t
# Spark's percentile_approx is an exact Greenwald-Khanna summary whose result
# keeps the child type: an array of percentages, a small accuracy, a DATE or a
# TIMESTAMP child, a STRING child (implicit DOUBLE, so the result is DOUBLE), an
# empty percentage array (NULL) and DISTINCT (deduplicated before the summary).
agg_approx_percentile_array ||| SELECT percentile_approx(g,array(0.5,0.4,0.1)) v FROM diff_t WHERE id<=28
agg_approx_percentile_array_null ||| SELECT percentile_approx(g,array(0.5,0.4,0.1)) v FROM diff_t WHERE g IS NULL
agg_approx_percentile_array_empty ||| SELECT percentile_approx(g,array()) v FROM diff_t WHERE id<=28
agg_approx_percentile_acc1 ||| SELECT percentile_approx(g,0.5,1) v FROM diff_t WHERE id<=28
agg_approx_percentile_acc10 ||| SELECT percentile_approx(g,0.5,10) v FROM diff_t WHERE id<=28
agg_approx_percentile_date ||| SELECT percentile_approx(CAST(dt AS DATE),0.5) v FROM diff_t WHERE id<=28
agg_approx_percentile_ts ||| SELECT percentile_approx(dt,0.5) v FROM diff_t WHERE id<=28
agg_approx_percentile_str ||| SELECT percentile_approx(s,0.5) v FROM (SELECT '1.5' s UNION ALL SELECT '2.5' UNION ALL SELECT '4.5') t
agg_approx_percentile_null_child ||| SELECT percentile_approx(NULL,0.5) v FROM diff_t WHERE id<=28
agg_approx_percentile_distinct ||| SELECT percentile_approx(DISTINCT g,0.5) v FROM diff_t WHERE id<=28
agg_approx_percentile_grouped ||| SELECT coalesce(g,-1) k, percentile_approx(f,0.5) v FROM diff_t WHERE id<=28 GROUP BY g ORDER BY coalesce(g,-1)
schema_approx_percentile_array ||| SELECT percentile_approx(g,array(0.5,0.9)) v FROM diff_t
schema_approx_percentile_date ||| SELECT percentile_approx(CAST(dt AS DATE),0.5) v FROM diff_t WHERE 1=0
schema_approx_percentile_ts ||| SELECT percentile_approx(dt,0.5) v FROM diff_t WHERE 1=0
schema_approx_percentile_str ||| SELECT percentile_approx(s,0.5) v FROM diff_t WHERE 1=0
