select x from values (0),(5) as t(x) where x <> 0 and 10 div x > 1
select x, x <> 0 and 10 div x > 1 from values (0),(5) as t(x)
select x, x = 0 or 10 div x > 1 from values (0),(5) as t(x)
select x, case when x = 0 then -1 when 10 div x > 1 then 1 else 0 end from values (0),(5) as t(x)
select s, case when s rlike '^[0-9]+$' then cast(s as int) else -1 end from values ('12'),('abc') as t(s)
select s, if(s rlike '^[0-9]+$', cast(s as int), -1) from values ('12'),('abc') as t(s)
select s, coalesce(if(s = 'abc', 1, null), cast(s as int)) from values ('12'),('abc') as t(s)
select s, nvl(if(s = 'abc', 1, null), cast(s as int)) from values ('12'),('abc') as t(s)
