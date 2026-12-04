#!/usr/bin/env python3
"""qualspec.py 的测试：样本是规范 2.13 附录 B 的 pdftotext 原文摘录与 kit 的 query34.tpl。"""
import os, unittest, qualspec
S = os.path.join(os.path.dirname(os.path.abspath(__file__)), "samples")
SPEC = open(os.path.join(S, "spec-excerpt.txt")).read()

class ParseSpec(unittest.TestCase):
    def setUp(self): self.p = qualspec.parse_spec(SPEC)
    def test_indexed_and_unindexed(self):             # B.3:"MONTH.01=11"、"MANUFACT =128"(没有序号)
        self.assertEqual(self.p[3], {("MONTH", 1): "11", ("MANUFACT", 1): "128", ("AGGC", 1): "ss_ext_sales_price"})
    def test_multi_column_lines(self):                # B.8:一行五列 ZIP
        self.assertEqual(self.p[8][("ZIP", 1)], "24128"); self.assertEqual(self.p[8][("ZIP", 81)], "57834")
        self.assertEqual(self.p[8][("ZIP", 321)], "78668")
    def test_values_with_spaces_and_symbols(self):    # B.34
        self.assertEqual(self.p[34][("COUNTY_A", 1)], "Williamson County")
        self.assertEqual(self.p[34][("BPONE", 1)], ">10000"); self.assertEqual(self.p[34][("BPTWO", 1)], "Unknown")
    def test_unindexed_year(self):                    # B.60:"YEAR=1998"
        self.assertEqual(self.p[60][("YEAR", 1)], "1998")

    def test_title_with_stray_paren(self):            # B.14 的标题行原文是 "B.14 query14.tpl)"
        self.assertEqual(self.p[14], {("DAY", 1): "11", ("YEAR", 1): "1999"})

class Render(unittest.TestCase):
    def test_query34(self):
        sql, unresolved = qualspec.render(open(os.path.join(S, "query34.tpl")).read(), qualspec.parse_spec(SPEC)[34])
        self.assertEqual(unresolved, [])
        self.assertIn("hd_buy_potential = 'Unknown'", sql)
        self.assertIn("d_year in (1999,1999+1,1999+2)", sql.replace(" ", "").replace("in(", "in (").replace("d_yearin", "d_year in"))
        self.assertIn("'Williamson County'", sql)
        self.assertNotIn("define", sql.lower()); self.assertNotIn("[", sql)
    def test_multiline_define(self):                  # query11.tpl 的 SELECTONE= text(...) 跨两行
        sql, un = qualspec.render(open(os.path.join(S, "query11.tpl")).read(), qualspec.parse_spec(SPEC).get(11, {}) or
                                  {("YEAR", 1): "2001", ("SELECTONE", 1): "t_s_secyear.customer_preferred_cust_flag"})
        self.assertEqual(un, []); self.assertNotIn("define", sql.lower())
        self.assertIn("t_s_secyear.customer_preferred_cust_flag", sql)
    def test_fallback_constant_random(self):          # 规范没列、模板里取值只有一个的参数(q23 TOPPERCENT=random(95,95,uniform))
        sql, un = qualspec.render("define TOPPERCENT=random(95,95,uniform);\nselect [TOPPERCENT]/100.0 [_LIMITC];\n", {})
        self.assertEqual(un, []); self.assertIn("95/100.0", sql); self.assertIn("limit 100", sql)
    def test_unresolved_reported(self):
        self.assertEqual(qualspec.render("define X=random(1,9,uniform);\nselect [X];", {})[1], ["X"])

if __name__ == "__main__":
    unittest.main()
