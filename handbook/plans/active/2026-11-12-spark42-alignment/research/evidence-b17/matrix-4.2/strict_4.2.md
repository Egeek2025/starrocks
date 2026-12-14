# Strict comparison (sign of floating zeros, column types)

Generated: 2026-12-14T23:25:34.822777+00:00
Spark version: 4.2, ansi: false, policies: LEGACY, CORRECTED
Not covered by the allowlist; `normal` is the outcome of the regular comparison.

| kind | count |
|---|---|
| neg_zero | 8 |
| type | 78 |

## neg_zero (8)

| probe | group | policies | normal | detail |
|---|---|---|---|---|
| me_fl_zero_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"cells": [{"row": 0, "column": "v", "at": "value", "spark": "'-0.0'", "starrocks": "'0'"}], "count": 1}` |
| me_fl_negzero_least_const | matrix_edges | LEGACY,CORRECTED | pass | `{"cells": [{"row": 0, "column": "v", "at": "value", "spark": "'-0.0'", "starrocks": "'0'"}], "count": 1}` |
| me_fl_negzero_least_col | matrix_edges | LEGACY,CORRECTED | pass | `{"cells": [{"row": 0, "column": "v", "at": "value", "spark": "'-0.0'", "starrocks": "'0'"}], "count": 1}` |
| me_dbl_zero_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"cells": [{"row": 0, "column": "v", "at": "value", "spark": "'-0.0'", "starrocks": "'0'"}], "count": 1}` |
| me_dbl_negzero_least_const | matrix_edges | LEGACY,CORRECTED | pass | `{"cells": [{"row": 0, "column": "v", "at": "value", "spark": "'-0.0'", "starrocks": "'0'"}], "count": 1}` |
| me_dbl_negzero_least_col | matrix_edges | LEGACY,CORRECTED | pass | `{"cells": [{"row": 0, "column": "v", "at": "value", "spark": "'-0.0'", "starrocks": "'0'"}], "count": 1}` |
| me_str_zero_neg_col | matrix_edges | LEGACY,CORRECTED | pass | `{"cells": [{"row": 0, "column": "v", "at": "value", "spark": "'-0.0'", "starrocks": "'0'"}], "count": 1}` |
| me_str_zero_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"cells": [{"row": 0, "column": "v", "at": "value", "spark": "'-0.0'", "starrocks": "'0'"}], "count": 1}` |

## type (78)

| probe | group | policies | normal | detail |
|---|---|---|---|---|
| me_bi_zero_neg_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "bigint", "starrocks": "int", "starrocks_raw": "int"}]}` |
| me_bi_zero_add_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "bigint", "starrocks": "int", "starrocks_raw": "int"}]}` |
| me_bi_zero_sub_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "bigint", "starrocks": "int", "starrocks_raw": "int"}]}` |
| me_bi_zero_mul_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "bigint", "starrocks": "int", "starrocks_raw": "int"}]}` |
| me_bi_zero_mod_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "bigint", "starrocks": "int", "starrocks_raw": "int"}]}` |
| me_bi_zero_abs_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "bigint", "starrocks": "int", "starrocks_raw": "int"}]}` |
| me_fl_zero_neg_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_zero_neg_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_zero_add_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_zero_add_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_zero_sub_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_zero_sub_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_zero_mul_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_zero_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_negzero_neg_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_negzero_neg_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_negzero_add_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_negzero_add_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_negzero_sub_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_negzero_sub_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_negzero_mul_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_negzero_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_nan_neg_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_nan_neg_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_nan_add_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_nan_add_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_nan_sub_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_nan_sub_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_nan_mul_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_nan_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_posinf_neg_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_posinf_neg_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_posinf_add_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_posinf_add_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_posinf_sub_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_posinf_sub_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_posinf_mul_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_posinf_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_neginf_neg_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_neginf_neg_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_neginf_add_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_neginf_add_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_neginf_sub_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_neginf_sub_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_neginf_mul_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_neginf_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_null_neg_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_null_neg_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_null_add_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_null_add_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_null_sub_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_null_sub_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_null_mul_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_null_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_max_neg_const | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_max_neg_col | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_max_add_const | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_max_add_col | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_max_sub_const | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_max_sub_col | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_max_mul_const | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_max_mul_col | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_min_neg_const | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_min_neg_col | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_min_add_const | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_min_add_col | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_min_sub_const | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_min_sub_col | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_min_mul_const | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_min_mul_col | matrix_edges | LEGACY,CORRECTED | fail | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_tiny_neg_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_tiny_neg_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_tiny_add_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_tiny_add_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_tiny_sub_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_tiny_sub_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_tiny_mul_const | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |
| me_fl_tiny_mul_col | matrix_edges | LEGACY,CORRECTED | pass | `{"columns": [{"column": "v", "spark": "float", "starrocks": "double", "starrocks_raw": "double"}]}` |

## type_unavailable (0)

None.
