create temp view t9 as select cast(1.25 as decimal(7,2)) v, 7 i;
select round(v, '1'), typeof(round(v, '1')) from t9;
