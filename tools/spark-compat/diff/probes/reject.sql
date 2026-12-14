# Rejection catalog.  The *_bad probes use invalid arguments so that both
# engines error; the valid probes document that Spark executes the function
# while the dialect refuses it (allowlisted per function).
reject_reflect ||| SELECT reflect('java.lang.Math','abs',-5) v
reject_schema_of_json ||| SELECT schema_of_json('{"a":1}') v
reject_reflect_bad_class ||| SELECT reflect('no.such.Class','x') v
reject_schema_of_json_bad ||| SELECT schema_of_json(123) v
