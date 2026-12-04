-- t: 单文件单行组,k=1 的行与含 'abc' 的 k=2 的行在同一行组;s 走字典
create or replace temporary view t_src as
 select 1 as k, cast(8 + (id % 5) as string) as s, id as o from range(0,200)
 union all
 select 2 as k, case when id % 7 = 0 then 'abc' else cast(8 + (id % 5) as string) end, 1000+id from range(0,200);
insert overwrite directory 'file:///tmp/claude-1026/-home-app-workspaces-onedata-platform/399cdc9b-651c-4f6a-8791-b0725adefe5e/scratchpad/extb_data/t' using parquet select k,s from t_src order by o;
-- tg: 两个文件(各一个行组): part1 全是 k=1 数字串,part2 全是 k=2 含 'abc'
set spark.sql.files.maxRecordsPerFile=200;
insert overwrite directory 'file:///tmp/claude-1026/-home-app-workspaces-onedata-platform/399cdc9b-651c-4f6a-8791-b0725adefe5e/scratchpad/extb_data/tg' using parquet select k,s from t_src order by o;
