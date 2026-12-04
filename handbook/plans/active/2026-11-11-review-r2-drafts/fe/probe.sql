select min(p), max(p) from (select pmod(cast(rand()*100 as int) - 50, 7) p from (select explode(sequence(1,200000)) g) t) t2
select min(p), max(p) from (select pmod(rand()*100 - 50, 7) p from (select explode(sequence(1,200000)) g) t) t2
select pmod(-7, 3), pmod(7, -3), pmod(-7.5D, 2D), pmod(cast(-7.25 as decimal(5,2)), cast(2.0 as decimal(2,1))), pmod(-2147483648, -1), pmod(1, 0), pmod(cast(null as int), 3)
select unix_timestamp(cast('1960-06-01 12:00:00' as timestamp)), unix_timestamp(cast('1960-01-01' as date)), unix_timestamp('1969-12-31 23:59:00'), to_unix_timestamp(cast('1969-12-31 23:59:00' as timestamp)), from_unixtime(-28860)
select from_unixtime(-28860, 'yyyy-MM-dd'), from_unixtime(0), from_unixtime(-1), unix_timestamp('bad'), unix_timestamp(cast(null as timestamp)), to_unix_timestamp('1969-12-31 23:59:00'), to_unix_timestamp(cast('1960-01-01' as date))
select from_unixtime(cast(null as bigint)), from_unixtime(-28860, 'yyyy-MM-dd HH:mm:ss'), from_unixtime(1700000000), unix_timestamp(cast('2024-03-10 02:30:00' as timestamp))
select user(), current_user(), current_user() = 'app', instr(current_user(), '@') = 0
select upper('ß'), lower('Ä'), upper('é'), lower('İ'), ucase('straße'), lcase('ÀÉÎ')
select upper(concat(k, 'ß')), lower(concat(k, 'Ä')), upper(concat(k, 'é')), lower(concat(k, 'İ')) from (select 'b' k) t
select percentile_approx(distinct x, 0.5) from (select explode(array(1,1,2,2,3,3,100,100,100,100)) x) t
select percentile_approx(x, 0.5) from (select explode(array(1,2,3,100)) x) t
select k, percentile_approx(distinct x, 0.5) from (select inline(array(struct(1,1),struct(1,1),struct(1,5),struct(1,5),struct(1,5),struct(1,9),struct(2,4),struct(2,4),struct(2,4),struct(2,7))) as (k, x)) t group by k order by k
select percentile_approx(distinct x, array(0.25, 0.5, 0.75), 100) from (select explode(array(1,1,2,2,3,3,100,100,100,100)) x) t
select count(distinct x), sum(distinct x) from (select 1 x union all select 1 union all select 2) t
select cast(true as string), concat('a', true), concat_ws(',', true, false), concat_ws(',', 1, 2.5, true)
select cast(false as string), cast(cast(null as boolean) as string), true || 'x', concat(true, false)
select cast(cast(1.0 as double) as string), cast(cast(123456789.0 as double) as string), cast(2707772172257312768D as string), cast(1.0E23D as string), cast(cast(4.35E-5 as double) as string), concat('', 1.5D)
select cast(cast(0.1 as float) as string), cast(cast(1.0E10 as float) as string), cast(cast(1.5 as float) as string), concat('f', cast(3.0 as float)), concat_ws('-', 1.5D, cast(2.5 as float), true), cast(1.0E7D as string), cast(9999999.0D as string)
select cast(0.001D as string), cast(9.99E-4D as string), cast(-0.0D as string), cast(cast('NaN' as double) as string), cast(cast('Infinity' as double) as string), cast(4.9E-324D as string), cast(1.7976931348623157E308D as string)
select concat_ws(',', 'a', '', 'b'), concat_ws(',', array('a', null, ''), null, 'x'), concat_ws(null, 'a') is null, concat_ws(','), concat_ws(',', cast(null as array<string>)), concat_ws('-', array(1, 2), 3)
select concat_ws(',', cast(null as string)), concat_ws(',', array()), concat_ws('|', 'a', array(), 'b'), concat_ws('', 'x', 'y')
select cast(cast('12345678901.9' as decimal(20,1)) as int), cast(cast('-12345678901.9' as decimal(20,1)) as int), cast(cast('12345678901.9' as decimal(20,1)) as smallint), cast(cast('12345678901.9' as decimal(20,1)) as tinyint), cast(cast('12345678901.9' as decimal(20,1)) as bigint)
select cast(cast('99999999999999999999.9' as decimal(21,1)) as bigint), cast(cast('-99999999999999999999.9' as decimal(21,1)) as bigint), cast(cast('2.9' as decimal(2,1)) as int), cast(cast('-2.9' as decimal(2,1)) as int), cast(cast('32768.5' as decimal(6,1)) as smallint), cast(cast('128' as decimal(3,0)) as tinyint)
select cast(cast('99999999999999999999999999999999999999' as decimal(38,0)) as bigint), cast(cast('99999999999999999999999999999999999999' as decimal(38,0)) as int), cast(cast('-170141183460469231731687303715884105727' as decimal(38,0)) as bigint)
select cast(x as int) from (select cast('12345678901.9' as decimal(20,1)) x union all select cast('-2.9' as decimal(20,1))) t
select ceil(cast('99999999999999999999999999999999999999' as decimal(38,0))), floor(cast(-5 as decimal(38,0)))
select typeof(cast(true as string)), typeof(concat_ws(',', true))
