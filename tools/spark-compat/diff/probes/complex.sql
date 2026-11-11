# named_struct, explode/posexplode, slice, split_part, locate, substring_index.
named_struct_field ||| SELECT id, named_struct('a', id, 'b', s).a a, named_struct('a', id, 'b', s).b b FROM diff_t WHERE id<=12 ORDER BY id
named_struct_value ||| SELECT named_struct('a', 1, 'b', 'x') v
# The dialect implements Oracle decode(expr, search, result, ...); Spark's
# decode(binary, charset) form is explicitly rejected by the dialect.
decode_spark_form ||| SELECT decode(unhex('616263'),'UTF-8') v
explode_split ||| SELECT id, v FROM diff_t LATERAL VIEW explode(split(s,'-')) t AS v WHERE id<=12 ORDER BY id, v
explode_empty ||| SELECT explode(array()) v FROM diff_t WHERE id=1
explode_null_elem ||| SELECT explode(array(cast(NULL as int))) v FROM diff_t WHERE id=1
explode_null_array ||| SELECT id, v FROM diff_t LATERAL VIEW explode(cast(NULL as array<string>)) t AS v WHERE id<=5 ORDER BY id, v
posexplode_split ||| SELECT id, pos, v FROM diff_t LATERAL VIEW posexplode(split(s,'-')) t AS pos, v WHERE id<=12 ORDER BY id, pos
slice_basic ||| SELECT slice(array(1,2,3,4,5),2,2) a, slice(array(1,2,3,4,5),-2,2) b, slice(array(1,2,3,4,5),10,2) c, slice(array(1,2,3,4,5),2,10) d
slice_col ||| SELECT id, slice(split(s,'-'),2,2) v FROM diff_t WHERE id<=28 ORDER BY id
split_part_vals ||| SELECT id, split_part(s,'-',1) a, split_part(s,'-',2) b, split_part(s,'-',3) c, split_part(s,'-',-1) d FROM diff_t WHERE id<=28 ORDER BY id
split_part_empty_delim ||| SELECT split_part('a-b','',1) a, split_part('a-b','',-1) b, split_part('a-b','',2) c
locate_vals ||| SELECT id, locate('-',s) a, locate('-',s,2) b, locate('',s) c, locate('',s,0) d FROM diff_t WHERE id<=28 ORDER BY id
substring_index_vals ||| SELECT id, substring_index(s,'-',1) a, substring_index(s,'-',2) b, substring_index(s,'-',-1) c, substring_index(s,'-',0) d FROM diff_t WHERE id<=28 ORDER BY id
substring_index_empty ||| SELECT substring_index('a-b','',1) a, substring_index('a-b','',0) b
instr_vals ||| SELECT id, instr(s,'-') a FROM diff_t WHERE id<=28 ORDER BY id
