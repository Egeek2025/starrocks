# ansi-probe/an.sql, one probe per statement (ansi_an_01 .. ansi_an_74).
# The statements are copied verbatim; only #1 gets an ORDER BY because its two rows have no order.
# ansi_an_01: an ORDER BY is added to the original statement, the two grouping-set rows have no natural order
ansi_an_01 ||| select a, count(*), grouping_id() from (select 1 a, 2 b) t group by a grouping sets ((a),()) order by (a is null), a
ansi_an_02 ||| select nvl('a', 1), typeof(nvl('a', 1))
ansi_an_03 ||| select typeof(nvl('1', 1)), nvl('1', 1)
ansi_an_04 ||| select typeof(coalesce('1', 2)), coalesce('x', 2)
ansi_an_05 ||| select typeof(if(true, '1', 2)), if(true, 'x', 2)
ansi_an_06 ||| select typeof(case when true then 'x' else 1 end), case when true then 'x' else 1 end
ansi_an_07 ||| select typeof(case when false then cast('x' as int) else 1 end), case when false then cast('x' as int) else 1 end
ansi_an_08 ||| select typeof(array(1, 'a'))
ansi_an_09 ||| select typeof(map(1, 'a', 'b', 2))
ansi_an_10 ||| select 1 = '1', 1 = '1.5', '1' > 0.5
ansi_an_11 ||| select 'abc' = 1
ansi_an_12 ||| select typeof('1' + 1), '1' + 1
ansi_an_13 ||| select typeof('1.5' + 1), '1.5' + 1
ansi_an_14 ||| select 'a' + 1
ansi_an_15 ||| select typeof(1 || 'a'), concat(1, 'a')
ansi_an_16 ||| select typeof(date'2026-01-01' = '2026-01-01'), date'2026-01-01' = '2026-01-01'
ansi_an_17 ||| select date'2026-01-01' = 'abc'
ansi_an_18 ||| select typeof(timestamp'2026-01-01 00:00:00' > '2026-01-01'), timestamp'2026-01-01 00:00:00' > '2026-01-01'
ansi_an_19 ||| select 1 in ('1', 'a')
ansi_an_20 ||| select typeof(1 in ('1', 2))
ansi_an_21 ||| select 1 in ('x')
ansi_an_22 ||| select typeof(greatest(1, '2')), greatest(1, '2')
ansi_an_23 ||| select typeof(least('a', 1))
ansi_an_24 ||| select typeof(substr(12345, 2, 2)), substr(12345, 2, 2)
ansi_an_25 ||| select typeof(length(123)), length(123)
ansi_an_26 ||| select typeof(upper(1.5)), upper(1.5)
ansi_an_27 ||| select typeof(date_add('2026-01-01', 1)), date_add('2026-01-01', 1)
ansi_an_28 ||| select date_add('2026-01-01', '1')
ansi_an_29 ||| select date_add('2026-01-01', '1.5')
ansi_an_30 ||| select typeof(sum('1')), sum('1')
ansi_an_31 ||| select typeof(avg('1.5')), avg('1.5')
ansi_an_32 ||| select sum('x')
ansi_an_33 ||| select typeof(abs('1')), abs('-1')
ansi_an_34 ||| select typeof(round('1.25', 1)), round('1.25', 1)
ansi_an_35 ||| select cast('1.5' as int), cast(' 1 ' as int)
ansi_an_36 ||| select cast('abc' as int)
ansi_an_37 ||| select cast('2026-13-01' as date)
ansi_an_38 ||| select cast('abc' as boolean)
ansi_an_39 ||| select cast(1.5e10 as int)
ansi_an_40 ||| select cast(128 as tinyint)
ansi_an_41 ||| select cast(12345678901.9 as decimal(5,1))
ansi_an_42 ||| select 2147483647 + 1
ansi_an_43 ||| select 9223372036854775807 * 2
ansi_an_44 ||| select -(-2147483648)
ansi_an_45 ||| select abs(-2147483648)
ansi_an_46 ||| select 5 div 0, 5 % 0, pmod(5, 0)
ansi_an_47 ||| select 1 / 0
ansi_an_48 ||| select 1.0 / 0
ansi_an_49 ||| select element_at(array(1,2), 5)
ansi_an_50 ||| select array(1,2)[5]
ansi_an_51 ||| select element_at(map(1,'a'), 2)
ansi_an_52 ||| select map(1,'a')[2]
ansi_an_53 ||| select element_at(array(1,2), 0)
ansi_an_54 ||| select size(null)
ansi_an_55 ||| select sum(x) from values (9223372036854775807L), (1L) as t(x)
ansi_an_56 ||| select avg(x) from values (9223372036854775807L), (9223372036854775807L) as t(x)
ansi_an_57 ||| select to_date('2026-13-01', 'yyyy-MM-dd')
ansi_an_58 ||| select to_timestamp('abc', 'yyyy-MM-dd')
ansi_an_59 ||| select unix_timestamp('abc', 'yyyy-MM-dd')
ansi_an_60 ||| select make_date(2026, 13, 1)
ansi_an_61 ||| select make_timestamp(2026, 1, 1, 25, 0, 0)
ansi_an_62 ||| select conv('zz', 10, 2)
ansi_an_63 ||| select elt(5, 'a', 'b')
ansi_an_64 ||| select parse_url('http://a b', 'HOST')
ansi_an_65 ||| select sequence(1, 5, 0)
ansi_an_66 ||| select round(2147483647, -1)
ansi_an_67 ||| select try_cast('abc' as int), try_add(2147483647, 1), try_divide(1, 0), try_element_at(array(1), 5)
ansi_an_68 ||| select try_to_number('abc', '999')
ansi_an_69 ||| select typeof(10 / 3), typeof(10 div 3)
ansi_an_70 ||| select char(65), chr(65)
ansi_an_71 ||| select split_part('a,b', ',', 0)
ansi_an_72 ||| select from_json('{bad', 'a int')
ansi_an_73 ||| select regexp_extract('abc', 'a', 5)
ansi_an_74 ||| select 'abc' like 1
