select typeof(cast(null as int)), typeof(array(null)), typeof(1 + null), typeof(nvl(null, null)), typeof(typeof(1))
select typeof(t.a), typeof(t.b) from (select 1 a, 'x' b) t
select typeof(rand())
