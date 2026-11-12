# V10: the meaning of a doubled quote inside a string literal (SPARK-52545) and the seam rule of adjacent
# literals. Every statement of research/evidence-p1/v10.sql is here; the expected values were measured on
# Spark 3.5.2 and Spark 4.2.0. Raw literals (R'...') and mixed quote kinds never get a seam quote.
v10_01 ||| select 'a''b' v, length('a''b') l
v10_02 ||| select "a""b" v, length("a""b") l
v10_03 ||| select 'a''b''c' v, length('a''b''c') l
v10_04 ||| select '''' v, length('''') l
v10_05 ||| select '''a' v, length('''a') l
v10_06 ||| select 'a''' v, length('a''') l
v10_07 ||| select '''''' v, length('''''') l
v10_08 ||| select 'a\'\'b' v, length('a\'\'b') l
v10_09 ||| select 'a\\''b' v, length('a\\''b') l
v10_10 ||| select "a\"\"b" v, length("a\"\"b") l
v10_11 ||| select 'a\'''b' v, length('a\'''b') l
v10_12 ||| select 'a' 'b' v, length('a' 'b') l
v10_13 ||| select 'a''b' 'c' v, length('a''b' 'c') l
v10_14 ||| select 'a' '' v, length('a' '') l
v10_15 ||| select 'a'/*c*/'b' v, length('a'/*c*/'b') l
v10_16 ||| select 'a'"b" v, length('a'"b") l
v10_17 ||| select "a"'b' v, length("a"'b') l
v10_18 ||| select 'a''"b' v, length('a''"b') l
v10_19 ||| select "a""'b" v, length("a""'b") l
v10_20 ||| select r'a''b' v, length(r'a''b') l
v10_21 ||| select 'a'r'b' v, length('a'r'b') l
v10_22 ||| select r'a'r'b' v, length(r'a'r'b') l
v10_23 ||| select "a"r"b" v, length("a"r"b") l
v10_24 ||| select r"a""b" v, length(r"a""b") l
v10_25 ||| select R'a\\'b' v, length(R'a\\'b') l
# the predicates return a boolean on Spark and an integer on StarRocks, so compare the chosen string instead
v10_26 ||| select case when 'it''s' like 'it''s' then 'ok' else 'bad' end a, case when 'it''s' rlike 'it''s' then 'ok' else 'bad' end b
v10_27 ||| select concat('it''s', "x""y") v
v10_28 ||| select cast('it''s' as string) v
v10_29 ||| select c from values ('it''s') t(c)
v10_30 ||| select date_format(timestamp'2024-02-29 13:45:56', 'yyyy''T''HH') v
v10_31 ||| select date'2026-01-02' v, length(cast(date'2026-01-02' as string)) l
# forms beyond the review table that the seam rule also decides (measured on Spark 3.5.2 and 4.2.0)
v10_32 ||| select r'a''b''c' v, length(r'a''b''c') l
v10_33 ||| select 'a'r'b''c' v, length('a'r'b''c') l
v10_34 ||| select "a"r"b""c" v, length("a"r"b""c") l
v10_35 ||| select 'a''''b' v, length('a''''b') l
v10_36 ||| select 'a'/*x*/''/*y*/'b' v, length('a'/*x*/''/*y*/'b') l
v10_37 ||| select "a"'b'"c" v, length("a"'b'"c") l
