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
