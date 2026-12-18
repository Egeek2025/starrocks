# Batch 29: the date patterns of Spark's default time parser policies (batch29-datetime-patterns.md, audit-b29.md).
# Literal inputs only. Spark side measured on local Spark 3.5.2 / 4.2.0 with timeParserPolicy and
# storeAssignmentPolicy=ANSI set explicitly (audit-b29.md section 2). The harness runs StarRocks with the policy of
# each Spark run (run.py, batch 29), so these probes must pass under LEGACY and CORRECTED.
# CORRECTED expected (harness zone Asia/Shanghai): b29_k5 2024-01-05 10:11:12.1; b29_k3 2019-10-06 18:11:12.123; b29_opt
# 2019-10-06 10:11:12; b29_k4 2019-10-06 10:11:12.12; b29_trailing NULL (3.5 EXCEPTION:
# INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER); b29_width NULL (EXCEPTION as above); b29_yy
# 2099-01-05; b29_adjacent 2024-01-05 10:00:00; b29_fraction_fmt 2024-01-05 10:11:12.123456|1|12|123; b29_quarter
# 2|02|Q2|2nd quarter; b29_week DATETIME_PATTERN_RECOGNITION; b29_parse_e DATETIME_PATTERN_RECOGNITION; b29_zone
# +0800|GMT+08:00|+08:00|+08|GMT+8|Asia/Shanghai; b29_optional_fmt 2024-02; b29_doy NULL; b29_ampm NULL;
# b29_unix_fraction 1704420672; b29_fromunix 2023-11-15 06:13:20.000 4; b29_unix_default NULL (LEGACY 1704420672);
# b29_hour_conflict NULL (ANSI: CANNOT_PARSE_TIMESTAMP) and b29_hour_agree 2024-01-05 22:00:00 under every policy
# (audit-b29.md section 11).
b29_k5 ||| select to_timestamp('2024-01-05 10:11:12.1', 'yyyy-MM-dd HH:mm:ss.SSSSSS') v
b29_k3 ||| select to_timestamp('2019-10-06 10:11:12.123UTC', 'yyyy-MM-dd HH:mm:ss.SSSSSS[zzz]') v
b29_opt ||| select to_timestamp('2019-10-06 10:11:12', 'yyyy-MM-dd HH:mm:ss[.SSSSSS]') v
b29_k4 ||| select to_timestamp("2019-10-06 10:11:12'12", "yyyy-MM-dd HH:mm:ss''SSSS") v
b29_trailing ||| select to_timestamp('2024-01-05 xx', 'yyyy-MM-dd') v
b29_width ||| select to_date('2024-1-5', 'yyyy-MM-dd') v
b29_yy ||| select to_timestamp('99-01-05', 'yy-MM-dd') v
b29_adjacent ||| select to_timestamp('2024010510', 'yyyyMMddHH') v
b29_unix_fraction ||| select unix_timestamp('2024-01-05 10:11:12.5', 'yyyy-MM-dd HH:mm:ss.S') v
b29_fraction_fmt ||| select date_format(timestamp'2024-01-05 10:11:12.123456', 'yyyy-MM-dd HH:mm:ss.SSSSSS|S|SS|SSS') v
b29_quarter ||| select date_format(timestamp'2024-05-29 23:04:05', 'Q|QQ|QQQ|QQQQ') v
b29_week ||| select date_format(timestamp'2024-02-29 23:04:05', 'w') v
b29_parse_e ||| select to_timestamp('2024-01-05 Fri', 'yyyy-MM-dd E') v
b29_zone ||| select date_format(timestamp'2024-02-29 23:04:05', 'Z|ZZZZ|ZZZZZ|x|O|VV') v
b29_optional_fmt ||| select date_format(timestamp'2024-02-29 23:04:05', '[yyyy][-MM]') v
b29_doy ||| select to_date('2024-02-29 200', 'yyyy-MM-dd DDD') v
b29_ampm ||| select to_timestamp('2024-01-05 10 PM', 'yyyy-MM-dd HH a') v
b29_hour_conflict ||| select to_timestamp('2024-01-05 10 11', 'yyyy-MM-dd HH hh') v
b29_hour_agree ||| select to_timestamp('2024-01-05 22 10', 'yyyy-MM-dd HH hh') v
b29_fromunix ||| select from_unixtime(1700000000, 'yyyy-MM-dd HH:mm:ss.SSS Q') v
b29_unix_default ||| select unix_timestamp('2024-01-05 10:11:12 xx') v
