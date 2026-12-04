create temp view f as select * from values (1,'5'),(2,'x') as t(k,s); create temp view d as select * from values (1) as t(k);
select d.k, max(if(f.k > 0, cast(f.s as int), f.k)) from f join d on f.k = d.k group by d.k;
