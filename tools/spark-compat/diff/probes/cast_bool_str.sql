# N-I7: Spark renders BOOLEAN as true/false in CAST, concat, || and concat_ws.
cast_bool_str ||| SELECT cast(true as string) a, cast(false as string) b, cast(cast(NULL as boolean) as string) c, concat('a', true) d, concat_ws(',', true, false) e, concat_ws(',', 1, 2.5, true) f, true || 'x' g
cast_bool_str_col ||| SELECT id, cast(g > 5 as string) a, concat('k', g > 5) b FROM diff_t WHERE id<=28 ORDER BY id
