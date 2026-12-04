-- Spark oracle for the phase 1 BE kernels. @DIR@ is replaced by spark.sh. Run with ansi=false, session time zone
-- Asia/Shanghai, timeParserPolicy=LEGACY (the configuration of expected.md).
create temporary view ts using csv options (path '@DIR@/ts.tsv', header 'false');
create temporary view sh using csv options (path '@DIR@/shift.tsv', header 'false', delimiter '\t');
create temporary view sp using csv options (path '@DIR@/split.tsv', header 'false', delimiter '\t');
create temporary view sr using csv options (path '@DIR@/split_re.tsv', header 'false', delimiter '\t');
create temporary view cs using csv options (path '@DIR@/cset.tsv', header 'false', delimiter '\t');

select '##ts';
select s, cast(t as int), cast(t as smallint), cast(t as tinyint), cast(t as bigint)
from (select s, timestamp_seconds(s) t from (select cast(_c0 as bigint) s from ts));

select '##v1';
select 'v1-1', cast(timestamp'2300-01-01 00:00:00' as int), cast(timestamp'2300-01-01 00:00:00' as bigint), cast(timestamp'2300-01-01 00:00:00' as smallint), cast(timestamp'2300-01-01 00:00:00' as tinyint);
select 'v1-2', cast(timestamp'1900-01-01 00:00:00' as int), cast(timestamp'1900-01-01 00:00:00' as bigint), cast(timestamp'1900-01-01 00:00:00' as smallint), cast(timestamp'1900-01-01 00:00:00' as tinyint);
select 'v1-3', cast(timestamp'2038-01-19 11:14:07' as int), cast(timestamp'2038-01-19 11:14:08' as int), cast(timestamp'1901-12-14 04:45:52' as int), cast(timestamp'1901-12-14 04:45:51' as int);
select 'v1-4', cast(timestamp'1970-01-01 08:02:07' as tinyint), cast(timestamp'1970-01-01 08:02:08' as tinyint), cast(timestamp'1970-01-01 17:06:07' as smallint), cast(timestamp'1970-01-01 17:06:08' as smallint);
select 'v1-5', cast(timestamp'1969-12-31 23:59:59.5' as int), cast(timestamp'1970-01-01 08:00:00.999' as int), cast(timestamp'1970-01-01 07:59:59.999' as bigint);
select 'v1-6', cast(date'2026-01-01' as int);
-- pre vs post: the wall clock to instant rule of the TIMESTAMP literal in a DST gap / overlap (Asia/Shanghai)
select 'pre', cast(timestamp'1986-05-04 02:30:00' as bigint), cast(timestamp'1986-09-14 01:30:00' as bigint), cast(timestamp'1940-06-01 00:30:00' as bigint), unix_timestamp(timestamp'1986-05-04 02:30:00'), unix_timestamp(timestamp'1986-09-14 01:30:00');

select '##shift';
select _c0, _c1, _c2,
  case when _c0 = 'i' then shiftleft(cast(_c1 as int), cast(_c2 as int)) else shiftleft(cast(_c1 as bigint), cast(_c2 as int)) end,
  case when _c0 = 'i' then shiftright(cast(_c1 as int), cast(_c2 as int)) else shiftright(cast(_c1 as bigint), cast(_c2 as int)) end,
  case when _c0 = 'i' then shiftrightunsigned(cast(_c1 as int), cast(_c2 as int)) else shiftrightunsigned(cast(_c1 as bigint), cast(_c2 as int)) end
from sh;

select '##split';
select _c0, _c1, size(a), array_join(transform(a, x -> hex(encode(x, 'UTF-8'))), '|')
from (select _c0, _c1, split(decode(unhex(substr(_c0, 2)), 'UTF-8'), '', cast(_c1 as int)) a from sp);

select '##cset_double';
select _c0, array_join(array_sort(transform(collect_set(x), v -> cast(v as string))), ' ')
from (select _c0, cast(t as double) x from (select _c0, explode(split(_c1, ' ')) t from cs)) group by _c0;
select '##cset_float';
select _c0, array_join(array_sort(transform(collect_set(x), v -> cast(v as string))), ' ')
from (select _c0, cast(t as float) x from (select _c0, explode(split(_c1, ' ')) t from cs)) group by _c0;

select '##split_re';
select _c0, _c1, _c2, size(a), array_join(transform(a, x -> hex(encode(x, 'UTF-8'))), '|')
from (select _c0, _c1, _c2, split(decode(unhex(substr(_c0, 2)), 'UTF-8'), decode(unhex(substr(_c1, 2)), 'UTF-8'), cast(_c2 as int)) a from sr);
