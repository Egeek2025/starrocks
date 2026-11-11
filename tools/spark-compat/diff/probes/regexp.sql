# regexp_* rewrites: replacement group syntax, optional position, constant patterns.
regexp_replace_letters ||| SELECT id, regexp_replace(s,'[a-z]','X') v FROM diff_t WHERE id<=28 ORDER BY id
regexp_replace_groups ||| SELECT id, regexp_replace(s,'([a-z])([0-9])','$2-$1') v FROM diff_t WHERE id<=28 ORDER BY id
regexp_replace_pos ||| SELECT id, regexp_replace(s,'[a-z]','X',4) v FROM diff_t WHERE id<=28 ORDER BY id
regexp_extract_1 ||| SELECT id, regexp_extract(s,'([0-9]+)',1) v FROM diff_t WHERE id<=28 ORDER BY id
regexp_extract_0 ||| SELECT id, regexp_extract(s,'([a-z]+)',0) v FROM diff_t WHERE id<=28 ORDER BY id
regexp_like ||| SELECT id, regexp_like(s,'^[a-z]+$') v FROM diff_t WHERE id<=28 ORDER BY id
regexp_rlike ||| SELECT id, s RLIKE '^-' v FROM diff_t WHERE id<=28 ORDER BY id
regexp_null ||| SELECT regexp_replace(cast(NULL as string),'a','b') a, regexp_extract(cast(NULL as string),'(a)',1) b, regexp_like(cast(NULL as string),'a') c
regexp_group_out_of_range ||| SELECT regexp_extract('abc','a',1) v
regexp_extract_nomatch ||| SELECT regexp_extract('zzz','([0-9]+)',1) v
regexp_replace_anchor ||| SELECT regexp_replace('abcabc','^a','X') a, regexp_replace('abcabc','c$','Y') b
