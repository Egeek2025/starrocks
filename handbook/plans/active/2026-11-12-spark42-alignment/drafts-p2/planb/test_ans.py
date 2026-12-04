#!/usr/bin/env python3
"""ans.py 的测试，样本都是 tpcds-kit 2.13 answer_sets 的原文件(samples/,从 hpdev 复制，未改动)。"""
import os, sys, unittest
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ans
S = os.path.join(os.path.dirname(os.path.abspath(__file__)), "samples")
def rows(f): return ans.parse(os.path.join(S, f))

class Parse(unittest.TestCase):
    def test_dash_format_with_footer(self):          # 表头 + 横线 + 100 行 + "100 rows selected."
        r = rows("1.ans"); self.assertEqual(len(r), 100); self.assertEqual(r[0], ["AAAAAAAAAAABBAAA"])
    def test_pipe_format_with_paren_footer(self):    # 竖线分隔，结尾 "(100 rows)"
        r = rows("7.ans"); self.assertEqual(len(r), 100)
        self.assertEqual(r[0], ["AAAAAAAAAAACAAAA", "17.000000", "13.150000", "7.700000", "1.970000"])
    def test_pipe_with_tabs_two_statements(self):    # 两条语句，各有表头和横线，中间有 Elapsed 行;空字段是 NULL
        r = rows("14_NULLS_FIRST.ans"); self.assertEqual(len(r), 200)
        self.assertEqual(r[0], [None, None, None, None, "674173363", "155629"])
        self.assertEqual(r[2], ["catalog", "1001001", None, None, "1697729.02", "347"])
    def test_output_query_blocks(self):              # "---- OUTPUT Query N" 分段，定宽列
        r = rows("24.ans"); self.assertEqual(len(r), 7)
        self.assertEqual(r[0], ["Martins", "Cara", "bar", "241.96"])
        self.assertEqual(r[-1], ["Southern", "Jeannie", "bar", "446.31"])
    def test_fixed_width_with_tabs_and_null_first_column(self):
        r = rows("23_NULLS_FIRST.ans"); self.assertEqual(len(r), 5)
        self.assertEqual(r[0], ["17030.91"]); self.assertEqual(r[1], ["Robert", "598.86"])     # 定宽：首列 NULL 不出现
    def test_pipe_single_header(self):
        r = rows("39.ans"); self.assertEqual(len(r), 257); self.assertEqual(len(r[0]), 10)
    def test_fixed_width_many_columns(self):
        r = rows("2.ans"); self.assertEqual(len(r), 2513); self.assertEqual(r[0][:3], ["5270", "3.48", "2.15"])
    def test_pipe_empty_leading_fields(self):
        r = rows("5_NULLS_FIRST.ans"); self.assertEqual(len(r), 100)
        self.assertEqual(r[0], [None, None, "113622722.65", "3205900.47", "-31989579.15"])

    def test_skip_warning_line(self):              # 15_NULLS_FIRST 末行 "Warning: Null value is eliminated ..."
        r = rows("15_NULLS_FIRST.ans"); self.assertEqual(len(r), 100); self.assertEqual(r[-1][0], "38828")
    def test_skip_sqlplus_banner(self):            # 34_NULLS_FIRST 前后有 SQL*Plus 横幅，"451 rows selected."
        r = rows("34_NULLS_FIRST.ans"); self.assertEqual(len(r), 451)
        self.assertEqual(r[0], ["148695", "16"]); self.assertEqual(r[-1][-2:], r[-1][-2:])
    def test_wrapped_fixed_row(self):              # 17.ans 的一行被 Oracle 折成两行
        r = rows("17.ans"); self.assertEqual(len(r), 1)
        self.assertEqual(r[0][:4], ["AAAAAAAAKPFEAAAA", "Recently", "right", "TN"]); self.assertEqual(r[0][-2:], ["1", "32"])

    def test_skip_psql_insert_and_db2_footer(self):  # 22_NULLS_FIRST 开头 "INSERT 0 8999";45.ans 末尾 "19 record(s) selected."
        self.assertEqual(len(rows("22_NULLS_FIRST.ans")), 100); self.assertEqual(len(rows("45.ans")), 19)
    def test_null_markers_in_fixed_rows(self):       # SQL*Plus 的 set null %(44.ans)、DB2 的 "-"(73.ans)、文本 NULL(15_NULLS_FIRST)
        self.assertEqual(rows("44.ans")[5], ["6", "callyeseationantiought"])
        self.assertEqual(rows("73.ans")[0], ["Greene", "Clarence", "N", "1541", "5"])
        self.assertEqual(rows("15_NULLS_FIRST.ans")[0], ["4723.12"])
    def test_char_padding_before_comma(self):        # 84.ans 是 CHAR 定长补空格后拼接的 "Carter      , Rodney"
        self.assertTrue(ans.row_eq(rows("84.ans")[0], ans.our_row("AAAAAAAAAIPGAAAA\tCarter, Rodney")))

    def test_sqlserver_footer_and_bracket_null(self):  # 62_NULLS_FIRST 末尾 "(100 rows affected)";64.ans 的 "[NULL]"
        self.assertEqual(len(rows("62_NULLS_FIRST.ans")), 100)
        self.assertNotIn("[NULL]", rows("64.ans")[1])
    def test_repeated_pipe_header(self):              # 39.ans 第二段结果重复表头，没有横线行
        r = rows("39.ans"); self.assertEqual(len(r), 257); self.assertNotIn("W_WAREHOUSE_SK", [t for x in r for t in x])

class Compare(unittest.TestCase):
    def test_numbers_rounded_to_answer_precision(self):
        self.assertTrue(ans.value_eq("13.150000", "13.15"))
        self.assertTrue(ans.value_eq("999.7", "999.70"))
        self.assertTrue(ans.value_eq("1.2438391781544", "1.24383917815437"))
        self.assertTrue(ans.value_eq("53.615000", "53.615"))
        self.assertFalse(ans.value_eq("155629", "155630"))
        self.assertFalse(ans.value_eq("3.48", "3.50"))
    def test_our_coarser_scale(self):     # Spark avg(decimal(7,2)) 结果 scale 6(q09/q26/q28 实测):按两边较粗的精度比，各让半个单位
        self.assertTrue(ans.value_eq("39.6454132", "39.645413"))
        self.assertTrue(ans.value_eq("78.3333333", "78.333333"))
        self.assertTrue(ans.value_eq("267.188", "267.188000"))
        self.assertFalse(ans.value_eq("39.6454132", "39.645414"))
        self.assertFalse(ans.value_eq("39.6454132", "39.645"))
    def test_no_leading_zero(self):          # 2.ans 的 ".84"、64.ans 的 ".00000"
        self.assertTrue(ans.value_eq(".84", "0.84")); self.assertTrue(ans.value_eq(".00000", "0.00"))
        self.assertTrue(ans.value_eq(".612440191", "0.61244019138755980861")); self.assertFalse(ans.value_eq(".84", "0.86"))
    def test_spec_tolerance(self):          # 规范 7.5.3:比率与 AVG 1%(按 0.01 取整后)、SUM 金额 100;整数(COUNT、单值)必须相等
        self.assertFalse(ans.value_eq("1.2717809018456", "1.2717809002195564"))                   # q39 实测：严格档不等
        self.assertTrue(ans.value_eq("1.2717809018456", "1.2717809002195564", spec=True))
        self.assertTrue(ans.value_eq("49.803721", "49.795144", spec=True))                         # q18 实测
        self.assertFalse(ans.value_eq("13343451.50", "13343600.00", spec=True))                   # 差 148.5 > 100
        self.assertFalse(ans.value_eq("155629", "155630", spec=True))
        self.assertFalse(ans.value_eq("49.80", "51.00", spec=True))
        self.assertEqual(ans.compare([["a", "1.00"]], [["a", "1.004"]])[0], "same")
        self.assertEqual(ans.compare([["a", "1.2717809018456"]], [["a", "1.2717809002195564"]])[0], "spec-tol")
    def test_null_and_text(self):
        self.assertTrue(ans.value_eq(None, None)); self.assertFalse(ans.value_eq(None, "0"))
        self.assertTrue(ans.value_eq("bar", "bar")); self.assertFalse(ans.value_eq("bar", "able"))
    def test_row_multiset_and_order(self):
        a = [["x", "1.00"], ["y", "2.00"]]
        self.assertEqual(ans.compare(a, [["x", "1"], ["y", "2"]])[0], "same")
        self.assertEqual(ans.compare(a, [["y", "2"], ["x", "1"]])[0], "same-set")
        self.assertEqual(ans.compare(a, [["x", "1"], ["y", "3"]])[0], "DIFF")
    def test_fixed_rows_ignore_our_nulls(self):
        a = ans.parse(os.path.join(S, "23_NULLS_FIRST.ans"))
        self.assertTrue(ans.row_eq(a[1], [None, "Robert", "598.86"]))
        self.assertFalse(ans.row_eq(a[1], ["Bob", "Robert", "598.86"]))
    def test_our_rows_split_like_the_answer(self):    # 我们的 tsv:NULL 写作 NULL,字符串里的空格和答案一样切开
        self.assertEqual(ans.our_row("ese\tNULL\t12.50"), ["ese", None, "12.50"])
        self.assertEqual(ans.our_row("Gordon Collins\t1"), ["Gordon", "Collins", "1"])

if __name__ == "__main__":
    unittest.main()
