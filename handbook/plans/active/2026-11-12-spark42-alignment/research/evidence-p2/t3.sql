select 2147483647 + 1
select -2147483648 - 1
select 2147483647 * 2
select 9223372036854775807L + 1
select -(-2147483648)
select abs(-2147483648)
select cast(127 as tinyint) + cast(1 as tinyint)
select 1 / 0
select 1.5 / 0
select 1 div 0
select -9223372036854775808L div -1
select 5 % 0
select pmod(5, 0)
select 1.0D / 0
select cast(99999999999999999999999999999999999999 as decimal(38,0)) + 1
select cast(123.45 as decimal(4,2))
select cast('a' as int)
select cast('1.5' as int)
select cast('a' as double)
select cast('a' as decimal(10,2))
select cast('2026-13-01' as date)
select cast('x' as timestamp)
select cast('maybe' as boolean)
select cast(300 as tinyint)
select cast(3e10 as int)
select cast(1e40 as float)
select sum(x) from values (9223372036854775807L), (1L) t(x)
select avg(x) from values (9223372036854775807L), (9223372036854775807L) t(x)
select array(1,2)[5]
select element_at(array(1,2), 5)
select element_at(array(1,2), 0)
select elt(5, 'a', 'b')
select map('a', 1)['b']
select element_at(map('a', 1), 'b')
select size(null)
select to_date('2026-13-01')
select to_timestamp('x')
select unix_timestamp('x', 'yyyy-MM-dd')
select to_unix_timestamp('x', 'yyyy-MM-dd')
select make_date(2026, 13, 1)
select parse_url('http://a b', 'HOST')
select conv('ffffffffffffffffffff', 16, 10)
select round(2147483647, -1)
select null in ()
select 1 in ()
select try_add(2147483647, 1), try_subtract(-2147483648, 1), try_multiply(2147483647, 2)
select try_divide(1, 0), try_mod(5, 0), try_element_at(array(1), 5)
select try_sum(x) from values (9223372036854775807L), (1L) t(x)
select try_avg(x) from values (9223372036854775807L), (9223372036854775807L) t(x)
select try_to_number('x', '99'), try_parse_url('http://a b', 'HOST'), try_make_timestamp(2026, 13, 1, 0, 0, 0)
select try_to_date('x'), try_to_timestamp('x')
select typeof(2147483647 + 1), typeof(cast(1 as tinyint) + cast(1 as tinyint))
