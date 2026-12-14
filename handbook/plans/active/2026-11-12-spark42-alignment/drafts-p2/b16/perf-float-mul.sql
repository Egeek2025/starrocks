select sum(cast(ss_sales_price as double) * cast(ss_quantity as double) * cast(ss_list_price as double) * cast(ss_wholesale_cost as double)),
       sum(cast(ss_list_price as double) * 1.01D * cast(ss_quantity as double) * cast(ss_ext_discount_amt as double) * 0.99D),
       sum(-cast(ss_net_profit as double) * cast(ss_ext_tax as double) * cast(ss_coupon_amt as double)),
       sum(cast(ss_ext_sales_price as double) * cast(ss_ext_list_price as double) * cast(ss_ext_wholesale_cost as double) * cast(ss_net_paid as double))
from store_sales;
