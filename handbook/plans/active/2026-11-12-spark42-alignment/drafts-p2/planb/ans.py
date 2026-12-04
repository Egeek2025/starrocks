#!/usr/bin/env python3
"""TPC-DS 2.13 答案集(tpcds-kit/answer_sets/*.ans)的解析与比对。格式按 samples/ 里的真文件写:
  - 两种排版:竖线分隔(表头一行，可能有横线行)，或定宽(表头 + 由 '-' 组成的横线行，列宽取横线的各段);
    文件里有被压缩成 tab 的空格，先按 8 列展开;
  - 跳过 psql 的 "INSERT 0 n"、Oracle 的 "Warning: ..."、SQL*Plus 横幅;DB2 的 "n record(s) selected."、SQL Server 的 "(n rows affected)" 是段尾;
    下一段结果重复同一个表头时(没有横线行)跳过;
  - 定宽行里的 NULL 写法(文本 NULL、SQL*Plus 的 %、DB2 的 -、[NULL])当 NULL 去掉;Oracle 把一行折成两行时接回去(规则见 parse);
  - 切词时逗号单独成词：答案里 CHAR 定长补空格后再拼接的 "Carter   , Rodney" 与我们的 "Carter, Rodney" 切法相同;
  - 一个文件可以有多段结果(多条语句):"---- OUTPUT Query N"、"N rows selected."、"(N rows)"、"Elapsed: ..." 之后重新开始;
    紧跟横线行的那一行是表头;一段开始的第一行也是表头;
  - 竖线格式里空字段是 NULL;定宽格式的列位置并不可靠(24.ans 的数据行和横线差一列)，所以定宽行只按空白切词，
    NULL 不出现，和它比的时候我们一侧的 NULL 也去掉(FixedRow)。
比对规则(写进报告):
  - 每个字段:NULL 只等于 NULL;非 NULL 字段按空白切成词，两边一样切(答案定宽列里的字符串和我们 tsv 里的字符串都会这样切);
  - 数值:按答案写出的小数位比较，差不超过最后一位的 1 个单位，或相对差不超过 1e-9;答案是整数而我们有小数时，差不超过 0.5;
    我们的小数位比答案少、且不少于 6 位时(Spark 的除法与 avg 结果 scale 是 6),按两边各让半个单位比;
  - 行:先按顺序逐行比，全部相等为 same;否则按多重集合比，全部配上为 same-set(顺序不同，多半是排序键相同的行);
    再按规范 7.5.3 的容差比(非整数按 0.01 取整后差不超过 1% 且不超过 100,整数必须相等),全部配上为 spec-tol;否则 DIFF。"""
import re
NUM = re.compile(r"^[-+]?(\d+(\.\d*)?|\.\d+)([eE][-+]?\d+)?$")     # 答案里有 ".84"(没有前导 0)
FOOT = re.compile(r"^(\(\d+ rows?\)|\(\d+ rows? affected\)|\d+ rows? selected\.?|\d+ record\(s\) selected\.|Elapsed:.*|-+\s*OUTPUT Query.*)$")
NOISE = re.compile(r"^(INSERT \d+ \d+|Warning: .*|SQL\*Plus: .*|Copyright \(c\).*|SQL>.*|Disconnected from .*|With the Partitioning.*|Advanced Analytics.*)$")
class FixedRow(list):
    """定宽格式的答案行：只有非 NULL 的词。"""
def _is_dash(s): return bool(s) and set(s) <= set("-| ") and "-" in s
NULLMARK = {"NULL", "%", "-", "[NULL]"}   # 答案里 NULL 的写法：文本 NULL、SQL*Plus 的 set null %、DB2 的 -、[NULL]
def words(s):
    """按空白切词，逗号单独成词：CHAR 定长补空格后的 "Carter   , Rodney" 和我们的 "Carter, Rodney" 切法一样。"""
    return re.findall(r"[^\s,]+|,", s)
def _toks(field):
    f = field.strip()
    return [None] if f == "" or f in NULLMARK else words(f)
def parse(path):
    lines = [l.rstrip("\n").expandtabs(8) for l in open(path, encoding="latin1")]
    content = [i for i, l in enumerate(lines) if l.strip()]
    nxt = {a: b for a, b in zip(content, content[1:])}
    rows, mode, last_seg, prev_len, header = [], None, 0, 0, None
    for i in content:
        line = lines[i]; s = line.strip()
        if NOISE.match(s): continue                                       # Oracle 的提示与 SQL*Plus 横幅
        if FOOT.match(s): mode = None; continue
        if _is_dash(s):
            if mode == "fixed?": mode = "fixed"
            last_seg = max(m.start() for m in re.finditer(r"-+", line))
            continue
        j = nxt.get(i)
        if mode is None or (j is not None and _is_dash(lines[j].strip())):
            mode = "pipe" if "|" in line else "fixed?"; header = line; continue          # 表头
        if line == header: continue                                       # 下一段重复的表头(39.ans 第二段没有横线行)
        if mode == "pipe":
            r = []
            for f in line.split("|"): r += _toks(f)
            rows.append(r)
        else:
            # Oracle 折行：上一行没写到最后一列就断了，本行以空白开头且比上一行短 → 接到上一行(17.ans)
            if rows and isinstance(rows[-1], FixedRow) and prev_len < last_seg and line[:1] == " " and len(line) < prev_len:
                rows[-1].extend(t for t in words(line) if t not in NULLMARK); continue
            rows.append(FixedRow(t for t in words(line) if t not in NULLMARK)); prev_len = len(line)
    return rows
def our_row(line):
    r = []
    for f in line.rstrip("\n").split("\t"):
        r += [None] if f in ("NULL", "\\N", "") else words(f)
    return r
def value_eq(a, b, spec=False):
    if a is None or b is None: return a is None and b is None
    if NUM.match(a) and NUM.match(b):
        fa, fb = float(a), float(b)
        if spec and ("." in a or "." in b):    # 规范 7.5.3:按 0.01 取整后差不超过 1%(比率、AVG),且不超过 100(SUM 金额)
            return abs(round(fa, 2) - round(fb, 2)) <= max(0.01, min(0.01 * abs(fa), 100)) + 1e-9
        d = len(a.split(".")[1]) if "." in a and "e" not in a.lower() else 0
        if d == 0: return fa == fb if "." not in b else abs(fa - fb) <= 0.5
        tol = max(10 ** -d * 1.000001, 1e-9 * abs(fa))
        e = len(b.split(".")[1]) if "." in b and "e" not in b.lower() else 0
        if e >= 6 and e < d:    # 我们的 scale 比答案粗：只认 Spark 除法/avg 的最小 scale 6 起，两边各让半个单位
            tol = max(tol, (10 ** -d + 10 ** -e) * 0.5 * 1.000001)
        return abs(fa - fb) <= tol
    return a == b
def row_eq(x, y, spec=False):
    if isinstance(x, FixedRow): y = [t for t in y if t is not None]
    return len(x) == len(y) and all(value_eq(a, b, spec) for a, b in zip(x, y))
def compare(ans_rows, our_rows):
    """返回 (类别, 说明)。类别:same / same-set / spec-tol(只在规范 7.5.3 的容差内相等，顺序不限)/ DIFF。"""
    if len(ans_rows) != len(our_rows):
        return "DIFF", f"rows {len(ans_rows)} vs {len(our_rows)}"
    if all(row_eq(x, y) for x, y in zip(ans_rows, our_rows)): return "same", ""
    left = _unmatched(ans_rows, our_rows, False)
    if not left: return "same-set", "order differs"
    if not _unmatched(ans_rows, our_rows, True):
        return "spec-tol", f"{len(left)} rows equal only within spec 7.5.3 tolerance, e.g. {left[0][:8]}"
    return "DIFF", f"{len(_unmatched(ans_rows, our_rows, True))} answer rows not matched, e.g. {_unmatched(ans_rows, our_rows, True)[0][:8]}"
def _unmatched(ans_rows, our_rows, spec):
    key = lambda r: tuple(t for t in r if t is not None and not NUM.match(t))
    pool = {}
    for k, y in enumerate(our_rows): pool.setdefault(key(y), []).append(k)
    unmatched = []
    for x in ans_rows:
        cand = pool.get(key(x), [])
        hit = next((k for k in cand if row_eq(x, our_rows[k], spec)), None)
        if hit is None: unmatched.append(x)
        else: cand.remove(hit)
    return unmatched
