# Pass-through string functions, array sorting and the concat_ws forms.
substr_2 ||| SELECT id, substr(s,2,3) v FROM diff_t WHERE id<=28 ORDER BY id
substring_2 ||| SELECT id, substring(s,2,3) v FROM diff_t WHERE id<=28 ORDER BY id
concat_nulls ||| SELECT id, concat(s,'|',s2) v FROM diff_t WHERE id<=28 ORDER BY id
concat_ws_cols ||| SELECT id, concat_ws('-', s, s2) v FROM diff_t WHERE id<=28 ORDER BY id
concat_ws_null_array ||| SELECT concat_ws('-', cast(NULL as array<string>)) v
concat_ws_array ||| SELECT id, concat_ws('-', array(s,s2)) v FROM diff_t WHERE id<=12 ORDER BY id
trim_upper ||| SELECT id, trim(s) t, upper(s) u, lower(s2) l FROM diff_t WHERE id<=28 ORDER BY id
length_md5 ||| SELECT id, length(s) n, md5(s) m FROM diff_t WHERE id<=28 ORDER BY id
lpad_rpad ||| SELECT id, lpad(s,8,'*') a, rpad(s,8,'*') b FROM diff_t WHERE id<=15 ORDER BY id
repeat_reverse ||| SELECT id, repeat(s2,2) r, reverse(s) v FROM diff_t WHERE id<=15 ORDER BY id
translate ||| SELECT id, translate(s,'abc','XYZ') v FROM diff_t WHERE id<=28 ORDER BY id
replace ||| SELECT id, replace(s,'-','_') v FROM diff_t WHERE id<=28 ORDER BY id
instr ||| SELECT id, instr(s,'-') v FROM diff_t WHERE id<=28 ORDER BY id
split_array ||| SELECT id, split(s,'-') v FROM diff_t WHERE id<=28 ORDER BY id
size_contains ||| SELECT id, size(split(s,'-')) n, array_contains(split(s,'-'),'a') c FROM diff_t WHERE id<=28 ORDER BY id
sort_array ||| SELECT id, sort_array(split(s,'-')) v FROM diff_t WHERE id<=28 ORDER BY id
array_sort ||| SELECT id, array_sort(split(s,'-')) v FROM diff_t WHERE id<=28 ORDER BY id
isnotnull ||| SELECT id, isnotnull(s) a, isnull(s2) b FROM diff_t WHERE id<=28 ORDER BY id
coalesce_ifnull ||| SELECT id, coalesce(s,s2,'d') a, ifnull(s2,'x') b, nvl(s,'n') c FROM diff_t WHERE id<=28 ORDER BY id
greatest_least ||| SELECT id, greatest(id, g, 0) a, least(id, g, 0) b FROM diff_t WHERE id<=28 ORDER BY id
# to_char: Spark 3.5 supports numeric and datetime inputs; the dialect's
# spark_to_char only accepts a numeric input.
to_char_num ||| SELECT to_char(cast(1234.5678 as decimal(10,4)),'9999.99') a, to_char(42,'999') b
to_char_timestamp ||| SELECT to_char(cast('2024-02-29 13:45:56' as timestamp),'yyyy-MM-dd HH:mm:ss') v
# concat_ws NULL matrix: NULL separator, NULL array, all-NULL elements, embedded NULLs.
concat_ws_matrix ||| SELECT concat_ws(',', cast(NULL as array<string>)) a, concat_ws(NULL, array('a','b')) b, concat_ws(',', array(cast(NULL as string),cast(NULL as string))) c, concat_ws(',', array('a',cast(NULL as string),'b')) d
# Multi-array concat_ws: Spark joins every array argument in order. A NULL
# separator makes the result NULL, empty and all-NULL arrays contribute
# nothing, and an empty element still produces a separator slot.
concat_ws_multi_array ||| SELECT concat_ws(',', array('a'), array('b')) v
concat_ws_multi_array_3 ||| SELECT concat_ws('-', array('a','b'), array(cast(NULL as string)), array('c')) v
concat_ws_multi_null_sep ||| SELECT concat_ws(NULL, array('a'), array('b')) v
concat_ws_multi_empty ||| SELECT concat_ws(',', array('a'), cast(array() as array<string>)) a, concat_ws(',', cast(array() as array<string>), cast(array() as array<string>)) b
concat_ws_multi_empty_elements ||| SELECT concat_ws(',', array(''), array('a')) a, concat_ws(',', array(''), array('')) b
# The empty result at run time: StarRocks' native concat_ws returns NULL when
# every non-separator argument is NULL (a folded literal NULL hid this), while
# Spark returns ''. The column reference keeps the expression from being folded.
concat_ws_all_null_scalar ||| SELECT concat_ws(',', if(id = 1, NULL, s)) v FROM diff_t WHERE id = 1
concat_ws_null_array_runtime ||| SELECT concat_ws(',', if(id = 1, cast(NULL as array<string>), array('x'))) v FROM diff_t WHERE id = 1
concat_ws_empty_array_runtime ||| SELECT concat_ws(',', if(id = 1, cast(array() as array<string>), array('x'))) v FROM diff_t WHERE id = 1
concat_ws_only_sep ||| SELECT concat_ws(',') v
# str_to_map: Spark's three-argument form (pairs, entry separator, key/value
# separator); CRC32 is IEEE 802.3, crc32('') is 0.
str_to_map ||| SELECT str_to_map('a:1,b:2', ',', ':') v
crc32 ||| SELECT crc32('abc') v, crc32('') w

# N-I3: Unicode case mapping of a column value, independent of lower_upper_support_utf8.
str_case_unicode_col ||| SELECT id, upper(concat(s, 'ß')) a, lower(concat(s, 'Ä')) b, upper(concat(s, 'é')) c, ucase(concat(s, 'ß')) d, lcase(concat(s, 'ÀÉÎ')) e FROM diff_t WHERE id<=28 ORDER BY id
# N-S1: the CASE form matches Spark; the bare call differs (Spark raises, StarRocks returns NULL).
split_part_case ||| SELECT case when n = 0 then 'zero' else split_part('a,b', ',', n) end v FROM (SELECT 0 n UNION ALL SELECT 1) t ORDER BY v
split_part_zero_bare ||| SELECT split_part('a,b', ',', 0) v
