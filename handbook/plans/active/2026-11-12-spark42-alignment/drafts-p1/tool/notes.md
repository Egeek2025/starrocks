# S3 harness 版本维度:参考实现说明(tool.patch)

基线:`dfb652d5ecc`(worktree `.../scratchpad/p1-tool`,detached)。`tool.patch` 是 `git add -N` 后的 `git diff`,已用 `git apply --check` 在干净的 `tools/spark-compat/diff` 副本上验证可应用。全部在 `tools/spark-compat/diff/` 内,12 个文件。未提交,未碰 SR 127.0.0.1:9030(只做了只读的 `show variables` 确认 `spark_version` 变量默认 `3.5`)。

## 1. 改动

| 文件 | 内容 |
|---|---|
| `run.py` | `--spark-version 3.5\|4.2`(默认 3.5)、`--spark-home`、`--java-home`、`--spark-only`;`--only` 支持 glob(`v42_*`,原来的精确组名仍可用;任何一项匹配不到仍报 unknown);`SPARK_PROFILES`(jar 名、默认 home、默认 JDK);classpath/javac/java 按版本取;SR 会话前缀 `preconnect_for(v)` 追加 `SET spark_version='<v>'`(3.5 也显式设,等价于默认值);allowlist 增加 version 维度(见 §3);结果文件按版本命名(§2);Spark 实际生效配置校验(§4) |
| `src/SparkDiff.java` | 不需要 3.5/4.2 API 兼容改动:原文件在 JDK 21 + `spark-sql_2.13-4.2.0` 上直接编译运行(`scala.collection.JavaConverters`、`Seq`/`Map` 转换、`collectAsList` 都还可用)。只加了一行 `SPARKDIFF-CONF {...}` 输出(spark.version、java.version、ansi、timeParserPolicy、session 时区,取自 `spark.conf()` 读回值)和注释。结果 jsonl 的内容格式不变 |
| `allowlist.csv` | 加 `version` 列(在 `probe` 后),294 行全部填 `3.5`(校验:去掉新列后与原文件逐行相等) |
| `migrate_allowlist_version.py` | 一次性迁移,幂等(已有 `version` 列则不动),保持 `\n` 行尾与原引号风格,往返无损 |
| `test_allowlist.py` | 原有测试按新列更新;新增 `AllowlistVersionTest`、`MigrationTest`、`CliHelpersTest`,共 25 个用例 |
| `probes/v42_*.sql` | 6 组 62 个探针(见 §5) |
| `README.md` | 版本维度用法、JDK/Spark 4.2 前置、结果文件命名、`--spark-only`、allowlist 的 version 列、`v42_*` 组说明、风险两条 |

### 关键决策与取舍

- **结果文件名**:3.5 保留旧名(`spark_<policy>.jsonl`、`starrocks.jsonl`、`results.json`、`summary.md`、`spark_<policy>.log`),其余版本加版本(`spark_4.2_<policy>.jsonl`、`starrocks_4.2.jsonl`、`results_4.2.json`、`summary_4.2.md`)。理由:3.5 的既有习惯、文档与 CI 引用不受影响;4.2 与 3.5 互不覆盖。代价是命名不对称,要整齐就把 `versioned()`/`spark_result_name()` 改成总带版本即可(两处函数)。
- **SR 结果文件不带 policy**:规格写的 `sr_<version>_<policy>.jsonl` 没采用——harness 里 SR 只跑一遍,与 policy 无关(SR 会话没设 policy),文件名带 policy 会误导。一期 S1 加了 `spark_time_parser_policy` 后,如果要让 SR 也按 policy 跑,再改成 `starrocks_<version>_<policy>.jsonl` 并把 `SET spark_time_parser_policy` 放进前缀(属后续工单,未做)。
- 同一版本的所有中间目录也分版本:`work/classes_4.2`、`work/selected_probes_4.2`、`work/warehouse_4.2_<policy>`;3.5 沿用原目录名。两个版本的 run 不会互相覆盖,但都会重新生成同一份 `work/data`(内容确定、幂等),不要同一时刻起两个 run。
- 4.2 的 classpath 用 `<home>/jars/*`(java/javac 自己展开通配符),不经 maven。`--spark-home` 对 3.5 同样有效(此时要求 home 里有 `spark-sql_2.12-3.5.2.jar`);3.5 不给 `--spark-home` 仍走离线 maven(`work/spark_cp.txt` 缓存逻辑原样)。
- 4.2 的 `JAVA_OPENS` 沿用现有那一组,未加额外 `--add-opens`,JDK 21 + Spark 4.2.0 local 模式实跑通过无警告。`javac` 加了 `-proc:none`(两版都加,只去掉注解处理提示)。
- `--spark-only` 不连 SR、不比较、不碰 allowlist;输出每个探针的 Spark schema+行或报错,同时 jsonl/log 照常写入。

## 2. allowlist 的 version 语义

- 列顺序 `probe,version,policy,side,reason,spark_expected,sr_expected`;`version` 取 `3.5`/`4.2`/`*`(`any` 同 `*`)。
- 条目只在版本匹配的 run 里生效;**版本不匹配的条目既不放行也不报 stale**(否则 4.2 run 会把 294 条 3.5 条目全报 stale)。
- 空单元格 = `*`;整个文件没有 `version` 列 = `3.5`(旧格式都是对着 3.5 录的)。
- `--update-allowlist` 追加的行带当前 run 的版本;去重键含版本;遇到未迁移的文件拒绝追加(提示先跑迁移脚本)。追加行尾也改成 `\n`(原先 `csv.writer` 默认 `\r\n`,会和文件混行尾)。
- `allowlist_matches(entries, tag, policy, side=None, version="3.5")`、`build_report(..., allowlist, version="3.5")`:新参数放最后且有默认值,旧调用方式不变。

## 3. 红 → 绿

红(先改测试,`run.py` 未改;原因都是功能未实现):

```
$ python3 -m unittest test_allowlist
...
TypeError: build_report() got an unexpected keyword argument 'version'      (x11)
ModuleNotFoundError: No module named 'migrate_allowlist_version'            (x2)
TypeError: allowlist_matches() takes from 3 to 4 positional arguments but 5 were given
FAIL: testHeaderCarriesBothSides / testExpectedValuesRoundTripThroughCsv / testAppendDoesNotDedupeAcrossVersions (written 1, expected 2)
Ran 25 tests ... FAILED (failures=3, errors=22)
```

绿:

```
$ python3 -m unittest test_allowlist -v
Ran 25 tests in 0.032s
OK
```

附加验证(都在本地,未连真实 SR):
- 3.5 行为不变:用基线 `run.py`(git archive HEAD 的副本)与新 `run.py --spark-only --spark-version 3.5` 各跑 `strings,cast,datetime,aggregates`(177 探针 x LEGACY/CORRECTED),去掉 `elapsed_ms` 后 jsonl 逐条相等。
- SR 路径端到端:用假 `mysql`(`--mysql-bin`,只回罐头数据)跑 `--spark-version 4.2 --skip-load --only v42_bang,v42_cte`,确认 18 个 SR 探针连接都带 `SET spark_version='4.2'`,产出 `starrocks_4.2.jsonl`、`results_4.2.json`、`summary_4.2.md`;在 harness 副本上 `--update-allowlist` 追加的行为 `...,4.2,LEGACY,...`,再跑一遍 PASS。
- 配置守卫的故障注入:构造 `ansi=true` 的 SPARKDIFF-CONF,`check_spark_conf` 抛 `effective conf mismatch: spark.sql.ansi.enabled is 'true', expected 'false'`;`--spark-version 3.5 --spark-home <4.2 目录>` 直接报 `spark-sql_2.12-3.5.2.jar not found`。

## 4. Spark 实际生效配置校验

`SparkDiff` 把 `spark.version()`、`java.version`、`spark.sql.ansi.enabled`、`spark.sql.legacy.timeParserPolicy`、`spark.sql.session.timeZone` 读回后打印到日志;`run.py` 在每个 policy 跑完后检查:版本前缀(`3.5.`/`4.2.`)、`ansi=="false"`、policy 与请求一致、时区 `Asia/Shanghai`,不符直接 `HARNESS ERROR`。这样 4.2 默认 `ansi=true` 漏进来、或 classpath 配错版本都不会静默。实跑输出:

```
Spark [LEGACY]: 3.5.2 java 17.0.17 ansi=false timeParserPolicy=LEGACY tz=Asia/Shanghai
Spark [LEGACY]: 4.2.0 java 21.0.9 ansi=false timeParserPolicy=LEGACY tz=Asia/Shanghai
```

## 5. v42 探针与 expected.md 核对

命令(只 Spark 侧,两个 policy 都跑,每次约 25 秒):

```
python3 run.py --spark-only --spark-version 3.5 --only 'v42_*'
python3 run.py --spark-only --spark-version 4.2 --only 'v42_*'
```

两版 62 个探针都跑完;LEGACY 与 CORRECTED 的结果对这些探针相同;3.5 与 4.2 的结果有 40 个不同。原始输出:`results/spark_{LEGACY,CORRECTED}.jsonl`、`results/spark_4.2_{LEGACY,CORRECTED}.jsonl`(`results/` 不入库)。

| 组(探针数) | 覆盖 | 与 expected.md 的核对 |
|---|---|---|
| `v42_timestamp_int`(8) | V1:2300、1900、int 边界、tinyint/smallint 边界、小数秒、DATE→int、DATE→其他宽度、列源(diff_t 前 28 行,含 NULL、0999、1969、1970、2037/2038) | 全部一致:3.5 `1823828608/10413763200/27264/-128`、`2085949353/-2209017943/4009/-87`;4.2 `NULL/…/NULL/NULL`;边界 3.5 `2147483647,-2147483648,-2147483648,2147483647` / 4.2 `2147483647,NULL,-2147483648,NULL`;`127,-128,32767,-32768` / `127,NULL,32767,NULL`;小数秒 `-28801,0,-1` 两版相同;DATE→整数两版 NULL |
| `v42_grouping_sets`(14) | V2:expected 里 4 条 + `gs.sql` 10 条(`v42_gs_01..10`,顺序同原文件) | 一致:空输入 `grouping sets (())` 3.5 `[]`、4.2 `[(0,0)]`;非空 `[(1,0)]`;其他聚合 4.2 `(0,NULL,NULL,[])`;`group by a grouping sets (())` 两版 `[]`。`gs.sql` 补充:`v42_gs_07`(count,sum)3.5 `[]`/4.2 `[(0,NULL)]`;`gs_08`(`((),())`)、`gs_02..06,09` 两版 `[]`(不改写);`gs_10` 两版 `[(1,1),(NULL,1)]`;`gs_01` 两版都报错但文本不同(3.5 `MISSING_AGGREGATION`,4.2 `MISSING_GROUP_BY`) |
| `v42_bang`(10) | V3:in/between/like/ilike/rlike/is null/is true/is distinct,控制组 `not in`,前缀 `!` | 一致:8 个中缀形式 3.5 返回行(`is ! distinct from` 返回空集,因为是 `IS NOT DISTINCT FROM`),4.2 全部 `[SYNTAX_DISCONTINUED.BANG_EQUALS_NOT]`;前缀 `false,true,true` 两版相同 |
| `v42_cte`(8) | V5:嵌套同名(引用/未引用)、子查询内同名;V7:大小写重名(引用小写/大写)、完全同名、NATURAL JOIN 大小写与同大小写对照 | 一致:嵌套同名 3.5 `AMBIGUOUS_ALIAS_IN_NESTED_CTE`(引用与否都报)/4.2 `2`、`3`;子查询内同名两版 `2`;`t`/`T` 3.5 `2`/4.2 `DUPLICATED_CTE_NAMES`;NATURAL JOIN 3.5 `(1,2,1,3)`/4.2 `(1,2,3)`。补充:完全同名 `t,t` 两版都报错(3.5 无错误类,4.2 `DUPLICATED_CTE_NAMES`) |
| `v42_syntax`(12) | V8:移位基础/类型/BIGINT 移位数、函数形式(INT 与 BIGINT)、`::`、`::` 优先级、`|>`、`EXCEPT`、`>>` 与泛型类型的交互(3 条) | 全部一致:`5<<1=10`、`-8>>1=-4`、`-8>>>1=2147483644`、`1<<33=2`、`1<<-1=-2147483648`、`1<<32=1`;类型 `int/128/bigint/-9223372036854775808/1`;`int/2147483644/9223372036854775804`;函数形式 `10,-4,2147483644`;`::` 结果 `'1',1,int,NULL,2026-01-01,1`;`|>`→2、`EXCEPT`→2;3.5 对这些全是 `PARSE_SYNTAX_ERROR`。补充见 §6 的 lexer 计数器 |
| `v42_functions`(10) | V9a split(3 条)、V9b collect_set(DOUBLE/FLOAT/数组元素/分组)、V9c session_user(函数形式、无括号、与 current_user 相等) | 一致:split n=1..5 3.5 `[a]…[a,b,c,d]`/4.2 `[abcd],[a,bcd],[a,b,cd],…`;n=-1,0、空串、非空正则两版相同;collect_set 3.5 `[0.0,NaN,NaN]`(size 3)/4.2 `[0.0,NaN]`(size 2),FLOAT 同;数组元素 NaN `size=1` 两版;session_user 3.5 `UNRESOLVED_ROUTINE`(函数)/`UNRESOLVED_COLUMN.WITHOUT_SUGGESTION`(无括号),4.2 解析成功。身份值两引擎不同,探针只比较 `is not null` 与 `= current_user()`,不比较值 |

**与 expected.md 无不一致处。** 额外观察(不在 expected.md 里,供实现参考):

1. **Spark 4.2 的 `>>` 词法判定有怪癖**:`SqlBaseLexer` 用计数器判断 `>>` 是移位还是 `array<array<int>>` 的闭合,`ARRAY/MAP/STRUCT` 关键字让计数器加一、`>` 减一。关键字出现在**函数调用**里也加一(不对应任何 `>`),所以 `select array(8)[0] >> 1` 在 4.2 是语法错误(`v42_shift_after_array_call`,3.5 同为语法错误)。照抄谓词和计数器成员方法(规格 S4 V8 已要求)会原样复现这个行为,SR 侧测试要和 Spark 结果对齐,不要"修正"。`v42_shift_nested_generics` / `_map` 用 `cast(null as array<array<int>>)`、`map<string, array<int>>` 作平衡类型后的 `>>` / `>>>` 对照。(我最初的探针写成 `cast(array(array(1)) as array<array<int>>)`,被这个怪癖咬了一口,故留下 `_after_array_call` 探针作证。)
2. 4.2 把 `1 + 2::string` 解析为 `1 + CAST(2 AS STRING)`(`::` 绑定比 `+` 紧),结果 double `3.0`;SR 侧的字符串加整数规则与 Spark 不同,这条 `v42_colon_cast_precedence` 可能因算术而不是 `::` 失败,实现时失败了先看是不是这个原因。
3. 3.5 的 `ts_int_column` 与字面量路径用同一条规则(低位截断),4.2 对应列返回 NULL:列源和字面量源都要覆盖,契约 C4 已写。

## 6. 实施注意

- 先在一个**独立的、不被别人占用**的 SR 上跑 4.2 基线。我按要求没连 SR,所以 §S3 第 3 步("4.2 基线清单对照 `spark42-version-design.md` §3")没做;基线跑出来 `v42_*` 加一些既有探针会不一致,**不要直接 `--update-allowlist --spark-version 4.2` 登记**,先对清单。
- 当前 SR(r2 之后、一期之前)的 `spark_version` 是不做校验的字符串变量(默认 `"3.5"`),前缀 `SET spark_version='4.2'` 现在就能执行,只是 FE 还不据此改变行为。S1 加取值校验后 `'3.5'`/`'4.2'` 仍合法。
- 比较里"Spark 报错而 SR 有行"被归到 `side=spark`(`compare_probe` 既有逻辑),所以一期前 4.2 基线里 V3/V5/V7 的 `[FAIL] ... side=spark` 是预期形态,登记 allowlist 时 `side` 写 `spark` 即可,reason 写"SR 尚未实现 4.2 行为"并在实现后删除。
- `v42_functions` 里 `split('abcd','',n)` 在 N-I9 修复前会让 BE 报 "Memory of process exceed limit"(单查询错误,evidence-p1/out-p1sr.txt 已见),共享 BE 上先 `--only` 排除或等 N-I9 合入;README 风险一节已写。
- `v42_*` 探针在 3.5 与 4.2 两个 run 里都会执行;3.5 run 里 4.2-only 的语法(`<<`、`::`、`|>` 等)预期两边都报错(both_error,不比较报错文本)。SR 实现后 3.5 下这些语法要继续报错,探针靠 "SR 报错/Spark 报错" 一致来守住。
- 4.2 run 不会被 294 条 3.5 allowlist 影响;但 4.2 下既有 3.5 已知差异(规格验收写的"只剩 allowlist 中带 4.2 的既有 3.5 已知差异")需要另行登记 `version=4.2` 或 `*` 的条目,迁移脚本没有也不应该自动复制。
- Spark 4.2 首次启动 JVM 约 20 秒,与 3.5 相当;没有观察到 JDK 21 的警告输出。

## 7. 未决问题(需要人/需求负责人决定)

1. 3.5 结果文件保留旧名、4.2 加版本后缀(见 §1):是否接受这个不对称,还是统一改成 `spark_<version>_<policy>.jsonl` 并同步 README/其它引用?
2. SR 侧是否要在一期按 policy 设 `spark_time_parser_policy`(S1 变量)?目前 harness 的 SR 结果与 policy 无关,LEGACY/CORRECTED 比较的是同一份 SR 输出。
3. 范围内没做、规格 S3 第 3 步的"4.2 基线跑一遍并对清单":需要一个允许跑全量的 SR 时段。
