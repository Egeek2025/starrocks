# Functions whose differences the migration inventory accepts on purpose.
doc_get_json_nested ||| SELECT get_json_object('{"a":{"b":[1,2]}}','$.a') v
doc_json_tuple_nested ||| SELECT id, t.a a FROM diff_t LATERAL VIEW json_tuple('{"a":{"b":1}}','a') t AS a WHERE id<=5 ORDER BY id
doc_abs_int_min ||| SELECT abs(cast(-2147483648 as int)) v
doc_abs_bigint_min ||| SELECT abs(cast(-9223372036854775808 as bigint)) v
doc_version ||| SELECT version() v
