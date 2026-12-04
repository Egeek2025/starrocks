# 执行计划变体差分(方案 A,v2,run5)

每个变体在会话里多设一组变量，结果和基线(基线版本第一个计时轮)按 tcommon 规则比对;基线各轮自己不一致的语句记 unstable,不判。

| 变体 | 会话变量 |
|---|---|
| nodict | `set cbo_enable_low_cardinality_optimize=false;` |
| nojoinreorder | `set disable_join_reorder=true;` |
| norf | `set enable_global_runtime_filter=false;` |
| nofefold | `set enable_constant_execute_in_fe=false;` |
| noaggpush | `set cbo_push_down_aggregate_mode=-1;` |

| 模式 | 变体 | same | tol | both-error | unstable | 未跑 | **DIFF** |
|---|---|---|---|---|---|---|---|
| native | nodict | 101 | 2 | 0 | 0 | 0 | **0** |
| native | nojoinreorder | 101 | 2 | 0 | 0 | 0 | **0** |
| native | norf | 101 | 2 | 0 | 0 | 0 | **0** |
| native | nofefold | 101 | 2 | 0 | 0 | 0 | **0** |
| native | noaggpush | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | nodict | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | nojoinreorder | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | norf | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | nofefold | 101 | 2 | 0 | 0 | 0 | **0** |
| legacy | noaggpush | 101 | 2 | 0 | 0 | 0 | **0** |
| ansi | nodict | 100 | 2 | 1 | 0 | 0 | **0** |
| ansi | nojoinreorder | 100 | 2 | 1 | 0 | 0 | **0** |
| ansi | norf | 100 | 2 | 1 | 0 | 0 | **0** |
| ansi | nofefold | 100 | 2 | 1 | 0 | 0 | **0** |
| ansi | noaggpush | 100 | 2 | 1 | 0 | 0 | **0** |

**门禁:DIFF = 0** (通过)

