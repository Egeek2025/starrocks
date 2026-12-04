create or replace temporary view t_src as
 select 1 as k, cast(8 + (id % 5) as string) as s, id as o from range(0,200)
 union all
 select 2 as k, case when id % 7 = 0 then 'abc' else cast(8 + (id % 5) as string) end, 1000+id from range(0,200);
insert overwrite directory 'file:///tmp/claude-1026/-home-app-workspaces-onedata-platform/399cdc9b-651c-4f6a-8791-b0725adefe5e/scratchpad/extb_data/tp' using parquet select k,s from t_src order by o;
