# Spark cast leniency (non-constant and constant) and boundary inputs.
cast_s2_int ||| SELECT id, cast(s2 as int) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s2_bigint ||| SELECT id, cast(s2 as bigint) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s2_decimal ||| SELECT id, cast(s2 as decimal(20,4)) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s2_double ||| SELECT id, cast(s2 as double) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s2_date ||| SELECT id, cast(s2 as date) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s2_timestamp ||| SELECT id, cast(s2 as timestamp) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s_int_consts ||| SELECT cast('1.5' as int) a, cast('1e3' as int) b, cast('.5' as int) c, cast('1.' as int) d, cast('  -12.75  ' as int) e
# TINYINT/SMALLINT use the same Spark parser: the fraction is truncated towards zero and an out-of-range
# value is NULL. The ANSI form raises instead, which this harness cannot probe (it runs with ansi=false);
# that path is covered by the FE/BE unit tests.
cast_s2_tinyint ||| SELECT id, cast(s2 as tinyint) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s2_smallint ||| SELECT id, cast(s2 as smallint) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s_tinyint_consts ||| SELECT cast('1.5' as tinyint) a, cast('-1.5' as tinyint) b, cast('127.9' as tinyint) c, cast('  -12.75  ' as tinyint) d
cast_s_tinyint_overflow ||| SELECT cast('128' as tinyint) a, cast('-129' as tinyint) b, cast('32768' as smallint) c, cast('-32769' as smallint) d
cast_s_tinyint_invalid ||| SELECT cast('1e3' as tinyint) a, cast('abc' as smallint) b, cast('' as tinyint) c, cast('1.5e0' as smallint) d
cast_s_tinyint_boundary ||| SELECT cast('127' as tinyint) a, cast('-128' as tinyint) b, cast('32767' as smallint) c, cast('-32768' as smallint) d
cast_s2_tinyint_try ||| SELECT id, try_cast(s2 as tinyint) v FROM diff_t WHERE id<=28 ORDER BY id
cast_s_int_overflow ||| SELECT cast('2147483648' as int) a, cast('-2147483649' as int) b, cast('9223372036854775808' as bigint) c, cast('-9223372036854775809' as bigint) d
cast_s_int_invalid ||| SELECT cast('abc' as int) a, cast('1-2' as int) b, cast('+' as int) c, cast('' as int) d
cast_s_double_special ||| SELECT cast('NaN' as double) a, cast('Infinity' as double) b, cast('-Infinity' as double) c, cast('Inf' as double) d
cast_s_decimal_round ||| SELECT cast('1.005' as decimal(10,2)) a, cast('1.015' as decimal(10,2)) b, cast('-1.005' as decimal(10,2)) c, cast('123.456' as decimal(10,2)) d
cast_d_to_int ||| SELECT id, cast(d as int) a, cast(d as bigint) b FROM diff_t WHERE id<=28 ORDER BY id
cast_dt_to_date ||| SELECT id, cast(dt as date) a FROM diff_t WHERE id<=28 ORDER BY id
cast_dt_to_timestamp ||| SELECT id, cast(dt as timestamp) a FROM diff_t WHERE id<=28 ORDER BY id
cast_f_to_int ||| SELECT id, cast(f as int) a, cast(f as bigint) b FROM diff_t WHERE id<=28 ORDER BY id
cast_bool ||| SELECT cast(1 as boolean) a, cast(0 as boolean) b

# N-S4: Spark (ansi=false) truncates a DECIMAL and keeps the low bits.
cast_dec_to_int_wrap ||| SELECT cast(cast('12345678901.9' as decimal(20,1)) as int) a, cast(cast('-12345678901.9' as decimal(20,1)) as int) b, cast(cast('12345678901.9' as decimal(20,1)) as smallint) c, cast(cast('12345678901.9' as decimal(20,1)) as tinyint) d, cast(cast('99999999999999999999.9' as decimal(21,1)) as bigint) e, cast(12345678901.9 as int) f
