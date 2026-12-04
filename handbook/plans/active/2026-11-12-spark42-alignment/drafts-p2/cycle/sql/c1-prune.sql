create database if not exists c1_probe;
use c1_probe;
drop table if exists tdt;
create table tdt (dt varchar(8) not null, v int) duplicate key(dt)
  partition by list(dt) (partition p1 values in ('20231114'), partition p2 values in ('20231115'), partition p3 values in ('20231116'))
  distributed by hash(dt) buckets 1 properties('replication_num'='1');
insert into tdt values ('20231114', 1), ('20231115', 2), ('20231116', 3);
set time_zone='Asia/Shanghai';
set sql_dialect='spark';
explain select * from tdt where dt = from_unixtime(1700000000, 'yyyyMMdd');
drop database c1_probe force;
