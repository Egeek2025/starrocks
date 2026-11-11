# Math functions with Spark NaN/Infinity and domain-boundary values.
math_sqrt ||| SELECT sqrt(-1) a, sqrt(0) b, sqrt(2) c, sqrt(cast(NULL as double)) d
math_exp_pow ||| SELECT exp(710) a, exp(-710) b, pow(0,-1) c, pow(-1,0.5) d, pow(2,10) e
math_trig ||| SELECT sin(0) a, cos(0) b, tan(0) c, asin(2) d, acos(2) e, atan(1) f
math_atan2 ||| SELECT atan2(0,0) a, atan2(1,0) b, atan2(cast(NULL as double),1) c
math_hyper ||| SELECT sinh(0) a, cosh(0) b, tanh(0) c, cbrt(-8) d
math_sign ||| SELECT sign(1e308*10 - 1e308*10) a, sign(-5) b, sign(0) c, sign(cast(NULL as double)) d
math_log ||| SELECT log2(0) a, log2(-1) b, log(1,2) c, ln(0) d, log10(-1) e
math_cot ||| SELECT cot(0) a, cot(cast(NULL as double)) b
math_inf_arith ||| SELECT 1e308*10 a, -(1e308*10) b, (1e308*10)-(1e308*10) c
math_ceil_floor_dec ||| SELECT id, ceil(d) a, floor(d) b, ceiling(d) c FROM diff_t WHERE id<=28 ORDER BY id
math_ceil_floor_dbl ||| SELECT id, ceil(f) a, floor(f) b, ceiling(f) c FROM diff_t WHERE id<=28 ORDER BY id
# I1: an integral argument is widened to BIGINT and returned unchanged. A DOUBLE round trip rounds a value above
# 2^53 and overflows at the BIGINT boundary, so the second and third columns are the ones that catch the bug.
math_ceil_floor_int ||| SELECT ceil(cast(9007199254740993 as bigint)) a, floor(cast(9223372036854775807 as bigint)) b, ceil(cast(-9007199254740993 as bigint)) c, floor(cast(NULL as bigint)) d
math_ceil_floor_int_col ||| SELECT id, ceil(g) a, floor(g) b, ceiling(g) c FROM diff_t WHERE id<=28 ORDER BY id
math_ceil_nan_inf ||| SELECT ceil(1e308*10 - 1e308*10) a, floor(1e308*10) b, ceil(-(1e308*10)) c
math_round ||| SELECT round(2.5) a, round(-2.5) b, round(1.2345,2) c, round(cast(1.235 as double),2) d, round(cast(-1.235 as double),2) e
math_round_dec ||| SELECT id, round(d,2) a, round(d,0) b FROM diff_t WHERE id<=28 ORDER BY id
math_abs ||| SELECT abs(-5) a, abs(cast(-5.5 as double)) b, abs(cast(NULL as int)) c
math_pmod ||| SELECT pmod(5,3) a, pmod(-5,3) b, pmod(5,-3) c
math_pi ||| SELECT pi() a
schema_ceil_dec ||| SELECT ceil(d) v FROM diff_t
schema_floor_dec ||| SELECT floor(d) v FROM diff_t
schema_ceil_int ||| SELECT ceil(g) v FROM diff_t
schema_sign ||| SELECT sign(g) v FROM diff_t
# pmod DECIMAL/NULL matrix: Spark Remainder result type, NULL sides, zero divisor.
math_pmod_dec ||| SELECT pmod(cast(5.5 as decimal(3,1)), cast(-2.0 as decimal(3,1))) a, pmod(cast(-5.5 as decimal(3,1)), cast(2.0 as decimal(3,1))) b, pmod(5.5,-2.0) c, pmod(cast(-1.23456789012345678901 as decimal(38,20)), cast(10000000000000000000000000000000000000 as decimal(38,0))) d
math_pmod_nulls ||| SELECT pmod(cast(NULL as int),3) a, pmod(5,cast(NULL as int)) b, pmod(cast(NULL as int),cast(NULL as bigint)) c, pmod(5,0) d
# A string operand is cast to DOUBLE by Spark; an unparseable string is NULL.
math_pmod_string ||| SELECT pmod('5','3') a, pmod(5,'3') b, pmod('abc',3) c
schema_pmod_dec ||| SELECT pmod(cast(5.5 as decimal(3,1)), cast(-2.0 as decimal(3,1))) v FROM diff_t
schema_pmod_string ||| SELECT pmod('5','3') v FROM diff_t

# N-B1: every argument is evaluated once, so a random dividend stays in [0, 7).
# Only the boolean is compared; the raw min/max differ per run.
math_pmod_rand_int ||| SELECT min(p) >= 0 AND max(p) < 7 v FROM (SELECT pmod(cast(rand()*100 as int) - 50, 7) p FROM (SELECT explode(sequence(1, 200000)) g) t) t2
math_pmod_rand_dbl ||| SELECT min(p) >= 0 AND max(p) < 7 v FROM (SELECT pmod(rand()*100 - 50, 7) p FROM (SELECT explode(sequence(1, 200000)) g) t) t2
