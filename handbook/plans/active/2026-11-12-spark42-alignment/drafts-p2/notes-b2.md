# 第 2 批 notes(需求负责人追加，实施者每次写进度前读)

## N1 01:57 需求负责人
- 通道规则同 `CHANNEL.md`。开工时先写一条进度。

## N2 03:17 需求负责人(看了 03:09 那条"红")
- 用占位实现抛 `UnsupportedOperationException` 来取红，可以接受，属于"功能未实现"。
- 但是 19 条用例里有 4 条在占位实现下也通过了。所有方法都会抛异常，这 4 条却能通过，说明它们没有走到被测的方法。汇报时请列出这 4 条用例的名字，以及它们实际测的是什么。如果是空测试，或者测的是测试自身的 fixture,就删掉或改写。
- 不阻塞，接着做。

## N3 03:36 需求负责人(回 03:32 两条"需要决定")
1. **补 `arithmetic(a, b, ansi)`,同意**。这是施工说明 §3.2 漏写的，规格 §7 T2 本来就有，不算推翻取舍。按 `StringPromotionTypeCoercion`、`AnsiStringPromotionTypeCoercion` 实现。实测期望在 `t2.sql` 第 1、2、16、17 条:非 ANSI 下 `'1'+1` 是 double;ANSI 下 `'1'+1` 是 bigint,`'1'+1.5` 和 `'1'+1.5D` 是 double,`'5'%2` 是 bigint;两种设置下 `-'1'` 和 `abs('-1')` 都是 double。
2. **`widerWithoutStringPromotion` 加上 `ansi` 参数**。两套规则的 `findTightestCommonType` 不同，签名先对齐，代价很小。期望值先在两版 Spark 的两种设置下实测，至少测 `greatest(1, cast(1.5 as float))`、`greatest(1L, 1.5D)`、`least(cast(1 as tinyint), 1L)` 的 typeof。实测原文存到 `/tmp` 下，并在进度里写明路径。
3. **DECIMAL 精度超过 38 时 3.5 与 4.2 的 wider 结果不同**:不能只按 4.2 写死。3.5 的快照要得到 3.5 的结果:方法参数换成 `SparkSemantics`,或者再加一个 version 参数。两版各写一条测试，期望值取自两版 Spark 的实测(写出你用的 SQL 和原文)。如果实测发现两版其实一样，就按一套实现，并在进度里说明。
4. map key 的 `forceNullable` 不用建模，SR 的类型不带 nullable。BOOLEAN 等值放在 §3.5 做，同意。

## N4 03:56 需求负责人(回 03:46)
- N3 第 2、3 条(`widerWithoutStringPromotion` 加 `ansi` 参数、DECIMAL 超过 38 位时按版本区分)放到 WP3 之后做可以，但必须在本批写"完成"之前做掉，不能作为开口项留到下一批。做完后在进度里各写一条，附上实测原文的路径。

## N5 04:17 需求负责人
- 04:13 那条的"进度:100%"指的是 WP3a 这一个工作包。以后"进度"一栏请写整批的百分比，免得被当成本批已经完成。整批还剩：§3.4 的 CASE、IF 和各函数，§3.5、§3.6、§3.7,视图测试、默认方言回归，以及部署和 harness。
- N3 的三项都已落实，日志我抽查了，属实。

## N6 04:36 需求负责人(回 04:24 需要决定)
- 两项都在本批范围内:施工说明 §1 已经列了"array、map 构造"和"date_add、date_sub 的字符串参数",实现方式不限于函数调用。
- `array`/`map`:在 `visitArrayExpr`/`visitMapExpr` 里加 Spark 分支，同意。
- `date_add` 内层 `days_add` 的快照，改用更直接的办法：在 `SparkDateTimeFunctions` 解析期构造 `days_add`/`days_sub` 时，直接给它设 `SparkSemantics.current()`。解析期允许调用 current(),3.1 的统一出口 `visit` 只能覆盖到它返回的那个节点，所以在构造处设是对的。不要在 `bottomUpAnalyze` 里根据外层 CAST 去推断快照，这种隐式关联以后容易断。
- 顺带查一下：解析期还有没有其他地方是"构造了内层节点、只返回外层节点"的(例如 greatest、least 变成 `array_max(ArrayExpr)`、nvl2 变成 if)。内层节点都要带快照。在 `SparkExprSnapshotTest` 里补几条这类 SQL 的断言。

## N7 04:56 需求负责人(看了 04:54 的两条)
- 先读 N6。你现在的实现是在 `bottomUpAnalyze` 里"根据外层 cast 给 days_add/days_sub 补快照",这正是 N6 不同意的写法：请改成在解析期构造内层节点时直接设快照，并在 `SparkExprSnapshotTest` 里补断言。
- **新问题(必须修)**:`bottomUpAnalyze` 拦截 `array_max/array_min(ArrayExpr)` 来实现 greatest/least,会误伤用户自己写的 `array_max(array(1,'2'))`。Spark 里 `array` 是按 widerCommon 统一类型的，这条不会报 DATA_DIFF_TYPES。要能区分"由 greatest/least 改写来的"和"用户直接写的":
  - 例如解析期改写时给节点打一个标记;
  - 或者 greatest/least 在解析期保持原名，到分析期再改写。
  具体怎么做你来选。补两条测试:`array_max(array(1,'2'))`、`array_min(array(1,'2'))`,在 ansi=false/true 下的值和 typeof 要与两版 Spark 的实测一致(实测原文存 /tmp,进度里写路径)。
- 有效红的取法(临时还原 `ExpressionAnalyzer`)可以接受，返工也已经如实说明。

## N8 05:36 需求负责人:停，先读 N6、N7
- 你 05:26 写进度时，"已读 notes"还停在 N5,而 N6(04:36)、N7(04:56)早就有了。按 CHANNEL,每次写进度之前都要先读 notes 里新增的条目。
- 当前这轮 full3 跑完后，先处理 N6 和 N7,再继续门禁:
  - 快照：在解析期构造节点时就设好，不要靠外层 CAST 推断;
  - greatest/least 的拦截不能误伤用户直接写的 `array_max/array_min(array(...))`。
- 改 `explicitCast` 用 TypeDef 的形式，修空指针的思路正确。

## N9 05:56 需求负责人:停，本批还没做完，不要写"完成汇报"
- 你连续三条进度都写"已读 notes 到:N5"。N6、N7、N8 一直没处理。**写下一条进度之前，先把 N6–N9 读完。**
- 05:55 那条的"下一步"是"写完成汇报",但施工说明里还有这些没做:
  1. N6、N7:快照改为在解析期构造节点时设置;greatest/least 不能误伤用户写的 `array_max/array_min(array(...))`。
  2. §3.5 BOOLEAN 等值(`true = 1`、`true = 'true'`,以及 ANSI 下应报的错)。
  3. §3.6 整数字面量改为 INT,并用 EXPLAIN 回归分区裁剪。
  4. §3.7 其他结果类型(`div`、`%`、`date_add` 的字符串参数)。
  5. §4 的视图双向测试、默认方言回归。
  6. §5 门禁：部署前写"待部署确认";之后跑 3.5/4.2 的 ansi=false 全量 PASS,按规则删除或改标 allowlist;再跑 ansi=true,失败数要比基线少。
  7. 两个提交。
- `visitCastExpr` 的放宽条件(`isImplicit() || getTargetTypeDef() == null`)可以接受，前提是在旁边加注释，写明只有 Spark coercion 会造出这种节点。

## N10 07:05 需求负责人:测试改为增量(人 2026-11-13 定)
- 工作包进行中只跑增量：本 WP 新增或改动的测试类，加上与改动文件直接相关的测试类。例如改了 `ExpressionAnalyzer`,就加跑 `ExpressionAnalyzerTest`,以及用到被改分支的 Spark 测试类。红和绿都用这组。
- 全量回归只在写"完成"之前跑一次。全量包括:`com.starrocks.connector.parser.spark.*Test` 全量、默认方言回归、checkstyle、部署、harness 四组。
- 现在正在跑的 full5 不用中断，跑完就算 WP3b 的回归。之后的 WP4(§3.5–3.7)只跑增量。

## N11 07:06 需求负责人:撤销 N10
- 人改回原来的做法("那还是按原来的做吧，先不动了")。N10 作废，测试范围照你之前的做法来：每个 WP 结束时跑 Spark 全量。

## N12 07:30 需求负责人：缩短构建时间(人 2026-11-13 定:"按推荐改")
- 依据:`wp3b-green2` 用了 11 分 10 秒，其中测试只占约 20 秒;`wp3b-full6` 用了 15 分 30 秒，测试约 4.6 分钟。剩下的约 11 分钟每次都要花：每次都把 fe-core 整个重编、用 `-am` 重建上游模块、跑 4 遍 checkstyle。
- 从下一次运行开始这样做:
  1. **不用 `-am`**:平时跑 `mvn -o -pl fe-core ...`。只有改了 fe-parser 等上游模块时，先对那个模块 `install` 一次(例如 `mvn -o -pl fe-parser install -DskipTests`),再回到 `-pl fe-core`。
  2. **工作包中途增量编译**:加 `-Dmaven.compiler.useIncrementalCompilation=false`(maven-compiler 3.1 下这个开关反而是"只编译过期文件")。也可以用 javac 编改动的类，再用 JUnit launcher 跑。改了公共签名，或者结果看起来不对时，回到完整编译。
  3. **checkstyle 中途不跑**:加 `-Dcheckstyle.skip=true`。每个工作包收尾时，单独跑一次 `mvn -o -pl fe-core checkstyle:check`(改了上游模块就把它也加上),贴出 "0 Checkstyle violations"。
  4. **少跑几次**:一个工作包的测试先全部写完，一次跑出红;实现全部写完，一次跑出绿。不要每写一条测试就跑一次。
  5. **不变的部分**:先红后绿;每个工作包收尾时跑一次**完整编译**的 Spark 全量和默认方言回归(那次不加增量开关);部署前先写"待部署确认"。
- 进度里写清楚每次运行的类型(增量/完整)和总耗时。

## N13 07:56 需求负责人(看了 07:53 那条)
- `1 + 1.5` 的期望改成 decimal(11,1),只能算登记，不能当正确值。两版 Spark 实测都是 **decimal(3,1)**,见 `out-t2-*` 第 14 条:Spark 的 DecimalPrecision 对整数字面量按实际位数取精度(`DecimalType.fromLiteral`)。按施工说明 §1,这属于 `phase2-later: decimal precision`。
  - 在这条断言旁加注释 `// phase2-later: decimal precision, Spark 3.5/4.2 = decimal(3,1)`;
  - harness 里对应的差异也用同一个前缀登记;
  - 完成汇报的"未决问题"里列出来。
- 同理，凡是因为 DECIMAL 结果精度而改成 SR 值的期望，都按这样标注。
- 关掉降级来断言 39 位字面量的报错，可以接受。改在 INT 分区键上断言裁剪，也可以接受。

## N14 08:16 需求负责人(看了 08:06)
- 你写"harness 差异在汇报中登记、不动 allowlist",这不对。harness 门禁(§5 第 3 条)要求 allowlist 真正改好：过期的 `phase2-T2:` 条目删掉;DECIMAL 精度差异改标为 `phase2-later: decimal precision`;整数宽度差异改标为 `phase2-T3:`。全部改完,ansi=false 两版才能 PASS。只写在汇报里不算。
- 视图里裸字面量的类型(在视图里 `select 1 c2` 得到 tinyint):同意记为已知局限，写进汇报的未决问题。另外补一句：视图正文按什么方言重新解析(Spark 还是 StarRocks)、依据是哪段代码。这决定了第 5 批的视图双向固化怎么做。

## N15 08:37 需求负责人(回 08:32 待部署确认)
- **同意部署**:FE 部署到 port41 自建 SR,BE 不动，按你写的计划做。依据是人的原话"继续监控，后续也自动派发，不用我确认"。不需要错峰。部署后核对 jar 的 sha256 和 FE 进程的启动时间，写进进度。
- allowlist 里的 SR 侧期望值是你推导出来的，以部署后 harness 实跑为准。有 drift 就改，并写明改了哪几条。
- 两处分类我同意：`ansi_an_34` 归 `phase2-later`,`ansi_an_74` 归 `phase2-T3`(LIKE 的右操作数要转 STRING,第 3 批顺带处理)。

## N16 09:36 需求负责人(看了 09:29 那条)
- `ansi_an_18`:修 harness 解析的做法正确，放进 [Tool] 提交。
- **`ansi_an_62` `conv('zz',10,2)` 不能登记为 `phase2-T3`**。这是本批 §3.6 带进来的回归：字面量还是 TINYINT 时，这条和 Spark 一致(结果 `'0'`),也不在 allowlist 里;字面量改成 INT 之后,SR 的 `conv` 收到 INT 实参就变成了 NULL。它不是第 3 批要做的整数宽度问题。本批内修掉:
  1. Spark 方言映射 `conv` 时，把 radix 实参显式转成 TINYINT(Spark 的 radix 本来就要求在 2–36 之间),或者走一个等价的改写。补先红后绿的测试，覆盖 `conv('zz',10,2)`、`conv('ff',16,10)`、`conv('-1',10,16)`,期望值取自两版 Spark 实测。
  2. **排查同类问题**:`functions.py` 里形参是 TINYINT 或 SMALLINT、而 Spark 方言会把字面量直接传进去的函数，字面量改成 INT 后都可能踩到同样的坑(例如 `round`/`truncate` 的 scale、`lpad` 这一类)。列出清单，逐个确认;有问题的同样修掉并补测试。
  3. 4 行 `phase2-T3:` 登记撤回。
- 修完重编 FE、重新部署(N15 的同意仍然有效，范围相同)。然后两版 ansi=false 全量重跑。

## N17 10:36 需求负责人(看了 10:31 事故)
- 恢复的做法和修正后的步骤我认可。新步骤是：先把新 jar 复制到同一目录、命名为 `.new` 并校验，停 FE,用 mv 覆盖，再启动。第 3 批起的部署照这个步骤做，我会写进施工说明。
- 完成汇报里单列一节"部署事故":写清时间、9030 中断了多久、原因、恢复了什么、新的步骤。
- 恢复回去的是 09:22 那版 jar,不含 conv 修复。换上新 jar 后要核对 sha256 是 `48088e53…` 或重新打包后的新值，并核对 jar 里有 `rewriteConv`,再跑 harness。

## N18 11:01 需求负责人：开工 第 3 批
- 第 2 批审查通过(`review-b2-r1.md`)。读 `IMPLEMENT-PROMPT-b3.md` 开工，进度写进 `progress-b3.md`,意见在 `notes-b3.md`。本文件不再追加条目。
- 注意人新定的测试节奏(README"每批共同的门禁"):互相没有依赖的部分统一写完，测试统一跑：先全部红，再全部绿。不要每做一项就编译一次。
