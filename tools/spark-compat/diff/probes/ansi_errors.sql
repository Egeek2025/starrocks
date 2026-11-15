# Phase 2 batch 3 (T3): the ANSI error variants. Every line comes from
# research/evidence-p2/t3.sql or t3b.sql; the expected output is in
# out-t3-{35,42}-{false,true}.txt and out-t3b-*.txt. Run under both ansi=false
# and ansi=true: ansi=false pins the LEGACY value and ansi=true the error class.
ansi_err_01 ||| select 2147483647 + 1
ansi_err_02 ||| select -2147483648 - 1
ansi_err_03 ||| select 2147483647 * 2
ansi_err_04 ||| select 9223372036854775807L + 1
ansi_err_05 ||| select -(-2147483648)
ansi_err_06 ||| select abs(-2147483648)
ansi_err_07 ||| select cast(127 as tinyint) + cast(1 as tinyint)
ansi_err_08 ||| select 1 / 0
ansi_err_09 ||| select 1.5 / 0
ansi_err_10 ||| select 1 div 0
ansi_err_11 ||| select -9223372036854775808L div -1
ansi_err_12 ||| select 5 % 0
ansi_err_13 ||| select pmod(5, 0)
ansi_err_14 ||| select 1.0D / 0
ansi_err_15 ||| select cast(99999999999999999999999999999999999999 as decimal(38,0)) + 1
ansi_err_16 ||| select cast(123.45 as decimal(4,2))
ansi_err_17 ||| select cast('a' as int)
ansi_err_18 ||| select cast('1.5' as int)
ansi_err_19 ||| select cast('a' as double)
ansi_err_20 ||| select cast('a' as decimal(10,2))
ansi_err_21 ||| select cast('2026-13-01' as date)
ansi_err_22 ||| select cast('x' as timestamp)
ansi_err_23 ||| select cast('maybe' as boolean)
ansi_err_24 ||| select cast(300 as tinyint)
ansi_err_25 ||| select cast(3e10 as int)
ansi_err_26 ||| select cast(1e40 as float)
ansi_err_27 ||| select sum(x) from values (9223372036854775807L), (1L) t(x)
ansi_err_28 ||| select avg(x) from values (9223372036854775807L), (9223372036854775807L) t(x)
ansi_err_29 ||| select array(1,2)[5]
ansi_err_30 ||| select element_at(array(1,2), 5)
ansi_err_31 ||| select element_at(array(1,2), 0)
ansi_err_32 ||| select elt(5, 'a', 'b')
ansi_err_33 ||| select map('a', 1)['b']
ansi_err_34 ||| select element_at(map('a', 1), 'b')
ansi_err_35 ||| select size(null)
ansi_err_36 ||| select to_date('2026-13-01')
ansi_err_37 ||| select to_timestamp('x')
ansi_err_38 ||| select unix_timestamp('x', 'yyyy-MM-dd')
ansi_err_39 ||| select to_unix_timestamp('x', 'yyyy-MM-dd')
ansi_err_40 ||| select make_date(2026, 13, 1)
ansi_err_41 ||| select parse_url('http://a b', 'HOST')
ansi_err_42 ||| select conv('ffffffffffffffffffff', 16, 10)
ansi_err_43 ||| select round(2147483647, -1)
ansi_err_44 ||| select null in ()
ansi_err_45 ||| select 1 in ()
ansi_err_46 ||| select try_add(2147483647, 1), try_subtract(-2147483648, 1), try_multiply(2147483647, 2)
ansi_err_47 ||| select try_divide(1, 0), try_mod(5, 0), try_element_at(array(1), 5)
ansi_err_48 ||| select try_sum(x) from values (9223372036854775807L), (1L) t(x)
ansi_err_49 ||| select try_avg(x) from values (9223372036854775807L), (9223372036854775807L) t(x)
ansi_err_50 ||| select try_to_number('x', '99'), try_parse_url('http://a b', 'HOST'), try_make_timestamp(2026, 13, 1, 0, 0, 0)
ansi_err_51 ||| select try_to_date('x'), try_to_timestamp('x')
ansi_err_52 ||| select typeof(2147483647 + 1), typeof(cast(1 as tinyint) + cast(1 as tinyint))
# t3b.sql lines that t3.sql does not already cover
ansi_err_b01 ||| select try_divide(5L, 0L), try_divide(1.5, 0)
ansi_err_b02 ||| select sum(x) from values (cast(99999999999999999999999999999999999999 as decimal(38,0))), (cast(1 as decimal(38,0))) t(x)
ansi_err_b03 ||| select avg(x) from values (cast(99999999999999999999999999999999999999 as decimal(38,0))), (cast(99999999999999999999999999999999999999 as decimal(38,0))) t(x)
ansi_err_b04 ||| select try_sum(x) from values (cast(99999999999999999999999999999999999999 as decimal(38,0))), (cast(1 as decimal(38,0))) t(x)
# Audit D6: the floating point to integral cast checks the truncated value (Spark
# DoubleExactNumeric.toInt / castFractionToIntegralTypeCode). Measured on Spark
# 3.5.2 and 4.2.0 with ansi=true.
ansi_err_d01 ||| select cast(2147483647.5D as int)
ansi_err_d02 ||| select cast(-128.9D as tinyint)
ansi_err_d03 ||| select cast(128.0D as tinyint)
