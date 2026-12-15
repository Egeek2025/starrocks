select count(*), sum(s.ss_quantity)
from store_sales s
join (select distinct cast(i_current_price as double) p from item) i on cast(s.ss_sales_price as double) = i.p;
