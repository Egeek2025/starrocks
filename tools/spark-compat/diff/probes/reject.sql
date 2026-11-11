# Rejection catalog.  The *_bad probes use invalid arguments so that both
# engines error; the valid probes document that Spark executes the function
# while the dialect refuses it (allowlisted per function).
reject_format_number ||| SELECT format_number(1234.5678, 2) v
reject_encode ||| SELECT encode('abc','UTF-8') v
reject_reflect ||| SELECT reflect('java.lang.Math','abs',-5) v
reject_map_from_entries ||| SELECT map_from_entries(array(named_struct('a',1,'b','x'))) v
reject_schema_of_json ||| SELECT schema_of_json('{"a":1}') v
reject_format_number_bad ||| SELECT format_number(1) v
reject_encode_bad_charset ||| SELECT encode('abc','NOT-A-CHARSET') v
reject_reflect_bad_class ||| SELECT reflect('no.such.Class','x') v
reject_map_from_entries_bad ||| SELECT map_from_entries(1) v
reject_schema_of_json_bad ||| SELECT schema_of_json(123) v
