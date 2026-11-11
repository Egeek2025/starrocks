# JSON functions that the dialect classifies (get_json_object / json_tuple are
# accept_documented; the simple scalar cases still have to agree).
json_get_scalar ||| SELECT id, get_json_object('{"a":1,"b":"x"}','$.b') v FROM diff_t WHERE id<=5 ORDER BY id
json_get_nested ||| SELECT get_json_object('{"a":{"b":[1,2]}}','$.a.b') v
json_get_object_path ||| SELECT get_json_object('{"a":{"b":[1,2]}}','$.a') v
json_tuple_cols ||| SELECT id, t.a a, t.b b FROM diff_t LATERAL VIEW json_tuple('{"a":1,"b":"x"}','a','b') t AS a, b WHERE id<=5 ORDER BY id
json_tuple_nested ||| SELECT id, t.a a FROM diff_t LATERAL VIEW json_tuple('{"a":{"b":1}}','a') t AS a WHERE id<=5 ORDER BY id
