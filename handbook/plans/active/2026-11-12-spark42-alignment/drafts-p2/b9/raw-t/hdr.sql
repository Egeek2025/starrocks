create temp view t9b as select cast(1.25 as decimal(7,2)) v, cast(2.5 as double) d, 25 i;
select ceil(v, 1), floor(v, -1), ceiling(v, 1), bround(v, 1), bround(v), bround(i, -1), round(d, 1), round(d), ceil(i, 0) from t9b;
