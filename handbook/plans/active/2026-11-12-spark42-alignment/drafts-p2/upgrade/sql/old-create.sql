create database if not exists upg_o;
use upg_o;
create table t (k int, v decimal(7,2), w decimal(5,0), i int) duplicate key(k) distributed by hash(k) buckets 1 properties("replication_num"="1");
insert into t values (1,1.25,3,7),(2,-2.75,7,-8),(3,NULL,1,9);
set sql_dialect = 'spark';
set spark_version = '4.2';
set spark_ansi_enabled = false;
create view vo1 as select k, v / w as q, v % 3 as r, round(v, 1) as rd, -v as ng, cast(i as tinyint) as c, ceil(i) as ci from t;
