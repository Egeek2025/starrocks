// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.starrocks.connector.parser.spark.function;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * The functions that Spark 4.2.0 registers and Spark 3.5.2 does not (handbook research/evidence-v42/
 * R2-functions-grammar.md, table A1 and the three new table valued functions), except {@code session_user}, which
 * the dialect implements for Spark 4.2. A call to one of them in a Spark 4.2 statement is rejected with
 * {@code Spark 4.2 function is not supported yet: <name>} unless the dialect already has a rule or a rejection reason
 * for the name (for example {@code try_mod} and {@code percentile_cont}); in a Spark 3.5 statement nothing changes
 * (the name is an unresolved routine there, as in Spark 3.5).
 *
 * <p>The list holds the registered names as R2 prints them, including the operators {@code <<}, {@code >>} and
 * {@code >>>} and the virtual {@code between}, which are never function call names; they keep the count equal to R2.
 */
public final class Spark42NewFunctions {
    /** The size of the list: the 133 names of table A1 and the 3 table valued functions, minus session_user. */
    public static final int COUNT = 135;

    private static final Set<String> NAMES = Collections.unmodifiableSet(new TreeSet<>(Arrays.asList(
            "<<", ">>", ">>>", "approx_top_k", "approx_top_k_accumulate", "approx_top_k_combine",
            "approx_top_k_estimate", "between", "bitmap_and_agg", "collate", "collation", "collations",
            "current_path", "current_time", "dayname", "from_avro", "from_protobuf", "from_xml",
            "is_valid_utf8", "is_valid_variant", "is_variant_null", "kll_merge_agg_bigint",
            "kll_merge_agg_double", "kll_merge_agg_float", "kll_sketch_agg_bigint", "kll_sketch_agg_double",
            "kll_sketch_agg_float", "kll_sketch_get_n_bigint", "kll_sketch_get_n_double",
            "kll_sketch_get_n_float", "kll_sketch_get_quantile_bigint", "kll_sketch_get_quantile_double",
            "kll_sketch_get_quantile_float", "kll_sketch_get_rank_bigint", "kll_sketch_get_rank_double",
            "kll_sketch_get_rank_float", "kll_sketch_merge_bigint", "kll_sketch_merge_double",
            "kll_sketch_merge_float", "kll_sketch_to_string_bigint", "kll_sketch_to_string_double",
            "kll_sketch_to_string_float", "listagg", "make_time", "make_valid_utf8", "measure", "monthname",
            "nullifzero", "parse_json", "percentile_cont", "percentile_disc", "quote", "randstr",
            "schema_of_avro", "schema_of_variant", "schema_of_variant_agg", "schema_of_xml", "st_asbinary",
            "st_geogfromwkb", "st_geomfromwkb", "st_setsrid", "st_srid", "string_agg", "theta_difference",
            "theta_intersection", "theta_intersection_agg", "theta_sketch_agg", "theta_sketch_estimate",
            "theta_union", "theta_union_agg", "time", "time_bucket", "time_diff", "time_from_micros",
            "time_from_millis", "time_from_seconds", "time_to_micros", "time_to_millis", "time_to_seconds",
            "time_trunc", "to_avro", "to_protobuf", "to_time", "to_variant_object", "to_xml",
            "try_make_interval", "try_make_timestamp", "try_make_timestamp_ltz", "try_make_timestamp_ntz",
            "try_mod", "try_parse_json", "try_parse_url", "try_reflect", "try_to_date", "try_to_time",
            "try_url_decode", "try_validate_utf8", "try_variant_get", "tuple_difference_double",
            "tuple_difference_integer", "tuple_difference_theta_double", "tuple_difference_theta_integer",
            "tuple_intersection_agg_double", "tuple_intersection_agg_integer", "tuple_intersection_double",
            "tuple_intersection_integer", "tuple_intersection_theta_double",
            "tuple_intersection_theta_integer", "tuple_sketch_agg_double", "tuple_sketch_agg_integer",
            "tuple_sketch_estimate_double", "tuple_sketch_estimate_integer", "tuple_sketch_summary_double",
            "tuple_sketch_summary_integer", "tuple_sketch_theta_double", "tuple_sketch_theta_integer",
            "tuple_union_agg_double", "tuple_union_agg_integer", "tuple_union_double", "tuple_union_integer",
            "tuple_union_theta_double", "tuple_union_theta_integer", "uniform", "validate_utf8",
            "variant_explode", "variant_explode_outer", "variant_get", "vector_avg",
            "vector_cosine_similarity", "vector_inner_product", "vector_l2_distance", "vector_norm",
            "vector_normalize", "vector_sum", "zeroifnull"
    )));

    private Spark42NewFunctions() {
    }

    public static boolean isNewFunction(String sparkName) {
        return sparkName != null && NAMES.contains(sparkName.toLowerCase(Locale.ROOT));
    }

    /** The names, sorted. */
    public static Set<String> names() {
        return NAMES;
    }

    /** The error message of a call in a Spark 4.2 statement. */
    public static String unsupportedMessage(String sparkName) {
        return "Spark 4.2 function is not supported yet: " + sparkName;
    }
}
