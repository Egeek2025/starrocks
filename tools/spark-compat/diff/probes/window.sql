# Window lag/lead and a small window pass-through sample.
window_lag_lead ||| SELECT id, lag(s,1) OVER (ORDER BY id) p, lead(s,1) OVER (ORDER BY id) n FROM diff_t WHERE id<=12 ORDER BY id
window_lag_default ||| SELECT id, lag(s,2,'D') OVER (ORDER BY id) p, lead(d,1) OVER (PARTITION BY g ORDER BY id) n FROM diff_t WHERE id<=20 ORDER BY id
window_ranks ||| SELECT id, row_number() OVER (ORDER BY id) rn, rank() OVER (ORDER BY g) r, dense_rank() OVER (ORDER BY g) dr FROM diff_t WHERE id<=12 ORDER BY id
window_sum ||| SELECT id, sum(g) OVER (ORDER BY id ROWS BETWEEN 1 PRECEDING AND CURRENT ROW) s FROM diff_t WHERE id<=12 ORDER BY id
window_first_value ||| SELECT id, first_value(s) OVER (PARTITION BY g ORDER BY id) f FROM diff_t WHERE id<=20 ORDER BY id
