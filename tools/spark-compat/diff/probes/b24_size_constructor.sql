# Batch 24: size()/cardinality() of an array(...) or map(...) constructor (batch24-size-constructor.md, audit-b24.md).
# Spark 3.5.2 and 4.2.0 fold it to the element count only when every element is side effect free (ConstantFolding's
# hasNoSideEffect: a column, a literal, a CAST in non ANSI mode, a constructor of such elements; a CAST of NULL and the
# constant parts next to a column become literals first); otherwise the constructor is built and a repeated key raises
# DUPLICATED_MAP_KEY. diff_t row 1: f 0.0, g 0. Measured on local spark-sql (audit-b24.md sections 2, 13), legacy and ANSI.
# Decided at analysis with the real types (audit-b24.md section 13); every b24_* probe should agree. The one known
# difference (a subquery column that Spark's CollapseProject merges into the map) is in test/sql only, not here.
#
# A. Side effect free elements fold in both modes.
b24_col ||| select size(map(f, 1, f, 2)), cardinality(map(f, 1, f, 2)), size(array(f, f, f)) from diff_t where id = 1
b24_lit ||| select size(map(1, 'a', 1, 'b')), size(array(map(1, 1, 1, 2))), size(map(cast(null as int), 1)), size(map(-1, 'a', -1, 'b'))
b24_nested_arr_map ||| select size(array(map(f, 1, f, 2))) from diff_t where id = 1
b24_struct ||| select size(map(named_struct('a', f), 1, named_struct('a', f), 2)), size(map(struct(f), 1, struct(f), 2)) from diff_t where id = 1
b24_nested_arr_key ||| select size(map(array(f), 1, array(f), 2)) from diff_t where id = 1
b24_null_key ||| select size(map(f, 1, null, 2)) from diff_t where id = 1
b24_values_mixed ||| select size(map(f, 1, f, 2.0)) from diff_t where id = 1
#
# B. A computed element: the constructor is built (DUPLICATED_MAP_KEY in both modes).
b24_add ||| select size(map(f + 0, 1, f + 0, 2)) from diff_t where id = 1
b24_card_add ||| select cardinality(map(f + 0, 1, f + 0, 2)) from diff_t where id = 1
b24_neg_col ||| select size(map(-f, 1, -f, 2)) from diff_t where id = 1
b24_abs ||| select size(map(abs(g), 1, abs(g), 2)) from diff_t where id = 1
b24_nested_arr_map_add ||| select size(array(map(f + 0, 1, f + 0, 2))) from diff_t where id = 1
b24_lit_add ||| select size(map(1 + 1, 'a', 2, 'b'))
b24_arr ||| select size(array(f + 0, f)) from diff_t where id = 1
#
# C. A CAST: side effect free in non ANSI mode only (legacy 2, ANSI DUPLICATED_MAP_KEY or the error of the element).
b24_explicit_cast ||| select size(map(cast(g as double), 1, f, 2)) from diff_t where id = 1
b24_implicit_int_double_lit ||| select size(map(g, 1, 0.0D, 2)) from diff_t where id = 1
b24_lit_int_bigint ||| select size(map(1, 'a', 1L, 'b'))
b24_lit_dec ||| select size(map(1.0, 'a', 1.00, 'b'))
b24_arr_cast_lit ||| select size(array(cast('a' as int)))
b24_arr_div ||| select size(array(g / 0)) from diff_t where id = 1
b24_array_size ||| select array_size(array(f, f)), array_size(array(g / 0)) from diff_t where id = 1
#
# D. What Spark does before the rule: coercion casts, NullPropagation, ComputeCurrentTime, the second run of the batch.
b24_col_lit ||| select size(map(g, 'a', 0, 'b')) from diff_t where id = 1
b24_col_negzero_lit ||| select size(map(f, 1, -0.0D, 2)) from diff_t where id = 1
b24_qualified ||| select size(map(diff_t.f, 1, diff_t.f, 2)) from diff_t where id = 1
b24_coalesce ||| select size(map(coalesce(f), 1, coalesce(f, null), 2)) from diff_t where id = 1
b24_current_date ||| select size(map(current_date(), 1, current_date(), 2)), size(map(current_timestamp(), 1, now(), 2))
b24_null_arith ||| select size(map(f + null, 1, 0.0D, 2)) from diff_t where id = 1
b24_arith_const ||| select size(map(f, 1, f, 1 + 1)) from diff_t where id = 1
b24_cast_dec_lit ||| select size(map(f, 1, f, cast(1 as decimal(5,1)))) from diff_t where id = 1
b24_simplify_cast ||| select size(map(cast(f as double), 1, f, 2)) from diff_t where id = 1
b24_const_map ||| select size(map(f, map(1 + 0, 1, 1, 2))) from diff_t where id = 1
b24_overflow ||| select size(map(f, 1, f, 2147483647 + 1)) from diff_t where id = 1
