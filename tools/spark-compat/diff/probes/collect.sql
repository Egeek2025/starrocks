# collect_list / collect_set: sort in SQL so ordering is deterministic; the
# comparator also treats the collect group as a multiset.  NULL rows are
# dropped by both engines and an empty or all-NULL group returns [].
collect_list_str ||| SELECT coalesce(g,-1) k, array_sort(collect_list(s)) v, size(collect_list(s)) n FROM diff_t WHERE id<=28 GROUP BY g ORDER BY coalesce(g,-1)
collect_set_str ||| SELECT coalesce(g,-1) k, array_sort(collect_set(s)) v, size(collect_set(s)) n FROM diff_t WHERE id<=28 GROUP BY g ORDER BY coalesce(g,-1)
collect_list_dec ||| SELECT coalesce(g,-1) k, array_sort(collect_list(d)) v FROM diff_t WHERE id<=28 GROUP BY g ORDER BY coalesce(g,-1)
collect_set_dec ||| SELECT coalesce(g,-1) k, array_sort(collect_set(d)) v FROM diff_t WHERE id<=28 GROUP BY g ORDER BY coalesce(g,-1)
collect_list_ts ||| SELECT coalesce(g,-1) k, array_sort(collect_list(dt)) v FROM diff_t WHERE id<=28 GROUP BY g ORDER BY coalesce(g,-1)
collect_all_null ||| SELECT array_sort(collect_list(s)) v, size(collect_list(s)) n FROM diff_t WHERE id=2
collect_empty_group ||| SELECT array_sort(collect_list(s)) v FROM diff_t WHERE 1=0
collect_null_mixed ||| SELECT array_sort(collect_list(s)) v, size(collect_list(s)) n FROM diff_t WHERE g=5
