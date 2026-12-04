create namespace if not exists extb_ice.db1;
create table extb_ice.db1.t (k int, s string) using iceberg;
create table extb_ice.db1.tg (k int, s string) using iceberg;
create table extb_ice.db1.tp (k int, s string) using iceberg;
call extb_ice.system.add_files(table => 'db1.t', source_table => '`parquet`.`file:///tmp/extb_data/t`');
call extb_ice.system.add_files(table => 'db1.tg', source_table => '`parquet`.`file:///tmp/extb_data/tg`');
call extb_ice.system.add_files(table => 'db1.tp', source_table => '`parquet`.`file:///tmp/extb_data/tp`');
select 't', count(*) from extb_ice.db1.t; select 'tg', count(*) from extb_ice.db1.tg; select 'tp', count(*) from extb_ice.db1.tp;
