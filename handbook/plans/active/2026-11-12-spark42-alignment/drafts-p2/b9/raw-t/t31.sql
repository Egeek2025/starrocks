create temp view t9 as select cast(1.25 as decimal(7,2)) v, 7 i;
select round(i/v, null), typeof(round(i/v, null)), bround(v, null), typeof(bround(v, null)), typeof(round(v, null)), typeof(bround(i, null)) from t9;
