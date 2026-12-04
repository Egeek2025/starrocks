create temp view t9 as select k, cast(v as decimal(7,2)) v, cast(i as int) i, cast(b as tinyint) b, cast(l as bigint) l, cast(d as double) d, cast(f as float) f from values (1, 1.25, 25, 25, 35, 0.285, 0.285), (2, -2.75, -35, -15, -25, 2.675, 1.15), (3, 0.05, 0, 0, 123456789, -0.125, -2.5), (4, null, null, null, null, null, null) as t(k, v, i, b, l, d, f);
select bround(cast(127 as tinyint), -1);
