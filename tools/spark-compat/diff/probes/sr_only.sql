# SR-ONLY: these probes are executed on StarRocks and reported as INFO, not
# compared.  date_delta is the short alias of the external-contract
# gl_date_delta UDF and Apache Spark 3.5.2 has no function of that name; the
# Oracle form of decode has no Spark counterpart either (Spark's decode takes
# (binary, charset) and the dialect rejects that form explicitly).
# The "SR_ONLY" marker below is read by run.py.
# SR_ONLY
sr_date_delta_day ||| SELECT date_delta(cast('2024-01-31' as timestamp), 'day=+1') v
sr_date_delta_ymd ||| SELECT date_delta(cast('2024-01-31' as timestamp), 'y=+1,m=1,d=1') v
sr_date_delta_null ||| SELECT date_delta(cast(NULL as timestamp), 'day=+1') v
sr_decode_oracle ||| SELECT id, decode(g, 0, 'zero', 1, 'one', 'other') v FROM diff_t WHERE id<=10 ORDER BY id
sr_decode_oracle_null ||| SELECT decode(NULL, NULL, 'null-match', 'other') v
