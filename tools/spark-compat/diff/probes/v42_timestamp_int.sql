# V1 (Spark 4.2 alignment, phase 1): TIMESTAMP/DATE -> integral casts.
# Spark 3.5 keeps the low bits of the epoch seconds (long.toInt/toShort/toByte); 4.2
# returns NULL when the seconds do not fit the target type.  bigint is the seconds
# on both.  DATE -> integral is NULL on both.  The same probes run against 3.5
# and 4.2; the expected difference lives in the two Spark results.
# Expected values: handbook research/evidence-p1/expected.md "V1".
v42_ts_int_2300 ||| select cast(timestamp'2300-01-01 00:00:00' as int), cast(timestamp'2300-01-01 00:00:00' as bigint), cast(timestamp'2300-01-01 00:00:00' as smallint), cast(timestamp'2300-01-01 00:00:00' as tinyint)
v42_ts_int_1900 ||| select cast(timestamp'1900-01-01 00:00:00' as int), cast(timestamp'1900-01-01 00:00:00' as bigint), cast(timestamp'1900-01-01 00:00:00' as smallint), cast(timestamp'1900-01-01 00:00:00' as tinyint)
v42_ts_int_bound32 ||| select cast(timestamp'2038-01-19 11:14:07' as int), cast(timestamp'2038-01-19 11:14:08' as int), cast(timestamp'1901-12-14 04:45:52' as int), cast(timestamp'1901-12-14 04:45:51' as int)
v42_ts_int_bound8_16 ||| select cast(timestamp'1970-01-01 08:02:07' as tinyint), cast(timestamp'1970-01-01 08:02:08' as tinyint), cast(timestamp'1970-01-01 17:06:07' as smallint), cast(timestamp'1970-01-01 17:06:08' as smallint)
v42_ts_int_fraction ||| select cast(timestamp'1969-12-31 23:59:59.5' as int), cast(timestamp'1970-01-01 08:00:00.999' as int), cast(timestamp'1970-01-01 07:59:59.999' as bigint)
v42_date_int ||| select cast(date'2026-01-01' as int)
v42_date_int_all_widths ||| select cast(date'2026-01-01' as bigint), cast(date'2026-01-01' as smallint), cast(date'2026-01-01' as tinyint)
# a column source (not a literal): NULL, 0999, 1969, 1970, 2037 and 2038 rows included
v42_ts_int_column ||| select id, cast(dt as int), cast(dt as bigint), cast(dt as smallint), cast(dt as tinyint) from diff_t where id <= 28 order by id
