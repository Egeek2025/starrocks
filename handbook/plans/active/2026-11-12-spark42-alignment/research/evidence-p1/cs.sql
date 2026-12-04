select collect_set(x) from values (-cast(0.0 as double)), (cast(0.0 as double)) as t(x)
select collect_set(x), cast(collect_set(x)[0] as string) from values (-cast(0.0 as double)) as t(x)
select collect_set(x) from values (-cast(0.0 as float)), (cast(0.0 as float)) as t(x)
