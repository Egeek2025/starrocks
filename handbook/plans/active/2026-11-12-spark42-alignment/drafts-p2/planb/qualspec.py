"""TPC-DS 资格认证查询：从规范 2.13 附录 B(pdftotext -layout 的文本)取资格认证参数，代入 kit 的 query_templates。
kit 2.13 的 dsqgen -QUALIFY Y 实测没有代入这些参数(q96 得到 t_hour = 8),答案集却是按它们生成的，所以自己代入。"""
import re
TITLE = re.compile(r"^\s*B\.(\d+)\s+query(\d+)\.tpl\)?\s*$", re.M)
ITEM = re.compile(r"([A-Z][A-Z_0-9]*)(?:\.(\d+))?\s*=\s*(.+?)(?=\s{2,}[A-Z][A-Z_0-9]*(?:\.\d+)?\s*=|\s*$)")

def parse_spec(text):
    """返回 {查询号: {(参数名, 序号): 值}};没写序号的当 1。"""
    out, marks = {}, list(TITLE.finditer(text))
    for k, m in enumerate(marks):
        body = text[m.end(): marks[k + 1].start() if k + 1 < len(marks) else len(text)]
        q = body.find("Qualification Substitution Parameters")
        if q < 0: continue
        vals = out.setdefault(int(m.group(1)), {})
        for line in body[q:].splitlines()[1:]:
            if "TPC Benchmark" in line: continue                       # 页脚
            line = line.replace("•", " ").strip()
            for it in ITEM.finditer(line):
                vals.setdefault((it.group(1), int(it.group(2) or 1)), it.group(3).strip())
    return out

DEFINE = re.compile(r"(?ims)^\s*define\s+(\w+)\s*=\s*(.*?);[^\n]*$")   # 可以跨行(query11 的 SELECTONE)
def _constant(expr):
    """规范没列的参数：模板里只有一个可能值时取它(random(95,95,uniform)、text({"x",1}))。"""
    m = re.fullmatch(r"random\(\s*(-?\d+)\s*,\s*(-?\d+)\s*,\s*\w+\s*\)", expr.strip())
    if m and m.group(1) == m.group(2): return m.group(1)
    m = re.fullmatch(r'text\(\s*\{\s*"([^"]*)"\s*,\s*\d+\s*\}\s*\)', expr.strip())
    if m: return m.group(1)
    m = re.fullmatch(r"(-?\d+)", expr.strip())
    return m.group(1) if m else None

def render(tpl, params):
    """返回 (SQL 文本, 没代入的参数名列表)。_LIMITA/_LIMITB 去掉,_LIMITC → limit <_LIMIT>(StarRocks 与 Spark 都用 LIMIT)。"""
    txt = re.sub(r"--[^\n]*", "", tpl)
    defs = {n.upper(): e for n, e in DEFINE.findall(txt)}
    body = DEFINE.sub("", txt)
    lim = (re.search(r"\d+", defs.get("_LIMIT", "100")) or re.search(r"\d+", "100")).group(0)
    missing = set()
    def sub(m):
        n, i = m.group(1).upper(), int(m.group(2) or 1)
        if n in ("_LIMITA", "_LIMITB", "_BEGIN", "_END"): return ""
        if n == "_LIMITC": return f"limit {lim}"
        if (n, i) in params: return params[(n, i)]
        c = _constant(defs.get(n, "")) if i == 1 else None
        if c is not None: return c
        missing.add(n); return m.group(0)
    return re.sub(r"\[(\w+)(?:\.(\d+))?\]", sub, body).strip(), sorted(missing)
