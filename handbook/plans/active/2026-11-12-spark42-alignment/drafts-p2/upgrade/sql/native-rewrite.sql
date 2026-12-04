use upg_n;
explain select k, sum(v) from t_dup group by k;
