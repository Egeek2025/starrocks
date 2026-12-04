select 'tpcds-store_sales', count(*) from tpcds_sf100.store_sales;
select 'dbs', count(*) from information_schema.schemata where schema_name not like 'upg\_%';
