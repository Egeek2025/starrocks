# Analysis/runtime errors that must happen on both engines (error parity).
err_if_nonboolean ||| SELECT if(1,'a','b') v
err_slice_start_zero ||| SELECT slice(array(1,2,3),0,2) v
err_slice_neg_len ||| SELECT slice(array(1,2,3),1,-1) v
err_split_part_zero ||| SELECT split_part('a-b','-',0) v
err_named_struct_int ||| SELECT named_struct('a',1)[0] v
err_regexp_extract_group ||| SELECT regexp_extract('abc','([a-z])',2) v
# pmod rejects operand types Spark rejects: BOOLEAN, DATE and BINARY have no
# numeric coercion, so both engines raise DATATYPE_MISMATCH.
err_pmod_boolean ||| SELECT pmod(5,true) v
err_pmod_date ||| SELECT pmod(5, cast('2024-02-29' as date)) v
err_pmod_binary ||| SELECT pmod(5, cast('ab' as binary)) v
# Spark 3.5.2 has no session_user function (UNRESOLVED_ROUTINE); the Spark dialect
# rejects the parenthesized call as well, though the default dialect supports it.
err_session_user ||| SELECT session_user() v
# percentile_approx rejects what Spark rejects: a BOOLEAN child (DATATYPE_MISMATCH),
# a non-integral accuracy and a percentage outside [0, 1] (VALUE_OUT_OF_RANGE).
err_approx_percentile_boolean ||| SELECT percentile_approx(g > 0, 0.5) v FROM diff_t
err_approx_percentile_binary ||| SELECT percentile_approx(CAST(s AS BINARY), 0.5) v FROM diff_t
err_approx_percentile_acc_decimal ||| SELECT percentile_approx(g, 0.5, 10.5) v FROM diff_t
err_approx_percentile_acc_zero ||| SELECT percentile_approx(g, 0.5, 0) v FROM diff_t
err_approx_percentile_pct_range ||| SELECT percentile_approx(g, 1.5) v FROM diff_t
err_approx_percentile_pct_null ||| SELECT percentile_approx(g, NULL) v FROM diff_t
err_approx_percentile_pct_null_cast ||| SELECT percentile_approx(g, CAST(NULL AS DOUBLE)) v FROM diff_t
