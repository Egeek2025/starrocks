# date +/- integer is date_add/date_sub in Spark (3.5.2 and 4.2.0 agree), date - date and timestamp - timestamp are
# intervals (SR reports "Spark interval result is not supported yet"), and the other forms are analysis errors.
# Before the fix SR computed with the number the date converts to (date'2026-11-12' - 7 = 20261105.0).
# Measured: handbook research/evidence-p1/dm.sql and the integration notes (matrix).
v42_date_minus_int ||| select date'2026-11-12' - 7, date'2026-11-12' + 7, 7 + date'2026-11-12', typeof(date'2026-11-12' - 7)
v42_date_int_widths ||| select date'2026-11-12' - cast(7 as tinyint), date'2026-11-12' + cast(7 as smallint), date'2026-11-12' - -7
v42_date_column_int ||| select dt - n, dt + n, n + dt from (select date'2026-11-12' dt, 7 n) t
v42_date_current_date ||| select current_date - 7 = date_sub(current_date, 7), typeof(current_date + 1)
v42_date_nested ||| select date'2026-11-12' - 7 - 3, 7 + (date'2026-11-12' - 7), date'2026-11-12' - 7 > date'2026-11-01'
v42_date_null ||| select date'2026-11-12' - cast(null as int), cast(null as date) + 1
v42_date_bigint_error ||| select date'2026-11-12' - cast(7 as bigint)
v42_date_string_error ||| select date'2026-11-12' + '7'
v42_date_double_error ||| select date'2026-11-12' - cast(7.5 as double)
v42_int_minus_date_error ||| select 7 - date'2026-11-12'
v42_date_multiply_error ||| select date'2026-11-12' * 2
v42_date_plus_date_error ||| select date'2026-11-12' + date'2026-11-12'
v42_timestamp_plus_int_error ||| select timestamp'2026-11-12 10:20:30.5' + 7
v42_timestamp_minus_int_error ||| select timestamp'2026-11-12 10:20:30.5' - 7
v42_date_minus_date_interval ||| select date'2026-11-12' - date'2026-11-01'
v42_timestamp_minus_timestamp_interval ||| select timestamp'2026-11-12 10:20:30.5' - timestamp'2026-11-12 09:00:00'
v42_date_minus_timestamp_interval ||| select date'2026-11-12' - timestamp'2026-11-12 10:20:30.5'
v42_date_plus_null ||| select typeof(date'2026-11-12' + null), typeof(date'2026-11-12' - null)
