# N-I8: Java 17 Double.toString / Float.toString.
cast_num_str ||| SELECT cast(cast(1.0 as double) as string) a, cast(cast(123456789.0 as double) as string) b, cast(2707772172257312768D as string) c, cast(1.0E23D as string) d, cast(cast(4.35E-5 as double) as string) e, concat('', 1.5D) f
cast_num_str_edge ||| SELECT cast(1.0E7D as string) a, cast(9999999.0D as string) b, cast(0.001D as string) c, cast(9.99E-4D as string) d, cast(-0.0D as string) e, cast(4.9E-324D as string) f, cast(1.7976931348623157E308D as string) g
cast_num_str_float ||| SELECT cast(cast(0.1 as float) as string) a, cast(cast(1.0E10 as float) as string) b, cast(cast(1.5 as float) as string) c, concat('f', cast(3.0 as float)) d
cast_num_str_col ||| SELECT id, cast(f as string) a, concat('id_', f) b FROM diff_t WHERE id<=28 ORDER BY id
