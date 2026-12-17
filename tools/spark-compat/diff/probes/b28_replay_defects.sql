# Batch 28: the defects the replay of Spark's SQLQueryTestSuite found (batch28-replay-defects.md, audit-b28.md). Literal
# inputs only. Expected (measured on local spark-sql 3.5.2 ansi=false / 4.2.0 ansi=true, audit-b28.md section 2):
# b28_bool_null NULL x5; b28_cast_bin 3.5 0000007B FFFFFFFFFFFFFF85 7B 007B, ANSI CAST_WITH_CONF_SUGGESTION;
# b28_contains true true true; b28_split [""] [""] ["a","b","c"]; b28_mod 3.5 NULL, ANSI REMAINDER_BY_ZERO;
# b28_count WRONG_NUM_ARGS.WITH_SUGGESTION; b28_pc_pi VALUE_OUT_OF_RANGE (1.5707963267948966D); b28_pct_lit
# VALUE_OUT_OF_RANGE (1.5D). Never put a percentile query with a non-literal percentage into a native-dialect run:
# it is the B0 backend crash (audit-b28.md section 0.4).
b28_bool_null ||| select every(x), some(x), any(x), bool_and(x), bool_or(x) from values (cast(null as boolean)), (cast(null as boolean)) as t(x)
b28_bool_type ||| select every(1)
b28_cast_bin ||| select hex(cast(123 as binary)), hex(cast(-123L as binary)), hex(cast(cast(123 as tinyint) as binary)), hex(cast(123S as binary))
b28_contains ||| select contains(true, 'ru'), contains(123, '2'), contains(1.5, '.')
b28_split ||| select split('', ''), split('', '', -1), split('abc', '')
b28_mod ||| select mod(7, 0)
b28_count ||| select count() from values (1) as t(x)
b28_any_value_over ||| select x, any_value(x) over (order by x rows between unbounded preceding and unbounded following) from values (1), (2) as t(x)
b28_pc_pi ||| select percentile_cont(pi() / 2) within group (order by x) from values (1), (2) as t(x)
b28_pct_lit ||| select percentile(x, 1.5) from values (1), (2) as t(x)
