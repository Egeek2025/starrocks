# R2 Spark 4.2.0 相对 3.5.2：函数注册表与语法差异

基线：v3.5.2（commit bb7846dd）→ v4.2.0（commit 32f72996）。只读取 git show/diff/grep，未 checkout，未改 /home/app/workspaces/spark。

文件副本（仅调查用）：`/tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/s42/`（fr352.scala、fr420.scala、e352.json、e420.json、l352.json、l420.json、gram.json、newkw.json、各表达式类源码副本）。

## A1 4.2.0 新增 SQL 函数

- `expressions` 映射新增名字：133 个（不含别名判定，别名以独立 registration 计）。
- `logicalPlans`（表值函数）新增：3 个：collations, variant_explode, variant_explode_outer。
- 注：`when` 与 `struct` 不在 `expression[...]` 形式里，而是 `CaseWhen.registryEntry` / `CreateStruct.registryEntry`（两版都有，`when` 见下文 A3），解析脚本未覆盖的注册方式已人工补核。

| 函数名 | 注册（4.2.0 FunctionRegistry.scala） |
|---|---|
| `<<` | `expression[ShiftLeft]("<<", true, Some("4.0.0"))` |
| `>>` | `expression[ShiftRight](">>", true, Some("4.0.0"))` |
| `>>>` | `expression[ShiftRightUnsigned](">>>", true, Some("4.0.0"))` |
| `approx_top_k` | `expression[ApproxTopK]("approx_top_k")` |
| `approx_top_k_accumulate` | `expression[ApproxTopKAccumulate]("approx_top_k_accumulate")` |
| `approx_top_k_combine` | `expression[ApproxTopKCombine]("approx_top_k_combine")` |
| `approx_top_k_estimate` | `expression[ApproxTopKEstimate]("approx_top_k_estimate")` |
| `between` | `expression[Between]("between")` |
| `bitmap_and_agg` | `expression[BitmapAndAgg]("bitmap_and_agg")` |
| `collate` | `expressionBuilder("collate", CollateExpressionBuilder)` |
| `collation` | `expression[Collation]("collation")` |
| `current_path` | `expression[CurrentPath]("current_path", true, Some("4.2.0"))` |
| `current_time` | `expression[CurrentTime]("current_time")` |
| `dayname` | `expression[DayName]("dayname")` |
| `from_avro` | `expression[FromAvro]("from_avro")` |
| `from_protobuf` | `expression[FromProtobuf]("from_protobuf")` |
| `from_xml` | `expression[XmlToStructs]("from_xml")` |
| `is_valid_utf8` | `expression[IsValidUTF8]("is_valid_utf8")` |
| `is_valid_variant` | `expression[IsValidVariant]("is_valid_variant")` |
| `is_variant_null` | `expression[IsVariantNull]("is_variant_null")` |
| `kll_merge_agg_bigint` | `expression[KllMergeAggBigint]("kll_merge_agg_bigint")` |
| `kll_merge_agg_double` | `expression[KllMergeAggDouble]("kll_merge_agg_double")` |
| `kll_merge_agg_float` | `expression[KllMergeAggFloat]("kll_merge_agg_float")` |
| `kll_sketch_agg_bigint` | `expression[KllSketchAggBigint]("kll_sketch_agg_bigint")` |
| `kll_sketch_agg_double` | `expression[KllSketchAggDouble]("kll_sketch_agg_double")` |
| `kll_sketch_agg_float` | `expression[KllSketchAggFloat]("kll_sketch_agg_float")` |
| `kll_sketch_get_n_bigint` | `expression[KllSketchGetNBigint]("kll_sketch_get_n_bigint")` |
| `kll_sketch_get_n_double` | `expression[KllSketchGetNDouble]("kll_sketch_get_n_double")` |
| `kll_sketch_get_n_float` | `expression[KllSketchGetNFloat]("kll_sketch_get_n_float")` |
| `kll_sketch_get_quantile_bigint` | `expression[KllSketchGetQuantileBigint]("kll_sketch_get_quantile_bigint")` |
| `kll_sketch_get_quantile_double` | `expression[KllSketchGetQuantileDouble]("kll_sketch_get_quantile_double")` |
| `kll_sketch_get_quantile_float` | `expression[KllSketchGetQuantileFloat]("kll_sketch_get_quantile_float")` |
| `kll_sketch_get_rank_bigint` | `expression[KllSketchGetRankBigint]("kll_sketch_get_rank_bigint")` |
| `kll_sketch_get_rank_double` | `expression[KllSketchGetRankDouble]("kll_sketch_get_rank_double")` |
| `kll_sketch_get_rank_float` | `expression[KllSketchGetRankFloat]("kll_sketch_get_rank_float")` |
| `kll_sketch_merge_bigint` | `expression[KllSketchMergeBigint]("kll_sketch_merge_bigint")` |
| `kll_sketch_merge_double` | `expression[KllSketchMergeDouble]("kll_sketch_merge_double")` |
| `kll_sketch_merge_float` | `expression[KllSketchMergeFloat]("kll_sketch_merge_float")` |
| `kll_sketch_to_string_bigint` | `expression[KllSketchToStringBigint]("kll_sketch_to_string_bigint")` |
| `kll_sketch_to_string_double` | `expression[KllSketchToStringDouble]("kll_sketch_to_string_double")` |
| `kll_sketch_to_string_float` | `expression[KllSketchToStringFloat]("kll_sketch_to_string_float")` |
| `listagg` | `expression[ListAgg]("listagg")` |
| `make_time` | `expression[MakeTime]("make_time")` |
| `make_valid_utf8` | `expression[MakeValidUTF8]("make_valid_utf8")` |
| `measure` | `expression[Measure]("measure")` |
| `monthname` | `expression[MonthName]("monthname")` |
| `nullifzero` | `expression[NullIfZero]("nullifzero")` |
| `parse_json` | `expressionBuilder("parse_json", ParseJsonExpressionBuilder)` |
| `percentile_cont` | `expressionBuilder("percentile_cont", PercentileContBuilder)` |
| `percentile_disc` | `expressionBuilder("percentile_disc", PercentileDiscBuilder)` |
| `quote` | `expression[Quote]("quote")` |
| `randstr` | `expression[RandStr]("randstr")` |
| `schema_of_avro` | `expression[SchemaOfAvro]("schema_of_avro")` |
| `schema_of_variant` | `expression[SchemaOfVariant]("schema_of_variant")` |
| `schema_of_variant_agg` | `expression[SchemaOfVariantAgg]("schema_of_variant_agg")` |
| `schema_of_xml` | `expression[SchemaOfXml]("schema_of_xml")` |
| `session_user` | `expression[CurrentUser]("session_user", true, Some("4.0.0"))` |
| `st_asbinary` | `expression[ST_AsBinary]("st_asbinary")` |
| `st_geogfromwkb` | `expression[ST_GeogFromWKB]("st_geogfromwkb")` |
| `st_geomfromwkb` | `expression[ST_GeomFromWKB]("st_geomfromwkb")` |
| `st_setsrid` | `expression[ST_SetSrid]("st_setsrid")` |
| `st_srid` | `expression[ST_Srid]("st_srid")` |
| `string_agg` | `expression[ListAgg]("string_agg", setAlias = true)` |
| `theta_difference` | `expression[ThetaDifference]("theta_difference")` |
| `theta_intersection` | `expression[ThetaIntersection]("theta_intersection")` |
| `theta_intersection_agg` | `expression[ThetaIntersectionAgg]("theta_intersection_agg")` |
| `theta_sketch_agg` | `expression[ThetaSketchAgg]("theta_sketch_agg")` |
| `theta_sketch_estimate` | `expression[ThetaSketchEstimate]("theta_sketch_estimate")` |
| `theta_union` | `expression[ThetaUnion]("theta_union")` |
| `theta_union_agg` | `expression[ThetaUnionAgg]("theta_union_agg")` |
| `time` | `castAlias("time", TimeType())` |
| `time_bucket` | `expressionBuilder("time_bucket", TimeBucketExpressionBuilder)` |
| `time_diff` | `expression[TimeDiff]("time_diff")` |
| `time_from_micros` | `expression[TimeFromMicros]("time_from_micros")` |
| `time_from_millis` | `expression[TimeFromMillis]("time_from_millis")` |
| `time_from_seconds` | `expression[TimeFromSeconds]("time_from_seconds")` |
| `time_to_micros` | `expression[TimeToMicros]("time_to_micros")` |
| `time_to_millis` | `expression[TimeToMillis]("time_to_millis")` |
| `time_to_seconds` | `expression[TimeToSeconds]("time_to_seconds")` |
| `time_trunc` | `expression[TimeTrunc]("time_trunc")` |
| `to_avro` | `expression[ToAvro]("to_avro")` |
| `to_protobuf` | `expression[ToProtobuf]("to_protobuf")` |
| `to_time` | `expression[ToTime]("to_time")` |
| `to_variant_object` | `expression[ToVariantObject]("to_variant_object")` |
| `to_xml` | `expression[StructsToXml]("to_xml")` |
| `try_make_interval` | `expression[TryMakeInterval]("try_make_interval")` |
| `try_make_timestamp` | `expressionBuilder("try_make_timestamp", TryMakeTimestampExpressionBuilder)` |
| `try_make_timestamp_ltz` | `expressionBuilder( "try_make_timestamp_ltz", TryMakeTimestampLTZExpressionBuilder, setAlias = true)` |
| `try_make_timestamp_ntz` | `expressionBuilder( "try_make_timestamp_ntz", TryMakeTimestampNTZExpressionBuilder, setAlias = true)` |
| `try_mod` | `expression[TryMod]("try_mod")` |
| `try_parse_json` | `expressionBuilder("try_parse_json", TryParseJsonExpressionBuilder)` |
| `try_parse_url` | `expression[TryParseUrl]("try_parse_url")` |
| `try_reflect` | `expression[TryReflect]("try_reflect")` |
| `try_to_date` | `expressionBuilder("try_to_date", TryToDateExpressionBuilder, setAlias = true)` |
| `try_to_time` | `expressionBuilder("try_to_time", TryToTimeExpressionBuilder, setAlias = true)` |
| `try_url_decode` | `expression[TryUrlDecode]("try_url_decode")` |
| `try_validate_utf8` | `expression[TryValidateUTF8]("try_validate_utf8")` |
| `try_variant_get` | `expressionBuilder("try_variant_get", TryVariantGetExpressionBuilder)` |
| `tuple_difference_double` | `expression[TupleDifferenceDouble]("tuple_difference_double")` |
| `tuple_difference_integer` | `expression[TupleDifferenceInteger]("tuple_difference_integer")` |
| `tuple_difference_theta_double` | `expression[TupleDifferenceThetaDouble]("tuple_difference_theta_double")` |
| `tuple_difference_theta_integer` | `expression[TupleDifferenceThetaInteger]("tuple_difference_theta_integer")` |
| `tuple_intersection_agg_double` | `expression[TupleIntersectionAggDouble]("tuple_intersection_agg_double")` |
| `tuple_intersection_agg_integer` | `expression[TupleIntersectionAggInteger]("tuple_intersection_agg_integer")` |
| `tuple_intersection_double` | `expression[TupleIntersectionDouble]("tuple_intersection_double")` |
| `tuple_intersection_integer` | `expression[TupleIntersectionInteger]("tuple_intersection_integer")` |
| `tuple_intersection_theta_double` | `expression[TupleIntersectionThetaDouble]("tuple_intersection_theta_double")` |
| `tuple_intersection_theta_integer` | `expression[TupleIntersectionThetaInteger]("tuple_intersection_theta_integer")` |
| `tuple_sketch_agg_double` | `expressionBuilder("tuple_sketch_agg_double", TupleSketchAggDoubleExpressionBuilder)` |
| `tuple_sketch_agg_integer` | `expressionBuilder("tuple_sketch_agg_integer", TupleSketchAggIntegerExpressionBuilder)` |
| `tuple_sketch_estimate_double` | `expression[TupleSketchEstimateDouble]("tuple_sketch_estimate_double")` |
| `tuple_sketch_estimate_integer` | `expression[TupleSketchEstimateInteger]("tuple_sketch_estimate_integer")` |
| `tuple_sketch_summary_double` | `expression[TupleSketchSummaryDouble]("tuple_sketch_summary_double")` |
| `tuple_sketch_summary_integer` | `expression[TupleSketchSummaryInteger]("tuple_sketch_summary_integer")` |
| `tuple_sketch_theta_double` | `expression[TupleSketchThetaDouble]("tuple_sketch_theta_double")` |
| `tuple_sketch_theta_integer` | `expression[TupleSketchThetaInteger]("tuple_sketch_theta_integer")` |
| `tuple_union_agg_double` | `expressionBuilder("tuple_union_agg_double", TupleUnionAggDoubleExpressionBuilder)` |
| `tuple_union_agg_integer` | `expressionBuilder("tuple_union_agg_integer", TupleUnionAggIntegerExpressionBuilder)` |
| `tuple_union_double` | `expressionBuilder("tuple_union_double", TupleUnionDoubleExpressionBuilder)` |
| `tuple_union_integer` | `expressionBuilder("tuple_union_integer", TupleUnionIntegerExpressionBuilder)` |
| `tuple_union_theta_double` | `expressionBuilder("tuple_union_theta_double", TupleUnionThetaDoubleExpressionBuilder)` |
| `tuple_union_theta_integer` | `expressionBuilder("tuple_union_theta_integer", TupleUnionThetaIntegerExpressionBuilder)` |
| `uniform` | `expression[Uniform]("uniform")` |
| `validate_utf8` | `expression[ValidateUTF8]("validate_utf8")` |
| `variant_get` | `expressionBuilder("variant_get", VariantGetExpressionBuilder)` |
| `vector_avg` | `expression[VectorAvg]("vector_avg")` |
| `vector_cosine_similarity` | `expression[VectorCosineSimilarity]("vector_cosine_similarity")` |
| `vector_inner_product` | `expression[VectorInnerProduct]("vector_inner_product")` |
| `vector_l2_distance` | `expression[VectorL2Distance]("vector_l2_distance")` |
| `vector_norm` | `expression[VectorNorm]("vector_norm")` |
| `vector_normalize` | `expression[VectorNormalize]("vector_normalize")` |
| `vector_sum` | `expression[VectorSum]("vector_sum")` |
| `zeroifnull` | `expression[ZeroIfNull]("zeroifnull")` |

表值函数新增：

- `collations`：`generator[Collations]("collations")`
- `variant_explode`：`generatorBuilder("variant_explode", VariantExplodeGeneratorBuilder)`
- `variant_explode_outer`：`generatorBuilder("variant_explode_outer", VariantExplodeOuterGeneratorBuilder)`

## A2 删除

- `expressions` 映射中按名字删除：无。
- `when`：3.5.2 为 `expression[CaseWhen]("when")`，4.2 已不在映射内，改由 `CaseWhen.registryEntry`（conditionalExpressions.scala 4.2.0 约 L424-426，`("when", (FunctionRegistryBase.expressionInfo[CaseWhen]("when", None), createFromParser))`）注册，名字未删。
- 词法层：3.5.2 的 `NOT: 'NOT' | '!';` 在 4.2 拆为 `NOT: 'NOT';` 与 `BANG: '!';`；`PERCENTILE_CONT`、`PERCENTILE_DISC` 不再是关键字（4.2 作为函数名注册，见 A3）。
- 语法规则：3.5.2 独有、4.2.0 已删的 parser 规则：`functionTable`、`type`、`createOrReplaceTableColTypeList`、`createOrReplaceTableColType`。

## A3 同名但注册方式变化

### A3.1 expressions 映射：同名，参数或类/构造器变化（22 个）

| 名字 | 3.5.2 | 4.2.0 | 性质 |
|---|---|---|---|
| `cardinality` | `expression[Size]("cardinality", true)` | `expression[Size]("cardinality", true, Some("2.4.0"))` | 仅补 since 版本/位置参数 |
| `char_length` | `expression[Length]("char_length", true)` | `expression[Length]("char_length", true, Some("2.3.0"))` | 仅补 since 版本/位置参数 |
| `character_length` | `expression[Length]("character_length", true)` | `expression[Length]("character_length", true, Some("2.3.0"))` | 仅补 since 版本/位置参数 |
| `current_schema` | `expression[CurrentDatabase]("current_schema", true)` | `expression[CurrentDatabase]("current_schema", true, Some("3.4.0"))` | 仅补 since 版本/位置参数 |
| `hour` | `expression[Hour]("hour")` | `expressionBuilder("hour", HourExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `inline` | `expression[Inline]("inline")` | `expressionBuilder("inline", InlineExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义）；同时 TVF 侧改为 generatorBuilder |
| `inline_outer` | `expressionGeneratorOuter[Inline]("inline_outer")` | `expressionGeneratorBuilderOuter("inline_outer", InlineExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义）；同时 TVF 侧改为 generatorBuilder |
| `make_timestamp` | `expression[MakeTimestamp]("make_timestamp")` | `expressionBuilder("make_timestamp", MakeTimestampExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `max_by` | `expression[MaxBy]("max_by")` | `expressionBuilder("max_by", MaxByBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `min_by` | `expression[MinBy]("min_by")` | `expressionBuilder("min_by", MinByBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `minute` | `expression[Minute]("minute")` | `expressionBuilder("minute", MinuteExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `mod` | `expression[Remainder]("mod", true)` | `expression[Remainder]("mod", true, Some("2.3.0"))` | 仅补 since 版本/位置参数 |
| `mode` | `expression[Mode]("mode")` | `expressionBuilder("mode", ModeBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `posexplode` | `expression[PosExplode]("posexplode")` | `expressionBuilder("posexplode", PosExplodeExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义）；同时 TVF 侧改为 generatorBuilder |
| `posexplode_outer` | `expressionGeneratorOuter[PosExplode]("posexplode_outer")` | `expressionGeneratorBuilderOuter("posexplode_outer", PosExplodeExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义）；同时 TVF 侧改为 generatorBuilder |
| `position` | `expression[StringLocate]("position", true)` | `expression[StringLocate]("position", true, Some("2.3.0"))` | 仅补 since 版本/位置参数 |
| `raise_error` | `expression[RaiseError]("raise_error")` | `expressionBuilder("raise_error", RaiseErrorExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `random` | `expression[Rand]("random", true)` | `expression[Rand]("random", true, Some("3.0.0"))` | 仅补 since 版本/位置参数 |
| `second` | `expression[Second]("second")` | `expressionBuilder("second", SecondExpressionBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `to_char` | `expression[ToCharacter]("to_char")` | `expressionBuilder("to_char", ToCharacterBuilder)` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `to_varchar` | `expression[ToCharacter]("to_varchar", setAlias = true, Some("3.5.0"))` | `expressionBuilder("to_varchar", ToCharacterBuilder, setAlias = true, Some("3.5.0"))` | 类 → builder 对象（实现类换形式，需看 builder 语义） |
| `user` | `expression[CurrentUser]("user", setAlias = true)` | `expression[CurrentUser]("user", true, Some("3.4.0"))` | 仅补 since 版本/位置参数 |

- `between`：3.5.2 为 `builtinOperators` 中的虚拟运算符（FunctionRegistry.scala 3.5.2 L865 `"between" -> makeExprInfoForVirtualOperator`），4.2.0 进入 `expressions` 映射 `expression[Between]("between")`（L927）。
- `percentile_cont` / `percentile_disc`：3.5.2 无注册项（词法关键字 PERCENTILE_CONT/DISC，走 WITHIN GROUP 语法）；4.2.0 注册为 `expressionBuilder("percentile_cont", PercentileContBuilder)`（L536-537）。
- `session_user`：3.5.2 无；4.2.0 为 `expression[CurrentUser]("session_user", true, Some("4.0.0"))`。

### A3.2 TVF（logicalPlans）同名改 builder

- `inline`：`generator[Inline]("inline")` → `generatorBuilder("inline", InlineGeneratorBuilder)`
- `inline_outer`：`generator[Inline]("inline_outer", outer = true)` → `generatorBuilder("inline_outer", InlineOuterGeneratorBuilder)`
- `posexplode`：`generator[PosExplode]("posexplode")` → `generatorBuilder("posexplode", PosExplodeGeneratorBuilder)`
- `posexplode_outer`：`generator[PosExplode]("posexplode_outer", outer = true)` → `generatorBuilder("posexplode_outer", PosExplodeOuterGeneratorBuilder)`

## A4 与 StarRocks golden/function_status.csv 的对照

- csv 共 131 个函数名（builtin 113，其余为 udf/table_function）。
- 4.2.0 新增的 135 个名字（不含 percentile_cont）不在 csv 中；csv 中与 4.2 新增重合的只有 `percentile_cont`（builtin，3236 次，disposition=pending_audit）。
- csv 中 3.5.2 与 4.2.0 注册表都找不到的名字：`date_delta`（csv 自己注明是 BE 别名 400009，非 Spark 内置）、`files`、`snapshots`、`table_changes`、`iceberg_version`（table_function，非 Spark 内置）、`fuzzy_match`、`generate_uid`、`rec_model_v2023_result`（udf，业务函数）。
- csv 中 `session_user` 的 note 写的是「Spark 3.5.2 does not define it」；4.2.0 已注册 `session_user`（since 4.0.0）。若 StarRocks Spark 方言要对齐 4.2，该条的处置需要重新判定（此为事实，处置由人定）。
- csv 中 `user` 的 note：4.2.0 仍为 CurrentUser，别名 `user`/`current_user` 语义不变（只补了 since 版本）。
## A5 高用量 30 个函数逐项（csv 按 occurrences 降序前 30）

判定方法：先用 `git diff --stat v3.5.2 v4.2.0 -- <表达式文件>` 粗筛（13 个表达式文件有改动，Count.scala、Max.scala、Min.scala 未改）；再把每个类的定义块（含上方 @ExpressionDescription 注解）抽出，逐行 diff。注意：多数改动是「StringType → StringTypeWithCollation」「nullIntolerant 由 trait 改为方法」「prettyName 改 nodeName」「错误参数改 toSQLId/ordinalNumber」等机械改动，已区分；只有影响结果值、结果类型、NULL 行为或报错条件的记为语义变化。UDF 类（gl_date_delta、gl_date_first）不是 Spark 内置，不做 Spark 源码对比。

| # | 函数 | 用量 | 4.2.0 实现位置 | diff 规模（类块） | 结论 | 依据 |
|---|---|---|---|---|---|---|
| 1 | coalesce | 3,497,127 | expressions/nullExpressions.scala:52 | 4 行 | 语义不变 | 仅新增 `withNewAlwaysEvaluatedInputs`（优化器钩子） |
| 2 | sum | 2,917,778 | expressions/aggregate/Sum.scala:44 | 21 行 | 语义不变（重构） | `evalMode` 包进 `NumericEvalContext`（expressions/NumericEvalContext.scala:38，新增 allowDecimalPrecisionLoss 字段，默认取 SQLConf）；`Add(left,right,evalContext)`；initQueryContext 返回类型 Option[QueryContext] |
| 3 | substr | 1,854,119 | expressions/stringExpressions.scala:2301 | 15 行 | 默认字符串语义不变；新增 collated 字符串接受 | 输入改 `StringTypeWithCollation(supportsTrimCollation=true)`；`case _: StringType`；eval 体未改 |
| 4 | count | 1,206,696 | expressions/aggregate/Count.scala:49 | 文件未改 | 无变化 | `git diff --stat` 不含该文件 |
| 5 | unix_timestamp | 1,188,707 | expressions/datetimeExpressions.scala:1101（UnixTimestamp）、:1135（GetTimestamp）、:1277（ToTimestamp） | UnixTimestamp 2 行；GetTimestamp +suggestedFuncOnFail；ToTimestamp 19 行 | 非 ANSI 结果不变；**ANSI 解析报错文本变化** | 4.2 GetTimestamp 新增参数 `suggestedFuncOnFail: String = "try_to_timestamp"`（L1139）；ToTimestamp 的 `ansiDateTimeParseError(e, suggestedFuncOnFail)`（L1335、L1337、L1348）；3.5.2 为 `ansiDateTimeParseError(e)` 单参 |
| 6 | from_unixtime | 1,148,927 | expressions/datetimeExpressions.scala:1452 | 13 行 | 值不变；**结果类型来源变化** | `dataType` 由固定 StringType 改为 `DefaultStringProducingExpression`（默认 UTF8_BINARY，值相同）；inputTypes 改 collation 感知 |
| 7 | cast | 837,420 | expressions/Cast.scala:547（类）、:223 canCast、:92 canAnsiCast、:427 forceNullable、:361 canAssignDefaultValue | 167 行 | **类型矩阵有扩展，需单独核对** | 新增 VARIANT（`case (VariantType, _)` / `case (_, VariantType)`）、TIME（`_: TimeType`）、GEOGRAPHY/GEOMETRY 互转规则；`canAssignDefaultValue` 为新函数；forceNullable 新增 `(TimestampType, ByteType|ShortType|IntegerType) => true`（L436）；try_cast 建议文本新增（`withFunSuggest("try_cast")`）。string→INT 解析 `UTF8String.toLong`（4.2 common/unsafe UTF8String.java:1661）与 3.5.2（:1136）逐行 diff 为空，csv 中 cast 行的 string→INT 结论在该函数层面未受影响；string→DATE/TIMESTAMP 解析路径未核对 |
| 8 | max | 755,685 | expressions/aggregate/Max.scala:36 | 文件未改 | 无变化 | — |
| 9 | concat | 559,997 | expressions/collectionOperations.scala:2904 | 16 行 | 默认语义不变；**数组超限报错文本变化** | allowedTypes 改 `StringTypeWithCollation`；超限错误改 `arrayFunctionWithElementsExceedLimitError(prettyName, n)`（替代 concatArraysWithElementsExceedLimitError）；Stream→LazyList（实现细节） |
| 10 | trim | 464,578 | expressions/stringExpressions.scala:1446（StringTrim） | 类块 2 行（doEval/eval 改走 CollationSupport.StringTrim.exec） | 默认 UTF8_BINARY 语义不变 | 4.2 `CollationSupport.StringTrim.exec(srcString)` → `execBinary`（common/unsafe/.../util/CollationSupport.java:505-520）；inputTypes 允许 collation（StringTypeNonCSAICollation） |
| 11 | row_number | 450,329 | expressions/windowExpressions.scala:683 | RowNumber、RowNumberLike 块 0 行 | 无变化 | — |
| 12 | nvl | 438,416 | expressions/nullExpressions.scala:246 | 0 行 | 无变化 | 注册 `expression[Nvl]("nvl")` 不变 |
| 13 | length | 389,527 | expressions/stringExpressions.scala:2448 | 16 行 | 默认语义不变 | 输入 collation 感知；`case _: StringType`；numChars 计算未改 |
| 14 | round | 331,141 | expressions/mathExpressions.scala:1777（Round）、RoundBase、:1639 | RoundBase 19 行（多为机械改动） | **边界需实测（未证实有可观察差异）** | 3.5.2 `decimal.toPrecision(decimal.precision, s, mode)`；4.2 `decimal.toPrecision(p, s, mode)`（p 取结果类型精度），codegen 同步 `$p`。dataType 规则未变。两者在溢出判定上的差异需用边界值实测 |
| 15 | regexp_replace | 329,640 | expressions/regexpExpressions.scala:681 | 50 行 | 默认替换语义未见变化；**结果类型与报错变化** | dataType 改为 `subject.dataType`（collated 输入则结果 collated）；`RegExpUtils.getPatternAndLastRegex(..., collationId)`；`appendReplacement` 失败包装为 `invalidRegexpReplaceError`；文档新增 `r'...'` 示例与 raw string 说明 |
| 16 | gl_date_delta | 304,633 | — | — | 不适用（udf，非 Spark 内置） | — |
| 17 | split | 212,436 | expressions/regexpExpressions.scala:596；common/unsafe UTF8String.java:1516（split）、:1535（splitLegacyTruncate）；sql/catalyst SQLConf.scala:7329 | 31 行 | **语义变化（空正则 + 正 limit）** | 3.5.2 `UTF8String.split` 对空 pattern 走截断分支（`newLimit` 个字符逐个切，丢弃尾部），`split('abcd','',2)` = `['a','b']`；4.2 默认 `spark.sql.legacy.truncateForEmptyRegexSplit=false`（SQLConf L7329-7343，version 4.1.0，internal，默认 false），`split` 把剩余全部放入最后一个元素，`split('abcd','',2)` = `['a','bcd']`，文档注释引用 SPARK-49968。开启该 legacy 配置可复现 3.5.2 结果。dataType 改为 `ArrayType(str.dataType)` |
| 18 | if | 180,198 | expressions/conditionalExpressions.scala:44 | 6 行 | 语义不变 | 新增 `withNewAlwaysEvaluatedInputs`；错误参数序号 `ordinalNumber(0)` |
| 19 | concat_ws | 173,731 | expressions/stringExpressions.scala:78 | 25 行 | 默认语义不变 | dataType 由固定 StringType 改为 `children.head.dataType`；数组元素类型取 `child.dataType`；inputTypes collation 感知 |
| 20 | min | 168,150 | expressions/aggregate/Min.scala:36 | 文件未改 | 无变化 | — |
| 21 | get_json_object | 162,458 | expressions/jsonExpressions.scala:52（GetJsonObject）；expressions/json/JsonExpressionEvalUtils.scala:355（GetJsonObjectEvaluator） | 类块 274 行（主要是搬迁） | **结构搬迁，语义未见变化** | 3.5.2 eval/evaluatePath 内联在 GetJsonObject（jsonExpressions.scala 3.5.2 L32 起）；4.2 迁到 `GetJsonObjectEvaluator`。jsonFactory 配置相同（ALLOW_UNESCAPED_CONTROL_CHARS、ALLOW_SINGLE_QUOTES）；evaluatePath 两版逐行 diff 仅 3 处机械改动（异常类型 internalError、`currentName` API、括号格式） |
| 22 | datediff | 156,191 | expressions/datetimeExpressions.scala:2515 | 3 行 | 无语义变化 | 仅 nullIntolerant 改方法 |
| 23 | date_sub | 141,702 | expressions/datetimeExpressions.scala:364 | 4 行 | 无语义变化 | nullIntolerant 改方法；新增 contextIndependentFoldable |
| 24 | gl_date_first | 113,559 | — | — | 不适用（udf） | — |
| 25 | collect_set | 113,331 | expressions/aggregate/collect.scala:196 | 79 行 | **默认语义需实测确认（NaN/-0.0 去重）** | 4.2 新增 `ignoreNulls: Boolean = true`（默认与 3.5.2 的 IGNORE NULLS 行为一致；RESPECT NULLS 为新增）；Double/Float 去重改按 `doubleToLongBits`/`floatToIntBits` 归一化后的位模式（注释称 `mutable.HashSet[Any]` 对装箱 Double 用 IEEE 相等，NaN≠NaN，3.5.2 不去重 NaN），复杂类型按归一化 UnsafeRow 去重；3.5.2 对 MapType 直接报错，4.2 增加 `UnsafeRowUtils.isBinaryStable` 检查。以上为 4.2 源码注释的说法，3.5.2 的实际 NaN 行为未运行验证 |
| 26 | translate | 112,878 | expressions/stringExpressions.scala:1179（StringTranslate）、:1106（object） | 31 行 | 默认 UTF8_BINARY 语义不变 | buildDict 增加 collationId；UTF8_BINARY 仍走 `toString`，其他 collation 走 `toValidString` |
| 27 | md5 | 88,454 | expressions/hash.scala:63 | 13 行 | 输出同为小写 MD5 十六进制（未运行验证） | 3.5.2 `DigestUtils.md5Hex`；4.2 `JavaUtils.md5Hex`（common/utils-java/.../JavaUtils.java:799，`digestToHexString("MD5", input)`，注释称 lowercase hex） |
| 28 | floor | 87,601 | expressions/mathExpressions.scala:563；FloorExpressionBuilder | 0 行（类与 builder）；UnaryMathExpression 基类 4 行（nullIntolerant 改方法） | 无语义变化 | — |
| 29 | to_date | 72,749 | expressions/datetimeExpressions.scala:2111（ParseToDate） | 22 行 | 结果语义不变；**ANSI 报错提示文本变化** | format 分支调用 `GetTimestamp(..., "try_to_date", ...)`，ANSI 报错提示 try_to_date；replacement 外包 `withOrigin`；prettyName→nodeName；inputTypes collation 感知 |
| 30 | add_months | 65,418 | expressions/datetimeExpressions.scala:1946（AddMonths）、AddMonthsBase | AddMonths 0 行；基类 4 行（nullIntolerant 改方法） | 无语义变化 | — |

### A6 高用量清单中语义有变化或需核实的项（汇总）

1. **split**：`split(str, '', limit>0)` 结果变化，3.5.2 截断、4.2 默认不截断（最需要关注；StarRocks 方言的 split 规则需对齐或加入拒绝/说明）。
2. **cast**：类型矩阵扩展（VARIANT、TIME、GEOGRAPHY/GEOMETRY）、forceNullable 对 TIMESTAMP→BYTE/SHORT/INT 标为可空；string→INT 解析函数未变。
3. **collect_set**：NaN/-0.0 去重机制改变（源码注释声称 3.5.2 对 NaN 不去重）；需实测。
4. **unix_timestamp / to_date / to_timestamp 的 ANSI 报错提示文本**：4.2 增加 `try_to_timestamp` / `try_to_date` 提示（只影响报错文本，不影响非 ANSI 结果）。
5. **round**：溢出判定的精度参数由输入精度改为结果精度（边界需实测）。
6. **结果类型来源（collation）**：from_unixtime、md5、concat_ws、regexp_replace、to_date 等改由 DefaultStringProducingExpression 或输入类型决定；默认会话 collation 下结果不变。
7. **报错文本/错误类**：concat 数组超限、regexp_replace 替换失败包装、if 与 concat 参数序号等。

## B 语法差异（SqlBaseLexer.g4、SqlBaseParser.g4，sql/api/src/main/antlr4/...）

diff 规模：Lexer +190 行改动，Parser +1091/-（两文件共 1149 插入、132 删除）。3.5.2 与 4.2.0 两个 g4 都在 sql/api 下（路径相同）。

### B1 新增 token（词法）

- 符号 token：`BANG: '!'`（3.5.2 为 `NOT: 'NOT' | '!'` 的一部分）、`SHIFT_LEFT: '<<'`、`SHIFT_RIGHT: '>>'`、`SHIFT_RIGHT_UNSIGNED: '>>>'`、`OPERATOR_PIPE: '|>'`、`DOUBLE_COLON: '::'`。
- 关键字（4.2 词法中有、3.5.2 无；共 98 个）：
  AGGREGATE, APPROX, ASENSITIVE, ATOMIC, BEGIN, BERNOULLI, BINDING, CALL, CALLED, CHANGES, CLOSE, COLLATION, COLLATIONS, COMPENSATION, CONDITION, CONTAINS, CONTINUE, CURRENT_DATABASE, CURRENT_PATH, CURRENT_SCHEMA, CURSOR, DECLARE, DEFAULT_PATH, DEFINER, DELAY, DETERMINISTIC, DISTANCE, DO, ELSEIF, ENFORCED, EVOLUTION, EXACT, EXCLUSIVE, EXECUTE, EXIT, EXTEND, FLOW, FOUND, GEOGRAPHY, GEOMETRY, HANDLER, IDENTIFIED, IDENTITY, IMMEDIATE, INCLUSIVE, INCREMENT, INPUT, INSENSITIVE, INVOKER, ITERATE, JSON, KEY, LANGUAGE, LEAVE, LEVEL, LOOP, MATERIALIZED, MAX, MEASURE, METRICS, MODIFIES, NEAREST, NEXT, NONE, NORELY, OPEN, PATH, PROCEDURE, PROCEDURES, QUALIFY, READ, READS, RECURSION, RECURSIVE, RELY, REPEAT, RETURN, RETURNS, SECURITY, SIMILARITY, SINGLE, SPECIFIC, SQL, SQLEXCEPTION, SQLSTATE, STREAM, STREAMING, SYSTEM, SYSTEM_PATH, TIMEDIFF, UNTIL, VALUE, VAR, VARIABLE, VARIANT, WATERMARK, WHILE, WITHOUT
- 删除的关键字：`PERCENTILE_CONT`、`PERCENTILE_DISC`。`ARRAY`、`MAP`、`STRUCT`、`GT` 仍在（带复杂类型层级计数动作）。

### B2 ANSI 保留字判定

- 判定依据：`identifier` 规则里 `{!SQL_standard_keyword_behavior}? strictNonReserved` 与 `strictIdentifier` 中 `{SQL_standard_keyword_behavior}? ansiNonReserved`（4.2 Parser g4 约 L1729-1757）。SQL_standard_keyword_behavior 由 `conf.enforceReservedKeywords` 设置（sql/api/.../parser/parsers.scala:484），其值为 `ansiEnabled && spark.sql.ansi.enforceReservedKeywords`（SQLConf.scala 8437），后者默认 false（SQLConf.scala 5191-5197，3.5.2 同）。即：只有同时开启 ANSI 且 enforceReservedKeywords 时，「不在 ansiNonReserved 中的关键字」才禁止作标识符。
- 4.2 ansiNonReserved 共 345 个（3.5.2 为 255 个）；4.2 词法关键字 425 个，其中 84 个不在 ansiNonReserved 中（ANSI 保留）。
- **4.2 新增且 ANSI 保留的关键字（8 个）**：CALL、COLLATION、COLLATIONS、CURRENT_PATH、CURRENT_SCHEMA、EXECUTE、RECURSIVE、SQL。
- 新增但 ANSI 非保留的（其余新增关键字）：ansiNonReserved 新增 90 个，见 `newkw.json` 的 `new_ansi_nonres`。
- 3.5.2 已有的关键字中，没有从 ansiNonReserved 移入保留的（4.2 ansiNonReserved 对 3.5.2 无删除）。
- 4.2 的 strictNonReserved 仍为 16 个，与 3.5.2 相同，无新增。

### B3 新增语法结构（parser 规则，新增 103 条，删除 4 条）

以 parser 规则名为证据（SqlBaseParser.g4 4.2.0）：

1. **管道语法 `|>`**：`#operatorPipeStatement`（`left=queryTerm OPERATOR_PIPE operatorPipeRightSide`，约 L786）；`operatorPipeRightSide` 支持 SELECT/EXTEND/SET/DROP/AS/WHERE/PIVOT/UNPIVOT/TABLESAMPLE/JOIN/UNION|EXCEPT|SETMINUS|INTERSECT/ORDER BY 等 queryOrganization，AGGREGATE（L1892 起）；`operatorPipeSetAssignmentSeq`。
2. **SQL 脚本 / 过程式语句（SQL scripting）**：`compoundOrSingleStatement`、`singleCompoundStatement`（`BEGIN (NOT ATOMIC)? compoundBody? END`）、`beginEndCompoundBlock`、`compoundBody`、`compoundStatement`、`declareConditionStatement`、`declareHandlerStatement`、`whileStatement`、`ifElseStatement`、`repeatStatement`、`leaveStatement`、`iterateStatement`、`caseStatement`、`loopStatement`、`forStatement`、`beginLabel`、`endLabel`、`setStatementInsideSqlScript`、`sqlStateValue`、`conditionValue(s)`。
3. **变量与过程**：`variable`、`variableDefaultExpression`、`setResetStatement`（含 SET PATH 的 `pathElement`、`singlePathElementList`）、`executeImmediate`、`executeImmediateUsing`、`routineCharacteristics`、`routineLanguage`、`specificName`、`deterministic`、`sqlDataAccess`、`nullCall`、`rightsClause`、`singleRoutineParamList`、`codeLiteral`（SQL UDF / 过程定义）、`CALL identifierReference`（Parser 4.2 L412，关键字 CALL 已入 ANSI 保留）。
4. **表与物化视图/流式表/管道**：`materializedView`、`streamingTable`、`createPipelineDatasetHeader`、`createPipelineFlowHeader`、`streamRelationPrimary`、`streamChangesClause`、`changesClause`（CHANGES 子句）、`watermarkClause`、`nearestByClause`、`clusterBySpec`、`schemaBinding`、`identifiedByClause`、`optionsClause`、`tableArgumentPartitioning`、`tableFunctionCall`、`tableFunctionCallWithTrailingClauses`、`singleQuery`。
5. **约束与列定义**：`tableElementList`、`tableElement`、`colDefinitionList`、`colDefinition`、`identityColSpec`、`sequenceGeneratorOption`、`sequenceGeneratorStartOrStep`、`columnConstraintDefinition`、`columnConstraint`、`tableConstraintDefinition`、`tableConstraint`、`checkConstraint`、`uniqueSpec`、`uniqueConstraint`、`referenceSpec`、`foreignKeyConstraint`、`constraintCharacteristic`、`enforcedCharacteristic`、`relyCharacteristic`、`alterColumnSpecList`、`alterColumnSpec`。
6. **表达式与查询子句**：`shiftOperator` / `shiftExpression`（`<<`、`>>`、`>>>`）；`BANG` 作为 NOT（`(NOT | BANG) booleanExpression`，L1277）；`castByColon`（`primaryExpression DOUBLE_COLON dataType`，L1333）；半结构化抽取 `semiStructuredExtract`（`col:path`，L1342，`semiStructuredExtractionPath`、`jsonPathIdentifier`、`jsonPathBracketedIdentifier`、`jsonPathFirstPart`、`jsonPathParts`，L1365）；`exceptClause`（`SELECT * EXCEPT`）、`qualifyClause`（QUALIFY）、`collateClause` / `collationSpec`（COLLATE，3.5.2 仅 1 处、4.2 为 5 处）、`namedParameterMarker`、`parameterMarker`、`singleStringLit`、`singleStringLitWithoutMarker`、`propertyKeyOrStringLit`、`catalogIdentifierReference`、`simpleIdentifier`、`simpleStrictIdentifier`、`errorCapturingNot`、`integerValue`、`codeLiteral`。
7. **数据类型**：`primitiveType`、`trivialPrimitiveType`、`nonTrivialPrimitiveType`、`withLocalTimeZone`、`withoutTimeZone`（TIME/TIMESTAMP 修饰，TIME 作为类型）；`VARIANT` 类型（dataType 中 L1504、2266、2705 等多处）；`GEOGRAPHY(srid|ANY)`、`GEOMETRY(srid|ANY)`（L1488-1489）。
8. **删除的规则**：`functionTable`、`type`、`createOrReplaceTableColTypeList`、`createOrReplaceTableColType`。

### B4 与参数相关的既有语法（3.5.2 已有，4.2 仍在）

- 命名参数：`namedArgumentExpression`（两版各 2 处，ARROW 4 处两版都有），非新增。
- 字符串字面量：3.5.2 与 4.2 都有 `R'...'` / `R"..."` 原始字符串（STRING_LITERAL 第 2、3 分支）。4.2 新增 `'...''...'` 中 `''` 转义分支（`('\'' '\'')`，Lexer 4.2 L592-597；3.5.2 无此分支）。
- `$$...$$` 美元引号字符串：4.2 新增（BEGIN_DOLLAR_QUOTED_STRING、DOLLAR_QUOTED_STRING_MODE，Lexer 4.2 L598-713），3.5.2 无。
- 新增词法模式：`DOLLAR_QUOTED_STRING_MODE`（Lexer 4.2 L706）。

### B5 其它

- `SQL_standard_keyword_behavior` 在两版 parser 中都是 `public boolean ... = false`（sql/api/.../SqlBaseParser.g4:37）。
- 4.2 的 `DOUBLE_QUOTED`/`DOUBLEQUOTED_STRING` 词法与 3.5.2 相同（未改）。

## 未决问题 / 未覆盖范围

1. `split(str,'',limit)` 行为变化是否在 StarRocks Spark 方言中需要处理（对齐 4.2 默认、加 legacy 开关、或拒绝），由人决定。
2. collect_set 的 NaN/-0.0 去重差异：源码注释声称 3.5.2 不去重 NaN，未运行 Spark 验证；需要实测 3.5.2 与 4.2 对 `collect_set(double)` 含 NaN 的输出。
3. round 的 toPrecision 精度参数改动：未证明有可观察差异，需边界实测。
4. session_user：csv 中处置依据「3.5.2 无此函数」，4.2 已注册，是否按 4.2 对齐需人决定。
5. cast 中 string→DATE/TIMESTAMP 的解析函数（DateTimeUtils 系列）未逐行比对，csv 里的 year-only→NULL 结论未在本次核对范围内。
6. md5 输出一致性（DigestUtils 与 JavaUtils.md5Hex）未运行验证。
7. 本次只做源码 diff，未编译、未运行 Spark；`git diff` 的大块改动以类块为单位粗筛，块外的 helper 函数只检查了与高用量函数直接相关的部分（如 GetTimestamp、ToTimestamp、UnaryMathExpression、AddMonthsBase、RowNumberLike、CollationSupport.StringTrim、UTF8String.toLong/split）。
8. 注册表解析脚本只匹配 `expression[...]`、`expressionBuilder`、`castAlias`、`expressionGenerator*`、`generator*`、`logicalPlan` 形式，并人工补了 `CaseWhen.registryEntry`、`CreateStruct.registryEntry`；若 FunctionRegistry 之外另有注册表（如 `builtinOperators`、`functionSet` 之外的 TVF、sql/core 的注册），本表未覆盖。
