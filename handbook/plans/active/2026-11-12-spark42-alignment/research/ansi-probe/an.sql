select a, count(*), grouping_id() from (select 1 a, 2 b) t group by a grouping sets ((a),())
select nvl('a', 1), typeof(nvl('a', 1))
select typeof(nvl('1', 1)), nvl('1', 1)
select typeof(coalesce('1', 2)), coalesce('x', 2)
select typeof(if(true, '1', 2)), if(true, 'x', 2)
select typeof(case when true then 'x' else 1 end), case when true then 'x' else 1 end
select typeof(case when false then cast('x' as int) else 1 end), case when false then cast('x' as int) else 1 end
select typeof(array(1, 'a'))
select typeof(map(1, 'a', 'b', 2))
select 1 = '1', 1 = '1.5', '1' > 0.5
select 'abc' = 1
select typeof('1' + 1), '1' + 1
select typeof('1.5' + 1), '1.5' + 1
select 'a' + 1
select typeof(1 || 'a'), concat(1, 'a')
select typeof(date'2026-01-01' = '2026-01-01'), date'2026-01-01' = '2026-01-01'
select date'2026-01-01' = 'abc'
select typeof(timestamp'2026-01-01 00:00:00' > '2026-01-01'), timestamp'2026-01-01 00:00:00' > '2026-01-01'
select 1 in ('1', 'a')
select typeof(1 in ('1', 2))
select 1 in ('x')
select typeof(greatest(1, '2')), greatest(1, '2')
select typeof(least('a', 1))
select typeof(substr(12345, 2, 2)), substr(12345, 2, 2)
select typeof(length(123)), length(123)
select typeof(upper(1.5)), upper(1.5)
select typeof(date_add('2026-01-01', 1)), date_add('2026-01-01', 1)
select date_add('2026-01-01', '1')
select date_add('2026-01-01', '1.5')
select typeof(sum('1')), sum('1')
select typeof(avg('1.5')), avg('1.5')
select sum('x')
select typeof(abs('1')), abs('-1')
select typeof(round('1.25', 1)), round('1.25', 1)
select cast('1.5' as int), cast(' 1 ' as int)
select cast('abc' as int)
select cast('2026-13-01' as date)
select cast('abc' as boolean)
select cast(1.5e10 as int)
select cast(128 as tinyint)
select cast(12345678901.9 as decimal(5,1))
select 2147483647 + 1
select 9223372036854775807 * 2
select -(-2147483648)
select abs(-2147483648)
select 5 div 0, 5 % 0, pmod(5, 0)
select 1 / 0
select 1.0 / 0
select element_at(array(1,2), 5)
select array(1,2)[5]
select element_at(map(1,'a'), 2)
select map(1,'a')[2]
select element_at(array(1,2), 0)
select size(null)
select sum(x) from values (9223372036854775807L), (1L) as t(x)
select avg(x) from values (9223372036854775807L), (9223372036854775807L) as t(x)
select to_date('2026-13-01', 'yyyy-MM-dd')
select to_timestamp('abc', 'yyyy-MM-dd')
select unix_timestamp('abc', 'yyyy-MM-dd')
select make_date(2026, 13, 1)
select make_timestamp(2026, 1, 1, 25, 0, 0)
select conv('zz', 10, 2)
select elt(5, 'a', 'b')
select parse_url('http://a b', 'HOST')
select sequence(1, 5, 0)
select round(2147483647, -1)
select try_cast('abc' as int), try_add(2147483647, 1), try_divide(1, 0), try_element_at(array(1), 5)
select try_to_number('abc', '999')
select typeof(10 / 3), typeof(10 div 3)
select char(65), chr(65)
select split_part('a,b', ',', 0)
select from_json('{bad', 'a int')
select regexp_extract('abc', 'a', 5)
select 'abc' like 1
