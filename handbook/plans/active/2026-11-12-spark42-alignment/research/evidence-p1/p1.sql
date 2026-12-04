select cast(timestamp'2300-01-01 00:00:00' as int), cast(timestamp'2300-01-01 00:00:00' as bigint), cast(timestamp'2300-01-01 00:00:00' as smallint), cast(timestamp'2300-01-01 00:00:00' as tinyint)
select cast(timestamp'1900-01-01 00:00:00' as int), cast(timestamp'1900-01-01 00:00:00' as bigint), cast(timestamp'1900-01-01 00:00:00' as smallint), cast(timestamp'1900-01-01 00:00:00' as tinyint)
select cast(timestamp'2038-01-19 11:14:07' as int), cast(timestamp'2038-01-19 11:14:08' as int), cast(timestamp'1901-12-14 04:45:52' as int), cast(timestamp'1901-12-14 04:45:51' as int)
select cast(timestamp'1970-01-01 08:02:07' as tinyint), cast(timestamp'1970-01-01 08:02:08' as tinyint), cast(timestamp'1970-01-01 17:06:07' as smallint), cast(timestamp'1970-01-01 17:06:08' as smallint)
select cast(timestamp'1969-12-31 23:59:59.5' as int), cast(timestamp'1970-01-01 08:00:00.999' as int), cast(timestamp'1970-01-01 07:59:59.999' as bigint)
select cast(date'2026-01-01' as int)
select count(*), grouping_id() from (select 1 a) t where 1=0 group by grouping sets (())
select count(*), grouping_id() from (select 1 a) t group by grouping sets (())
select count(*), sum(a), max(a), collect_list(a) from (select 1 a) t where 1=0 group by grouping sets (())
select a, count(*) from (select 1 a) t where 1=0 group by a grouping sets (())
select 1 where 2 ! in (1)
select 1 where 2 ! between 3 and 4
select 1 where 'a' ! like 'b'
select 1 where 'a' ! rlike 'b'
select 1 where 1 is ! null
select 1 where 2 not in (1)
select !true, ! (1 = 2), !!true
with t as (select 1 a), u as (with t as (select 2 a) select * from t) select * from u
with t as (select 1 a), u as (with t as (select 2 a) select 3 b) select * from u
with t as (select 1 a) select * from (with t as (select 2 a) select * from t)
with t as (select 1 a), T as (select 2 a) select * from t
select * from (select 1 A, 2 b) x natural join (select 1 a, 3 c) y
select 5 << 1, -8 >> 1, -8 >>> 1, 1 << 33, 1 << -1, 1 << 32
select typeof(cast(1 as tinyint) << 1), cast(64 as tinyint) << 1, typeof(1L << 1), 1L << 63, 1L << 64
select typeof(5 << cast(1 as bigint)), cast(-8 as smallint) >>> 1, -8L >>> 1
select shiftleft(5, 1), shiftright(-8, 1), shiftrightunsigned(-8, 1)
select 1::string, '1'::int, typeof('1'::int), 'a'::int, '2026-01-01'::date, 1.5::int
select session_user(), current_user()
select session_user
select split('abcd', '', 1), split('abcd', '', 2), split('abcd', '', 3), split('abcd', '', 4), split('abcd', '', 5)
select split('abcd', '', -1), split('abcd', '', 0), split('', '', 2), split('ab', '', 2)
select split('a,b,c', ',', 2), split('abcd', '(?=b)', 2)
select collect_set(x) from values (cast('NaN' as double)), (cast('NaN' as double)), (0.0D), (-0.0D) as t(x)
select collect_set(x) from values (cast('NaN' as float)), (cast('NaN' as float)), (cast(0.0 as float)), (cast(-0.0 as float)) as t(x)
select size(collect_set(x)) from values (array(cast('NaN' as double))), (array(cast('NaN' as double))) as t(x)
select cast(0.1 + 0.2 as string), cast(1e16 as string), cast(cast(0.1 as float) as string), cast(1.0e-5 as string), cast(123456789.123 as string)
