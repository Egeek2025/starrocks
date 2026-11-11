select nvl('a', 1)
select typeof(nvl('a', 1)), typeof(nvl(1, 'a'))
select decode(2, 1, 'x', 2, 3)
select typeof(decode(2, 1, 'x', 2, 3))
select cast(cast('2300-01-01 00:00:00' as timestamp) as int)
select count(*) from (select 1 a where false) t group by grouping sets (())
select 1 where 2 ! in (1)
select format_string('%0$s', 'a')
select encode('中', 'latin1')
select decode(unhex('E4B8'), 'utf-8')
with t as (select 1 c), u as (with t as (select 2 c) select * from t) select * from u
select cast('abc' as int)
select 1/0
select cast(2147483648 as int)
select abs(-2147483648)
select 2147483647 + 1
select to_date('2026-13-01', 'yyyy-MM-dd')
select to_date('2026-03-05', 'yyyy-mm-dd')
select date_format(timestamp'2026-12-29 00:00:00', 'YYYY-ww')
select element_at(array(1,2), 5)
select array(1,2)[5]
select map(1,'a')[2]
select size(null)
select typeof(1 = '1'), 1 = '1.5', '1' > 0.5
select typeof(concat(1, 'a')), typeof(array(1, 'a'))
select cast(1.5 as boolean), cast('yes' as boolean)
select sum(cast(9223372036854775807 as bigint) + 0) from range(2)
select try_cast('abc' as int)
select typeof(10/3), typeof(cast(1 as decimal(10,2)) / 3)
select substring('abc', 0, 2), split('a,b', ','), lpad('a', 3)
