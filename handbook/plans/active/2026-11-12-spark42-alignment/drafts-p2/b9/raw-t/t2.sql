create temp view f as select * from values (1,'5'),(2,'x') as t(k,s); create temp view d as select * from values (1) as t(k);
select d.k, max(cast(f.s as int)) from f join d on f.k = d.k where d.k > 0 group by d.k;
