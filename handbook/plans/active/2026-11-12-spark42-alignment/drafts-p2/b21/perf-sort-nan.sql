select ss_ticket_number, ss_item_sk from store_sales order by cast(ss_net_profit as double) desc, ss_ticket_number, ss_item_sk limit 100;
select max(rk), count(*) from (select rank() over (partition by ss_store_sk order by cast(ss_net_profit as double)) rk from store_sales where ss_sold_date_sk < 2451000) t;
