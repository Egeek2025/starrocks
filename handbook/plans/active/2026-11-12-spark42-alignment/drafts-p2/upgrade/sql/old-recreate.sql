use upg_o;
set sql_dialect = 'spark';
set spark_version = '4.2';
set spark_ansi_enabled = false;
drop view vo1;
create view vo1 as select k, v / w as q, v % 3 as r, round(v, 1) as rd, -v as ng, cast(i as tinyint) as c, ceil(i) as ci from t;
