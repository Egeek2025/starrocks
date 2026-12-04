# 运行中进度与 profile 取证(audit-b12 10.12.2)

## 两条查询

| | SQL | query id | 用时 |
|---|---|---|---|
| A | `SELECT count(*) FROM TABLE(generate_series(1, 10000000000))` | `01a20404-02aa-7f12-9a5b-fa59b8eb3258` | 30 s |
| B | `SELECT count(*), sum(generate_series % 7) FROM TABLE(generate_series(1, 4000000000))` | `01a20404-b7d3-7cf6-9960-df4627c954ef` | **73 s**(预估 33 s;未取消,按 STOP 门槛 90 s 记下) |

> 另有一次 A 的预跑(16:07:50 起、约 28 s)因取 query id 的脚本按 `Info` 过滤失败而未被采集;它跑完后才开始正式的 A。E 组事件里多出的那 1 条 terminal 就是它。

## 每轮 progress(`/api/query/progress`)

| 轮次 | A state | A fin/total | B state | B fin/total |
|---|---|---|---|---|
| t10 | Running | 0/5 | Running | 0/6 |
| t13/t14 | Running | 0/5 | Running | 0/6 |
| t16/t17 | Running | 0/5 | Running | 0/6 |
| t20 | Running | 0/5 | Running | 0/6 |
| t23 | **Running** | **5/5 (100%)** | **Running** | **6/6 (100%)** |
| t27 | Running | 5/5 | Running | 6/6 |
| t30–t69 | — | — | **Running** | **6/6(一直持续到结束前)** |
| final / final+5 s | Finished | 5/5 | Finished | 6/6 |

结论:FE 自己在 `state=Running` 时就报 100%,A 提前约 7 s、B 提前约 50 s。

## a/b/c 判定

- **a) Fragment 级 `NotIdentical`**:所有样本的 `Fragment 0:` 下都没有 `- NotIdentical` 行。**未观察到这一类**。
- **b) CloseTime 不上报**:运行中 profile 的算子 `CommonMetrics:` 里**既没有 `IsRunning` 行,也没有 `CloseTime`/`__MIN_OF_CloseTime`**(prettyPrint 不印空 info)。按 10.12.2 的规则,这类算子会被判成 FINISHED——与上面 FE 自己的 0/N → N/N 跳变一致。**这一类是本次的主因**。
- **c) 与 progress JSON 对照**:t10–t16 时 profile 里只有 `Fragment 0:` 与 Backend 信息、**还没有 Pipeline/算子节点**(A、B 都是),此时 progress 是 0/N;t20 起算子节点出现(各 7/8 个),t23 起 progress 变 N/N 而 state 仍 Running。也就是说除了"CloseTime 不上报",还有一段"算子还没出现在 profile 里"的空窗。
- 另外:profile 里算子行比 FE 的 total 多——A 有 7 行算子 5 个 plan node(含 `RESULT_SINK[-1]`、`CHUNK_ACCUMULATE[-1]`、以及同 id 3 的 SINK/SOURCE),B 有 8 行 6 个;与 10.11 的"按 plan node 合并"口径一致。

## 算子表(A t20,原文)

```
AGGREGATE_BLOCKING_SINK (plan_node_id=3): CommonMetrics 无 IsRunning、无 CloseTime
TABLE_FUNCTION (plan_node_id=2):          同上
PROJECT (plan_node_id=1):                 同上
UNION_CONST_SOURCE (plan_node_id=0):      同上
RESULT_SINK (plan_node_id=-1):            同上
CHUNK_ACCUMULATE (plan_node_id=-1):       同上
AGGREGATE_BLOCKING_SOURCE (plan_node_id=3): 同上
```
B t20 同形,多一个 `PROJECT (plan_node_id=3)`,plan_node_id 为 4。

## 原文片段(A-t20,txt)

```
Query:
  Summary:
     - Query ID: 01a20404-02aa-7f12-9a5b-fa59b8eb3258
     - Start Time: 2026-11-22 16:08:21 (Z)
     - Total: 20s91ms
     - Query State: Running
...
    Fragment 0:
       - BackendAddresses: od-starrocks-cn.ws.com:9060
      Pipeline (id=0):
        AGGREGATE_BLOCKING_SINK (plan_node_id=3):
          CommonMetrics:
             - OperatorTotalTime: 949.584ms
```

## topic offset

| | p0 | p1 | p2 |
|---|---|---|---|
| before | 126283 | 131112 | 126383 |
| after | 126286 | 131115 | 126388 |

差值 **+3/+3/+5 = 11 条**,不是预期的 2 条。`running-events.txt` 里 16:06 之后的 11 条全是 `DIRECT_STARROCKS`、root 的 `QUERY_TERMINAL`:A/B 的长查询各 1 条,预跑 A 1 条,其余是每个 mysql 会话里的 `set enable_profile=true`(queryTime 0–6 ms)以及客户端连上时的短语句;没有 KYUUBI/od 事件,没有 PROGRESS_SNAPSHOT(od 才有)。

## 样本

本目录,93 个文件 + `README.txt`(逐个 sha256/字节/时刻)+ 本文件;`A-*.txt`/`B-*.txt` 由同名 html 去壳而来。
