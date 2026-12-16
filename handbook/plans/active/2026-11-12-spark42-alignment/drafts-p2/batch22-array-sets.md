# 第 22 批施工说明：数组集合函数遇 NaN 与 -0.0 的处理

需求负责人 2026-12-16 写。人原话:"另开一批"(第 21 批拷问时)、"开始第 22 批"。

## 1 范围

Spark 方言下浮点数组的集合类函数遇 NaN、-0.0 的行为与 Spark 对齐，Spark 3.5 与 4.2 结果不同处分别对齐(`audit-b21-survey.md`
已记:array_distinct、array_union、array_except 两版本不同)。候选函数(以调查结果为准，可增减):
array_distinct、array_union、array_intersect、array_except、array_contains、array_position、array_remove、arrays_overlap、
array_join 无关可略;map 键(map_from_arrays、map_contains_key、element_at(map, k))里 NaN/-0.0 作键的相等;`IN` 列表已在
第 18、21 批处理，不重复。

原生(默认方言)不动:按第 21 批"稳定优先"的取舍，原生数组函数的哈希与相等不改，只在 Spark 方言改走新函数或规范化。

## 2 第 1 步：调查(只读)

- 本机 Spark 3.5.2 与 4.2.0 逐个函数实测 NaN、-0.0、0.0、NULL、重复元素、顺序(保留首次出现还是最后一次),两版本的差异
  及其源码原因(Spark 的 SQLOpenHashSet、`ArrayUtils`、`NormalizeFloatingNumbers` 等在两版本的差别)。
- SR 现状：原生与 Spark 方言下各函数实测(集群只读),对应 BE 实现(`array_functions.tpp` 等)的相等与哈希方式。
- 现状矩阵(函数 × 输入 × Spark 3.5 × Spark 4.2 × SR 现状)与修法建议(Spark 方言改走新 BE 函数，或在 FE 先对元素规范化再调原生
  函数;各自的代价)。若有需要人定的事(例如某版本 Spark 行为明显是缺陷是否跟随),列出并给推荐。
- 产出 `audit-b22.md`。

## 3 约束

不编译、不提交、不碰 hpdev;集群只读;不改工作树里已有文件，只新建 `audit-b22.md`。报告与回报一律用中文。

## 4 人定(2026-12-16)

调查见 `audit-b22.md`。修法采用审计的方案 B:新增 BE 函数 `spark_array_*`(只处理 FLOAT/DOUBLE 元素，版本作常量参数),
复用第 21 批的规范化工具;FE 在 Spark 方言下改写，原生不动。人对四项待定都选了推荐:
- 3.5 的 -0.0≠0.0:**按版本跟**(3.5 -0≠0、输出原值;4.2 -0=0、输出规范化值);contains/position/remove 两版都 -0=0、NaN=NaN。
- array_except、arrays_overlap:**只放开浮点元素**;其他元素类型另列。
- 嵌套元素(数组套数组、struct):**不做**,记已知差异。
- 原生 FE 常量折叠 array_contains/position/remove 按位比较:**记为已知问题**,本批不改。
- 附带:第 16 批 `size(map(...))` 在 3.5 下 NaN 重复键报 DUPLICATED_MAP_KEY 的结论待复核(audit-b22 没把握最后一条),本批顺带
  在本机 Spark 上核实并写进 audit,不改代码，若与第 16 批结论不符再报需求负责人。

## 5 第 2 步：实现

代码、gtest、FE 单测、test/sql `test_spark_b22_array_sets`(T 里按 3.5/4.2 分别写期望)、撤改脚本
`plan-audit/toggle-fixes-v.py`(V1…)、cycle.sh 支持、harness 探针 `b22_array_sets.sql`、docs/en、`audit-b22.md` 第 10 节
实施者清单(构建名 b22fix,停在拆分提交前)。函数 id 从 400199 起，先核对未被占用。汇报与文件一律用中文。
