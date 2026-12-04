# 外表可报错谓词边界：第一次实测(2026-11-20,诊断者执行，需求负责人整理)

结论:**StarRocks 外表一格都没测成**。原因是 hpdev 上的 BE 是用 `--without-java-ext` 编译的:
- `libjvm.so` 只是一个 6KB 的占位文件,`jni-packages` 目录是空的;
- `file://` 路径无论读还是写都报 `couldn't get JNIEnv`,`FILES()` 和 Iceberg hadoop catalog 两种方式都一样;
- hpdev 上没有 S3 或 HDFS 服务。

## 已实测

数据文件在 `extb_data/` 下，都由真 Spark 4.2 生成:
- `t`:单文件、单行组。k=2 的 200 行里有 29 个 `'abc'`;
- `tg`:按 k 拆成两个行组;
- `tp`:分成 7 页，带 column index。

用例都在 `cases_main.txt`(A 组)和 `cases.txt`(B 组)里，用 `run_spark.sh <4.2|3.5> <true|false>` 跑。

### 真 Spark 的结果
- 4.2 ANSI 与 3.5 ANSI 逐格相同。
- Spark 自己也有"下推后不报错"的情况：报错项写在前面，`k = 1` 被下推给 parquet reader,含 `'abc'` 的行组或页被裁掉，于是不报错。
  - A16 是行组级裁剪,B1、B4 是页级裁剪;
  - 同样的写法放在不能裁剪的 `t` 上，就会报错(A15)。
  - 所以 Spark 在这里的结果取决于文件布局，不是单纯由语义决定。

### StarRocks 内表对照(Spark 方言)
- LEGACY 下 17 格全部与 Spark 3.5 非 ANSI 一致。
- ANSI 下只有 A6、A15 不一致，方向都是 SR 少报错。这两格就是已知边界 2:存储层先用掉守卫，尾部的合取项因此不报错。

## 只读代码得出的预测(没有实测)

- **Parquet 字典过滤**:代码在 `column_reader.cpp:49`。行组打开时，会对整份字典求一遍值，没有短路(`expr.cpp:777` 会忽略 filter)。
- **报错项是第一个合取项时**,第 5a 批的重组不会生效，它会原样进入字典过滤。
- 由此预测 B1 不一致，方向是 SR 多报错:
  - 条件写法是 `cast(s as int) > 1 and k = 1`;
  - Spark 的页级裁剪读不到 `'abc'`,所以不报错;
  - SR 会对整份字典求值，因此报错。
- 守卫写在前面的那些用例，预计都与 Spark 一致。

## 补测需要的环境(待人决定)

需要一个能读外部 parquet 的 BE。可选做法:
- 在 hpdev 上临时换一个带 java-ext 的 BE;
- 或者在 hpdev 上起一个 S3 兼容服务。

## 临时环境改动(2026-11-20 21:59,需求负责人，人选"临时换 java-ext BE")

- **起因**:集群上的二进制 `starrocks_be`(h2fix,`7bb19aa1cd9d8482`)编译时本来就带了 java-ext,缺的只是 BE 目录 `output/be/lib` 里的 Java 库:`hadoop/`、`jni-packages/` 两个目录是空的。所以**不重编 BE,也不换二进制**。
- **做法**:
  1. 用 `docker cp` 把 `output-h2fix/be/lib` 下的 `hadoop/`、`jni-packages/` 复制进空目录;
  2. 再复制 `common-runtime-lib/`、`iceberg-reader-lib/`、`hive-reader-lib/` 三个目录，原来没有;
  3. 执行 `docker restart hpdev-be`。
- **还原**:
  1. 清空 `lib/hadoop/` 和 `lib/jni-packages/`;
  2. 删除 `lib/common-runtime-lib`、`lib/iceberg-reader-lib`、`lib/hive-reader-lib`;
  3. 再执行 `docker restart hpdev-be`;
  4. 用 `cycle.sh status` 核对 sha 还是 `b1c813f70af10a91 / 7bb19aa1cd9d8482`。

## 第二次实测：外表(Iceberg hadoop catalog,2026-11-20 22:10 前后)

- **环境已还原**:Java 库目录已清空或删除,14:10 重启过 BE;`cycle.sh status` 显示 `cluster fe-core b1c813f70af10a91 be 7bb19aa1cd9d8482`,BE 在线。测试用的 catalog 和文件也都删掉了。
- **建法**:用 Iceberg 的 `add_files` 登记 `extb_data` 里那几份真 Spark 生成的 parquet,元数据放在 `extb_ice/`。SR 读外表走的是 HdfsScanner + parquet GroupReader,字典过滤生效。脚本是 `sr_run2.sh`,用例在 `cases_all.txt`。
- **`FILES()` 不能用来测这条边界**,原因有两个:
  - Spark 方言下，带 FILES 的整条语句都退回原生解析，所以连 A1 都不报错，结果是 371;
  - 它的扫描节点也没有字典过滤。
  - 这是已知边界"表函数退回原生解析"的同类情况，但 docs 里只写了 generate_series。

### 结果:21 条用例,18 条一致,3 条 SR 多报错，没有 SR 少报错

LEGACY 下 21 条全部一致。

| 用例 | 条件 | Spark 4.2 ANSI | SR 外表 4.2 ANSI | 根因 |
|---|---|---|---|---|
| A3 | `k = 1 and cast(s as int) > 1`(t) | 200 | 报错 | **BE 缺陷，已确认**:`selective_eval.h` 的 `evaluate_on_rows` 用 `is_slot_exist` 判断列是否在块里，没把懒读列算进去，于是退回整块求值，惰性重试失效。只在 s 列没有其他单列合取项时触发;内表不触发 |
| B1 | `cast(s as int) > 1 and k = 1`(tp,7 页) | 200 | 报错 | 字典过滤对整份字典求值，再加上 SR 没有页级裁剪(最可能的原因)。Spark 不报错，是因为页级裁剪让它根本没读到 `'abc'`,这个结果取决于文件布局 |
| B4 | `cast(s as int) > 1 and k <= 1`(tp) | 200 | 报错 | 同 B1 |

- A6、A15 在内表上是 SR 少报错(已知边界 2);在外表上与 Spark 一致，都报错。
