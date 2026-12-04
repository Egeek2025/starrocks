select typeof('1'+1), '1'+1, typeof('1'+1.5), '1'+1.5, typeof('1'+1.5D), typeof('1'*2L)
select typeof('1.5'+1), '1.5'+1
select typeof(1 = '1.5'), 1 = '1.5', 1 = '1', 1.5 = '1.5'
select 1 in ('x'), 1 in ('1'), '1' in (1, 2), typeof(1) from (select 1) t
select date'2026-01-01' = '2026-01-01', date'2026-01-01' > '2025-12-31', timestamp'2026-01-01 00:00:00' = '2026-01-01'
select true = 1, true = 0, true = 2, typeof(true = 1)
select true = 'true', 'true' = true
select typeof(nvl('1', 1)), nvl('1', 1), typeof(nvl(1, '1')), typeof(coalesce('1', 2)), typeof(coalesce(1, 2L, 1.5))
select typeof(if(true, '1', 2)), typeof(case when true then '1' else 2 end), typeof(nvl2(null, '1', 2)), typeof(nullif('1', 1))
select typeof(array(1, '1')), typeof(array(1, 2L, 1.5)), typeof(array(1, 1.5D)), typeof(map(1, 'a', 2L, 'b')), typeof(array(date'2026-01-01', '2026-01-02'))
select typeof(greatest(1, '2')), greatest(1, '2'), typeof(least(1, 2.5)), typeof(greatest(date'2026-01-01', '2026-01-02'))
select typeof(concat(1, 2)), concat(1, 2), typeof(concat('a', 1, true)), concat('a', 1, true), concat('a', date'2026-01-01')
select typeof(date_add('2026-01-01', 1)), typeof(date_add('2026-01-01', '1')), date_add('2026-01-01', '1')
select typeof(1 + 1.5), typeof(cast(1 as tinyint) + cast(1 as smallint)), typeof(1L + 1.5D), typeof(1.5 * 2.25), typeof(cast(1 as decimal(38,0)) + 1.5)
select typeof(case when true then 1 else 1.5 end), typeof(case when true then 1L else 1.5 end), typeof(case when true then 1 else null end)
select typeof(1 / 2), 1 / 2, typeof(1 div 2), typeof(5 % 2), typeof('5' % 2), typeof(1.5 / 2)
select typeof(-'1'), typeof(abs('-1'))
select 'a' + 1
select 1 = 'abc'
select nvl('a', 1)
select array(1, 'a')
select true = 1.5
select date'2026-01-01' + '1'
