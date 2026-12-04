create temp view t9b as select cast(1.25 as decimal(7,2)) v;
select ceil(v, 1), floor(v, -1), bround(v, 1), bround(v) from t9b;
