use upg_o;
set sql_dialect = 'spark';
set spark_version = '4.2';
set spark_ansi_enabled = false;
select 'vo1-type', typeof(q), typeof(r), typeof(rd), typeof(ng), typeof(c), typeof(ci) from vo1 limit 1;
select 'vo1', k, q, r, rd, ng, c, ci from vo1 order by k;
