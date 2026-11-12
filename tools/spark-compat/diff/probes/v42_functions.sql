# V9a split(str, '', limit), V9b collect_set with NaN / -0.0, V9c session_user.
# V9a: with an empty regex and limit > 0 3.5 truncates to `limit` single characters,
#      4.2 keeps the remainder as the last element.
#      NOTE: SR builds before the N-I9 fix run out of BE memory on split(.., '', n)
#      ("Memory of process exceed limit", a per-query error, not a crash).
# V9b: collect_set(DOUBLE/FLOAT): 3.5 keeps every NaN, 4.2 de-duplicates NaN; both treat
#      0.0 and -0.0 as equal.  Results are sorted/sized because set order is unspecified.
# V9c: session_user() / session_user exist on 4.2 only.  The login identity differs between
#      engines, so only resolution and equality with current_user() are compared.
# Expected values: handbook research/evidence-p1/expected.md "V9".
v42_split_empty_regex_limit ||| select split('abcd', '', 1), split('abcd', '', 2), split('abcd', '', 3), split('abcd', '', 4), split('abcd', '', 5)
v42_split_limit_nonpositive ||| select split('abcd', '', -1), split('abcd', '', 0), split('', '', 2), split('ab', '', 2)
v42_split_nonempty_regex ||| select split('a,b,c', ',', 2), split('abcd', 'b', 2), split('a1b22c', '[0-9]+', 3)
v42_collect_set_nan_double ||| select size(collect_set(x)) from values (cast(sqrt(-1) as double)), (cast(sqrt(-1) as double)), (0.0D), (-0.0D) as t(x)
v42_collect_set_nan_float ||| select size(collect_set(x)) from values (cast(sqrt(-1) as float)), (cast(sqrt(-1) as float)), (cast(0.0 as float)), (cast(-0.0 as float)) as t(x)
v42_collect_set_nan_array_elem ||| select size(collect_set(x)) from values (array(cast('NaN' as double))), (array(cast('NaN' as double))) as t(x)
v42_collect_set_grouped ||| select g, size(collect_set(f)) from (select 1 g, cast(sqrt(-1) as double) f union all select 1, cast(sqrt(-1) as double) union all select 2, 0.0D union all select 2, -0.0D) t group by g order by g
v42_session_user_resolves ||| select session_user() is not null
v42_session_user_bare_resolves ||| select session_user is not null
v42_session_user_eq_current_user ||| select session_user() = current_user()
# Unparenthesized current_user / user / session_user: a column when the query has one of that name, the function
# otherwise (the same in 3.5.2 and 4.2.0; session_user is only known to 4.2, 3.5 reports an unresolved column).
# Measured: handbook research/evidence-p1/su.sql.
v42_user_words_column ||| select current_user, user from (select 'col' as current_user, 'x' as user) t
v42_user_words_function ||| select case when current_user = current_user() then 'ok' else 'bad' end, case when user = current_user() then 'ok' else 'bad' end from (select 1 a) t
v42_user_word_scalar_subquery ||| select (select current_user) = current_user() from (select 'col' as current_user) t
v42_session_user_column ||| select session_user from (select 'col' as session_user) t
v42_session_user_fallback ||| select session_user = current_user() from (select 1 a) t
v42_session_user_function_form_ignores_column ||| select session_user() = current_user() from (select 'col' as session_user) t
# Shift operands that are not INT/BIGINT are cast to INT (3.5.2 and 4.2.0 agree on the function forms).
v42_shift_operand_cast ||| select shiftleft(1.5, 1), shiftleft(1, 1.5), shiftleft('2', 1), shiftleft(cast(1.5 as double), 1), shiftright(-8.7, 1), shiftrightunsigned(-8.7, 1)
v42_shift_operand_decimal ||| select shiftleft(cast(12345678901.9 as decimal(20,1)), 1), shiftleft(cast(1.5 as decimal(10,1)), 1)
v42_shift_bigint_amount ||| select shiftleft(1, cast(3000000000 as bigint)), shiftleft(cast(1 as bigint), cast(4294967297 as bigint)), shiftleft(cast(1 as bigint), 1.5)
v42_shift_operand_invalid ||| select shiftleft(true, 1)
# to_char of a literal DATE and BINARY input is accepted in 4.2 only (Spark 3.5 rejects both)
v42_to_char_date_literal ||| select to_char(date'2026-01-02', 'yyyy/MM/dd') d
v42_to_char_binary ||| select to_char(x'4142', 'hex') h, to_char(x'4142', 'utf-8') u, to_char(x'4142', 'UTF-8') uu, to_char(x'4142', 'base64') b
