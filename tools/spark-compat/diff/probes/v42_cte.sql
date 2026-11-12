# V5 / V7: CTE name resolution.
# V5: a WITH inside a CTE definition that redefines an outer CTE name: 3.5 raises
#     [AMBIGUOUS_ALIAS_IN_NESTED_CTE] (referenced or not); 4.2 lets the inner one win.
#     A WITH inside a plain subquery is fine on both.
# V7: CTE names differing only in case: 3.5 keeps the later one, 4.2 raises
#     [DUPLICATED_CTE_NAMES].  NATURAL JOIN column matching is case-insensitive on 4.2
#     only (3.5 treats A and a as different columns, i.e. a cross join).  SR's Spark
#     dialect has no NATURAL JOIN yet (a 3.5 gap), so v42_natural_join_* differ on the SR side.
# Expected values: handbook research/evidence-p1/expected.md "V5", "V7".
v42_cte_nested_same_name_ref ||| with t as (select 1 a), u as (with t as (select 2 a) select * from t) select * from u
v42_cte_nested_same_name_unref ||| with t as (select 1 a), u as (with t as (select 2 a) select 3 b) select * from u
v42_cte_subquery_same_name ||| with t as (select 1 a) select * from (with t as (select 2 a) select * from t)
v42_cte_dup_case ||| with t as (select 1 a), T as (select 2 a) select * from t
v42_cte_dup_case_upper_ref ||| with t as (select 1 a), T as (select 2 a) select * from T
v42_cte_dup_exact ||| with t as (select 1 a), t as (select 2 a) select * from t
v42_natural_join_case ||| select * from (select 1 A, 2 b) x natural join (select 1 a, 3 c) y
v42_natural_join_same_case ||| select * from (select 1 a, 2 b) x natural join (select 1 a, 3 c) y
