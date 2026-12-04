#!/usr/bin/env python3
"""步骤 2:生成资格认证查询 queries/qNN.sql(一个文件可以有多条语句:14、23、24、39 各两条，用 ';' 分隔)。
来源：kit 2.13 的 query_templates,代入规范 2.13 附录 B 列出的资格认证参数(答案集就是按这些参数生成的),
代入规则见 qualspec.py;规范没列的参数只在模板里只有一个可能值时取它，否则停下报错。
不用的两种来源(实测，记录在 report.md):
  - dsqgen -QUALIFY Y:没有代入资格认证参数(q96 得到 t_hour = 8);
  - spark-sql-perf 的 tpcds_2_4:有改动，和答案集对不上(q34、q73 把 'Unknown' 写成 'unknown',q58 写成 /(a+b+c)/3)。
文本改写(改写清单写进 queries/REWRITES.tsv,不改查询的语义):
  1. `<日期> + 14 days` → `<日期> + interval 14 day`(减号同理):模板原文的写法 StarRocks 和 Spark 都不认;
  2. FROM 后面(或 FROM 列表逗号后面)没有别名的派生表补一个别名 dtN:StarRocks 要求派生表有别名;
  3. q30 的 c_last_review_date_sk → c_last_review_date:仓库 create.sql 的 customer 用的是这个列名
     (导入时 cols.py 把 dsdgen 的列按位置对上了，值就是那个 sk)。"""
import os, re, sys, subprocess
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qualspec
P = os.environ.get("P", "/usr/local/devstack/tpcds-ab/planb")
KIT = "/usr/local/devstack/workspaces/benchmark/spark_benchmark/tpcds-kit"
spec_txt = f"{P}/qual/spec.txt"
if not os.path.exists(spec_txt):
    subprocess.run(["pdftotext", "-layout", f"{KIT}/specification/specification.pdf", spec_txt], check=True)
params = qualspec.parse_spec(open(spec_txt).read())
blocks, unresolved = [], []
for n in range(1, 100):
    sql, miss = qualspec.render(open(f"{KIT}/query_templates/query{n}.tpl").read(), params.get(n, {}))
    if miss: unresolved.append((n, miss))
    blocks.append((str(n), str(n), sql.rstrip().rstrip(";")))
if unresolved:
    print("STOP: parameters not in the spec and not constant in the template:", unresolved); sys.exit(4)
os.makedirs(f"{P}/queries", exist_ok=True)
DAYS = re.compile(r"([+-])\s*(\d+)\s+days\b", re.I)
STOP_WORDS = {"where", "group", "order", "union", "limit", "having", "on", "join", "left", "inner", "intersect", "except", "window"}
def alias_derived(sql):
    """FROM ( ... ) 后面紧跟的不是别名时，在右括号后插入 dtN。返回 (新文本, 补了几个)。"""
    out, i, k = [], 0, 0
    low = sql.lower()
    for m in re.finditer(r"(\bfrom|,)\s*\(", low):   # FROM 后，或 FROM 列表里逗号后的 (select
        start = m.end() - 1                                   # 左括号位置
        if not re.match(r"\(\s*select\b", low[start:]): continue
        depth, j = 0, start
        while j < len(sql):
            if sql[j] == "(": depth += 1
            elif sql[j] == ")":
                depth -= 1
                if depth == 0: break
            j += 1
        nxt = re.match(r"\s*([A-Za-z_][A-Za-z0-9_]*)?", sql[j + 1:])
        word = (nxt.group(1) or "").lower()
        if word and word not in STOP_WORDS: continue          # 已有别名(含 as)
        k += 1
        out.append((j + 1, f" dt{k}"))
    for pos, ins in reversed(out): sql = sql[:pos] + ins + sql[pos:]
    return sql, k
rw = []
for seq, tpl, body in blocks:
    n = int(tpl)
    new, k = DAYS.subn(lambda m: f"{m.group(1)} interval {m.group(2)} day", body)
    if k: rw.append((n, f"days->interval day x{k}"))
    new, k = alias_derived(new)
    if k: rw.append((n, f"derived-table alias x{k}"))
    if n == 30:
        new, k = re.subn(r"\bc_last_review_date_sk\b", "c_last_review_date", new)
        if k: rw.append((n, f"c_last_review_date_sk->c_last_review_date x{k}"))
    open(f"{P}/queries/q{n:02d}.sql", "w").write(new.strip() + "\n")
with open(f"{P}/queries/REWRITES.tsv", "w") as f:
    for n, what in rw: f.write(f"q{n:02d}\t{what}\n")
print(f"{len(blocks)} queries; {len(rw)} rewrites (queries/REWRITES.tsv)")
sys.exit(0 if len(blocks) == 99 else 1)
