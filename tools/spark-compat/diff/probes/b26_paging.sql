# Batch 26: LIMIT / OFFSET paging (batch26-paging-downgrade-vars.md section 1, audit-b26.md section 1).
# Every query orders by a total key (id is unique in diff_t, ids 1..1028), so a page has one right content; the harness
# compares several rows as a multiset, the order inside a page is checked by test/sql test_spark_b26_paging. Measured on
# local spark-sql 3.5.2 and 4.2.0 (the same results, legacy and ANSI) and on the cluster with the current code.
#
# A. Pages of a total order: the first page, a middle one, the last partial page, offset = rows, offset > rows.
b26_page_first ||| select id, g from diff_t order by g nulls first, id limit 5 offset 0
b26_page_mid ||| select id, g from diff_t order by g nulls first, id limit 5 offset 500
b26_page_tail ||| select id, g from diff_t order by g nulls first, id limit 5 offset 1025
b26_page_at_rows ||| select count(*) from (select id from diff_t order by id limit 5 offset 1028) x
b26_page_past_rows ||| select count(*) from (select id from diff_t order by id limit 5 offset 2000) x
b26_limit_zero ||| select count(*), count(id) from (select id from diff_t order by id limit 0 offset 5) x
b26_offset_only ||| select id from diff_t order by id offset 1024
b26_limit_all ||| select id from diff_t order by id limit all offset 1025
b26_desc_nulls ||| select id, f from diff_t order by f desc nulls first, id desc limit 4 offset 0
b26_nulls_last ||| select id, g from diff_t order by g nulls last, id limit 3 offset 1024
#
# B. The pages of the whole order put together: every row once.
b26_pages_cover ||| select count(*), count(distinct id), sum(id) from ((select id from diff_t order by s nulls first, id limit 300 offset 0) union all (select id from diff_t order by s nulls first, id limit 300 offset 300) union all (select id from diff_t order by s nulls first, id limit 300 offset 600) union all (select id from diff_t order by s nulls first, id limit 300 offset 900)) p
#
# C. Paging inside a query: a subquery, a join, UNION ALL, GROUP BY, DISTINCT, a window.
b26_sub_agg ||| select count(*), min(id), max(id) from (select id from diff_t order by id limit 100 offset 950) x
b26_sub_no_order ||| select count(*) from (select id from diff_t offset 1020) x
b26_join_after ||| select a.id, b.g from (select id from diff_t order by id limit 4 offset 10) a join diff_t b on a.id = b.id order by a.id
b26_union_order ||| select id from (select id from diff_t where id <= 10 union all select id from diff_t where id > 1018) u order by id desc limit 5 offset 8
b26_union_pages ||| select id from ((select id from diff_t order by id limit 3 offset 2) union all (select id from diff_t order by id desc limit 2 offset 1)) u order by id
b26_group ||| select g, count(*) from diff_t group by g order by g nulls first limit 3 offset 2
b26_distinct ||| select g from (select distinct g from diff_t) x order by g nulls last limit 4 offset 5
b26_window ||| select id, rn from (select id, row_number() over (order by g nulls first, id) rn from diff_t) x order by rn limit 3 offset 1000
b26_cte ||| select id from (with c as (select id from diff_t order by id limit 5 offset 5) select id from c) x
#
# D. Spark rejects these (PARSE_SYNTAX_ERROR, INVALID_LIMIT_LIKE_EXPRESSION, SUM_OF_LIMIT_AND_OFFSET_EXCEEDS_MAX_INT);
# the last four returned rows before batch 26 (audit-b26.md section 1.4).
b26_err_limit_comma ||| select id from diff_t order by id limit 10, 5
b26_err_offset_limit ||| select id from diff_t order by id offset 5 limit 10
b26_err_neg_offset ||| select id from diff_t order by id limit 5 offset -1
b26_err_neg_limit ||| select id from diff_t order by id limit -1
b26_err_limit_bigint ||| select id from diff_t order by id limit 2147483648
b26_err_offset_bigint ||| select id from diff_t order by id limit 1 offset 2147483648
b26_err_sum_max_int ||| select id from diff_t order by id limit 2147483647 offset 1
