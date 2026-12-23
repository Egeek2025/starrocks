#!/usr/bin/env python
# encoding: utf-8

# Copyright 2021-present StarRocks, Inc. All rights reserved.
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#

# The Spark dialect builtins (phase 2 batch 5a, G2b), moved out of functions.py, which appends this list
# to its vectorized_functions. The format and the fn_id rule are the ones of functions.py; the fn_ids are in the
# 400000-409999 block reserved for the Spark/Hive compatibility project.

vectorized_functions = [
    # Spark dialect alignment (B plan, see handbook/plans/active/2026-11-09-spark-function-alignment-execution.md).
    # The original functions stay registered and keep the StarRocks semantics; the FE maps a call to these names
    # only when the statement runs in the Spark dialect. 400010-400076 are inside the 400000-409999 block.
    [400010, 'spark_split_part', True, False, 'VARCHAR', ['VARCHAR', 'VARCHAR', 'INT'],
     'StringFunctions::spark_split_part'],
    [400011, 'spark_ceil', True, False, 'DECIMAL128', ['DECIMAL128'], 'MathFunctions::spark_ceil'],
    [400012, 'spark_floor', True, False, 'DECIMAL128', ['DECIMAL128'], 'MathFunctions::spark_floor'],
    [400013, 'spark_date_format', True, False, 'VARCHAR', ['DATETIME', 'VARCHAR'],
     'SparkDateFunctions::date_format'],
    [400014, 'spark_to_date', True, False, 'DATE', ['VARCHAR', 'VARCHAR', 'TINYINT'],
     'SparkDateFunctions::to_date'],
    [400015, 'spark_to_timestamp', True, False, 'DATETIME', ['VARCHAR', 'VARCHAR', 'TINYINT'],
     'SparkDateFunctions::to_timestamp'],
    [400016, 'spark_unix_timestamp', True, False, 'BIGINT', ['VARCHAR', 'VARCHAR', 'TINYINT'],
     'SparkDateFunctions::unix_timestamp'],
    [400017, 'spark_to_char', True, False, 'VARCHAR', ['DECIMAL128', 'VARCHAR'],
     'SparkNumberFormatFunctions::to_char'],
    # D1: Spark keeps NaN and +/-Infinity as values; the StarRocks functions replace them with NULL.
    [400018, 'spark_sqrt', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_sqrt'],
    [400019, 'spark_asin', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_asin'],
    [400020, 'spark_acos', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_acos'],
    [400021, 'spark_pow', True, False, 'DOUBLE', ['DOUBLE', 'DOUBLE'], 'MathFunctions::spark_pow'],
    [400022, 'spark_exp', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_exp'],
    [400023, 'spark_cot', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_cot'],
    [400024, 'spark_log2', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_log2'],
    [400025, 'spark_sin', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_sin'],
    [400026, 'spark_cos', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_cos'],
    [400027, 'spark_tan', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_tan'],
    [400028, 'spark_atan', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_atan'],
    [400029, 'spark_sinh', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_sinh'],
    [400030, 'spark_cosh', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_cosh'],
    [400031, 'spark_tanh', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_tanh'],
    [400032, 'spark_cbrt', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_cbrt'],
    [400033, 'spark_atan2', True, False, 'DOUBLE', ['DOUBLE', 'DOUBLE'], 'MathFunctions::spark_atan2'],
    [400034, 'spark_sign', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_sign'],
    [400035, 'spark_ceil_double', True, False, 'BIGINT', ['DOUBLE'], 'MathFunctions::spark_ceil_double'],
    [400036, 'spark_floor_double', True, False, 'BIGINT', ['DOUBLE'], 'MathFunctions::spark_floor_double'],
    [400037, 'spark_log', True, False, 'DOUBLE', ['DOUBLE', 'DOUBLE'], 'MathFunctions::spark_log'],
    # D1: the composite Spark-only functions run the Spark 3.5.2 formula in the backend instead of an
    # expression built from the checked StarRocks functions.
    [400038, 'spark_acosh', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_acosh'],
    [400039, 'spark_asinh', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_asinh'],
    [400040, 'spark_atanh', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_atanh'],
    [400041, 'spark_expm1', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_expm1'],
    [400042, 'spark_log1p', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_log1p'],
    [400043, 'spark_sec', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_sec'],
    [400044, 'spark_csc', True, False, 'DOUBLE', ['DOUBLE'], 'MathFunctions::spark_csc'],
    [400045, 'spark_hypot', True, False, 'DOUBLE', ['DOUBLE', 'DOUBLE'], 'MathFunctions::spark_hypot'],
    # months_between counts whole calendar months plus a fraction of a 31 day month; Spark's two argument
    # form rounds to 8 decimal places, the three argument form makes the rounding explicit.
    [400046, 'spark_months_between', True, False, 'DOUBLE', ['DATETIME', 'DATETIME'],
     'SparkDateFunctions::months_between'],
    [400047, 'spark_months_between', True, False, 'DOUBLE', ['DATETIME', 'DATETIME', 'BOOLEAN'],
     'SparkDateFunctions::months_between'],
    # CAST(string AS INT/BIGINT) in the Spark dialect follows Spark's UTF8String.toInt/toLong parser:
    # trim, optional sign, reject scientific notation, and (in the lenient form) truncate one fractional
    # part toward zero. The _ansi variants reject any fractional part and raise an error on invalid input
    # instead of returning NULL.
    [400048, 'spark_string_to_int', True, False, 'INT', ['VARCHAR'],
     'SparkStringFunctions::string_to_int'],
    [400049, 'spark_string_to_int_ansi', True, False, 'INT', ['VARCHAR'],
     'SparkStringFunctions::string_to_int_ansi'],
    [400050, 'spark_string_to_bigint', True, False, 'BIGINT', ['VARCHAR'],
     'SparkStringFunctions::string_to_bigint'],
    [400051, 'spark_string_to_bigint_ansi', True, False, 'BIGINT', ['VARCHAR'],
     'SparkStringFunctions::string_to_bigint_ansi'],
    # TINYINT/SMALLINT only need an ANSI variant: the lenient form reuses spark_string_to_int and lets the
    # enclosing TINYINT/SMALLINT cast return NULL out of range, while the ANSI form has to raise the error.
    [400052, 'spark_string_to_tinyint_ansi', True, False, 'TINYINT', ['VARCHAR'],
     'SparkStringFunctions::string_to_tinyint_ansi'],
    [400053, 'spark_string_to_smallint_ansi', True, False, 'SMALLINT', ['VARCHAR'],
     'SparkStringFunctions::string_to_smallint_ansi'],
    # pmod in the Spark dialect (handbook N-B1): one backend call, each argument evaluated once. The two
    # arguments and the result are the same type; a DECIMAL call uses one DECIMAL family for all three, the
    # precision/scale of each argument and of the result can differ.
    [400054, 'spark_pmod', True, False, 'TINYINT', ['TINYINT', 'TINYINT', 'TINYINT'], 'MathFunctions::spark_pmod<TYPE_TINYINT>'],
    [400055, 'spark_pmod', True, False, 'SMALLINT', ['SMALLINT', 'SMALLINT', 'TINYINT'], 'MathFunctions::spark_pmod<TYPE_SMALLINT>'],
    [400056, 'spark_pmod', True, False, 'INT', ['INT', 'INT', 'TINYINT'], 'MathFunctions::spark_pmod<TYPE_INT>'],
    [400057, 'spark_pmod', True, False, 'BIGINT', ['BIGINT', 'BIGINT', 'TINYINT'], 'MathFunctions::spark_pmod<TYPE_BIGINT>'],
    [400058, 'spark_pmod', True, False, 'FLOAT', ['FLOAT', 'FLOAT', 'TINYINT'], 'MathFunctions::spark_pmod<TYPE_FLOAT>'],
    [400059, 'spark_pmod', True, False, 'DOUBLE', ['DOUBLE', 'DOUBLE', 'TINYINT'], 'MathFunctions::spark_pmod<TYPE_DOUBLE>'],
    [400060, 'spark_pmod', True, False, 'DECIMAL32', ['DECIMAL32', 'DECIMAL32', 'TINYINT'],
     'MathFunctions::spark_pmod<TYPE_DECIMAL32>'],
    [400061, 'spark_pmod', True, False, 'DECIMAL64', ['DECIMAL64', 'DECIMAL64', 'TINYINT'],
     'MathFunctions::spark_pmod<TYPE_DECIMAL64>'],
    [400062, 'spark_pmod', True, False, 'DECIMAL128', ['DECIMAL128', 'DECIMAL128', 'TINYINT'],
     'MathFunctions::spark_pmod<TYPE_DECIMAL128>'],
    # unix_timestamp/to_unix_timestamp with one argument and from_unixtime in the Spark dialect (handbook
    # N-I1): no clamping to 0 before 1970 and no NULL for negative seconds; DST follows Java (ofLocal for
    # DATETIME, atStartOfDay for DATE).
    [400063, 'spark_unix_timestamp', True, False, 'BIGINT', ['DATETIME'],
     'SparkDateFunctions::unix_timestamp_datetime'],
    [400064, 'spark_unix_timestamp', True, False, 'BIGINT', ['DATE'], 'SparkDateFunctions::unix_timestamp_date'],
    [400065, 'spark_unix_timestamp', True, False, 'BIGINT', ['VARCHAR', 'TINYINT'],
     'SparkDateFunctions::unix_timestamp_default_format'],
    [400066, 'spark_from_unixtime', True, False, 'VARCHAR', ['BIGINT'], 'SparkDateFunctions::from_unixtime'],
    [400067, 'spark_from_unixtime', True, False, 'VARCHAR', ['BIGINT', 'VARCHAR'],
     'SparkDateFunctions::from_unixtime'],
    # upper/ucase and lower/lcase in the Spark dialect (handbook N-I3): the ICU mapping regardless of
    # lower_upper_support_utf8.
    [400068, 'spark_upper', True, False, 'VARCHAR', ['VARCHAR'], 'StringFunctions::spark_upper'],
    [400069, 'spark_lower', True, False, 'VARCHAR', ['VARCHAR'], 'StringFunctions::spark_lower'],
    # BOOLEAN to string in the Spark dialect (handbook N-I7): "true"/"false" instead of 1/0.
    [400070, 'spark_bool_to_string', True, False, 'VARCHAR', ['BOOLEAN'], 'SparkStringFunctions::bool_to_string'],
    # DOUBLE/FLOAT to string in the Spark dialect (handbook N-I8): java.lang.Double/Float.toString. The second
    # argument is the constant digit mode the FE fixes at analysis time (0 = Java 8-17 FloatingDecimal,
    # 1 = Java 19+ shortest); the FE must not constant-fold these calls with its own JVM.
    [400071, 'spark_double_to_string', True, False, 'VARCHAR', ['DOUBLE', 'TINYINT'],
     'SparkStringFunctions::double_to_string'],
    # CAST(DECIMAL AS integer) in the Spark dialect with ansi=false (handbook N-S4): truncate, then wrap to the
    # low bits of the target type. The FE widens DECIMAL32/64 to DECIMAL128 (lossless), like spark_ceil.
    [400072, 'spark_float_to_string', True, False, 'VARCHAR', ['FLOAT', 'TINYINT'],
     'SparkStringFunctions::float_to_string'],
    [400073, 'spark_decimal_to_tinyint', True, False, 'TINYINT', ['DECIMAL128'],
     'MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>'],
    [400074, 'spark_decimal_to_smallint', True, False, 'SMALLINT', ['DECIMAL128'],
     'MathFunctions::spark_decimal_to_integral<TYPE_SMALLINT>'],
    [400075, 'spark_decimal_to_int', True, False, 'INT', ['DECIMAL128'],
     'MathFunctions::spark_decimal_to_integral<TYPE_INT>'],
    [400076, 'spark_decimal_to_bigint', True, False, 'BIGINT', ['DECIMAL128'],
     'MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>'],
    # CAST(DATETIME AS integer) in the Spark dialect (spec phase 1 V1): the epoch seconds of the wall clock in the
    # session time zone, floored. The second argument is the constant null_on_overflow flag the FE fixes at analysis
    # time: false keeps the low bits of the seconds (Spark 3.5), true returns NULL out of range (Spark 4.2); the
    # BIGINT variant ignores it.
    [400077, 'spark_timestamp_to_tinyint', True, False, 'TINYINT', ['DATETIME', 'BOOLEAN'],
     'SparkDateFunctions::timestamp_to_integral<TYPE_TINYINT>'],
    [400078, 'spark_timestamp_to_smallint', True, False, 'SMALLINT', ['DATETIME', 'BOOLEAN'],
     'SparkDateFunctions::timestamp_to_integral<TYPE_SMALLINT>'],
    [400079, 'spark_timestamp_to_int', True, False, 'INT', ['DATETIME', 'BOOLEAN'],
     'SparkDateFunctions::timestamp_to_integral<TYPE_INT>'],
    [400080, 'spark_timestamp_to_bigint', True, False, 'BIGINT', ['DATETIME', 'BOOLEAN'],
     'SparkDateFunctions::timestamp_to_integral<TYPE_BIGINT>'],
    # split(str, regex, limit) with a positive constant limit (spec phase 1 V9a). legacy_truncate is the constant the
    # FE fixes at analysis time: it only matters for an empty regex, where Spark 3.5 returns the first limit single
    # characters and Spark 4.2 the first limit - 1 characters and the rest as the last element.
    [400081, 'spark_split', True, True, 'ARRAY_VARCHAR', ['VARCHAR', 'VARCHAR', 'INT', 'BOOLEAN'],
     'StringFunctions::spark_split', 'StringFunctions::regexp_extract_prepare', 'StringFunctions::regexp_close'],
    # shiftleft/shiftright/shiftrightunsigned (spec phase 1 V8): Java << >> >>> with the amount taken modulo the
    # width of the value (31 for INT, 63 for BIGINT).
    [400082, 'spark_shift_left', True, False, 'INT', ['INT', 'INT'], 'MathFunctions::spark_shift_left<TYPE_INT>'],
    [400083, 'spark_shift_left', True, False, 'BIGINT', ['BIGINT', 'INT'],
     'MathFunctions::spark_shift_left<TYPE_BIGINT>'],
    [400084, 'spark_shift_right', True, False, 'INT', ['INT', 'INT'], 'MathFunctions::spark_shift_right<TYPE_INT>'],
    [400085, 'spark_shift_right', True, False, 'BIGINT', ['BIGINT', 'INT'],
     'MathFunctions::spark_shift_right<TYPE_BIGINT>'],
    [400086, 'spark_shift_right_unsigned', True, False, 'INT', ['INT', 'INT'],
     'MathFunctions::spark_shift_right_unsigned<TYPE_INT>'],
    [400087, 'spark_shift_right_unsigned', True, False, 'BIGINT', ['BIGINT', 'INT'],
     'MathFunctions::spark_shift_right_unsigned<TYPE_BIGINT>'],
    # ===== phase 2, batch 3: Spark ANSI raising variants =====
    # The last TINYINT argument is the constant eval_mode (0 = ansi=false / LEGACY, 1 = ansi=true / ANSI,
    # 2 = the try_* form / TRY). In ANSI mode the BE raises the Spark error class; see
    # be/src/exprs/spark_errors.h for the mode semantics.
    [400088, 'spark_add', True, False, 'TINYINT', ['TINYINT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_add<TYPE_TINYINT>'],
    [400089, 'spark_add', True, False, 'SMALLINT', ['SMALLINT', 'SMALLINT', 'TINYINT'],
     'SparkMathFunctions::spark_add<TYPE_SMALLINT>'],
    [400090, 'spark_add', True, False, 'INT', ['INT', 'INT', 'TINYINT'],
     'SparkMathFunctions::spark_add<TYPE_INT>'],
    [400091, 'spark_add', True, False, 'BIGINT', ['BIGINT', 'BIGINT', 'TINYINT'],
     'SparkMathFunctions::spark_add<TYPE_BIGINT>'],
    [400092, 'spark_subtract', True, False, 'TINYINT', ['TINYINT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_subtract<TYPE_TINYINT>'],
    [400093, 'spark_subtract', True, False, 'SMALLINT', ['SMALLINT', 'SMALLINT', 'TINYINT'],
     'SparkMathFunctions::spark_subtract<TYPE_SMALLINT>'],
    [400094, 'spark_subtract', True, False, 'INT', ['INT', 'INT', 'TINYINT'],
     'SparkMathFunctions::spark_subtract<TYPE_INT>'],
    [400095, 'spark_subtract', True, False, 'BIGINT', ['BIGINT', 'BIGINT', 'TINYINT'],
     'SparkMathFunctions::spark_subtract<TYPE_BIGINT>'],
    [400096, 'spark_multiply', True, False, 'TINYINT', ['TINYINT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_multiply<TYPE_TINYINT>'],
    [400097, 'spark_multiply', True, False, 'SMALLINT', ['SMALLINT', 'SMALLINT', 'TINYINT'],
     'SparkMathFunctions::spark_multiply<TYPE_SMALLINT>'],
    [400098, 'spark_multiply', True, False, 'INT', ['INT', 'INT', 'TINYINT'],
     'SparkMathFunctions::spark_multiply<TYPE_INT>'],
    [400099, 'spark_multiply', True, False, 'BIGINT', ['BIGINT', 'BIGINT', 'TINYINT'],
     'SparkMathFunctions::spark_multiply<TYPE_BIGINT>'],
    [400100, 'spark_negate', True, False, 'TINYINT', ['TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_negate<TYPE_TINYINT>'],
    [400101, 'spark_negate', True, False, 'SMALLINT', ['SMALLINT', 'TINYINT'],
     'SparkMathFunctions::spark_negate<TYPE_SMALLINT>'],
    [400102, 'spark_negate', True, False, 'INT', ['INT', 'TINYINT'],
     'SparkMathFunctions::spark_negate<TYPE_INT>'],
    [400103, 'spark_negate', True, False, 'BIGINT', ['BIGINT', 'TINYINT'],
     'SparkMathFunctions::spark_negate<TYPE_BIGINT>'],
    [400104, 'spark_abs', True, False, 'TINYINT', ['TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_abs<TYPE_TINYINT>'],
    [400105, 'spark_abs', True, False, 'SMALLINT', ['SMALLINT', 'TINYINT'],
     'SparkMathFunctions::spark_abs<TYPE_SMALLINT>'],
    [400106, 'spark_abs', True, False, 'INT', ['INT', 'TINYINT'], 'SparkMathFunctions::spark_abs<TYPE_INT>'],
    [400107, 'spark_abs', True, False, 'BIGINT', ['BIGINT', 'TINYINT'],
     'SparkMathFunctions::spark_abs<TYPE_BIGINT>'],
    [400108, 'spark_divide', True, False, 'DOUBLE', ['DOUBLE', 'DOUBLE', 'TINYINT'],
     'SparkMathFunctions::spark_divide'],
    [400109, 'spark_int_divide', True, False, 'BIGINT', ['BIGINT', 'BIGINT', 'TINYINT'],
     'SparkMathFunctions::spark_int_divide'],
    [400110, 'spark_remainder', True, False, 'TINYINT', ['TINYINT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_TINYINT>'],
    [400111, 'spark_remainder', True, False, 'SMALLINT', ['SMALLINT', 'SMALLINT', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_SMALLINT>'],
    [400112, 'spark_remainder', True, False, 'INT', ['INT', 'INT', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_INT>'],
    [400113, 'spark_remainder', True, False, 'BIGINT', ['BIGINT', 'BIGINT', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_BIGINT>'],
    [400114, 'spark_remainder', True, False, 'FLOAT', ['FLOAT', 'FLOAT', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_FLOAT>'],
    [400115, 'spark_remainder', True, False, 'DOUBLE', ['DOUBLE', 'DOUBLE', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_DOUBLE>'],
    [400116, 'spark_remainder', True, False, 'DECIMAL32', ['DECIMAL32', 'DECIMAL32', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_DECIMAL32>'],
    [400117, 'spark_remainder', True, False, 'DECIMAL64', ['DECIMAL64', 'DECIMAL64', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_DECIMAL64>'],
    [400118, 'spark_remainder', True, False, 'DECIMAL128', ['DECIMAL128', 'DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::spark_remainder<TYPE_DECIMAL128>'],
    # DECIMAL + - * / in ANSI/TRY mode: the native DecimalBinaryFunction only returns NULL for an int128
    # overflow, so the FE wraps it with a check that also detects a result outside the DECIMAL(p, s)
    # precision (ANS raises, LEGACY/TRY turn that row NULL).
    [400119, 'spark_decimal_check', True, False, 'DECIMAL128',
     ['DECIMAL128', 'DECIMAL128', 'DECIMAL128', 'TINYINT'], 'SparkMathFunctions::decimal_check'],
    [400120, 'spark_decimal_div_check', True, False, 'DECIMAL128',
     ['DECIMAL128', 'DECIMAL128', 'DECIMAL128', 'TINYINT'], 'SparkMathFunctions::decimal_div_check'],
    # DECIMAL / and the DECIMAL + - * whose exact result needs more than 38 digits: the exact value is computed in
    # 256 bits and rounded HALF_UP to the Spark result type, which the FE pins as the return type. A result
    # outside that type is NULL in LEGACY/TRY and NUMERIC_VALUE_OUT_OF_RANGE in ANSI; a zero divisor is NULL in
    # LEGACY/TRY and DIVIDE_BY_ZERO in ANSI.
    [400153, 'spark_decimal_add', True, False, 'DECIMAL128', ['DECIMAL128', 'DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::decimal_add'],
    [400154, 'spark_decimal_subtract', True, False, 'DECIMAL128', ['DECIMAL128', 'DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::decimal_subtract'],
    [400155, 'spark_decimal_multiply', True, False, 'DECIMAL128', ['DECIMAL128', 'DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::decimal_multiply'],
    [400156, 'spark_decimal_divide', True, False, 'DECIMAL128', ['DECIMAL128', 'DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::decimal_divide'],
    # CAST(string AS DOUBLE/FLOAT/DECIMAL/DATE/TIMESTAMP/BOOLEAN) in ANSI mode and the try_* forms. The return
    # type of spark_string_to_decimal is overwritten by the FE with the cast target DECIMAL(p, s).
    [400121, 'spark_string_to_double', True, False, 'DOUBLE', ['VARCHAR', 'TINYINT'],
     'SparkStringFunctions::string_to_double'],
    [400122, 'spark_string_to_float', True, False, 'FLOAT', ['VARCHAR', 'TINYINT'],
     'SparkStringFunctions::string_to_float'],
    [400123, 'spark_string_to_decimal', True, False, 'DECIMAL128', ['VARCHAR', 'TINYINT'],
     'SparkStringFunctions::string_to_decimal'],
    [400124, 'spark_string_to_date', True, False, 'DATE', ['VARCHAR', 'TINYINT'],
     'SparkStringFunctions::string_to_date'],
    [400125, 'spark_string_to_timestamp', True, False, 'DATETIME', ['VARCHAR', 'TINYINT'],
     'SparkStringFunctions::string_to_timestamp'],
    [400126, 'spark_string_to_boolean', True, False, 'BOOLEAN', ['VARCHAR', 'TINYINT'],
     'SparkStringFunctions::string_to_boolean'],
    # CAST(integral-source AS TINYINT/SMALLINT/INT/BIGINT): LEGACY narrows Java style (wraps from a BIGINT and
    # saturates from DOUBLE/FLOAT), ANSI raises CAST_OVERFLOW, TRY returns NULL. The DECIMAL source is widened to
    # DECIMAL128 by the FE, like spark_decimal_to_*.
    [400127, 'spark_cast_integral', True, False, 'TINYINT', ['BIGINT', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_BIGINT>'],
    [400128, 'spark_cast_integral', True, False, 'SMALLINT', ['BIGINT', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_SMALLINT, TYPE_BIGINT>'],
    [400129, 'spark_cast_integral', True, False, 'INT', ['BIGINT', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_INT, TYPE_BIGINT>'],
    [400130, 'spark_cast_integral', True, False, 'BIGINT', ['BIGINT', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_BIGINT, TYPE_BIGINT>'],
    [400131, 'spark_cast_integral', True, False, 'TINYINT', ['DOUBLE', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DOUBLE>'],
    [400132, 'spark_cast_integral', True, False, 'SMALLINT', ['DOUBLE', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_SMALLINT, TYPE_DOUBLE>'],
    [400133, 'spark_cast_integral', True, False, 'INT', ['DOUBLE', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>'],
    [400134, 'spark_cast_integral', True, False, 'BIGINT', ['DOUBLE', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_BIGINT, TYPE_DOUBLE>'],
    [400135, 'spark_cast_integral', True, False, 'TINYINT', ['FLOAT', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_FLOAT>'],
    [400136, 'spark_cast_integral', True, False, 'SMALLINT', ['FLOAT', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_SMALLINT, TYPE_FLOAT>'],
    [400137, 'spark_cast_integral', True, False, 'INT', ['FLOAT', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_INT, TYPE_FLOAT>'],
    [400138, 'spark_cast_integral', True, False, 'BIGINT', ['FLOAT', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_BIGINT, TYPE_FLOAT>'],
    [400139, 'spark_cast_integral', True, False, 'TINYINT', ['DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DECIMAL128>'],
    [400140, 'spark_cast_integral', True, False, 'SMALLINT', ['DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_SMALLINT, TYPE_DECIMAL128>'],
    [400141, 'spark_cast_integral', True, False, 'INT', ['DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DECIMAL128>'],
    [400142, 'spark_cast_integral', True, False, 'BIGINT', ['DECIMAL128', 'TINYINT'],
     'SparkMathFunctions::cast_integral<TYPE_BIGINT, TYPE_DECIMAL128>'],
    [400143, 'spark_make_date', True, False, 'DATE', ['INT', 'INT', 'INT', 'TINYINT'],
     'SparkDateFunctions::make_date'],
    [400144, 'spark_parse_url', True, False, 'VARCHAR', ['VARCHAR', 'VARCHAR', 'TINYINT'],
     'SparkStringFunctions::parse_url'],
    [400145, 'spark_conv', True, False, 'VARCHAR', ['VARCHAR', 'TINYINT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::conv'],
    [400146, 'spark_round', True, False, 'TINYINT', ['TINYINT', 'INT', 'TINYINT'],
     'SparkMathFunctions::spark_round<TYPE_TINYINT>'],
    [400147, 'spark_round', True, False, 'SMALLINT', ['SMALLINT', 'INT', 'TINYINT'],
     'SparkMathFunctions::spark_round<TYPE_SMALLINT>'],
    [400148, 'spark_round', True, False, 'INT', ['INT', 'INT', 'TINYINT'],
     'SparkMathFunctions::spark_round<TYPE_INT>'],
    [400149, 'spark_round', True, False, 'BIGINT', ['BIGINT', 'INT', 'TINYINT'],
     'SparkMathFunctions::spark_round<TYPE_BIGINT>'],
    # Batch 9 (R1): the rounding kernels with a constant TINYINT rounding mode (0 HALF_UP, 1 HALF_EVEN, 2 CEILING,
    # 3 FLOOR; be/src/exprs/spark_rounding.h). spark_round(value, scale, mode, eval_mode) is bround of an integer (the
    # same function as the three argument form, which is HALF_UP); spark_decimal_round(value, scale, mode, error_style)
    # returns the RoundBase DECIMAL(p, s) the FE pins (round/bround/ceil/floor of a DECIMAL) and raises the error of
    # the Spark version (error_style 0: 3.5, 1: 4.2) when a 38 digit result does not fit; spark_double_round(value,
    # scale, mode, digit_mode) rounds the Java decimal form of a DOUBLE/FLOAT and keeps its type.
    [400157, 'spark_decimal_round', True, False, 'DECIMAL128', ['DECIMAL128', 'INT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_decimal_round'],
    [400158, 'spark_double_round', True, False, 'DOUBLE', ['DOUBLE', 'INT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_double_round<TYPE_DOUBLE>'],
    [400159, 'spark_double_round', True, False, 'FLOAT', ['FLOAT', 'INT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_double_round<TYPE_FLOAT>'],
    [400160, 'spark_round', True, False, 'TINYINT', ['TINYINT', 'INT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_round<TYPE_TINYINT>'],
    [400161, 'spark_round', True, False, 'SMALLINT', ['SMALLINT', 'INT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_round<TYPE_SMALLINT>'],
    [400162, 'spark_round', True, False, 'INT', ['INT', 'INT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_round<TYPE_INT>'],
    [400163, 'spark_round', True, False, 'BIGINT', ['BIGINT', 'INT', 'TINYINT', 'TINYINT'],
     'SparkMathFunctions::spark_round<TYPE_BIGINT>'],
    # Explicit numeric CAST to DECIMAL, spark_cast_decimal<SourceType>(value, INT p, INT s, TINYINT eval_mode)
    # -> DECIMAL128(p, s). The FE sets the return type to the cast target and routes the DECIMAL128, BIGINT and
    # DOUBLE sources here (a narrower integral source is cast to BIGINT first; p > 38 and the string/date/...
    # sources stay on the native cast). The value is rescaled to s with HALF_UP (a DOUBLE through its Java
    # decimal form); LEGACY/TRY return NULL when the result does not fit DECIMAL(p, s), ANSI raises
    # NUMERIC_VALUE_OUT_OF_RANGE.
    [400150, 'spark_cast_decimal', True, False, 'DECIMAL128', ['DECIMAL128', 'INT', 'INT', 'TINYINT'],
     'SparkMathFunctions::cast_decimal<TYPE_DECIMAL128>'],
    [400151, 'spark_cast_decimal', True, False, 'DECIMAL128', ['BIGINT', 'INT', 'INT', 'TINYINT'],
     'SparkMathFunctions::cast_decimal<TYPE_BIGINT>'],
    [400152, 'spark_cast_decimal', True, False, 'DECIMAL128', ['DOUBLE', 'INT', 'INT', 'TINYINT'],
     'SparkMathFunctions::cast_decimal<TYPE_DOUBLE>'],
    # Batch 13 (P0 functions, batch13-p0-functions.md): the backend functions that the Spark dialect calls for to_json,
    # format_number, encode and map_from_entries. The last TINYINT of spark_to_json/spark_format_number/spark_encode is
    # the constant version mode the FE writes at analysis time (0 Spark 3.5 on Java 17, 1 Spark 4.2 on Java 21, the
    # DigitMode of util/java_double_to_string.h, read by exprs/spark_digit_mode.h).
    [400164, 'spark_to_json', True, False, 'VARCHAR', ['ANY_STRUCT', 'TINYINT'], 'SparkJsonFunctions::to_json'],
    [400165, 'spark_to_json', True, False, 'VARCHAR', ['ANY_MAP', 'TINYINT'], 'SparkJsonFunctions::to_json'],
    [400166, 'spark_to_json', True, False, 'VARCHAR', ['ANY_ARRAY', 'TINYINT'], 'SparkJsonFunctions::to_json'],
    [400167, 'spark_format_number', True, False, 'VARCHAR', ['BIGINT', 'INT', 'TINYINT'],
     'SparkNumberFormatFunctions::format_number'],
    [400168, 'spark_format_number', True, False, 'VARCHAR', ['BIGINT', 'VARCHAR', 'TINYINT'],
     'SparkNumberFormatFunctions::format_number'],
    [400169, 'spark_format_number', True, False, 'VARCHAR', ['DOUBLE', 'INT', 'TINYINT'],
     'SparkNumberFormatFunctions::format_number'],
    [400170, 'spark_format_number', True, False, 'VARCHAR', ['DOUBLE', 'VARCHAR', 'TINYINT'],
     'SparkNumberFormatFunctions::format_number'],
    [400171, 'spark_format_number', True, False, 'VARCHAR', ['DECIMAL128', 'INT', 'TINYINT'],
     'SparkNumberFormatFunctions::format_number'],
    [400172, 'spark_format_number', True, False, 'VARCHAR', ['DECIMAL128', 'VARCHAR', 'TINYINT'],
     'SparkNumberFormatFunctions::format_number'],
    [400173, 'spark_encode', True, False, 'VARBINARY', ['VARCHAR', 'VARCHAR', 'TINYINT'],
     'SparkStringFunctions::encode'],
    [400174, 'spark_map_from_entries', True, False, 'ANY_MAP', ['ANY_ARRAY'], 'SparkMapFunctions::map_from_entries'],
    # Batch 15: the same function with the constant version mode (0 Spark 3.5, 1 Spark 4.2): Spark 4.2 normalizes a
    # -0.0 key of a FLOAT or DOUBLE map to 0.0. The one argument form stays for the views of batch 13 (Spark 3.5 rule).
    [400177, 'spark_map_from_entries', True, False, 'ANY_MAP', ['ANY_ARRAY', 'TINYINT'],
     'SparkMapFunctions::map_from_entries'],
    # A FLOAT value keeps its type to the backend, which widens it exactly like Spark's format(x.asInstanceOf[Float]):
    # a FLOAT constant cast to DOUBLE in the FE is folded to the decimal value (cast(0.1 as float) -> 0.1).
    [400175, 'spark_format_number', True, False, 'VARCHAR', ['FLOAT', 'INT', 'TINYINT'],
     'SparkNumberFormatFunctions::format_number'],
    [400176, 'spark_format_number', True, False, 'VARCHAR', ['FLOAT', 'VARCHAR', 'TINYINT'],
     'SparkNumberFormatFunctions::format_number'],
    # Batch 16 (batch16-leftovers.md): Spark's map() and map_from_arrays with the duplicate and NULL key checks of
    # map_from_entries, the constant version mode and whether the map() was all constants (Spark 4.2 folds such a map
    # with its -0.0 keys normalized); Spark's CAST of an ARRAY, MAP or STRUCT to STRING with the constant version mode.
    # 400178 was the DOUBLE spark_multiply of the first round, withdrawn for its cost (audit-b16.md 4.1); not reused.
    [400179, 'spark_map_from_arrays', True, False, 'ANY_MAP', ['ANY_ARRAY', 'ANY_ARRAY', 'TINYINT', 'BOOLEAN'],
     'SparkMapFunctions::map_from_arrays'],
    [400180, 'spark_complex_to_string', True, False, 'VARCHAR', ['ANY_ARRAY', 'TINYINT'],
     'SparkJsonFunctions::complex_to_string'],
    [400181, 'spark_complex_to_string', True, False, 'VARCHAR', ['ANY_MAP', 'TINYINT'],
     'SparkJsonFunctions::complex_to_string'],
    [400182, 'spark_complex_to_string', True, False, 'VARCHAR', ['ANY_STRUCT', 'TINYINT'],
     'SparkJsonFunctions::complex_to_string'],
    # Batch 18 (audit-b18.md): greatest/least of FLOAT/DOUBLE with Spark's ordering (NaN is the greatest, -0.0 equals
    # 0.0, a tie keeps the earlier argument); Java's DOUBLE to FLOAT narrowing for the FLOAT arithmetic (an overflow
    # is an infinity, where the native cast returns NULL); the epoch microseconds of a TIMESTAMP in the session time
    # zone for CAST(TIMESTAMP AS DOUBLE/FLOAT/DECIMAL).
    [400183, 'spark_greatest', True, False, 'FLOAT', ['FLOAT', '...'], 'SparkMathFunctions::spark_greatest<TYPE_FLOAT>'],
    [400184, 'spark_greatest', True, False, 'DOUBLE', ['DOUBLE', '...'],
     'SparkMathFunctions::spark_greatest<TYPE_DOUBLE>'],
    [400185, 'spark_least', True, False, 'FLOAT', ['FLOAT', '...'], 'SparkMathFunctions::spark_least<TYPE_FLOAT>'],
    [400186, 'spark_least', True, False, 'DOUBLE', ['DOUBLE', '...'], 'SparkMathFunctions::spark_least<TYPE_DOUBLE>'],
    [400187, 'spark_double_to_float', True, False, 'FLOAT', ['DOUBLE'], 'SparkMathFunctions::spark_double_to_float'],
    [400188, 'spark_timestamp_to_micros', True, False, 'BIGINT', ['DATETIME'],
     'SparkDateFunctions::timestamp_to_micros'],
    # Batch 21 (audit-b21.md S1-S5): the keys of Spark's NormalizeFloatingNumbers (-0.0 is 0.0, every NaN one value)
    # for the group by, DISTINCT, set operation, window partition, join, IN subquery and count(DISTINCT) keys of the
    # Spark dialect; the NOT IN subquery key with only NaN canonical; array_max/array_min with NaN the greatest value.
    [400189, 'spark_normalize_floating', True, False, 'FLOAT', ['FLOAT'],
     'SparkMathFunctions::spark_normalize_floating<TYPE_FLOAT>'],
    [400190, 'spark_normalize_floating', True, False, 'DOUBLE', ['DOUBLE'],
     'SparkMathFunctions::spark_normalize_floating<TYPE_DOUBLE>'],
    [400191, 'spark_float_key', True, False, 'BIGINT', ['FLOAT'], 'SparkMathFunctions::spark_float_key<TYPE_FLOAT>'],
    [400192, 'spark_float_key', True, False, 'BIGINT', ['DOUBLE'], 'SparkMathFunctions::spark_float_key<TYPE_DOUBLE>'],
    [400193, 'spark_float_naaj_key', True, False, 'BIGINT', ['FLOAT'],
     'SparkMathFunctions::spark_float_naaj_key<TYPE_FLOAT>'],
    [400194, 'spark_float_naaj_key', True, False, 'BIGINT', ['DOUBLE'],
     'SparkMathFunctions::spark_float_naaj_key<TYPE_DOUBLE>'],
    [400195, 'spark_array_max', True, False, 'FLOAT', ['ARRAY_FLOAT'], 'ArrayFunctions::spark_array_max<TYPE_FLOAT>'],
    [400196, 'spark_array_max', True, False, 'DOUBLE', ['ARRAY_DOUBLE'],
     'ArrayFunctions::spark_array_max<TYPE_DOUBLE>'],
    [400197, 'spark_array_min', True, False, 'FLOAT', ['ARRAY_FLOAT'], 'ArrayFunctions::spark_array_min<TYPE_FLOAT>'],
    [400198, 'spark_array_min', True, False, 'DOUBLE', ['ARRAY_DOUBLE'],
     'ArrayFunctions::spark_array_min<TYPE_DOUBLE>'],
    # Batch 22 (audit-b22.md): array_distinct (and array_union), array_intersect, array_except and arrays_overlap of a
    # FLOAT/DOUBLE array with the element equality of the Spark version (the last BOOLEAN constant: Spark 4.2, where
    # -0.0 is 0.0 and the output is normalized; every NaN one element in both); array_contains, array_position and
    # array_remove with -0.0 equal to 0.0 and NaN equal to NaN.
    [400199, 'spark_array_distinct', True, False, 'ARRAY_FLOAT', ['ARRAY_FLOAT', 'BOOLEAN'],
     'ArrayFunctions::spark_array_distinct<TYPE_FLOAT>'],
    [400200, 'spark_array_distinct', True, False, 'ARRAY_DOUBLE', ['ARRAY_DOUBLE', 'BOOLEAN'],
     'ArrayFunctions::spark_array_distinct<TYPE_DOUBLE>'],
    [400201, 'spark_array_intersect', True, False, 'ARRAY_FLOAT', ['ARRAY_FLOAT', 'ARRAY_FLOAT', 'BOOLEAN'],
     'ArrayFunctions::spark_array_intersect<TYPE_FLOAT>'],
    [400202, 'spark_array_intersect', True, False, 'ARRAY_DOUBLE', ['ARRAY_DOUBLE', 'ARRAY_DOUBLE', 'BOOLEAN'],
     'ArrayFunctions::spark_array_intersect<TYPE_DOUBLE>'],
    [400203, 'spark_array_except', True, False, 'ARRAY_FLOAT', ['ARRAY_FLOAT', 'ARRAY_FLOAT', 'BOOLEAN'],
     'ArrayFunctions::spark_array_except<TYPE_FLOAT>'],
    [400204, 'spark_array_except', True, False, 'ARRAY_DOUBLE', ['ARRAY_DOUBLE', 'ARRAY_DOUBLE', 'BOOLEAN'],
     'ArrayFunctions::spark_array_except<TYPE_DOUBLE>'],
    [400205, 'spark_arrays_overlap', True, False, 'BOOLEAN', ['ARRAY_FLOAT', 'ARRAY_FLOAT', 'BOOLEAN'],
     'ArrayFunctions::spark_arrays_overlap<TYPE_FLOAT>'],
    [400206, 'spark_arrays_overlap', True, False, 'BOOLEAN', ['ARRAY_DOUBLE', 'ARRAY_DOUBLE', 'BOOLEAN'],
     'ArrayFunctions::spark_arrays_overlap<TYPE_DOUBLE>'],
    [400207, 'spark_array_contains', True, False, 'BOOLEAN', ['ARRAY_FLOAT', 'FLOAT'],
     'ArrayFunctions::spark_array_contains<TYPE_FLOAT>'],
    [400208, 'spark_array_contains', True, False, 'BOOLEAN', ['ARRAY_DOUBLE', 'DOUBLE'],
     'ArrayFunctions::spark_array_contains<TYPE_DOUBLE>'],
    [400209, 'spark_array_position', True, False, 'INT', ['ARRAY_FLOAT', 'FLOAT'],
     'ArrayFunctions::spark_array_position<TYPE_FLOAT>'],
    [400210, 'spark_array_position', True, False, 'INT', ['ARRAY_DOUBLE', 'DOUBLE'],
     'ArrayFunctions::spark_array_position<TYPE_DOUBLE>'],
    [400211, 'spark_array_remove', True, False, 'ARRAY_FLOAT', ['ARRAY_FLOAT', 'FLOAT'],
     'ArrayFunctions::spark_array_remove<TYPE_FLOAT>'],
    [400212, 'spark_array_remove', True, False, 'ARRAY_DOUBLE', ['ARRAY_DOUBLE', 'DOUBLE'],
     'ArrayFunctions::spark_array_remove<TYPE_DOUBLE>'],
    # Batch 29 (audit-b29.md): the date patterns of Spark's default time parser policies (DateTimeFormatter). The
    # TINYINT before the eval_mode is the policy: 1 CORRECTED, 2 EXCEPTION, plus 4 for Spark 4.2.
    [400213, 'spark_date_format', True, False, 'VARCHAR', ['DATETIME', 'VARCHAR', 'TINYINT'],
     'SparkDateFunctions::date_format'],
    [400214, 'spark_to_date', True, False, 'DATE', ['VARCHAR', 'VARCHAR', 'TINYINT', 'TINYINT'],
     'SparkDateFunctions::to_date'],
    [400215, 'spark_to_timestamp', True, False, 'DATETIME', ['VARCHAR', 'VARCHAR', 'TINYINT', 'TINYINT'],
     'SparkDateFunctions::to_timestamp'],
    [400216, 'spark_unix_timestamp', True, False, 'BIGINT', ['VARCHAR', 'VARCHAR', 'TINYINT', 'TINYINT'],
     'SparkDateFunctions::unix_timestamp'],
    [400217, 'spark_from_unixtime', True, False, 'VARCHAR', ['BIGINT', 'VARCHAR', 'TINYINT'],
     'SparkDateFunctions::from_unixtime'],
    # Batch 33 (audit-b33-fix2.md P31-109): Spark's order of two ARRAY or STRUCT values with NULL elements (-1, 0, 1),
    # and the key of such a value whose bytes are equal exactly when the values are. The FE casts both arguments to one
    # type first and never passes another type.
    [400218, 'spark_complex_compare', True, False, 'TINYINT', ['ANY_ELEMENT', 'ANY_ELEMENT'],
     'SparkMathFunctions::spark_complex_compare'],
    [400219, 'spark_complex_key', True, True, 'VARCHAR', ['ANY_ELEMENT'], 'SparkMathFunctions::spark_complex_key'],
    # Batch 33 (audit-b33-fix3.md P31-116): the value with every FLOAT/DOUBLE inside it normalized (-0.0 is 0.0, one NaN)
    [400220, 'spark_complex_normalize', True, False, 'ANY_ELEMENT', ['ANY_ELEMENT'],
     'SparkMathFunctions::spark_complex_normalize'],
]
