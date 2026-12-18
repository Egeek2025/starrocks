#!/usr/bin/env python3
"""07-report.py 门禁结论的回归测试(第 30 批)。样本是 hpdev run7 的真实计时 testdata/run7-times.tsv
(sha256 b25f62d2c509...,2026-12-18 从 hpdev:/usr/local/devstack/tpcds-ab/run7/times.tsv 取回)。

run7 的缺陷:Spark 方言模式只有一个带方言的版本(v2)时，没有可比的版本，门禁结论里 legacy/ansi 的"总耗时比"是空的，
却仍判"门禁 通过"(all([]) 为真)。修复后：只有一个版本的模式写明"没有对照版本，总耗时比不适用",判"未判定",
报告末行的总判定是 INCOMPLETE,不是 PASS;有对照版本时照常算比值并与 GATE_RATIO 比较。

usage: python3 test_07_report.py      (本机即可,res/ 不需要:结果文件缺失时一致性按 both-error 计，不影响耗时比)
"""
import os, re, subprocess, sys, tempfile, unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SAMPLE = os.path.join(HERE, "testdata", "run7-times.tsv")


def run_report(times_lines, versions, spark_versions, baseline):
    with tempfile.TemporaryDirectory() as d:
        out, w = os.path.join(d, "out"), os.path.join(d, "w")
        os.makedirs(out); os.makedirs(w)
        with open(os.path.join(out, "times.tsv"), "w") as f:
            f.writelines(times_lines)
        env = dict(os.environ, OUT=out, W=w, VERSIONS_STR=" ".join(versions), BASELINE=baseline,
                   SPARK_DIALECT_STR=" ".join(spark_versions), MODES_STR="legacy ansi", GATE_RATIO="1.02",
                   FLAG_RATIO="1.05", FLAG_GAP_S="0.2", SCALE="100", NUM_TOL="1e-9",
                   PRE_legacy="set sql_dialect='spark'; set spark_version='3.5'; set spark_ansi_enabled=false; ",
                   PRE_ansi="set sql_dialect='spark'; set spark_version='4.2'; set spark_ansi_enabled=true; ",
                   REF_legacy="35", REF_ansi="42", REFLABEL_legacy="Spark 3.5.2", REFLABEL_ansi="Spark 4.2.0",
                   **{f"NAME_{v}": f"name of {v}" for v in versions})
        r = subprocess.run([sys.executable, os.path.join(HERE, "07-report.py")], env=env, capture_output=True, text=True)
        if r.returncode != 0:
            raise AssertionError(f"07-report.py rc={r.returncode}\n{r.stderr[-2000:]}")
        with open(os.path.join(out, "report.md")) as f:
            return f.read()


def gate_section(report):
    return report.split("## 门禁结论", 1)[1]


def gate_line(report, mode):
    return next(l for l in gate_section(report).splitlines() if l.startswith(f"- {mode}:"))


def scaled_copy(lines, src, dst, factor, modes):
    """the rows of version src in the given modes, renamed to dst, times multiplied by factor"""
    out = []
    for l in lines:
        f = l.rstrip("\n").split("\t")
        if f[1] == src and f[0] in modes:
            f[1] = dst
            f[4] = f"{float(f[4]) * factor:.3f}"
            out.append("\t".join(f) + "\n")
    return out


class Run7SingleDialectVersion(unittest.TestCase):
    """run7 as it ran: v0 (no dialect) and v2; the Spark modes have only v2"""

    @classmethod
    def setUpClass(cls):
        with open(SAMPLE) as f:
            cls.lines = f.readlines()
        cls.report = run_report(cls.lines, ["v0", "v2"], ["v2"], "v2")

    def test_native_ratio_is_computed_and_passes(self):
        line = gate_line(self.report, "native")
        self.assertRegex(line, r"v2/v0 = 1\.005\d")
        self.assertIn("门禁 通过", line)

    def test_spark_mode_without_a_comparison_is_not_passed(self):
        for mode in ("legacy", "ansi"):
            line = gate_line(self.report, mode)
            self.assertNotRegex(line, r"总耗时比 [;(]", f"{mode}: the ratio must not be empty: {line}")
            self.assertIn("没有对照版本", line)
            self.assertNotIn("门禁 通过", line, f"{mode}: no comparison must not pass: {line}")
            self.assertIn("未判定", line)

    def test_overall_verdict_is_incomplete(self):
        self.assertRegex(self.report.rstrip().splitlines()[-1], r"^GATE: INCOMPLETE")

    def test_performance_section_does_not_claim_a_gate_for_a_single_version(self):
        sec = self.report.split("## 2 Spark 方言 legacy", 1)[1].split("## 3 ", 1)[0]
        self.assertNotIn("门禁:v2/其他版本 均 <= 1.02", sec)
        self.assertIn("没有对照版本", sec)


class TwoDialectVersions(unittest.TestCase):
    """v0, a previous dialect release 'rel' and v2: the Spark modes compare v2 with rel"""

    @classmethod
    def setUpClass(cls):
        with open(SAMPLE) as f:
            cls.lines = f.readlines()

    def report_with(self, factor):
        extra = scaled_copy(self.lines, "v2", "rel", factor, ("native", "legacy", "ansi"))
        return run_report(self.lines + extra, ["v0", "rel", "v2"], ["rel", "v2"], "v2")

    def test_slower_release_candidate_fails(self):
        rep = self.report_with(0.97)            # rel 3% faster -> v2/rel ~ 1.031 > 1.02
        for mode in ("legacy", "ansi"):
            line = gate_line(rep, mode)
            m = re.search(r"v2/rel = (\d+\.\d+)", line)
            self.assertIsNotNone(m, line)
            self.assertGreater(float(m.group(1)), 1.02)
            self.assertIn("未通过", line)
        self.assertRegex(rep.rstrip().splitlines()[-1], r"^GATE: FAIL")

    def test_equal_release_candidate_passes(self):
        rep = self.report_with(1.0)
        for mode in ("native", "legacy", "ansi"):
            self.assertIn("门禁 通过", gate_line(rep, mode))
        self.assertRegex(rep.rstrip().splitlines()[-1], r"^GATE: PASS")


if __name__ == "__main__":
    unittest.main(verbosity=2)
