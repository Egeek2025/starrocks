# Release milestone item 3: known differences that are documented, not fixed
# (README.md "发布里程碑", audit-b25.md section 6.2). diff_edges rows: 3 nan, 4 posinf, 5 neginf.
#
# A DOUBLE or FLOAT product with a zero operand is 0.0 in StarRocks: the native multiplication returns 0 for a zero
# operand without multiplying (exprs/arithmetic_operation.h), so NaN * 0 and +-Infinity * 0 are 0.0, where Spark
# returns NaN (IEEE 754). Same cause as b16_nz_mul. Expected: Spark NaN in every column, StarRocks 0.0, in both
# versions and with ANSI mode on or off.
nz_nan_mul_zero ||| select id, cast(c_double * 0 as string), cast(c_double * 0.0D as string), cast(0.0D * c_double as string), cast(c_float * 0 as string), cast(cast('Infinity' as double) * 0 as string) from diff_edges where id in (3, 4, 5) order by id
