# SELECT 进度信号量测(2026-11-23,开发环境 4.1.7,单 CN)

人批准造表(先 2 亿行)。建 `od_probe.scan_big(id,k,v)`,16 桶 1 副本,10 批 × 2000 万行 INSERT…SELECT generate_series,共约 35 s;量测后 `DROP DATABASE od_probe FORCE`,SHOW DATABASES 只剩 _statistics_、information_schema、sys,插件仍 INSTALLED。原始样本在 `raw/`(Q1/Q2/Q3 各一个目录)。

## 查询与结果
| | SQL | 用时 | 说明 |
|---|---|---|---|
| Q1 | `select count(*) from scan_big` | <1 s | **元数据直出,不扫描**,运行中没有任何采样点(samples=0) |
| Q2 | `select count(*), sum(v) from scan_big` | 11.4 s | 全表扫描 |
| Q3 | `... where k=7`(过滤选出 20 万行) | 6.25 s | 谓词下推,仍全表读 |

## 1. ScanRows(`/api/show_proc?path=/current_queries`)
Q2 每 ~1.1 s:7.0M → 26.5M → 46.1M → 64.6M → 83.0M → 101.8M → 120.2M → 137.8M → 156.4M → 174.7M(行)。严格单调、近乎线性(约 18M 行/s),无滞后。ScanBytes 同步上升(60MB → 1.46GB)。
Q3:0 → 6.1M → 49.1M → 98.4M → 147.5M → 172.8M,单调,速率变化大(约 6M → 49M/s),因为每批并发读取不均匀。
**分子是 raw rows(过滤前)**:Q3 的 `RawRowsRead`=200000000,与 Q2 相同;过滤只影响输出行数,不影响 ScanRows。运行中 ScanRows 与扫描算子 RawRowsRead 同口径(Q2 终态 profile 的 RawRowsRead=200M)。

## 2. 分母
`SHOW PARTITIONS FROM scan_big` 的 RowCount=200000000;`information_schema.be_tablets` 的 num_row 之和 =200000000(16 个 tablet)。与终态 RawRowsRead 完全一致,**比值终态=1.000**(Q2、Q3 都是)。注意:刚灌完时 RowCount 曾为 0(统计异步更新),所以真实环境要处理 `rowCount==-1/0` 的情况。我没有在代码里核对 OlapScanNode.getActualRows 与 SHOW PARTITIONS 的口径差,仍是推断。
Q2 采样比值(÷200M):3.5% → 13.2% → 23.1% → 32.3% → 41.5% → 50.9% → 60.1% → 68.9% → 78.2% → 87.4%,最后一个采样点后 1 s 查询结束。终态值没有从 current_queries 采到(完成后该行立即消失),用终态 profile 的 RawRowsRead 代替。

## 3. profile 类信号与算子计数
- `/api/query/progress` 在 Q2 的前 9 个采样点(0.55–9.34 s)返回 56 字节的空响应,第 10 点(10.44 s)才有 `Running 0/5 (0.00%)`;profile 同样是 2308 字节只有 `Fragment 0/1:` 骨架,**没有算子、没有 PullRowNum**。终态才有 5/5 (100%)。即 profile 信号对 11 s 的查询完全没有运行中数据(已知限制②:约 20 s 的 profile 上报间隔),ScanRows 在第一个采样点就有值。
- Q3 的 6 s 内 progress 全程空响应。
- 算子计数口径在 Q2、Q3 上都表现为"空 → 0/N → N/N",对本类查询没有连续性;N=5/6。
- 单 CN、16 tablet、每 tablet 一个 scan range:实例/片段完成数的台阶无法评估(本环境只有 1 个 CN,没法回答多 BE 台阶数,该项未量测)。

## 4. 结论
- **能**:ScanRows ÷ Σ 副本行数在真实表扫描上是连续、单调、运行中即可取、终态趋近 1 的信号;夹到 99 即得到"连续、单调、不到 100"的进度条。过滤查询同样成立(分子是 raw rows)。
- **盲区与风险**:
  1. 元数据直出的 `count(*)`(Q1)根本不扫描,没有进度;这类查询瞬间结束,可接受。
  2. 扫完之后还有聚合、排序、网络传输阶段时,进度会停在 99(夹取值)直到终态,长聚合/排序/JOIN 后段会有"99 卡住"。
  3. 多表 JOIN、子查询重复扫描、CTE 复用:分子累计多次扫描,分母只是各 OlapScanNode 之和,可能提前到 99;需要夹取。
  4. LIMIT 提前结束、分区裁剪:分母只算选中的 tablet,可以;LIMIT 会停在较低百分比后直接终态 100,可接受。
  5. 外部表(Hive 等)无 getActualRows 总量,退回不确定进度;本环境 hive 表只有 2 行,未量测。
  6. 统计行数滞后(刚导入完 RowCount=0/-1)时分母不可信,要退回不确定进度。
  7. 灌数后 FE 会自动起 `_statistics_` 的统计查询扫这张表(出现 QueryType=Statistics 的 ScanRows 行),`/current_queries` 里要按 QueryId 精确取,不能按"最大 ScanRows"。
  8. 插件取 ScanRows 的内部接口和 OlapScanNode 分母的访问方式**没有验证**(本次只用 HTTP 接口取到),sr2f 要先确认 FeInternals 里能拿到。
- **sr2f 建议**:立项。有 OLAP 扫描且分母可信时按 ScanRows/Σ 行数夹到 99,否则退回不确定进度;保留现有算子夹取作为兜底。
- **K3g 耦合**:现在"Task k/N"是算子数换算,与扫描百分比会对不上。建议两种处理二选一:(a) 页面以百分比为准,Task k/N 只在没有扫描进度时显示;(b) 把任务数改为 `floor(percent/100*N)`,保证 k/N 与百分比一致、且不超过 N-1。倾向 (a):任务数本来就是粗信号,按百分比换算会制造"假精度"。
