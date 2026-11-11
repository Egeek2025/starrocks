# nvl / nullif / if / case / null predicates.
nvl_values ||| SELECT id, nvl(s,'X') a, nvl(g,7) b FROM diff_t WHERE id<=28 ORDER BY id
nvl_null_literal ||| SELECT nvl(cast(NULL as int),7) a, nvl(cast(NULL as string),'x') b, nvl('y',cast(NULL as string)) c
nullif_values ||| SELECT id, nullif(s,s2) a, nullif(g,g) b FROM diff_t WHERE id<=28 ORDER BY id
nullif_null ||| SELECT nullif(NULL,1) a, nullif(1,NULL) b, nullif(NULL,NULL) c
if_values ||| SELECT id, if(g>5,'hi','lo') a, if(g IS NULL,'n','v') b FROM diff_t WHERE id<=28 ORDER BY id
if_null_cond ||| SELECT if(cast(NULL as boolean),'t','f') v
case_values ||| SELECT id, CASE WHEN s IS NULL THEN 'null' WHEN length(s)=0 THEN 'empty' ELSE s END v FROM diff_t WHERE id<=28 ORDER BY id
isnull_predicate ||| SELECT id, s IS NULL a, s2 IS NOT NULL b FROM diff_t WHERE id<=28 ORDER BY id
