# 准确性方案 B:TPC-DS SF1 官方答案集比对

答案集:tpcds-kit 2.13 `answer_sets`;查询:同一 kit 的 `dsqgen -QUALIFY Y`(资格认证参数),文本改写见 `queries/REWRITES.tsv`;
数据:同一 kit 的 dsdgen SF1,24 张表行数都等于 TPC 规范值。比对规则见 `bin/ans.py` 头部。

| 模式 | same | same-set | spec-tol | DIFF | ERR | 无答案 |
|---|---|---|---|---|---|---|
| native | 94 | 2 | 3 | **0** | **0** | 0 |
| legacy | 95 | 2 | 2 | **0** | **0** | 0 |
| ansi | 95 | 2 | 2 | **0** | **0** | 0 |

same = 逐行逐值一致(含顺序);same-set = 值一致、顺序不同(排序键相同的行，TPC 允许);spec-tol = 只在规范 7.5.3 的精度容差内相等(比率、AVG 1%,SUM 金额 100,整数必须相等)。

## 不完全一致与报错

| 查询 | 模式 | 类别 | 比的答案文件 | 说明 |
|---|---|---|---|---|
| q18 | ansi | spec-tol | 18_NULLS_FIRST.ans | 1 rows equal only within spec 7.5.3 tolerance, e.g. [None, None, None, None, '49.803721', '101.779821', '277.435551', '51.316508'] |
| q18 | legacy | spec-tol | 18_NULLS_FIRST.ans | 1 rows equal only within spec 7.5.3 tolerance, e.g. [None, None, None, None, '49.803721', '101.779821', '277.435551', '51.316508'] |
| q18 | native | spec-tol | 18_NULLS_FIRST.ans | 1 rows equal only within spec 7.5.3 tolerance, e.g. [None, None, None, None, '49.803721', '101.779821', '277.435551', '51.316508'] |
| q39 | ansi | spec-tol | 39.ans | 39 rows equal only within spec 7.5.3 tolerance, e.g. ['1', '1623', '1', '338.250000', '1.1285483279727', '1', '1623', '2'] |
| q39 | legacy | spec-tol | 39.ans | 39 rows equal only within spec 7.5.3 tolerance, e.g. ['1', '1623', '1', '338.250000', '1.1285483279727', '1', '1623', '2'] |
| q39 | native | spec-tol | 39.ans | 39 rows equal only within spec 7.5.3 tolerance, e.g. ['1', '1623', '1', '338.250000', '1.1285483279727', '1', '1623', '2'] |
| q58 | native | spec-tol | 58.ans | 3 rows equal only within spec 7.5.3 tolerance, e.g. ['AAAAAAAACNGBAAAA', '1900.15', '100.349612', '1950.92', '103.030847', '1829.52', '96.6195413', '1893.53'] |

## 三种模式的结论不同的查询

- q58: native spec-tol, legacy same, ansi same
