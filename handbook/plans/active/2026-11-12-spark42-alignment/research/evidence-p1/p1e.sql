select 1 where 2 ! in (1)
select 1 where 1 is ! null
with t as (select 1 a), T as (select 2 a) select * from t
select 5 << 1
select 1::string
select 1 |> select 2
select * except (a) from (select 1 a, 2 b)
select session_user()
