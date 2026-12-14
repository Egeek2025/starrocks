# P0 functions that the Spark dialect runs on spark_* backend functions:
# to_json, format_number, encode, map_from_entries (2026-12-13).
# Binary results are compared through hex(); map results through map_keys/map_values or to_json.
#
# to_json: Jackson compact text, struct NULL fields omitted (ignoreNullFields), Java number text.
p0_to_json_struct ||| select to_json(named_struct('a', 1, 'b', 'x'))
p0_to_json_struct_null_field ||| select to_json(named_struct('a', 1, 'b', cast(null as string)))
p0_to_json_map ||| select to_json(map('k1', 1, 'k2', 2))
p0_to_json_map_null_value ||| select to_json(map(1, 'a', 2, cast(null as string)))
p0_to_json_array ||| select to_json(array(1, 2, cast(null as int)))
p0_to_json_array_struct ||| select to_json(array(named_struct('x', 1.5D), named_struct('x', cast(null as double))))
p0_to_json_escape ||| select to_json(named_struct('s', concat('a"b\\c/d', char(10), char(9), char(1), '中')))
p0_to_json_numbers ||| select to_json(named_struct('d', 1e20D, 'f', cast(1.5 as float), 'dec', cast(1.10 as decimal(10,2)), 'big', 9223372036854775807L, 't', cast(-3 as tinyint)))
p0_to_json_doubles ||| select to_json(array(1.0D, 0.1D, 100.0D, 1e7D, 1e-4D, 123456789.123D, 1e-3D, 9999999.0D, -0.0D))
p0_to_json_floats ||| select to_json(array(cast(0.1 as float), cast(1e7 as float), cast(3.4e38 as float)))
p0_to_json_nan ||| select to_json(array(cast('NaN' as double), cast('Infinity' as double), cast('-Infinity' as double)))
p0_to_json_decimal ||| select to_json(array(cast(0.000001 as decimal(20,8)), cast(-12345678901234567890.5 as decimal(38,2)), cast(0 as decimal(10,3))))
p0_to_json_date_ts ||| select to_json(named_struct('dt', date'2026-01-02', 'ts', timestamp'2026-01-02 03:04:05.123456', 'ts0', timestamp'2026-07-02 03:04:05'))
p0_to_json_bool_binary ||| select to_json(named_struct('b', true, 'bin', cast('ab' as binary)))
p0_to_json_nested ||| select to_json(named_struct('n', named_struct('m', map('a', array(1, 2))), 'e', array()))
p0_to_json_empty ||| select to_json(array()), to_json(map()), to_json(array(array(1, 2), array()))
p0_to_json_null_input ||| select to_json(cast(null as struct<a:int>)), to_json(cast(null as array<int>)), to_json(cast(null as map<string,int>))
p0_to_json_all_null_struct ||| select to_json(named_struct('a', cast(null as int)))
p0_to_json_map_keys ||| select to_json(map(date'2026-01-01', 1)), to_json(map(1.5D, 'x')), to_json(map(true, 1))
p0_to_json_struct_in_map ||| select to_json(map('k', named_struct('a', cast(null as int), 'b', 2)))
p0_to_json_column ||| select id, to_json(named_struct('id', id, 's', s)) from diff_t where id <= 5 order by id
p0_to_json_options ||| select to_json(named_struct('ts', timestamp'2026-01-02 03:04:05'), map('timestampFormat', 'yyyy/MM/dd'))
p0_to_json_scalar ||| select to_json(1)
p0_to_json_field_names ||| select to_json(struct(1 as `a b`, 2 as `"q"`))
#
# format_number: java.text.DecimalFormat, HALF_EVEN, grouping.
p0_fmt_basic ||| select format_number(12332.123456, 4), format_number(12332.123456, 0), format_number(123, 2), format_number(-1234567.5, 1)
p0_fmt_half_even_decimal ||| select format_number(2.5, 0), format_number(3.5, 0), format_number(-0.5, 0), format_number(0.125, 2), format_number(1.005, 2)
p0_fmt_half_even_double ||| select format_number(2.5D, 0), format_number(0.125D, 2), format_number(1.005D, 2), format_number(0.1D, 20), format_number(-0.4D, 0)
p0_fmt_large ||| select format_number(1e20D, 2), format_number(cast(12345678901234567890123456789.12345678 as decimal(38,8)), 3), format_number(9223372036854775807L, 0)
p0_fmt_special ||| select format_number(cast('NaN' as double), 2), format_number(cast('Infinity' as double), 2), format_number(cast('-Infinity' as double), 0)
p0_fmt_negative_d ||| select format_number(12.5, -1), format_number(cast(null as double), 2), format_number(12.5, cast(null as int))
p0_fmt_pattern ||| select format_number(12345.6789, '##.##'), format_number(1234567.891, '#,###,###.##'), format_number(12.5, ''), format_number(0.5, '0.000'), format_number(-3, '#,##0.00')
p0_fmt_pattern_null ||| select format_number(12.5, cast(null as string))
p0_fmt_float ||| select format_number(cast(1.1 as float), 3), format_number(cast(0.1 as float), 10)
p0_fmt_small_ints ||| select format_number(cast(-7 as tinyint), 1), format_number(cast(30000 as smallint), 0), format_number(1000000, 0)
p0_fmt_column ||| select id, format_number(d, 2) from diff_t where id <= 5 order by id
p0_fmt_string_arg ||| select format_number('1234.5', 1)
#
# encode: charset names, unmappable characters.
p0_encode_utf8 ||| select hex(encode('abc中', 'utf-8')), hex(encode('abc中', 'UTF-8')), hex(encode('abc中', 'utf8'))
p0_encode_latin1 ||| select hex(encode('aé', 'ISO-8859-1')), hex(encode('aé', 'US-ASCII'))
p0_encode_utf16 ||| select hex(encode('a中', 'UTF-16')), hex(encode('a中', 'UTF-16BE')), hex(encode('a中', 'UTF-16LE')), hex(encode('a中', 'UTF-32'))
p0_encode_unmappable ||| select hex(encode('中', 'US-ASCII')), hex(encode('中', 'ISO-8859-1'))
p0_encode_other ||| select hex(encode('中', 'GBK'))
p0_encode_bad_charset ||| select encode('a', 'no-such-charset')
p0_encode_null ||| select encode(cast(null as string), 'utf-8') is null, encode('a', cast(null as string)) is null
p0_encode_empty ||| select hex(encode('', 'utf-8')), length(encode('', 'utf-8'))
p0_encode_column ||| select id, hex(encode(s, 'utf-8')) from diff_t where id <= 5 order by id
p0_encode_number ||| select hex(encode(12, 'utf-8'))
#
# map_from_entries: array<struct<k,v>> to map, EXCEPTION dedup policy.
p0_mfe_basic ||| select map_keys(m), map_values(m) from (select map_from_entries(array(struct(1, 'a'), struct(2, 'b'))) m) t
p0_mfe_named ||| select to_json(map_from_entries(array(named_struct('k', 'x', 'v', 1), named_struct('k', 'y', 'v', 2))))
p0_mfe_null_value ||| select to_json(map_from_entries(array(struct('a', cast(null as int)))))
p0_mfe_duplicate ||| select map_from_entries(array(struct(1, 'a'), struct(1, 'b')))
p0_mfe_null_key ||| select map_from_entries(array(struct(cast(null as int), 'a')))
p0_mfe_null_entry ||| select map_from_entries(array(struct(1, 'a'), cast(null as struct<col1:int,col2:string>))) is null
p0_mfe_null_array ||| select map_from_entries(cast(null as array<struct<a:int,b:int>>)) is null
p0_mfe_empty ||| select size(map_from_entries(cast(array() as array<struct<a:int,b:int>>)))
p0_mfe_size ||| select size(map_from_entries(array(struct(1, 10), struct(2, 20), struct(3, 30))))
p0_mfe_not_struct ||| select map_from_entries(array(1, 2))
p0_mfe_three_fields ||| select map_from_entries(array(struct(1, 2, 3)))
p0_mfe_complex_value ||| select to_json(map_from_entries(array(struct('a', array(1, 2)), struct('b', array(3)))))
#
# Confirmed 2026-12-13 (research/evidence-p0/confirm-*.txt): an untyped NULL is a valid to_json input; the second
# format_number argument is INT or STRING only.
p0_to_json_untyped_null ||| select to_json(null)
p0_fmt_bigint_d ||| select format_number(1234.5678, cast(2 as bigint))
p0_fmt_decimal_d ||| select format_number(1234.5678, 2.7)
