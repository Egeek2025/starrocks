# V8: syntax that exists only in Spark 4.2.
#  - "<<", ">>", ">>>" (Java shift semantics: result type is the left operand promoted to
#    at least INT, shift counts are taken modulo 32/64) and the "::" cast.
#  - "|>" (pipe) and "SELECT * EXCEPT": accepted by 4.2; SR phase 1 reports them as
#    "not supported yet" under spark_version=4.2 (they are plain syntax errors on 3.5).
# The shiftleft/shiftright/shiftrightunsigned function forms are available on both versions.
# Expected values: handbook research/evidence-p1/expected.md "V8".
v42_shift_basic ||| select 5 << 1, -8 >> 1, -8 >>> 1, 1 << 33, 1 << -1, 1 << 32
v42_shift_left_types ||| select typeof(cast(1 as tinyint) << 1), cast(64 as tinyint) << 1, typeof(1L << 1), 1L << 63, 1L << 64
v42_shift_right_types ||| select typeof(5 << cast(1 as bigint)), cast(-8 as smallint) >>> 1, -8L >>> 1
# Spark 4.2's lexer decides ">>" is a closing "<..<..>>" or the operator with a counter that
# ARRAY/MAP/STRUCT keywords increment and ">" decrements.  A balanced type is fine; but the
# keyword in a *function call* also increments, so ">>" after array(...) is a syntax error
# on 4.2 (a Spark quirk we reproduce by copying the lexer predicate verbatim).
v42_shift_nested_generics ||| select cast(null as array<array<int>>) a, 8 >> 1 b
v42_shift_nested_generics_map ||| select cast(null as map<string, array<int>>) a, 8 >>> 1 b, 1 << 2 c
v42_shift_after_array_call ||| select array(8)[0] >> 1
v42_shift_function_forms ||| select shiftleft(5, 1), shiftright(-8, 1), shiftrightunsigned(-8, 1)
v42_shift_function_forms_bigint ||| select shiftleft(5L, 1), shiftright(-8L, 1), shiftrightunsigned(-8L, 1), shiftrightunsigned(-8, 33)
v42_colon_cast ||| select 1::string, '1'::int, typeof('1'::int), 'a'::int, '2026-01-01'::date, 1.5::int
v42_colon_cast_precedence ||| select 1 + 2::string, -1::int, cast(3 as int)::bigint
v42_pipe_operator ||| select 1 |> select 2
v42_select_except ||| select * except (a) from (select 1 a, 2 b)
v42_shift_operators_cast_operands ||| select 1.5 << 1, 1 << 1.5, 1.5 >> 1, 1.5 >>> 1, '2' << 1
v42_string_escape ||| select 'a''b' a, length('a''b') b, 'a' 'b' c
