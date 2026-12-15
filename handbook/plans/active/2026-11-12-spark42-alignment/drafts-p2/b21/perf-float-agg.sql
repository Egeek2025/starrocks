select count(*), sum(c) from (select cast(ss_sales_price as double) k, count(*) c from store_sales group by cast(ss_sales_price as double)) t;
select count(*), sum(c) from (select cast(ss_net_profit as double) k, ss_store_sk, count(*) c from store_sales group by cast(ss_net_profit as double), ss_store_sk) t;
select count(distinct cast(ss_net_profit as double)), count(*) from store_sales;
