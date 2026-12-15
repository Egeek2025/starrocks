# 第 19 批施工说明:DOUBLE 等值连接含 NaN 时 runtime filter 丢行(原生缺陷)

需求负责人 2026-12-15 写。人原话:"单独立项修"。这是原生 SR 的结果错误，与 Spark 方言无关，默认方言就能复现。

## 1 现象(需求负责人在 b16fix2 集群上复现，默认方言，库 spark_diff)

```sql
select a.id, b.id from diff_edges a join diff_edges b on a.c_double = b.c_double order by 1, 2;
-- 开着全局 runtime filter(默认):只有 5-5、8-8
set enable_global_runtime_filter = false;
-- 同一条:1-1、2-2、4-4、5-5、7-7、8-8、10-10
set enable_global_runtime_filter = true;
select ... where a.id <> 3 and b.id <> 3 ...;
-- 排除 NaN 行(id 3)后，开着也是上面的 7 行
```

`diff_edges.c_double` 各行:0、-0.0、NaN、+inf、-inf、NULL、DOUBLE 最大值、DOUBLE 最小值、NULL、5e-324。
BIGINT 列(`c_bigint`,含 BIGINT 最大最小值)同样的连接结果正常(第 18 批审计说 BIGINT 也丢行，经核对不成立)。
推测：构建端的 min/max runtime filter 遇到 NaN 后最小、最大值被污染(NaN 的比较全为 false),探测端被错误过滤。

另：原生等值连接里 0.0 与 -0.0 匹配不上(1-2、2-1 缺失),IEEE 754 下两者相等。这是否属于本缺陷的同一根因(哈希按位)由审计判断，
若是同类问题一并修;否则单独记录。

## 2 要求

- 查清根因：哪种 runtime filter(min/max、bloom、IN)、在构建端还是探测端、本地还是全局，单机与分布式各是什么情况;FLOAT 列、
  DECIMAL 以外的浮点类型、以及 NaN 出现在探测端而不是构建端时是否同样出错。
- 修复：以 IEEE 等值语义为准(NaN 不等于任何值，所以 NaN 行本来就不会匹配;但不能因 NaN 把别的行过滤掉)。修在原生代码，
  对默认方言和 Spark 方言都生效;写明对其它运行时过滤(分区裁剪、存储层下推)的影响。
- 测试：BE gtest 覆盖 min/max 计算与过滤;test/sql 新建 `test_runtime_filter_nan`,覆盖默认方言下开关全局 runtime filter
  两种情况结果一致，DOUBLE、FLOAT 列，NaN 在构建端、探测端、两端。
- 若 StarRocks 上游已有对应修复(查 upstream 的 runtime filter 相关提交与 issue),优先 cherry-pick 并在报告里写明来源。

## 3 顺序

第 18 批正在 hpdev 上实施，工作树里有它未提交的改动，cycle.sh 的同步会把工作树里所有改动一起带上。所以:
1. 现在只做调查与设计(只读，可只读查询集群),写 `audit-b19.md` 的根因、修法、测试设计;不改工作树里的任何文件。
2. 第 18 批提交后，需求负责人通知，再写代码、测试、T 文件、toggle(`toggle-fixes-r.py`)、第 10 节实施者清单(构建名 b19fix)。
