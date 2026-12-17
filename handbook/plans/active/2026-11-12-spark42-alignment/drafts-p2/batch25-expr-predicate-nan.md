# 第 25 批施工说明:ColumnExprPredicate 的 zonemap 过滤遇 NaN

需求负责人 2026-12-17 写。人定"按推荐口径"(发布里程碑第 2 条):证实是否会误跳页，证实有问题就修。

## 1 问题(依据 `audit-b20.md` 第 46 行、11 节第 4 条)

第 20 批修了普通谓词的 zonemap(页最大值遇 NaN、浮点 != / NOT IN 不裁剪),但表达式谓词
`ColumnExprPredicate::zone_map_filter`(`be/src/storage/column_expr_predicate.cpp` 约 174 行)用页的 min/max 两个端点构造列、
对表达式求值来判断能否跳页。若某表达式对 NaN 为真、对两个端点都为假，含 NaN 的页可能被错误跳过，原生方言和 Spark 方言都会丢行。
第 20 批之后页的 max 已能正确反映 NaN(请核对 A2 修法后 min/max 里 NaN 的表示),但表达式求值仍只看端点。

## 2 第 1 步：证实(审计代理，只读 + 写测试)

1. 读代码：哪些表达式会走 ColumnExprPredicate 下推(FE 侧条件、BE 侧 zone_map_filter 的前提),浮点列能否走到;第 20 批之后
   zonemap 的 min/max 对含 NaN 页是什么值。
2. 构造能触发的 SQL(原生方言优先，再看 Spark 方言):例如 `where c_double + 0 > 2`、`abs(c_double) > 2`、`c_double * 1 >= 1e308`
   等，数据里放 NaN 与普通值分在同一页/不同页。在集群上用临时库实测现状(行数对比关闭 zonemap 或用不可下推的等价写法);
   临时库用完 `drop database ... force`。
3. 写 BE gtest 证实或排除(放 `be/test/storage/` 现有 zonemap/谓词测试旁),先红。

## 3 第 2 步：修(若证实)

倾向最稳的修法：浮点列的表达式谓词，页的统计含 NaN 时(或无法确定时)不跳页;拿不准的一律不跳。不改非浮点类型的行为。
撤改脚本 `plan-audit/toggle-fixes-x.py`(X1…),cycle.sh 支持,test/sql 新用例 `test_native_b25_expr_predicate_nan`
(原生方言为主，附 Spark 方言一条),docs 若需要则改。产出 `audit-b25.md`(证实过程、实测、改动明细、实施者清单 构建名 b25fix
停在拆分提交前、拆分提交建议)。若证实不存在问题，写明证据，不改代码。

## 4 交接前先实测预期(README「减少返工」)

集群实测现状;依赖新代码的标"未实测";命令加 timeout;不用 run.py。C++ 改动注意 clang-format 风格。

## 5 约束

不编译、不提交、不碰 hpdev;集群只读(临时库除外);不动第 24 批正在改的文件(Spark FE 的 size 相关文件);报告与回报一律用中文。
