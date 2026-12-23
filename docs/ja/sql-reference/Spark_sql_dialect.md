---
displayed_sidebar: docs
description: "StarRocks で Spark SQL 方言を使用する方法: サポートされる文、拒否される機能、許容されるセマンティクスの違い。"
---

# Spark SQL 方言

`sql_dialect` を `spark` に設定すると、StarRocks は Spark 構文の SQL を解析できます。

```sql
SET sql_dialect = 'spark';
```

この方言は Spark 3.5 を対象とし、オプトインで Spark 4.2 モードも選べます（[Spark バージョン](#spark-version)を参照）。Spark の文を同等の StarRocks の文に変換し、StarRocks エンジンで実行します。StarRocks の既存機能が基準です。StarRocks に既にある機能は StarRocks の同等機能にマップし、StarRocks にない機能は、異なる結果を黙って返すのではなく、明確なメッセージとともに拒否します。

`spark_*` セッション変数で方言の動作を調整できます。デフォルト値については [システム変数](System_variable.md) を参照してください。

## Spark バージョン \{#spark-version}

方言がどの Spark リリースの動作を再現するかは、3 つのセッション変数で選択します。設定は文の解析時に読み取られ、書き換え後の式（関数名または定数引数）に固定されるため、ビューは作成したセッションの動作を保持します。

| 変数 | 値 | デフォルト | 意味 |
|---|---|---|---|
| `spark_version` | `3.5`、`4.2` | `3.5` | 方言が合わせる Spark のリリース。 |
| `spark_ansi_enabled` | `default`、`true`、`false` | `default` | `default` はバージョンに従います。3.5 では ANSI がオフ、4.2 ではオンです。[ANSI モード](#ansi-mode)を参照してください。 |
| `spark_time_parser_policy` | `default`、`LEGACY`、`CORRECTED`、`EXCEPTION` | `default` | `default` は Spark と同じくバージョンに従い、3.5 では `EXCEPTION`、4.2 では `CORRECTED` です。`CORRECTED` と `EXCEPTION` は Spark の `DateTimeFormatter` のルールで日付パターンのフォーマットと解析を行い、`EXCEPTION` は `LEGACY` パーサーだけが受け付ける値に対して `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER]` を報告します。`LEGACY` は `SimpleDateFormat` のルールを維持します。[Spark の日付パターンポリシー](#spark-date-pattern-policy-legacy-vs-corrected)を参照してください。 |

`SET` で設定した `spark.sql.legacy.timeParserPolicy` と `spark.sql.ansi.enabled` はこれらの変数にマップされます。バージョンは解析結果の一部であるため、文が実行時にそれを変更することはできません。

### 4.2 モードの違い \{#differences-of-the-42-mode}

`spark_version` が `4.2` の場合、次の動作は Spark 4.2.0 に従います。3.5 の動作は変わりません。

- **文字列リテラル**: 4.2 では、引用符で囲まれた文字列内の連続した 2 つの引用符はエスケープされた引用符です（`'a''b'` は `a'b`、`"a""b"` は `a"b`）。これは SPARK-52545 に従うもので、3.5 は `'a''b'` を隣接する 2 つのリテラルとして読み、`ab` に連結します。空白で区切られた隣接リテラルは、どちらのバージョンでも連結されます。
- **TIMESTAMP と DATE から整数へのキャスト**: エポック秒がターゲット型に収まらない場合、4.2 は NULL を返します（3.5 は下位ビットを保持します）。`BIGINT` はどちらのバージョンでもエポック秒です。秒数はセッションのタイムゾーンで計算され切り捨てられるため、1970 年より前の値は負になります。
- **`to_char` の入力**: 4.2 は DATE または TIMESTAMP（日付パターンのルールでフォーマット）と、定数フォーマット `'hex'`、`'base64'`、`'utf-8'` を伴う BINARY を受け付けます。3.5 はどちらも拒否します。その他のバイナリフォーマットは拒否されます。
- **空のグルーピングセット**: 他の GROUP BY 式がなく、唯一のグルーピングセットとして `GROUP BY GROUPING SETS (())` を書いた場合、4.2 ではグローバル集約になります（空の入力で 1 行）。3.5 は行を返しません。その他の形のグルーピングセットは StarRocks の grouping sets の計画を維持します。どちらのバージョンでも、空のグルーピングセットは集約関数がなくても集約になります。`SELECT 1 FROM t GROUP BY GROUPING SETS (())` は `t` のすべての行ではなく 1 行を返し、`GROUPING SETS ((), ())` は 2 行を返します。
- **相関 `EXISTS` の `HAVING`**: `GROUP BY` のない集約は、一致する行がない場合も含め、外側の行ごとに 1 行を返します。4.2 はその空の入力に対しても `HAVING` 句を評価するため、`EXISTS (SELECT 1 FROM i WHERE i.y = o.x HAVING count(*) = 0)` は一致のない外側の行で真、その `NOT EXISTS` は偽です。3.5 は一致した行に対してのみ評価するため、結果は逆になります。4.2 では、このようなサブクエリに `ORDER BY`、0 以外の `LIMIT`、ウィンドウ関数を書くこともでき、結果は変わりません。`count` 以外で、空の入力に対する値が `NULL` にならない集約（`count_if`、`approx_count_distinct`、`collect_list`、`collect_set` など）を含む `HAVING` 句は、4.2 でも 3.5 の結果を維持します（既知の違い）。サブクエリまたは外側のクエリの列を含む `HAVING` 句は拒否されます。
- **中置否定としての `!`**: `2 ! IN (1)`、`! BETWEEN`、`! LIKE`、`! RLIKE`、`IS ! NULL` は、4.2 では Spark の `SYNTAX_DISCONTINUED.BANG_EQUALS_NOT` メッセージで拒否されます。3.5 は受け付けます。`!true` と `!(...)` はどちらのバージョンでも前置の `NOT` です。
- **`listagg` と `string_agg`**: 4.2 は `listagg(expr [, delimiter]) [WITHIN GROUP (ORDER BY ...)]` とその別名
  `string_agg` を持ち、`group_concat` として実行されます。値は `STRING` にキャストされ、定数の区切り文字は既定で
  `''`（`NULL` の場合も `''`）、`NULL` 値はスキップされ、値がない場合は `NULL` です。`DISTINCT` では並べ替えキーが
  引数であるか、引数が並べ替えキーの `CAST(key AS STRING)` である必要があります（キーが `FLOAT`、`DOUBLE` の場合は
  `MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST`）。`ARRAY`、`MAP`、`STRUCT` の値は `UNEXPECTED_INPUT_TYPE` になります。並べ替えキーが同じ行の順序は Spark と異なる場合があります。使用できないもの: `OVER` と
  `FILTER` の形式、`mode() WITHIN GROUP`、`BINARY` 型を保つ `BINARY` の値または区切り文字（値は文字列として連結）。
  3.5 にはこの関数がなく、`percentile_cont`/`percentile_disc` 以外の関数の後の `WITHIN GROUP` は構文エラーです。
- **ネストした CTE 名**: 別の CTE の本体で定義した CTE は、4.2 では外側の名前を再利用できます（内側が優先）。3.5 は再利用された名前を `AMBIGUOUS_ALIAS_IN_NESTED_CTE` で拒否します。サブクエリ内の CTE は常に名前を再利用できます。
- **CTE 名の大文字と小文字**: 4.2 は、1 つの `WITH` の中で大文字と小文字だけが異なる 2 つの CTE 名を拒否します（`DUPLICATED_CTE_NAMES`）。3.5 でも、まったく同じ 2 つの名前には同じチェックが適用されます。
- **新しい構文**: `::` はキャストで、`<<`、`>>`、`>>>` は Java のセマンティクスによるシフトです（シフト量はビット幅を法とし、結果の型は左オペランドの型、TINYINT/SMALLINT のオペランドは INT に拡張、BIGINT は BIGINT のまま）。3.5 はこれらをすべて構文エラーとして拒否します。`|>`、`QUALIFY`、`SELECT * EXCEPT`、`COLLATE`、`col:path`、SQL スクリプト、`CALL`、`EXECUTE IMMEDIATE`、VARIANT/TIME/GEO 型、`$$` 文字列は "Spark 4.2 syntax is not supported yet" と報告されます。
- **`split(str, '', n)`**: 4.2 では最後のトークンが残りの文字列を保持します（`split('abcd','',2)` は `["a","bcd"]`）。3.5 は n 個の単一文字に分割します。`n <= 0` はどちらのバージョンでもすべての文字で分割します。
- **`collect_set`**: どちらのバージョンも `-0.0` と `0.0` を 1 つの値として扱います。3.5 はすべての NaN を保持し、4.2 は NaN の重複を除いて正規化された値を返します。
- **`-0.0` キーを持つ `map_from_entries`**: 4.2 は `DOUBLE` または `FLOAT` の map の `-0.0` キーを `0.0` にするため、`map_from_entries(array(struct(0.0D, 1), struct(-0.0D, 2)))` は `[DUPLICATED_MAP_KEY]`（`Duplicate map key -0.0`）を報告し、`map_from_entries(array(struct(-0.0D, 1)))` のキーは `0.0` になります。3.5 は `-0.0` を独立したキーとして保持します。ビューは作成したセッションのルールを保持します。`map(...)` と `map_from_arrays` も 4.2 では `-0.0` キーを `0.0` として比較し（`map(0.0D, 1, -0.0D, 2)` と `map_from_arrays(array(0.0D, -0.0D), array(1, 2))` は、書かれたとおりのキーで `Duplicate map key -0.0` を報告します）、キーは書かれたとおりに保持します（`map_from_arrays(array(-0.0D), array(1))` のキーは `-0.0`）。ただし、キーと値がすべて定数の `map(...)` は例外で、その `-0.0` キーは `0.0` になります（`map(-0.0D, 1)`。Spark 4.2 はこのような map をキーを正規化して畳み込みますが、`map(-0.0D, id)` は `-0.0` を保持します）。3.5 はどちらの関数でも `-0.0` を独立したキーとして保持します。
- **`session_user`**: 4.2 は `session_user`（括弧の有無を問わず）を現在のユーザーに解決します。3.5 にはこの関数がなく、拒否されます。
- **括弧のない名前**: `current_user`、`user`、`session_user`、`current_date`、`current_timestamp`、`current_time` は、どちらのバージョンでも、その名前の列があれば列、なければ関数です。`current_time` は、フェーズ 1 で TIME 型がサポートされないため、4.2 では拒否されます。
- **日付と整数の加減算**: `date ± n` と `n + date`（n は TINYINT/SMALLINT/INT）は、どちらのバージョンでも整数の日数による DATE の演算です。その他の組み合わせは Spark の `DATATYPE_MISMATCH` エラーで拒否され、結果がインターバルになる演算（`date - date`、`timestamp - timestamp`）は "Spark interval result is not supported yet" と報告されます。型のない `NULL` オペランドは例外で、4.2 は NULL を返しますが、StarRocks は `date - NULL` にインターバルのエラーを、`date + NULL` に NULL を返します。
- **4.2 だけの関数**: Spark 4.2 で追加された 135 個の関数は、同名の無関係な関数を実行するのではなく "Spark 4.2 function is not supported yet" と報告されます。3.5 はこれらを未知の関数として拒否します。

## ANSI モード \{#ansi-mode}

`spark_ansi_enabled` は Spark の ANSI モードを選択します。`default` は `spark_version` に従い、3.5 では ANSI がオフ、4.2 ではオンです。`SET spark.sql.ansi.enabled = true|false` はこの変数にマップされます。設定は文の解析時に読み取られて書き換え後の式に固定されるため、ビューやマテリアライズドビューは作成したセッションのモードを保持し、`SHOW CREATE VIEW` は入力されたテキストを表示します。

ANSI モードがオンの場合:

- **エラーを報告する関数**: ゼロ除算とターゲット型をオーバーフローする値は、`NULL` を返す代わりにエラーを報告します。メッセージは StarRocks のもので、エラークラスは Spark のものです。`select 10 div 0` は `[DIVIDE_BY_ZERO] Division by zero`、`cast(300 as tinyint)` は `[CAST_OVERFLOW] The value 300 of the type "BIGINT" cannot be cast to "TINYINT" due to an overflow`、`cast('abc' as int)` は `[CAST_INVALID_INPUT] The value 'abc' of the type "STRING" cannot be cast to "INT" because it is malformed`、`array(1, 2)[5]` は `[INVALID_ARRAY_INDEX] The index 5 is out of bounds. The array has 2 elements` を報告します。オーバーフローのメッセージは `overflow` とだけ書き、`try_add` を使うようにという Spark のヒントは付けません。`try_cast`、`try_divide`、`try_add`、`try_subtract`、`try_multiply`、`try_element_at` はエラーを報告せず `NULL` を返します。
- **型推論**は Spark の ANSI の型強制ルールに従います。`nvl('1', 1)`、`coalesce('1', 1)`、`'1' + 1` は `BIGINT` で、`typeof(nvl('1', 1))` は `bigint` です。`/` の文字列オペランドも同じように昇格されるため、`'1.5' / 2` は `BIGINT` への変換で `[CAST_INVALID_INPUT]` を報告し、`'3' / 2` は `1.5`、`'3' / '2'` は `[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]` で拒否されます。`try_` 算術関数（`try_add`、`try_subtract`、`try_multiply`、`try_divide`、および 4.2 の `try_mod`）は、昇格後の型の数値でない文字列に対して `NULL` を返します（例: `try_divide('1.5', 2)`）。ANSI モードがオフの場合、同じ式は Spark の非 ANSI ルールの文字列型または `DOUBLE` 型を保持します。
- **短絡評価**: エラーを報告しうる式は、その演算子が評価される行でのみ評価されます。`CASE`、`IF`、`COALESCE`、`IFNULL`、`AND`、`OR` は、条件がその分岐を選んだ場合にのみ分岐を評価し、`WHERE` 句では、各論理積項はそれより前の項を通過した行でのみ評価されます。値 `(0, 5)` に対して、`select (a <> 0 and 10 div a > 1) from t` は `0` と `1` を返し、`select case when a <> 0 then 10 div a + 1 end from t` は `NULL` と `3` を返し、どちらもエラーになりません。結合の下への集約のプッシュダウン（`cbo_push_down_aggregate_mode`）は、引数またはグルーピングキーがエラーを報告しうる集約（`max(cast(s as int))` など）を移動しないため、Spark と同じく、引数は結合が返す行に対してのみ評価されます。
- **ビューとマテリアライズドビュー**: ANSI の設定はビューの作成時に固定されます。ANSI のビューは LEGACY のセッションでもネイティブ方言でもエラーを報告し続け、LEGACY のビューは ANSI のセッションでも寛容なキャストを維持します。Spark のセッションでは `CREATE MATERIALIZED VIEW` は使用できません。Spark の文法にはこの文がなく、StarRocks 構文の定義は StarRocks パーサーに渡されないためです（方言のダウングレードを参照）。マテリアライズドビューは `sql_dialect = 'starrocks'` で作成してください。そのクエリは StarRocks のセマンティクスになります。以前のビルドが Spark のセッションで作成したマテリアライズドビューは、保存された定義を保持します。リフレッシュとクエリの書き換えは、どのセッションからでも、作成時の ANSI 設定でその固定された定義を実行し、`SHOW CREATE MATERIALIZED VIEW` は解析された Spark クエリの保存済み StarRocks SQL を表示します。以前のビルドが作成したマテリアライズドビューは StarRocks 方言で解析されている可能性があります。Spark のセマンティクスを得るには再作成してください。保存された定義は、Spark の書き換えの結果の型も保持します。対象は、`DECIMAL` の `+`、`-`、`*`、`/`、`%`、`pmod`、`DECIMAL` の `round`、`bround`、スケール付きの `ceil` と `floor`、単項マイナス、整数型または `DECIMAL` 型への `CAST`、整数の `ceil` と `floor`（`BIGINT`）、Spark の型がオペランドより広い整数の `+`、`-`、`*`、`%`、および `date_add`、`date_sub`、`add_months`、`date`、`trunc`、`timestamp_seconds` の `DATE` または `TIMESTAMP` の結果です。以前のビルドが作成したビューやマテリアライズドビューは、これらすべてを持っているとは限りません。これらのいずれかを使うビューとマテリアライズドビューはすべて再作成してください。再作成するまでは、その中の縮小方向の整数 `CAST` は `TINYINT` へのキャストの値を返し、`DECIMAL` の除算は `Resolved function spark_decimal_divide has wildcard decimal as argument type` を報告し、文字列から `DECIMAL` への `CAST` は `spark_string_to_decimal: the result type DECIMAL(-1, -1) is not resolved` を報告し、`DECIMAL` の `v % 3` や `pmod(v, 2)` は `DOUBLE` を、`ceil(i)` は `INT` を、`date_add(d, 1)` は `DATETIME` を、`round(v, 1)` は `DECIMAL(38, 1)` を返します。
- **ビュー**: Spark 方言で作成したビューは、そのクエリの Spark テキストを書かれたとおりに、セッションの Spark 設定（`spark_version`、実際に有効な ANSI モード、`spark_time_parser_policy`、`spark_legacy_size_of_null`、`spark_case_sensitive`、`spark_default_catalog`）と、現在のカタログとデータベースとともに保存します。どの方言、どの Spark バージョンのセッションも、保存された設定のもとで Spark パーサーでそのテキストを解析してビューを読むため、ビューは作成したセッションでクエリを直接実行したときと同じ結果を返します。`typeof`、リテラルの型、`DISTINCT` 集約、`FROM` のないジェネレーター、バイナリリテラル、および `GROUP BY`、`DISTINCT`、集合演算、`IN` サブクエリの `NaN` / `-0.0` のキーはすべて Spark に従います。データベースのないテーブル名は、ビューを作成したデータベースのテーブルです。ビュー内のデータベース名とテーブル名は、`spark_case_sensitive` がオンでない限り大文字と小文字を区別しません。`SHOW CREATE VIEW` と `information_schema.views` は Spark テキストを表示します。Spark と同じく、`CREATE VIEW` は Spark が名前を生成する列を拒否します（`[CREATE_PERMANENT_VIEW_WITHOUT_ALIAS] Not allowed to create the permanent view ... without explicitly assigning an alias for the expression "(id + 1)"`）。すべての式に別名を付けてください。列参照、フィールドまたは要素へのアクセス、リテラル、列の `CAST`、ジェネレーター、`*` は自分の名前を保持します。生成された名前はサブクエリ、CTE、集合演算の最初の分岐を通じて伝わり、ビューの列リストでは取り除けません。`SET spark.sql.legacy.allowAutoGeneratedAliasForView = true`（`spark_allow_auto_generated_alias_for_view`）は、Spark と同じくこのようなビューを受け付けます。このリリースより前に作成されたビュー、または他の方言で作成されたビューには保存された Spark テキストがなく、解析済みクエリの StarRocks SQL を引き続き読みます。その SQL の違い（テキストから読み戻されるリテラル、保存されたリテラルの `typeof`、StarRocks のキー）もそのまま残ります。Spark の方法で読むには Spark のビューを再作成してください。ビューはその StarRocks SQL も保持し、ダウングレード後の以前のリリースはそれを読みます。そのようなテキストを持たないクエリ（Spark 方言の `sum(DISTINCT x)`、`FROM` のないジェネレーター）では、以前のリリースはビューを読めません。
- **畳み込まれたキャストの型**: 畳み込まれたキャストはターゲット型を保持するため、`typeof(cast('abc' as int))` は `void` ではなく `int` です。このルール以前のビルドで作成されたビューは、このようなキャストに型のない `NULL` を保存しており、その列は `void` を報告します。ターゲット型を得るにはビューを再作成してください。

次の境界は既知であり、許容されています（フェーズ 2 で継続）:

- NULL 許容列に対する `NULL` のガードはストレージ層で先に評価されるため、ガードが `NULL` の行は、ガードされた式が実行される前に取り除かれます。Spark は処理を続け、別の列に依存する後続の項でエラーを報告することがあります。方向は寛容側で、Spark がエラーを報告する場面で StarRocks が行を返すことがあります。
- `WHERE` 句の最後の論理積項にあるエラーを報告しうる項は、それより前の項が既に取り除いた行ではスキップされることがあります。`10 div a > 1 AND b > 3` は、`a = 0` かつ `b <= 3` の行ではエラーを報告しません。
- **外部テーブルの Parquet 辞書フィルター**: ANSI モードがオンの場合、外部 Parquet テーブルの 1 つの文字列列に対する、エラーを報告しうる関数を含む条件（`cast(s as int) > 1` など）は、その列が辞書エンコードされていれば、行グループを開いたときに列の辞書全体に対して評価されます。辞書内のいずれかの値が不正であればクエリはエラーになります。これには、別の列の条件で取り除かれる行の値や、Spark がスキップするページ上の値も含まれます。Spark がエラーを報告するかどうかはファイルのレイアウト（行グループ、ページ、列インデックス）に依存します。Spark は値を読む前に、他方の条件の統計で行グループとページをスキップするためです。たとえば、列インデックス付きで 7 ページからなり、`'abc'` が `k = 2` の行にだけ現れる Parquet ファイルに対して、`select count(*) from t where cast(s as int) > 1 and k = 1` は Spark 4.2 と ANSI モードがオンの Spark 3.5 では `200` を返し、StarRocks では `[CAST_INVALID_INPUT]` を報告します。`k = 1` の代わりに `k <= 1` でも同じ結果です。方向は厳格側で、Spark が行を返す場面で StarRocks がエラーを報告することがあります。ANSI モードがオフの場合、結果は Spark と同じです。
- **`FROM` 内のテーブル関数**: `FILES(...)` や `TABLE(generate_series(...))` などのテーブル関数を読む文は、Spark 方言では変換されません。これはクエリであるため StarRocks パーサーには渡されず、`enable_dialect_downgrade` の値にかかわらず Spark パーサーのエラーで拒否されます。`SET sql_dialect = 'StarRocks'` を実行してから実行してください。

## サポートされる機能 \{#supported}

次の文は変換されて実行されます。

- クエリ: CTE、結合（`LEFT SEMI JOIN` と `LEFT ANTI JOIN` を含む）、集合演算、サブクエリ、ウィンドウ関数と名前付きウィンドウ、`explode`、`posexplode`、`json_tuple`、`stack` を使う `LATERAL VIEW [OUTER]`、SELECT リスト内のジェネレーター関数、`SORT BY` / `CLUSTER BY` / `DISTRIBUTE BY`、`TABLESAMPLE (n ROWS)`、`PIVOT`、`NATURAL [INNER | LEFT | RIGHT | FULL] JOIN`（Spark と同じく同名の列で結合。3.5 モードでは書かれたとおりに比較し、`spark_version = 4.2` では大文字小文字を区別せず、`A` と `a` は左側の名前の 1 列になります）、テーブル値関数 `range([start, ]end[, step[, numPartitions]])`（`BIGINT` の列 `id` が 1 つ）、INTERVAL 演算、ラムダ、`TRY_CAST`、`CAST` 内の Spark 型名、および StarRocks が時点指定で参照できるテーブル型でのタイムトラベル `[FOR] VERSION AS OF` / `[FOR] TIMESTAMP AS OF` を含む `SELECT`。
- DML: `INSERT INTO` と `INSERT OVERWRITE [TABLE]`（オプションの `PARTITION (...)` 句と列リスト、`INSERT ... BY NAME` を含む）、および主キーテーブルに対する `UPDATE` と `DELETE`。4.1 ブランチは `MERGE INTO` をサポートせず、明示的なエラーで拒否します。
  - `INSERT INTO t PARTITION (dt = '2026-12-02') SELECT id, name FROM s` のような静的パーティション値は、Spark と同じくパーティション列に書き込まれ、その他の列はクエリ（または列リスト）が与えます。StarRocks のテーブルでは、すべてのパーティション列に値が必要です。静的な値と値のない列を混ぜた句は拒否されます。`INSERT INTO` は行を追加し、テーブルが自動パーティション化されている場合はパーティションを作成します。`INSERT OVERWRITE` はその値のパーティションだけを置き換えます。これには、パーティション列による自動リストパーティション化（`PARTITION BY (dt)`。Spark の `CREATE TABLE ... PARTITIONED BY (dt)` が作成するもの）が必要です。パーティションが値の範囲を持つテーブル（`PARTITION BY RANGE`、`date_trunc`）では拒否されます。パーティションを置き換えると他の値の行も削除されるためです。Hive と Iceberg のテーブルは StarRocks の動作を維持します。
  - 値のない `PARTITION (dt)` 句は、句がないのと同じです。パーティション列はクエリの最後の列です。この場合、`INSERT OVERWRITE` は `spark_partition_overwrite_mode` に従います。
- DDL: `CREATE TABLE`（`USING` / `STORED AS`、`PARTITIONED BY`、`TBLPROPERTIES` を含む）、CTAS、`CREATE TEMP TABLE`、`[CREATE OR] REPLACE TEMP TABLE`、`DROP TEMP TABLE`（[一時テーブル](#temporary-tables)を参照）、`CREATE TABLE LIKE`、`CREATE VIEW`、`DROP TABLE`、`DROP VIEW`、`TRUNCATE TABLE`、`ALTER TABLE ... RENAME TO`、`ALTER TABLE ... ADD COLUMNS`、`CREATE DATABASE`、`DROP DATABASE`。
- コマンド: `EXPLAIN`（`LOGICAL`、`EXTENDED`、`COST`、`FORMATTED`、および方言が変換したとおりに文を説明または実行する StarRocks のレベル `VERBOSE`、`COSTS`（StarRocks での `COST` の綴り）、`ANALYZE`）、`USE`、`SET CATALOG`、`SET TIME ZONE`、`SET key=value`、`SET` / `RESET`、`REFRESH TABLE`、`MSCK REPAIR TABLE`、`ALTER TABLE ... RECOVER PARTITIONS`、`ANALYZE TABLE ... COMPUTE STATISTICS`。
- `SHOW TABLES`、`SHOW DATABASES` / `SHOW SCHEMAS` / `SHOW NAMESPACES`、`SHOW COLUMNS`、`SHOW CREATE TABLE`、`DESCRIBE`、`SHOW PARTITIONS`（`PARTITION (...)` フィルターなし）、`SHOW [USER|SYSTEM|ALL] FUNCTIONS`。
- `CACHE TABLE`、`UNCACHE TABLE`、`CLEAR CACHE` は受け付けられますが無視されます。StarRocks には、これらのコマンドで埋めたり消したりするテーブルキャッシュがないためです。
- 結果セットの列名: 別名のない式は Spark 3.5 と同じ名前になります（例: `(tc + 1)`、`count(1)`、`CASE WHEN (tc > 0) THEN 1 ELSE 0 END`）。CTAS とビューの列にも同じ名前が使われます。
- データ型のエラー（`[DATATYPE_MISMATCH.*] Cannot resolve "..."`）は Spark と同じように式を出力します。列はデータベース名とテーブル名なしの列名で、二項演算子は括弧で囲みます（例: `Cannot resolve "(b + 1)"`、`Cannot resolve "(true / true)"`）。
- `percentile_cont(p) WITHIN GROUP (ORDER BY x [ASC | DESC] [NULLS FIRST | NULLS LAST]) [FILTER (WHERE cond)]`: 線形補間による連続パーセンタイルで、`DOUBLE` として、ネイティブの `percentile_cont` が `CAST(x AS DOUBLE)` に対して計算します。`DESC` は、Spark の逆順の並びと同じく、昇順での `1 - p` のパーセンタイルを取り（`percentile_cont(0.25) WITHIN GROUP (ORDER BY g DESC)` は `0.75` パーセンタイル）、`NULLS FIRST` / `NULLS LAST` は結果を変えません。数値の `x`（`DECIMAL` を含む）と文字列の `x`（Spark の文字列から `DOUBLE` へのキャストで変換）を受け付けます。`DATE`、`TIMESTAMP`、`BOOLEAN` の `x` は `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]` を、定数でない `p` は `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]` を報告します。定数の `p` は、Spark と同じく文の解析時に評価されます。リテラル、キャスト、定数の算術（`0.5 + 0.6`、`1 / 4`）、文字列（`'0.5'`。Spark の文字列から `DOUBLE` へのキャストで変換）を受け付けます。無限大を含め `[0, 1]` の外の `p` は `[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE]`（`current value = 1.1D`、`current value = Infinity`）を、`NULL` の `p` は `[DATATYPE_MISMATCH.UNEXPECTED_NULL]` を報告し、`NaN` の `p` は Spark と同じく並びの最初の値（`ASC` では最小、`DESC` では最大）を返します。`pi()` と `e()`、およびそれらの算術（`pi() / 4`）も同じように畳み込まれ、チェックされます。`sqrt(0.25)` のように方言が畳み込めない定数の `p` は、`Spark SQL syntax is not supported yet: percentile_cont with a percentage that is a constant expression the Spark dialect cannot fold at analysis time` で拒否されます（[既知の違い](#known-differences)を参照）。パーセンテージがチェックされずにバックエンドに渡されることはありません。`percentile(x, p)` も同じ経路を通ります。別名のない列は Spark と同じ名前になり、たとえば `percentile_cont(0.5) WITHIN GROUP (ORDER BY g DESC)` です（`ASC` と `NULLS FIRST` / `NULLS LAST` は表示されません）。`percentile(g, 0.5)` の名前は `percentile(g, 0.5, 1)` です。`ORDER BY` の項目は 1 つだけ受け付けます（2 つの項目を、Spark 4.2 は `INVALID_WITHIN_GROUP_EXPRESSION`、方言は構文エラーとして報告します）。関数形式の `percentile_cont(x, p)` と `percentile_disc(x, p)` は Spark のエラー（`spark_version` が 3.5 では `[UNRESOLVED_ROUTINE]`、4.2 では `[WRONG_NUM_ARGS]`）を報告します。`percentile(x, p)` と `median(x)` は引き続きネイティブの `percentile_cont` を実行します。ウィンドウ形式と `percentile_disc` はサポートされません。[サポートされない機能](#unsupported)を参照してください。
- `GROUP BY ALL` は、選択リストのうち集約を含まない式でグループ化し、すべての式が集約を含む場合はグローバル集約になります。`FROM` 句の `all` という名前の列が優先されます。集約と集約外の列を混ぜた式（`id + count(*)` など）は `UNRESOLVED_ALL_IN_GROUP_BY` を報告します。
- 数値の `HAVING` 条件は、Spark と同様に値がゼロでないグループを残します（`HAVING SUM(v) + 1`）。ウィンドウ上の `FILTER` 付き集約（`sum(v) FILTER (WHERE c) OVER (...)` など）は `spark_version = 4.2` で実行でき、3.5 モードでは Spark 3.5 のメッセージで拒否されます。
- **`GROUP BY` のない `HAVING`** は、Spark と同じくグローバル集約の条件です。`SELECT 1 FROM t HAVING 1 < 2` は、空のテーブルでも 1 行を返し、条件が偽または `NULL` の場合は行を返しません。選択リストまたは条件に集約関数の外の列があるとエラーになります。
- **`PIVOT`** は、入力の列のうち集約関数にも `FOR` にも使われない列でグループ化します。`sum(e * s)` や `sum(e) FILTER (WHERE s > 1)` の `e` と `s` のように、集約のどの位置にある列も使われた列とみなします。STRUCT のフィールドは列全体とみなします。
- **関数の引数の `*` と `t.*`** は列の並びを表します（`array(*)`、`concat_ws(',', *)`、`coalesce(t.*)`、`count(DISTINCT *)`）。選択リストで展開され、`spark_version = 4.2` では `WHERE` でも展開されます。ほかの句では `INVALID_USAGE_OF_STAR_OR_REGEX` になります。`count(*)` は行数のままで、`count(t.*)` は Spark と同じくエラーです。
- **ジェネレーターの列と同じ名前の選択別名**: 後の項目は Spark と同じく別名を読み取ります。`SELECT 5 AS pos, posexplode(array('x', 'y')) AS (pos, val), pos * 10` の最後の列は 50 です。左側に同じ名前の別名が 2 つあると `AMBIGUOUS_LATERAL_COLUMN_ALIAS` になります。
- **`DATE` と `TIMESTAMP` のリテラル**：`DATE` リテラルは Spark と同じ規則で読み取られます。`DATE '2020'` は 2020-01-01、`DATE '2020-02'` は 2020-02-01 で、日の後にスペースまたは `T` があるとそこで日付が終わります（`DATE '2020-01-01 garbage'` は 2020-01-01）。`DATE '20200101'` は無効なリテラルです。特殊値 `epoch`、`now`、`today`、`yesterday`、`tomorrow`（大文字小文字を区別せず、後ろにタイムゾーンを付けられます。タイムゾーンは検査されますが使われません。`now` にはタイムゾーンを付けられません）は、文の開始時点のセッションタイムゾーンでの値で、`current_date()` と `current_timestamp()` の時点と同じです。Spark が受け付ける 0000 年より前や 9999 年より後の年は、`DATE` 型で表せないため無効なリテラルです。
- **`LIKE` パターン**：リテラルのパターンでエスケープ文字（バックスラッシュ、または `ESCAPE` の文字）が `_`、`%`、それ自身以外の文字の前にある場合や、パターンの末尾にある場合は、Spark と同様に `[INVALID_FORMAT.ESC_IN_THE_MIDDLE]` または `[INVALID_FORMAT.ESC_AT_THE_END]` になります（`'maca' LIKE 'm%aca' ESCAPE '%'`）。
- **`div`**：関数 `div(a, b)` は `div` 演算子と同じです。`DECIMAL` のオペランドがある場合、結果はゼロ方向に切り捨てた正確な商で、型は `BIGINT` です（`div(999999999999999999999, 1000000000000000000000)` は 0）。
- **`RANGE` フレーム上の `first` と `last`**：フレームが現在行で終わる場合（`ORDER BY` 付きウィンドウの既定のフレームがそうです）、`last` はその行の最後のピア行の値を返し、すべてのピア行が同じ値になります。現在行で始まる `RANGE` フレーム上の `first` は最初のピア行の値を返します。`IGNORE NULLS` の場合は StarRocks の `ROWS` フレームのままです。
- **`INSERT` の前の `WITH`**: `WITH c AS (...) INSERT INTO t SELECT ... FROM c` は `INSERT INTO t WITH c AS (...) SELECT ...` として実行されます。CTE が同じ名前を持つ場合も、書き込み先はテーブルです。`WITH` の後のその他の DML 文と、クエリ自体に `WITH` がある `INSERT` は拒否されます。
- **空のトリム文字集合**: 文字集合がリテラルの空文字列（`binary('')` を含む）の場合、`btrim(s, '')`、`trim('', s)`、`ltrim('', s)`、`rtrim('', s)` は Spark と同様に `s` を返します。

### 位置、CHAR/VARCHAR へのキャスト、パーティショニングだけを変える句 \{#positions-casts-to-charvarchar-and-clauses-that-change-only-the-partitioning}

- **`ORDER BY` と `GROUP BY` の位置**: Spark と同じく、`INT` リテラルだけが SELECT リストの位置です。他の整数型のリテラルは定数です。`ORDER BY 1L, id DESC` は `id` だけで並べ替え、`GROUP BY 1L` はすべての行を 1 つのグループにまとめ、`ORDER BY 2147483648`（`BIGINT`）も位置ではありません。`ROLLUP`、`CUBE`、`GROUPING SETS`、`GROUP BY ... WITH ROLLUP | CUBE` 内の `INT` リテラルも位置です。`GROUP BY GROUPING SETS ((1), (2))` は 1 番目と 2 番目の SELECT 項目でグループ化し、SELECT リストの外の位置は `[GROUP_BY_POS_OUT_OF_RANGE]` を報告します。SELECT リストに `*` がある場合、このような位置はサポートされません。
- **`CHAR(n)` または `VARCHAR(n)` への `CAST`** は、Spark と同じく `STRING` へのキャストです。値は切り詰めもパディングもされず（`CAST('abcdef' AS CHAR(3))` は `abcdef`）、`ARRAY`、`MAP`、`STRUCT` の型の内部でも同じです。`CREATE TABLE` の `CHAR(n)` または `VARCHAR(n)` 列は長さを保持します。38 を超える `DECIMAL` の精度は Spark と同じく `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION]` を報告し（方言では `DECIMAL256` を表記できません。そのような列は `sql_dialect = 'starrocks'` で作成してください）、`DECIMAL(0, s)` はサポートされません。
- **`DISTRIBUTE BY`、サブクエリ内の `SORT BY` / `CLUSTER BY`、および `REPARTITION`、`COALESCE`、`REPARTITION_BY_RANGE`、`REBALANCE` ヒント**は、パーティショニングまたはパーティション内の順序だけを変えるもので、計画には入りませんが、Spark と同じくチェックされます。未知の列は通常の列エラーを報告し、パーティション数は正の `INT` でなければならず（`requirement failed: Number of partitions (0) must be positive.`）、`COALESCE` はパーティション数だけを受け付け、その他のパラメータは列名でなければなりません。適用できない結合ヒントは引き続き無視されます。
- **順序付きウィンドウが必要なウィンドウ関数**: `row_number`、`rank`、`dense_rank`、`percent_rank`、`cume_dist`、`ntile`、`lead`、`lag`、`nth_value` は、ウィンドウに `ORDER BY` がない場合に Spark のエラー（`spark_version` が 4.2 では `WINDOW_FUNCTION_FRAME_NOT_ORDERED`）を報告します。ウィンドウ上の集約、`first_value`、`last_value` には `ORDER BY` は不要です。

`spark_*` セッション変数は `sql_dialect` が `spark` の間だけ有効です。Spark 方言では Spark の構文を使用してください。たとえば StarRocks の配列リテラル `[1, 2, 3]` ではなく `array(1, 2, 3)` を使い、型名は `CAST(x AS TIMESTAMP)` のように Spark のものを使います。`DATETIME` と `LARGEINT` は StarRocks の型名で、`CAST(x AS DATETIME)` は文をエラーにします。

### 方言のダウングレード \{#dialect-downgrade}

`enable_dialect_downgrade` がオンの場合（デフォルト）、Spark パーサーが読めない**式を含まないセッション文または管理文**は StarRocks パーサーに渡されます。対象は次のとおりです。

- システム変数をリテラルまたは裸の単語に設定する `SET`（例: `SET SESSION sql_dialect = starrocks`、`SET @@sql_dialect = starrocks`、`SET autocommit = OFF`。1 つの `SET` で複数設定する場合も含む）。裸の単語はテキストとして扱われます。`a.b` のような修飾名、`@@sql_mode`、関数、演算子、サブクエリは裸の単語ではありません。
- ユーザー変数をリテラルに設定する `SET`
- `SHOW`（`SHOW` の `WHERE` フィルターを含む）、`DESC`、`USE`、`ADMIN`、`KILL`、`EXECUTE AS`、`SET ROLE`、トランザクション文、ユーザー・ロール・権限の文、および `DROP TABLE`
- `REFRESH MATERIALIZED VIEW`（パーティションの境界は文字列リテラル）と `CANCEL REFRESH MATERIALIZED VIEW`
- `RENAME`、`ACTIVE`、`INACTIVE`、`SWAP WITH`、`DROP COLUMN` を伴う `ALTER MATERIALIZED VIEW`。その他の `ALTER MATERIALIZED VIEW` はすべて定義です（下記参照）。
- `WHERE` 句を伴う `CANCEL LOAD`、`CANCEL EXPORT`、`CANCEL COMPACTION`。StarRocks のアナライザーはここで、文のキー（`LABEL`、`QUERYID`、`TXN_ID`）とリテラルを比較する `=` を 1 つだけ受け付けます（例: `WHERE LABEL = 'l1'`）。`LABEL = concat('l', '1')` などのその他の条件は解析時に失敗し、何もキャンセルされません。

**StarRocks 構文の定義が StarRocks パーサーに渡されることはありません**: すべての `CREATE TABLE` 形式（`CREATE TABLE ... LIKE`、一時テーブル、生成列、式によるパーティション化を含む）、`ALTER TABLE`（`DROP PARTITIONS WHERE` を含む）、`CREATE MATERIALIZED VIEW`、`SET (...)` プロパティ（`partition_retention_condition` や `time_drift_constraint` など。テキストが式を含む）、リフレッシュ方式（`REFRESH ASYNC EVERY (...)`、`REFRESH MANUAL`）、`ADD COLUMN` を伴う `ALTER MATERIALIZED VIEW`、システム変数を式に設定する `SET`（`SET query_timeout = 60 * 10`）またはユーザー変数を計算値に設定する `SET`、`CREATE FUNCTION ... RETURNS <式>`、および条件が StarRocks のセマンティクスで評価されうる `CREATE`/`ALTER RESOURCE GROUP` と `CREATE DATACACHE RULE`。これらは Spark パーサーのエラーに続けてヒント ` The StarRocks parser can read this statement: to run it, execute SET sql_dialect = 'starrocks' first; it then runs with the StarRocks semantics.` を付けて失敗します。エラーの種類とコードは変わりません。`SET sql_dialect = 'starrocks'` で実行するか、Spark 方言が自分で読める Spark 構文でテーブルを書いてください（`CREATE TABLE ... USING ... TBLPROPERTIES (...)`）。

**変数を読むだけのクエリ**も StarRocks パーサーに渡されます。JDBC クライアントやツールがこのようなクエリを送り、Spark の構文には `@@name` も `@name` もないためです: `SELECT @@autocommit`、`SELECT @@version_comment LIMIT 1`、`SELECT @@session.sql_mode, @a`。このようなクエリは `FROM` を持たず（または `FROM DUAL`）、すべての SELECT 項目が単独の変数で（別名は可）、オフセットなしのリテラル数値の `LIMIT` を最大 1 つだけ持ちます。それ以外のもの、たとえば別の SELECT 項目、変数に対する関数や演算子、`DISTINCT`、`WHERE`、`GROUP BY`、`HAVING`、`ORDER BY`、`WITH`、ヒント、`UNION`、`EXPLAIN`、`INTO OUTFILE` があれば、他のクエリと同じ扱いになります。

その他の**クエリとすべての書き込みが StarRocks パーサーに渡されることはありません**。同じテキストでも StarRocks では意味が異なる場合があるためです（`||` は論理 OR、配列の添字は 1 始まり、`length` はバイト数）。Spark パーサーが読めない文は、`enable_dialect_downgrade = false` のときと同じく Spark パーサーのエラーで拒否されます。対象は次のとおりです。

- `SELECT`、`WITH`、`VALUES`、およびクエリや書き込みに対する `EXPLAIN`
- `INSERT`、`UPDATE`、`DELETE`、`MERGE`、各種ロード、Routine Load、Pipe、`EXPORT`
- `CREATE TABLE ... AS SELECT`（`PROPERTIES` などの StarRocks の句を含む場合も）、`CREATE VIEW`、`ALTER VIEW`
- `SUBMIT TASK`、`PREPARE`、`EXECUTE`、`DEALLOCATE PREPARE`
- 変数をサブクエリに設定する `SET`
- データ処理を行うその他の文（`CALL`、`TRANSLATE` など）

複数の文を含むリクエストは、すべての文が式を含まないセッション文・管理文、または変数を読むだけのクエリである場合にのみダウングレードされます。それ以外の場合はリクエスト全体が拒否され、どの文も実行されません。StarRocks 構文の管理文をクエリと一緒に送った場合も同じです。分けて送ってください。ヒントは、リクエストのすべての文が定義またはセッション文・管理文である場合にのみ付きます。クエリ（変数を読むだけのクエリを含む）や書き込みを含むリクエストは、Spark パーサーのエラーだけになります。`enable_dialect_downgrade = false` では、どの文も StarRocks パーサーに渡されず、ヒントも付きません。

`SHOW VARIABLES`、`KILL`、`EXECUTE AS` など、ダウングレードが必要なセッション文と管理文は、`enable_dialect_downgrade = false` では使用できません。

JDBC のサーバーサイドプリペアドステートメント（`useServerPrepStmts=true`）では、Spark 方言で `?` パラメータを含む文は拒否されます。ドライバーのデフォルトであるクライアントサイドのプリペアドステートメントには影響しません。

### 一時テーブル \{#temporary-tables}

`CREATE TEMP TABLE`、`[CREATE OR] REPLACE TEMP TABLE`、`DROP TEMP TABLE` は、Databricks の一時テーブルのセマンティクスに従います。オープンソースの Spark 3.5 と 4.2 はこれらの文をサポートしていませんが、方言はどちらの `spark_version` でも受け付けます。`TEMP` と `TEMPORARY` は同じキーワードです。これらの文は Spark 方言自身が変換し、StarRocks パーサーにフォールバックすることはないため、CTAS のクエリは Spark のセマンティクス（ANSI モード、型の導出）を保持し、列の型は同じクエリの永続的な CTAS と同じです。一時テーブルは StarRocks のセッション一時テーブルで、作成したセッションからのみ見えます。

- `CREATE TEMP TABLE [IF NOT EXISTS] t` は、列リスト `(a INT, b STRING COMMENT '...')`、`AS query`、`AS VALUES (...), (...) AS v(a, b)` のいずれかを取ります。
- `CREATE OR REPLACE TEMP TABLE t ...` は、セッションにテーブル `t` があれば削除してから新しいテーブルを作成します。`REPLACE TEMP TABLE t ...` はテーブルが存在することを要求し、存在しなければ `Temporary table 't' doesn't exist` を報告します。置き換えはアトミックではありません。新しいテーブルの作成またはそのクエリが失敗した場合、古いテーブルは既に削除されています。`IF NOT EXISTS` と `REPLACE` を同時に指定するとエラーになります。
- `DROP TEMP TABLE [IF EXISTS] t` はセッションのテーブルを削除します。`PURGE` を受け付けます。
- 次の句は、句の名前を示すエラーで拒否されます: `USING`、`LOCATION`、`PARTITIONED BY`、`CLUSTER BY`、`OPTIONS`、`TBLPROPERTIES`、および `EXTERNAL`、`CLUSTERED BY`、`SKEWED BY`、`ROW FORMAT`、`STORED AS`。`db.t` のようにデータベース付きで書いた名前は、`CREATE`、`REPLACE`、`DROP TEMP TABLE` のいずれでも拒否されます。一時テーブルはデータベースではなくセッションに属するためです。生成列など、方言が変換しない文の部分は `CREATE TEMPORARY TABLE is not supported: <reason>` で拒否されます。
- 名前解決: データベースのないテーブル名は、まずセッションの一時テーブルに、次に現在のデータベースの永続テーブルに解決されます。`db.t` や `spark_catalog.db.t` のようにデータベース付きで書いた参照は、クエリ内でも、`INSERT`、`UPDATE`、`DELETE` などテーブルを指定する文のターゲットでも、一時テーブルに解決されることはありません。これはデフォルトの StarRocks 方言とは異なります。デフォルトの方言は、名前にデータベースがあるかどうかにかかわらず一時テーブルを先に探します。ビューの本体内のテーブル参照は、データベースの有無にかかわらず、またビューをどの方言で作成したかにかかわらず、一時テーブルに解決されることはありません。ビューを読む Spark 方言のクエリは、セッションに同名の一時テーブルがあっても、ビュー定義の永続テーブルを読みます。ビューを読むデフォルトの StarRocks 方言のクエリは、ビューをどの方言で作成したかにかかわらず StarRocks のルールを維持し、一時テーブルを先に探します。

Databricks との既知の違い:

- 一時テーブルに対する `DELETE` は、Databricks と同じく拒否されます。代わりに、残す行でテーブルを再作成してください（例: `CREATE OR REPLACE TEMP TABLE t AS SELECT ...`）。
- 一時テーブルに対する `UPDATE` は拒否されますが、Databricks はサポートしています。また、方言は `MERGE INTO` をまったくサポートしません。代わりに `CREATE OR REPLACE TEMP TABLE ... AS SELECT` でテーブルを再作成してください。
- `CREATE OR REPLACE TEMP TABLE t AS SELECT ... FROM t` と `REPLACE TEMP TABLE t AS ...`、つまりクエリが置き換え対象の一時テーブルを読む置き換え（サブクエリ、CTE の本体、結合で読む場合も含む）は、何かを削除する前に `cannot read the temporary table it replaces: t` で拒否されるため、古いテーブルとその行はそのまま残ります。Databricks はこの文をサポートしています。先に行を別の一時テーブルにコピーしてください。同名の CTE、データベース付きで書いた参照、ビューの本体は一時テーブルを指さないため、影響を受けません。
- Databricks は一時テーブルを遅くとも作成から 7 日後に削除します。StarRocks にはそのような制限はなく、テーブルはセッションの終了時に削除されます。
- エラーは StarRocks のメッセージであり、Databricks のエラークラスではありません。

## サポートされない機能 \{#unsupported}

次の Spark 機能は明確なエラーとともに拒否されます。StarRocks のセマンティクスでエミュレートされることはありません。

- `CREATE [OR REPLACE] [GLOBAL] TEMPORARY VIEW`: 一時ビューには StarRocks にないセッションレベルのレジストリが必要です。代わりに永続的な `CREATE VIEW` または CTE を使用してください。
- `CREATE [TEMPORARY] FUNCTION ... AS 'class' [USING JAR ...]`: 代わりに `CREATE GLOBAL FUNCTION` で UDF を登録してください。
- `UNPIVOT`。
- 次の位置の `*`: `struct`、`any_value`、`first`、`last` の引数、`x IN (*)`、関数呼び出しの中の `EXCEPT` 付きの星印、STRUCT 列の星印（`array(s.*)`）、`FILTER` または `OVER` を伴う呼び出し、選択リストのジェネレーター関数と一緒に、またはその引数の中で使う場合。代わりに列を書き並べてください。`GROUP BY` のない `HAVING` と選択リストのジェネレーター関数の組み合わせも拒否されます。
- 空のグルーピングセットだけの `GROUP BY` で集約関数がない場合の、選択リストのジェネレーター関数。また、複数の空のグルーピングセット（`GROUPING SETS ((), ())`）でのウィンドウ関数の `SELECT DISTINCT`。代わりにサブクエリで集約してください。
- `range` 以外のテーブル値関数、および `LATERAL` サブクエリと `LATERAL` テーブル値関数（`FROM t, LATERAL (SELECT ...)`、`LATERAL range(0, c)`）。`LATERAL VIEW` はサポートされます。
- 日付とタイムスタンプの加減算以外の `INTERVAL` 値: `date ± INTERVAL ...` と `timestamp ± INTERVAL ...` はサポートされますが、`SELECT INTERVAL 10 YEAR 20 MONTH`、`extract(YEAR FROM INTERVAL ...)`、`VALUES` テーブルのインターバル列のように、値や列がインターバルになるクエリは、StarRocks にインターバル型がないため拒否されます。
- `FILTER` 句を持つ `DISTINCT` 集約（`count(DISTINCT x) FILTER (WHERE c)` など）: フィルターを無視して実行せず、拒否します。`DISTINCT` でない集約の `FILTER` 句はサポートされます。
- `spark.sql.legacy.ctePrecedencePolicy = LEGACY`（外側の CTE 定義が内側の同名の定義より優先される）: `CORRECTED` と `EXCEPTION` はサポートされます。[セッション変数と設定](#session-variables-and-configuration)を参照してください。
- StarRocks のプランナーが実行できないクエリの形は、プランナー自身のメッセージで拒否されます: `EXCEPT ALL` と `INTERSECT ALL`、相関条件が等値でない（`Not support Non-EQ correlated predicate`）、相関列が `WHERE` 句の外にある、集合演算の分岐の中にある（`EXISTS (SELECT ... WHERE z.c = t.c UNION SELECT ...)`。`UNION`、`INTERSECT`、`EXCEPT` のいずれも `Correlated subquery with UNION, INTERSECT or EXCEPT is not supported`。Spark 4.2 は実行でき、Spark 3.5 も拒否します）、定数を量化比較する（`1 = ANY (SELECT ... WHERE t.c = ...)`）、または集約を含む `IN` サブクエリ（`c IN (SELECT count(*) + 1 ... WHERE t2.c = t1.c)`）である相関サブクエリ、`ORDER BY ... LIMIT` やウィンドウ関数を含む `EXISTS` サブクエリ（4.2 では、`GROUP BY` のない集約の `HAVING` 句と一緒であれば受け付けます）、`ORDER BY` 内のサブクエリ、両端が有界オフセットの `RANGE` ウィンドウフレーム、`STRUCT` の `max`/`min`、`ARRAY` または `STRUCT` をキーとする `MAP` の `GROUP BY` キー、そして Spark 4.2 の `JOIN ... APPROX NEAREST n BY SIMILARITY`。
- `TRANSFORM ... USING`。
- `INSERT OVERWRITE [LOCAL] DIRECTORY`: StarRocks の `INSERT INTO FILES(...)` はアンロードであり、上書き（ディレクトリのクリーンアップ）のセマンティクスがなく、TEXTFILE/JSON 形式にも対応していません。
- パーセンテージ、`BUCKET`、バイト数による `TABLESAMPLE`。サポートされるのは `TABLESAMPLE (n ROWS)` のみです。
- `UPDATE` または `DELETE` での対象テーブルの別名、すべての `MERGE INTO` 文（4.1 ブランチには MERGE INTO 文がありません）、`SET t.c1 = ...` のように対象テーブル名で修飾した列の代入、および定数でない `TIMESTAMP AS OF`。StarRocks にはこれらの形式に相当するものがないため、黙って無視せずに拒否します。
- `session_user()`: Spark 3.5.2 にはこの関数がないため、Spark 方言は拒否します（デフォルトの StarRocks 方言は引き続きサポートします）。`user()` と `current_user()` はキーワード形式と括弧付き形式の両方がサポートされ、Spark と同じくホストなしのユーザー名を返します（`current_user()` は `'alice'@'%'` ではなく `alice`）。そのため `WHERE owner = current_user()` のような行フィルターが一致します。ビューは呼び出しを保存し、ビューをクエリするユーザーについて評価します。
- ウィンドウ関数としての `percentile_approx` と `approx_percentile`。Spark は `percentile_approx(x, 0.5) OVER (PARTITION BY g)` をウィンドウ集約として評価しますが、StarRocks は `OVER` 句を `Function 'spark_percentile_approx(...)' not supported with OVER clause` で拒否します。代わりに `GROUP BY` を伴う集約を使用してください。
- `percentile_cont(p) WITHIN GROUP (ORDER BY x) OVER (...)`: Spark はパーティション全体に対して評価しますが、方言は `percentile_cont(p) WITHIN GROUP (ORDER BY x) with OVER is not supported in the Spark dialect` で拒否します。`GROUP BY` でパーセンタイルを計算し、結合で戻してください。`median(x) OVER (...)` と `percentile(x, p) OVER (...)` も同じ理由で StarRocks に拒否されます（`not supported with OVER clause`）。
- `percentile_disc(p) WITHIN GROUP (ORDER BY x)`: Spark は累積分布が `p` に達する最初の値を `DOUBLE` として返しますが、ネイティブの `percentile_disc` は一部の入力で別の値を選ぶため（`1, 2, 3, 4` の `percentile_disc(0.5)` は Spark では `2.0`、ネイティブでは `3`）、方言は異なる値を返す代わりに拒否します。
- 同じセマンティクスを持つ同等機能がない関数。エラーメッセージには理由が含まれます。たとえば `hash` と `xxhash64`（Spark はシード 42 と異なる型ルールを使用）、`from_json` / `parse_json`（スキーマと VARIANT のセマンティクス）、`sha` / `sha1`、`aggregate` / `reduce`、`zip_with`、`skewness` / `kurtosis` / `mode`、`bit_and` / `bit_or` / `bit_xor`、`regr_*`、`initcap`、`arrays_zip`、`FLOAT` または `DOUBLE` 以外の要素の `arrays_overlap` と `array_except`（[NaN、符号付きゼロ、結果の型](#nan-signed-zero-and-result-types)を参照）、およびシード付きの `rand(seed)` / `random(seed)` / `randn(seed)` です。
- プランナーが重複を除けない Spark の `DISTINCT` 集約: クエリは、重複した値の集約を返す代わりに `DISTINCT aggregate … was not rewritten` で拒否されます。チェックは、書かれた方言を保持する関数呼び出しに基づくため、デフォルトの方言で作成したビューは変わらず実行されます。1 つの集約内の複数の `DISTINCT` の `count`、`sum`、`array_agg` 呼び出し（定数の `UNION ALL` に対する `count(DISTINCT x), sum(DISTINCT x)` など）は重複が除かれます（デフォルトの方言でも同じです。以前のリリースは `2, 3` ではなく `3, 4` を返していました）。単一の `count(DISTINCT ...)`、`sum(DISTINCT ...)`、および重複を除く集約 `array_agg`、`group_concat`、`spark_collect_list`、`spark_collect_set` も同様です。
- StarRocks に同名の関数があるものの、方言が分類していない関数。StarRocks の関数を実行して異なる結果を返すのではなく、解析が明示的なエラーで失敗します。Spark 3.5.2 と StarRocks が共有するすべての関数は、書き換え、拒否、同等性の証明、文書化した違いを伴う受け入れのいずれかに分類されているため、このエラーは、その関数がこのリリースの後にどちらかの側に追加されたことを意味します。チェックの対象は Spark 方言で解析された文だけです。他の方言で作成したビューやマテリアライズドビューは変わらず実行されます。

`ADD JAR`、`ADD FILE`、`LIST JAR` は互換性のために受け付けられますが、通知とともに無視されます。4.1 ブランチには `SHOW WARNINGS` がないため、通知は FE ログに書き込まれます。セッションに JAR は登録されないため、一時関数の定義には使用できません。

## 許容されるセマンティクスの違い \{#accepted-semantic-differences}

StarRocks に同等機能があるものの動作が同一でない場合、この方言は StarRocks のセマンティクスを使用し、StarRocks エンジンは変更しません。

- **DECIMAL の精度とスケール**: Spark は修飾なしの `DECIMAL` を `DECIMAL(10,0)` とみなし、Spark のルールで中間の精度とスケールを導出します。この方言は StarRocks の精度、スケール、算術ルールを使用するため、中間の型と丸めが異なる場合があります。`avg`、`ceil`、`floor` の結果の型は例外です。[Spark の値で評価される関数](#functions-with-spark-values)を参照してください。`DECIMAL` の `round` も例外で、Spark の型になります（`DECIMAL(7,2)` の `round(v, 1)` は `DECIMAL(7,1)`）。`DECIMAL` の単項マイナスも例外で、オペランドの型を保持します。
- **キャストの寛容さ**: 定数でない `CAST(string AS INT)` または `CAST(string AS BIGINT)` は Spark の整数パーサーを使用します。前後の空白をバイト単位で除去し、符号は 1 つまで、指数表記は受け付けず、小数部分はゼロ方向に切り捨てます（`'1.5'` は `1`、`'1e3'` は `NULL`、`INT` としての `'2147483648'` は `NULL`）。厳格な ANSI の形式と寛容な形式のどちらにするかは文の解析時に決まるため、ビューは作成したセッションの動作を保持し、ANSI のエラーテキストは Spark の `CAST_INVALID_INPUT` ではなく StarRocks 風のものです。`TINYINT` または `SMALLINT` への `CAST` も同じ Spark パーサーを使用するため、`CAST('1.5' AS TINYINT)` は `1`、`CAST('128' AS TINYINT)` は `NULL` です。`spark_ansi_enabled` がオンの場合は、厳格なパーサーが小数や範囲外の値に対してエラーを報告します。`TRY_CAST` とアナライザーが追加する暗黙の型変換（`'1.5' = 1`）は StarRocks のキャストルールを維持します（`TRY_CAST('1.5' AS TINYINT)` はどちらの方言でも `NULL`）。`spark_ansi_enabled` は ANSI モードを `sql_mode` のオーバーフローとゼロ除算のビットにもマップします。それ以外の Spark の厳格な ANSI キャストの動作はエミュレートしません。`spark_ansi_enabled` がオンの場合、厳格な解析のエラーは式が評価される行でのみ報告されます。（`'abc'`、`'12'`）に対する `case when s rlike '^[0-9]+$' then cast(s as int) else -1 end` は、選ばれた分岐だけが評価されるため、Spark と同じくエラーなしで `-1` と `12` を返します。非 ANSI の基準は影響を受けません。寛容なパーサーはエラーを報告せず `NULL` を返すためです。キャストの変換は、数値の境界と有限でない入力でも異なります。`CAST('NaN' AS DOUBLE)`、`CAST('Infinity' AS DOUBLE)`、`CAST('-Infinity' AS DOUBLE)` は StarRocks では `NULL`、Spark では `NaN`/`±Infinity` です。`INT`/`BIGINT` の範囲外または有限でない `DOUBLE` や `FLOAT` は、StarRocks では `NULL`、Spark では実装定義の値です（たとえば `CAST(1e30 AS INT)` は StarRocks では `NULL` で、`FLOAT` の場合 Spark は `2147483647` を返します）。整数の範囲外の `DECIMAL` は、`spark_ansi_enabled` がオフなら Spark に従い（[Spark の値で評価される関数](#functions-with-spark-values)を参照）、オンなら `NULL` で、Spark は `CAST_OVERFLOW` を報告します。宣言された精度を超える文字列から `DECIMAL` へのキャストは、Spark では `NULL` を、StarRocks では飽和した値または幅を超えた値を返します（例: `CAST('92233720368547758070000' AS DECIMAL(20,4))`）。年だけの日付文字列 `CAST('0042' AS DATE)` は、Spark では `0042-01-01`、StarRocks では `NULL` です。
- **TIMESTAMP の精度とタイムゾーン**: `TIMESTAMP`、`TIMESTAMP_LTZ`、`TIMESTAMP_NTZ` は、タイムゾーンを持たない `DATETIME` にマップされます。小数秒の精度は、Spark の固定のマイクロ秒精度ではなく StarRocks の `DATETIME` 型に従います。セッションのタイムゾーンに依存する変換は `time_zone` 変数を使用し、Spark のタイムスタンプの瞬間（instant）セマンティクスは保持されません。
- **最小値の `abs`**: Spark 方言は Spark に従い、値はラップアラウンドします。`abs(INT_MIN)` は `-2147483648`、`abs(BIGINT_MIN)` は `-9223372036854775808` で、結果は引数の型を保持します（`typeof(abs(i))` は `int`）。より広い型で正の大きさを返すのは（`BIGINT` の `2147483648`）、デフォルトの StarRocks 方言だけです。
- **NULL 配列の `explode`**: `explode(CAST(NULL AS ARRAY<STRING>))` は、Spark では 0 行を返し、StarRocks では `table function not support null parameter` を報告します。
- **`LARGEINT` または `DECIMAL256` の引数を持つ `pmod`**: Spark にはどちらの型もないため、このような引数ではネイティブの StarRocks 関数が実行されます。その他の引数型はすべて Spark に従います。文字列の引数は二項算術を通るため、`pmod(5, '3')` は `DOUBLE` の `2.0` です（数値でない文字列は `NULL`）。`BOOLEAN`、`DATE`、`DATETIME`、バイナリの引数は、Spark の `DATATYPE_MISMATCH` と同じく解析エラーになります。数値の引数は Spark の `DECIMAL` の結果型を保持し、除数がゼロの場合は `NULL` を返します。
- **1 年から 9999 年の範囲外の `from_unixtime`**: Spark が 5 桁の年や紀元前の年として表示する負の秒数や非常に大きな秒数は、`DATETIME` 型で表現できないため `NULL` になります（たとえば `from_unixtime(-62167219200)` はここでは `NULL`）。
- **夏時間の切り替え付近での 2 引数の `unix_timestamp` / `to_timestamp`**: Spark 3.5 系が使う LEGACY パーサーでは、どちらのエンジンも `SimpleDateFormat` に従います。春の切り替えのギャップ内の壁時計時刻は `NULL` になり（例: `Asia/Shanghai` での `to_timestamp('1986-05-04 02:30:00', 'yyyy-MM-dd HH:mm:ss')`）、秋の重複区間内の壁時計時刻は標準時のオフセットを取ります。そのため `unix_timestamp('1986-09-14 01:30:00', 'yyyy-MM-dd HH:mm:ss')` は +0800 の瞬間 `527016600` で、この繰り返される壁時計時刻に対して `Z`/`z` は `+0800`/`CST` を出力します。既に `TIMESTAMP` である値（`CAST('1986-09-14 01:30:00' AS TIMESTAMP)` など）は、代わりに早い方のオフセットを保持します。これは Spark のキャスト経路で Java の `ZonedDateTime` が行うことです。CORRECTED ポリシーでは、Spark はギャップの時刻を前方にずらし、重複には早い方のオフセットを使うため、これらのプローブは差分比較ハーネスに登録されたままです。このタイムゾーンでは、これらの切り替えは 1940〜1949 年と 1986〜1991 年に発生します。
- **`DOUBLE` または `FLOAT` の積の符号付きゼロ**: 乗算は StarRocks のもので、どちらかのオペランドがゼロなら（高速化のため乗算を省略して）`0.0` を返します。そのため `0.0` の列に対する `f * -1`、`-1 * f`、`f * -0.0D`、`f * 0.0D * -1` は、ここでは `0.0`、Spark では `-0.0` で、このような積の除算やその他の式（`(f * -1) / 3`）も同様です。違いが現れるのは、ゼロの符号が見える場所だけです。そのテキスト（`CAST(x AS STRING)`）、`1 / x`（Spark では `-Infinity`）、`atan2`、`DISTINCT`（次の項目を参照）です。単項マイナス（`-f`）、列の除算（`f / -1` は Spark と同じく `-0.0`）、2 つの定数の積（`0.0D * -1`。IEEE の積で畳み込み）は符号を保持します。同じ理由で、`NaN` や無限大とゼロの積も `0.0` になります。[既知の違い](#known-differences)を参照してください。
- **StarRocks のセマンティクスを維持する `NaN` と `-0.0` のキー**: `GROUP BY`、`SELECT DISTINCT`、`UNION` / `INTERSECT` / `EXCEPT`、`IN` サブクエリのキーは、Spark 方言で書いたクエリとそこで作成したビューでは Spark に従います。このリリースより前に作成されたビューは StarRocks SQL を読み、これらのキーは StarRocks のセマンティクスを維持します（`-0.0` と `0.0` は 2 つのグループ）。[ANSI モード](#ansi-mode)のビューの項目を参照してください。グループキーでもある集約の引数は、正規化されたキーではなく値を読みます（`collect_list(x) ... GROUP BY x` は `-0.0` を保持）。`FLOAT` または `DOUBLE` を含む `MAP` は StarRocks のキーを維持します。Spark はこれをキーとして拒否するか、正規化します。列と `NaN` 以外の定数との比較（`x > 1.5`）は StarRocks の比較です。[NaN、符号付きゼロ、結果の型](#nan-signed-zero-and-result-types)を参照してください。
- **符号付きゼロの `percentile_cont`**: StarRocks の `percentile_cont` の線形補間は `0.0` を加えるため、2 つの `-0.0` の間のパーセンタイルは `0.0` になり、Spark は `-0.0` を返します。
- **`DOUBLE` の符号付きゼロの `sum(DISTINCT)` と `avg(DISTINCT)`**: `count(DISTINCT x)` は Spark と同じく `0.0` と `-0.0` を 1 つの値として、すべての `NaN` を 1 つの値として数えます（[NaN、符号付きゼロ、結果の型](#nan-signed-zero-and-result-types)を参照）。`sum(DISTINCT x)` と `avg(DISTINCT x)` は StarRocks の集合を維持します。これも単一の `DISTINCT` 集約では `0.0` と `-0.0` を 1 つの値として扱いますが、クエリに複数の `DISTINCT` 集約がある場合は分けることがあります。この違いは差分比較ハーネスに `dist_double_signed_zero` として登録されています。
- **`hash` と `xxhash64`**: Spark はシード 42 と独自の型ルールを使用するため、異なる値で実行せずに拒否します。
- **`array_intersect`**: どちらの方言も重複を除いた共通要素を返して NULL を保持しますが、Spark は要素の順序を定義せず、StarRocks は最初の配列の順序を保持しません。
- **`get_json_object`**: ネストした配列やオブジェクトは、`,` と `:` の後に空白を入れて再シリアライズした JSON として返されるため、`get_json_object('{"a":{"b":[1,2]}}', '$.a')` は Spark の `{"b":[1,2]}` ではなく `{"b": [1, 2]}` を返します。スカラーはそのまま返されます。
- **`version()`**: Spark のバージョンではなく StarRocks のバージョン文字列を返します。
- **`localtimestamp()`**: セッションの壁時計時刻を `DATETIME` として返すため、`typeof(localtimestamp())` は `timestamp` で、Spark は `timestamp_ntz` を返します。値は `now()` と `current_timestamp()` と同じです。Spark と同じく、`now`、`current_timestamp`、`localtimestamp` は引数を取りません。`now(1)` は StarRocks の `now(precision)` を実行するのではなく `[WRONG_NUM_ARGS]` を報告します。
- **`timestamp_millis` と `timestamp_micros`**: 使用できません（`UNRESOLVED_ROUTINE`）。`timestamp_seconds` と数値の `to_timestamp` は Spark と同じです。小数部分を含むエポックからの秒数で、1970 年より前も同様です。`timestamp_seconds` は Spark と同じく `long overflow`、`Rounding necessary`、`Overflow` を報告します。小数部分が 9 桁を超える `DECIMAL` 引数は先に 9 桁へ丸められ、`Rounding necessary` は丸めた値で判定されます。
- **集約の `typeof` を伴う `SELECT DISTINCT`**: `select distinct typeof(count(*)) from t` は、`select distinct count(*) from t` と同じく `DISTINCT` と集約の併用に対する StarRocks のエラーを報告し、Spark は 1 行を返します。`DISTINCT` がなければ、集約の `typeof` は Spark と同じく 1 行を返します。

## Spark の値で評価される関数 \{#functions-with-spark-values}

次の関数は StarRocks の式では再現できないため、方言は Spark のルールを実装したバックエンド関数を実行します。同名の関数は、他のすべての方言で StarRocks の動作を維持します。`spark_*` 関数は内部のバックエンド組み込み関数です。`SHOW FUNCTIONS` はユーザー定義関数だけを表示するため、これらはそこではなく `EXPLAIN` とクエリプロファイルに現れます。また引数と結果の型は安定したインターフェースではないため、Spark 方言を通してのみ呼び出してください。

- `collect_list` と `collect_set`（`spark_collect_list`、`spark_collect_set`）: NULL 値は破棄され、空のグループまたは全 NULL のグループは空の配列を返します。
- `DECIMAL` の `avg`: 結果は `DECIMAL(min(p + 4, 38), min(s + 4, 38))` で、最後の除算で HALF_UP により 1 回だけ丸めます。その他の引数型は StarRocks の集約を維持します。
- `p <= 28` の `DECIMAL(p, s)` の `sum` と `avg`（たとえば TPC-DS のすべての `DECIMAL(7,2)` の金額）は、ネイティブの `sum` と、`avg` ではさらにネイティブの `count` を実行し、最終値だけをチェックします。`sum` は `DECIMAL(p + 10, s)` を返し、合計がその型に収まらない場合は `NULL`（`try_sum` と ANSI オフ）になるか `[NUMERIC_VALUE_OUT_OF_RANGE]` を報告します（ANSI オン）（`spark_decimal_check`）。`avg` はその正確な合計を件数で 1 回割り、`DECIMAL(p + 4, s + 4)` に HALF_UP で丸めます（`spark_decimal_divide`）。これは `spark_avg` が計算する値です。空のグループまたは全 NULL のグループはどちらも `NULL` を返し、`typeof` は Spark の型です。集約がネイティブのものなので、ネイティブの最適化が適用されます。集約は結合の下にプッシュダウンされ、`sum(v)` と `count(v)` を持つ集約マテリアライズドビューは、より粗い粒度で Spark のクエリに応答します。結果が Spark と異なるのは、正負の値が混在する 10^10 行を超える単一のグループで、部分和が `DECIMAL(p + 10, s)` を外れてから戻ってくる場合だけです。10^10 行未満ではどの部分和も範囲を外れることはなく、外れる場合は Spark 自身の結果も行のパーティションへの分け方に依存します。エラーを報告しうる引数は次の項目の動作を維持するため、プッシュダウンされた集約が、結合で取り除かれる行に対してそれを評価することはありません。ANSI モードがオンの場合、これは、列またはゼロによる `DECIMAL` の除算、結果の型が精度を失う（調整前に 38 桁を超える。例: `DECIMAL(38,10) * DECIMAL(38,10)`）`DECIMAL` の `+`、`-`、`*`、`/`、ANSI のキャスト、または ANSI モードでエラーを報告するその他の関数を含む引数です（`sum(price / quantity)` は `spark_sum` を維持します）。正確な結果の型が 38 桁以下の `DECIMAL` の `+`、`-`、`*`、および正確な結果の型が同じく 38 桁以下の、ゼロでない定数による `DECIMAL` の除算はエラーを報告できないため数えません。そのため `sum(price - discount)`、`sum((price - discount) / 2)`、`sum(price)`、`sum(CASE WHEN ... THEN price END)` はネイティブの `sum` を実行します。また、どのモードでも、計算された部分番号を伴う `split_part` のように常にエラーを報告しうる関数を含む引数も対象です。`DISTINCT` 形式、`PIVOT` の集約、および `spark_sum` / `spark_avg` を保存した既存のビューやマテリアライズドビューは、次の項目の動作を維持します。現在作成するビューはネイティブの形式を保存し、Spark の型を保持します。
- `p > 28` の `DECIMAL` の `avg` と `sum`、それらの `DISTINCT` 形式、およびエラーを報告しうる引数を持つ形式（`spark_avg`、`spark_sum`）は、オーバーフローすると `NULL` になります。アキュムレータは `DECIMAL(min(p + 10, 38), s)` なので、収まらない合計は部分集約と最終集約のどの段階でも `NULL` のままで、`avg` は、累積和がその型に収まらない場合、または丸めた商が結果の型に収まらない場合に `NULL` です。`sum` は `DECIMAL(min(p + 10, 38), s)` を返し、空のグループまたは全 NULL のグループはどちらも `NULL` を返します。これらの集約は結合の下にプッシュダウンされず、マテリアライズドビューのロールアップも使いません。正確な結果が最大の有限値を超える `DOUBLE` の合計や平均は、その境界で異なることがあります。エンジンごとに累積の順序が異なるため、Spark は `Infinity` にオーバーフローし、StarRocks は `1.7976931348623157e+308` に留まることがあり、どちらの値も入力の順序で変わります。境界より下では、結果は通常の浮動小数点の丸めの範囲内で一致します。
- `DECIMAL` の `ceil` と `floor`: 結果は `DECIMAL(min(p - s + 1, 38), 0)`、スケールが 0 の場合は `DECIMAL(p, 0)` で、HALF_EVEN のキャストを経由せず引数自身の桁から計算します。`DOUBLE` の引数は `spark_ceil_double` / `spark_floor_double` を実行します。Spark と同じく、`NaN` は `0` を返し、範囲外の値は `BIGINT` の境界に飽和します。整数の引数は `DOUBLE` を往復せずに `BIGINT` としてそのまま返されるため、Spark と同じく `ceil(cast(9007199254740993 as bigint))` はすべての桁を保持し、`floor(9223372036854775807)` はオーバーフローしません。Spark にない型である `LARGEINT` の列は、`LARGEINT` としてそのまま返されます。
- `round`、`bround`、スケール付きの `ceil` / `ceiling` / `floor`（`spark_decimal_round`、`spark_double_round`、`spark_round`）: `bround(x, d)` は HALF_EVEN、`round(x, d)` は HALF_UP で丸め、結果の型は Spark と同じです。`DECIMAL(p, s)` の引数は `DECIMAL(min(p - s + 1 + min(s, d), 38), min(s, d))` を、負の `d` では `DECIMAL(min(max(p - s + 1, 1 - d), 38), 0)` を返すため、`DECIMAL(7,2)` の `bround(v, 1)` は `DECIMAL(7,1)` で、`bround(1.25, 1)` は `1.2` です。整数は型を保持します。`bround(25, -1)` は `20` で、オーバーフローは ANSI モードがオフならラップアラウンドし、オンなら `[ARITHMETIC_OVERFLOW]` を報告します（`bround(2147483647, -1)` は `-2147483646`）。`DOUBLE` または `FLOAT` は型を保持します。`ceil(x, d)` と `floor(x, d)`（Spark の `RoundCeil` と `RoundFloor`）は、まず Spark と同じく `x` を `DECIMAL` に変換し（`TINYINT` は `DECIMAL(3,0)`、`SMALLINT` は `DECIMAL(5,0)`、`INT` は `DECIMAL(10,0)`、`BIGINT` は `DECIMAL(20,0)`、`FLOAT` は `DECIMAL(14,7)`、`DOUBLE` は `DECIMAL(30,15)`）、同じ型ルールで `DECIMAL` を返します。整数でスケールが 0 の場合も同じで、`ceil(125, -1)` は `DECIMAL(11,0)` の `130`、`ceil(9223372036854775807, -1)` は `9223372036854775810` です。`1e300` のように `DECIMAL(30,15)` の外にある `DOUBLE` は、ANSI モードがオフなら `NULL`、オンなら `[NUMERIC_VALUE_OUT_OF_RANGE]` を報告し、`NaN` または `±Infinity` は `NULL` です。`ceil` または `floor` の文字列の引数はまず `DECIMAL(38,18)` に変換されるため、`ceil('1.5', 1)` は `DECIMAL(22,1)` の `1.5`、`ceil(NULL, 1)` はその型の `NULL` です。スケールは定数の整数でなければなりません。`ceil(v, k)` と `ceil(v, NULL)` は `[NON_FOLDABLE_ARGUMENT]` を、列 `k` を伴う `round(v, k)` と `bround(v, k)` は `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]` を報告し、`round(x, NULL)` と `bround(x, NULL)` は `NULL` を返します（`round(2.5d, NULL)` は `DOUBLE` の `NULL`）。`DECIMAL` の丸めは正確です。38 桁に収まらない結果は、Spark と同じく ANSI モードのオン・オフにかかわらずエラーを報告します。`spark_version` が 3.5 では `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION]`、4.2 では `[NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION]` です（たとえば、38 個の 9 からなる `DECIMAL(38,0)` をスケール `-1` で `ceil`）。オーバーフローしうるのは 38 桁の結果の型だけなので、`DECIMAL(7,2)` の列の `round(v, 1)` は、条件付き評価と集約のプッシュダウンにとって通常の式のままです。ビューやマテリアライズドビューは、これらの関数を結果の型とともに保存します。
- **`DOUBLE` または `FLOAT` の `round` の動作の変更**: スケールが定数の場合（または省略した場合）、`round` は二進の値ではなく、Spark が丸める十進の形、つまり値の `Double.toString`（`FLOAT` はまず `DOUBLE` に拡張）を丸めるようになりました。そのため `round(0.285d, 2)` は Spark と同じく `0.29` で、以前のビルドは `0.28` を返していました（`0.285` の二進の値は `0.28499999...`）。`round(-0.125d, 2)` は `-0.13` です。`FLOAT` の `round` は `FLOAT` を返し、`1.15f` の `round(f, 1)` は `1.1`（`1.15f` は `1.149999976...`）で、`NaN` と `±Infinity` はそのまま返されます。以前のビルドが実行していた列のスケールによる `round(x, k)` は、Spark と同じく `[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT]` を報告するようになり、`DECIMAL` の `round` は `spark_decimal_round` を実行するようになったため、38 桁を超える結果は前の項目のオーバーフローエラーを報告します。以前のビルドが作成したビューは、再作成するまで以前の丸めを維持します。
- `percentile_approx` と `approx_percentile`（`spark_percentile_approx`）: Spark 3.5.2 の Greenwald-Khanna サマリーを正確に移植したもの（同じ先頭バッファ、圧縮のしきい値、マージの差分、整数の `targetError` 算術）を実行し、結果の型は Spark に従います。`INT` は分位数をゼロ方向に切り捨て、`DECIMAL` は精度とスケールを保持し、`DATE` / `TIMESTAMP` は自身の型を保持します。`ARRAY<DOUBLE>` のパーセンテージは `ARRAY<引数の型>` を返し、空のパーセンテージ配列は `NULL` を返します。省略可能な第 3 引数は Spark の精度（accuracy。デフォルトは `10000`、`(0, 2147483647]` の定数整数）で、相対誤差は `1 / accuracy` です。Spark と同じく、パーセンテージは `[0, 1]` の定数で `NULL` であってはならず、数値でも日付でもない引数は解析エラーになり、`DISTINCT` がサポートされます。`LARGEINT` の引数（Spark にない型）と `DECIMAL256` はネイティブの `percentile_approx` を維持します。同じ挿入とマージの順序に対して、ダイジェストは Spark と一致しますが、分散計画は部分状態を異なる順序でマージすることがあるため、どの近似集約とも同じく、分位数は精度の範囲内で異なることがあります。`DOUBLE` から変換し戻した後に引数の精度に収まらない `DECIMAL` のパーセンタイルは、Spark と同じく `NULL` です。`percentile_approx(CAST(99999999999999999 AS DECIMAL(17,0)), 0.5)` は `NULL` で、`ARRAY` のパーセンテージではオーバーフローした要素だけが `NULL` になります。`DECIMAL` への変換し戻しは、Spark 3.5 が動作する JVM である Java 17 の `Double.toString` の形式で `DOUBLE` をフォーマットするため（後述の `CAST(... AS STRING)` を参照）、絶対値が 2^53 以上の値でも Spark が保持する桁を保持します。`2707772172257312768` のような `DECIMAL(38,0)` の値の `percentile_approx` は、どちらの方言でも `2707772172257312800` です。Java 19 以降は最短の往復可能な形式（`2707772172257313000`）を出力します。方言は Spark 3.5.2 を対象とする間は Java 17 の形式に固定し、本番の Spark が Java 21 で動作するようになったら最短の形式に切り替えます。
- `sqrt`、`asin`、`acos`、`sin`、`cos`、`tan`、`atan`、`sinh`、`cosh`、`tanh`、`cbrt`、`exp`、`pow` / `power`、`atan2`、`cot`、`log(base, value)`、`log2`、`sign` / `signum`: これらの関数は `NaN` と `±Infinity` を値として保持し（`sqrt(-1)` は `NaN`、`exp(710)` は `Infinity`、`cot(0)` は `Infinity`、`log2(0)` と `log2(-1)` は `NULL`、`log(1, 2)` は `Infinity`、`sign(NaN)` は `NaN`）、StarRocks の関数はこれらの境界で `NULL` を返します。`ln` と `log10` は既に一致するためネイティブのままです。
- `pmod`（`spark_pmod`）: 被除数の符号を取り除いた剰余で、`NULL` の引数またはゼロの除数では `NULL` になり、結果の型は Spark と同じです（共通の数値型、または `DECIMAL` の剰余の型）。各引数は 1 回だけ評価されるため、`pmod(hash(uuid()), n)` と `pmod(cast(rand() * 100 as int) - 50, 7)` は `[0, n)` に収まります。
- 1 引数の `unix_timestamp` と `to_unix_timestamp`（`spark_unix_timestamp`）、および `from_unixtime`（`spark_from_unixtime`）: Spark と同じく、1970-01-01 00:00:00 UTC より前の瞬間は負の秒数です。`time_zone` を `Asia/Shanghai` に設定した場合、`unix_timestamp(cast('1960-06-01 12:00:00' as timestamp))` は `-302472000`、`unix_timestamp(cast('1960-01-01' as date))` は `-315648000`、`unix_timestamp('1969-12-31 23:59:00')` は `-28860`、`from_unixtime(-28860)` は `1969-12-31 23:59:00` です。文字列の引数はデフォルトのパターン `yyyy-MM-dd HH:mm:ss` で解析され、`from_unixtime` は後述のパターンルールでフォーマットします。
- `upper`、`ucase`、`lower`、`lcase`（`spark_upper`、`spark_lower`）: `lower_upper_support_utf8` の値にかかわらず、大文字・小文字の変換はすべての値で Unicode に従うため、Spark と同じく `héllo wörld` の `upper(s)` は `HÉLLO WÖRLD`、`straße` の `upper` は `STRASSE` です。
- `CAST(... AS STRING)` と、`concat`、`||`、`concat_ws` の暗黙の文字列変換（`spark_bool_to_string`、`spark_double_to_string`、`spark_float_to_string`）: `BOOLEAN` は `true` または `false` で、`DOUBLE` または `FLOAT` は、Spark 3.5 の JVM である Java 17 と同じく Java の `Double.toString` / `Float.toString` で出力されます。小数部分は少なくとも 1 桁で、`[1e-3, 1e7)` の外では指数表記になるため、`cast(1.0D as string)` は `1.0`、`cast(1.0E7D as string)` は `1.0E7`、`cast(4.35E-5D as string)` は `4.35E-5`、`cast(1.0E23D as string)` は `9.999999999999999E22` です。ほかの暗黙の文字列変換も同じテキストを使います。`CASE`、`IF`、`coalesce`、`IN` リスト、集合演算の列の `STRING` の結果と、`array_join` の要素です（`CASE WHEN true THEN CAST(1 AS FLOAT) ELSE '2' END` は `1.0`、`array_join(array(true, false), ', ')` は `true, false`）。文字列にした `TIMESTAMP` は Spark と同じく小数部分の末尾のゼロを除きます（`'$' || TIMESTAMP '1996-09-09 10:11:12.4'` は `$1996-09-09 10:11:12.4` で、その `length` は 21）。`concat_ws` の `ARRAY<BOOLEAN>`、`ARRAY<DOUBLE>`、`ARRAY<FLOAT>` の引数の要素は StarRocks の出力を維持します。
- `DECIMAL` から `TINYINT`、`SMALLINT`、`INT`、`BIGINT` への `CAST`（`spark_decimal_to_*`）: ANSI モードがオフの Spark と同じく、値はゼロ方向に切り捨てられ、範囲外の値は下位ビットを保持するため、`CAST(CAST('12345678901.9' AS DECIMAL(20,1)) AS INT)` は `-539222987` です。`spark_ansi_enabled` がオンの場合は StarRocks のキャストが適用されます（[許容されるセマンティクスの違い](#accepted-semantic-differences)を参照）。
- `concat_ws`: すべての引数と区切り文字は 1 回だけ評価されます。
- `split_part`: 空の区切り文字では分割しないため、部分番号が `1` または `-1` なら文字列全体を、その他の部分番号なら `''` を返し、いずれかの引数が NULL なら NULL を返します。定数の部分番号 `0` は、Spark と同じく解析エラーです。行ごとに生じる `0` は、ANSI モードのオン・オフにかかわらず Spark と同じく `INVALID_INDEX_OF_ZERO` を報告します。その行を除外するガードは引き続き機能します。`n` が（`0`、`1`）に対して、`case when n = 0 then 'zero' else split_part('a,b', ',', n) end` は `zero` と `a` で、`n <> 0 and split_part(s, ',', n) = 'a'` はエラーを報告しません。
- フォーマットを伴う `date_format`、`from_unixtime`、`to_date`、`to_timestamp`、`to_unix_timestamp`、`unix_timestamp`: `spark_time_parser_policy = 'LEGACY'` では、次のように `java.text.SimpleDateFormat` でフォーマットと解析を行い（デフォルトのポリシーは `DateTimeFormatter` を使います。[Spark の日付パターンポリシー](#spark-date-pattern-policy-legacy-vs-corrected)を参照）、`S`（小数秒の桁）、`u` / `D` / `F` / `W` / `Y` / `w`、`a` / `h` / `k` / `K`、`z` / `Z` / `X` のパターン文字を含みます。`y` の年の連続も同じパーサーに従います。`yy` は 2 桁の年を出力し、その他の文字数 N はゼロ埋めでちょうど N 桁を出力するため、2024 年を `yyyyy` で出力すると `02024`、999 年を `yyy`、`yyyy`、`yyyyyy` で出力すると `999`、`0999`、`000999` になります。解析も同じ桁の連続を消費するため、`to_timestamp('000999-02-03', 'yyyyyy-MM-dd')` は `0999-02-03` です。`date_format` では、MySQL に正確に対応する定数フォーマットはネイティブ関数を維持するため、パーティション列に対する `date_format` でもパーティションのプルーニングが適用されます。年の連続がちょうど 2 文字または 4 文字の定数フォーマットもネイティブの `date_format` を維持し、その他の長さの年の連続は Spark のバックエンド関数を実行します。引数が定数の場合、フォーマットを伴う `from_unixtime` と `to_date` は、プランナーがバックエンドおよび Spark と同じ値を計算できるときにリテラルに畳み込まれます。条件は、フォーマットが `yyyy`、`MM`、`dd`、`HH`、`mm`、`ss` と区切り文字 `-`、`/`、`:`、`.`、`_`、空白だけを使い、年が 1900 から 9999 の間で、解析する文字列がフォーマットの形にぴったり一致する有効な日付であることです。そのため `dt = from_unixtime(1700000000, 'yyyyMMdd')` と `d = to_date('20231115', 'yyyyMMdd')` はパーティションをプルーニングします。その他の定数の呼び出しはバックエンドで計算されます。フォーマットによる解析はネイティブ関数を使わず、Spark のバックエンド関数を実行します。MySQL の `str_to_date` は、パターンのすべてのフィールドを与えない値を許容し、0 年を受け付け、1970 年より前の瞬間を `0` に切り詰めるためです。`to_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`、`unix_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`、`to_date('2024-01-05 xx', 'yyyy-MM-dd HH')`、`to_timestamp('2024-01-5 10:00', 'yyyy-MM-dd HH:mm:ss')`、`to_date('0000-01-05', 'yyyy-MM-dd')` は、どちらの方言でも `NULL` です。パターンが年と月の日を、週または年の日の文字とともに指定する場合、`SimpleDateFormat` と同じく、月の日が日付を決め、もう一方のフィールドはそれと照合されるだけです。`to_date('2024-02-29 09', 'yyyy-MM-dd w')`、`to_date('2024-02-29 5', 'yyyy-MM-dd W')`、`to_date('2024-02-29 5', 'yyyy-MM-dd F')`、`to_date('2024-02-29 060', 'yyyy-MM-dd DDD')` はすべて `2024-02-29` で、`to_date('2024-02-29 200', 'yyyy-MM-dd DDD')` や `to_date('2024-02-29 2', 'yyyy-MM-dd u')` のように日付と矛盾する値は `NULL` です。週の年 `Y` だけを指定するパターンは、週のフィールドから日付を組み立て、月と月の日を無視します。`to_date('2023-12-31', 'Y-MM-dd')` は 2023 年の第 1 週の最初の日である `2023-01-01` で、`to_date('2024-02-29', 'Y-MM-dd')` は `2023-12-31` です。
- 数値の `to_char` と `to_varchar`: Spark の数値パターン（`0 9 . D , G $ S MI PR`）でフォーマットし、パターンが表現できない値はすべての桁の位置を `#` で埋めます（例: `##.#`）。Spark 3.5 と同じく数値の入力だけを受け付け、日付、タイムスタンプ、バイナリの引数は解析エラーになります。
- `to_json`（`spark_to_json`）: Spark がデフォルトのオプションで書き出すコンパクトな JSON テキスト。ビューはクエリと同じようにこれを読みます。`struct(...)` と `named_struct(...)` のリテラルのフィールド値は、保存された定義でも型を保持します（ビューからでも `to_json(named_struct('a', 1e20D))` は `{"a":1.0E20}`。[ANSI モード](#ansi-mode)のビューのリテラルを参照）。`NULL` の構造体フィールドは省略され（`to_json(named_struct('a', 1, 'b', cast(null as string)))` は `{"a":1}`）、`NULL` の配列要素または map の値は `null`、`DOUBLE` または `FLOAT` はその Spark バージョンの Java の `Double.toString` / `Float.toString` で書かれ（`1.0E20`、`1.0E-4`）、`NaN` と無限大は文字列 `"NaN"`、`"Infinity"`、`"-Infinity"`、`DECIMAL` は `BigDecimal.toString`（`0E-8`）、`DATE` は `yyyy-MM-dd`、`DATETIME` はセッションのタイムゾーンでの `yyyy-MM-dd'T'HH:mm:ss.SSSXXX`（`2026-01-02T03:04:05.123+08:00`）、バイナリは Base64 です。map のキーは Spark の内部値のテキストで、`DATE` のキーは 1970-01-01 からの日数（`{"20454":1}`）、`DATETIME` のキーはエポックからのマイクロ秒数です。構造体、map、配列のいずれでもない引数は `[DATATYPE_MISMATCH.INVALID_JSON_SCHEMA]` を報告します。デフォルトの方言は、`JSON` 型を返す StarRocks の `to_json` を維持します。
- `format_number`（`spark_format_number`）: Java の `DecimalFormat` のように、US の記号と HALF_EVEN の丸めでフォーマットします。整数の `d` は小数点以下 `d` 桁の `#,###,###,###,###,###,##0` になり（負の `d` は `NULL` を返す）、文字列は `DecimalFormat` のパターン（`#`、`0`、`,`、`.`、引用符で囲んだリテラル、`%`、`‰`、`;` による負のサブパターン）で、空文字列は `d = 0` のパターンです。`DECIMAL` と整数は正確に丸められ（`format_number(2.5, 0)` は `2`、`format_number(-0.5, 0)` は `-0`）、`DOUBLE` は Java の桁で丸められ、同値の場合は Java と同じく正確な二進の値で決まります（`format_number(1.005D, 2)` は `1.00`）。`FLOAT` はまず `DOUBLE` に正確に拡張されます（`format_number(CAST(0.1 AS FLOAT), 10)` は `0.1000000015`）。`NaN` は `NaN`、無限大は `∞` と `-∞` です。文字列の引数は `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]` を報告します。
- `encode`（`spark_encode`）: `UTF-8`、`US-ASCII`、`ISO-8859-1`、`UTF-16`（ビッグエンディアンのバイトオーダーマーク付き）、`UTF-16BE`、`UTF-16LE`、`UTF-32` にエンコードします。`spark_version` が 3.5 の場合、文字セット名は大文字と小文字を区別せず、これら 7 つの Java の別名（`utf8`、`latin1`、`ascii` など）も使え、文字セットが表現できない文字は `?` になります。4.2 では 7 つの名前だけを受け付け（それ以外は `[INVALID_PARAMETER_VALUE.CHARSET]` を報告）、そのような文字は `[MALFORMED_CHARACTER_CODING]` を報告します。
- `map_from_entries`（`spark_map_from_entries`）: 2 フィールドの構造体の配列から、配列の順に map を構築します。`NULL` の配列または `NULL` のエントリは `NULL` を返し、`NULL` のキーは `[NULL_MAP_KEY]` を、重複したキーは、Spark のデフォルトの `spark.sql.mapKeyDedupPolicy=EXCEPTION` と同じく `[DUPLICATED_MAP_KEY]` を報告します。`NaN` のキーは、どちらのバージョンでも前の `NaN` のキーと重複します。`-0.0` のキーは Spark のバージョンに従います（[4.2 モードの違い](#differences-of-the-42-mode)を参照）。
- `map(...)` と `map_from_arrays`（`spark_map_from_arrays`）: 引数（配列）の順に map を構築し、キーのチェックは `map_from_entries` と同じです。`NULL` のキーは `[NULL_MAP_KEY]` を報告し、重複したキーは後のキーの位置で `[DUPLICATED_MAP_KEY]` を報告します（以前のビルドが `{1:"b"}` を返していた `map(1, 'a', 1, 'b')`）。重複が列の行から生じる場合も同じです（`g = 0` での `map(g, 'a', 0, 'b')`）。`map(...)` のキーと値の型は、StarRocks の map コンストラクターの共通の型です。`map_from_arrays` は、`NULL` のキー配列または値配列に対して `NULL` を返し、長さの異なる配列に対して `The key array and value array of MapData must have the same length.` を報告します。`NaN` のキーは前の `NaN` のキーと重複し、`-0.0` のキーは Spark のバージョンに従います（[4.2 モードの違い](#differences-of-the-42-mode)を参照）。空の `map()` は StarRocks のコンストラクターです。`array(...)` コンストラクターの `size(...)`、`cardinality(...)`、`array_size(...)`（および `map(...)` コンストラクターの `size`/`cardinality`）は、Spark のオプティマイザーが畳み込む場合、つまり Spark のオプティマイザーから見てすべての要素に副作用がない場合（列、リテラル、ANSI モード以外での `CAST`、またはそのような要素からなる `array(...)`、`map(...)`、`struct(...)`）、コンストラクターを構築せずに要素の数になります。解析は実際の型で、Spark が先に行う手順の後に判断します。その手順とは、型強制が別の型の要素に追加する `CAST`（ANSI モードではその要素は副作用がないとはみなされない）、`current_date()` やその他の現在時刻・現在ユーザーの関数をリテラルとして扱うこと、`NULL` の `CAST`、`NULL` との算術と非 `NULL` の引数が 1 つだけの `coalesce` の簡約、および size が列を読む場合に、定数の要素をリテラルに評価し、値が既に持つ型への `CAST` を取り除くことです。そのため、`INT` の列 `g` の `size(map(g, 'a', 0, 'b'))` はどちらのモードでも `2` で、`cardinality(map(cast(null as int), 1))` はエラーなしで `1` です。一方、`size(map(d + 0, 1, d + 0, 2))` は Spark と同じく map を構築して `[DUPLICATED_MAP_KEY]` を報告し、列の関数、単項マイナス、構造体のフィールド `s.f`、および ANSI モードでの列から別の型への `CAST`（`size(map(cast(i as double), 1, d, 2))`、または型強制が `INT` にキャストする `SMALLINT` の列の `size(map(sm, 'a', 0, 'b'))`）も同様です。Spark が評価するとエラーを報告する定数（ANSI のオーバーフロー、キーが重複する定数の `map(...)`）は、ここでもエラーを報告します。キー自体が `array(...)`、`map(...)`、`struct(...)` である map は StarRocks では構築できないため、その size は書かれた要素から判断します。列、リテラル、（ANSI モード以外での）キャストは畳み込まれます（`size(map(struct(d), 1, struct(d), 2))` は `2`）。ANSI モードでは要素が同じ書かれた型を持たなければならず、そうでない場合、Spark が件数を返すか `[DUPLICATED_MAP_KEY]` を報告する場面で、文は `Map key doesn't support type` で失敗します（既知の違い）。コンストラクターを構築する場合は要素が評価されるため、要素の ANSI エラーが報告されます（`size(array(i / 0))`）。既知の違い: Spark がクエリにマージするサブクエリまたはビューの列は、Spark では定義を保持しますが（`select d + 0 z` に対する `size(map(z, 1, 0.0D, 2))` は Spark ではエラーを報告）、ここでは列なので、StarRocks は件数を返します。ラムダ内の size、および列と並ぶ、リテラル、キャスト、算術、`coalesce`、現在時刻の関数以外の定数の要素はコンストラクターを構築しますが、キーが重複するか `NULL` でない限り件数は同じです。その他のケースは[既知の違い](#known-differences)に記載しています。キーまたは値が定数でないコンストラクターの添字 `map(...)[key]` も、Spark のオプティマイザーと同じく map を構築しません。これは `CASE WHEN key = k1 THEN v1 WHEN key = k2 THEN v2 ... END` で、`key` は map のキーの型に変換されるため、最初に一致したキーが値を与え、何もチェックされません（`g = 0` で `map(g, 'a', 0, 'b')[0]` は `a`、`NULL` のキーはどの検索にも一致せず、`-0.0` のキーは `0.0` を見つけ、その逆も同様で、どちらのバージョンでも同じ）。ビューはこの `CASE` を保存します。定数からなるコンストラクターは先に構築され、上記のとおりエラーを報告し（`map(1, 'a', 1, 'b')[g]`）、コンストラクターの `element_at` と `try_element_at` は map を構築してエラーを報告します。
- `ARRAY`、`MAP`、`STRUCT` から `STRING` への `CAST`（`spark_complex_to_string`）、`TRY_CAST` も同様: Spark のテキストで、`[1, 2, 3]`、`{a -> 1, b -> 2}`、`{1, x}`（構造体はフィールド名なしで値を書く）となり、任意の深さで同じです（`[[1, 2], [3]]`、`[{a -> 1}]`）。`NULL` の要素、map の値、フィールドは `null`、空の配列は `[]`、空の map は `{}` で、`NULL` の値は `NULL` を返します。各要素は Spark がそれを `STRING` にキャストするとおりに書かれます。文字列またはバイナリはそのまま（引用符なし）、`DOUBLE` または `FLOAT` はその Spark バージョンの Java のテキスト（`1.0E20`、`-0.0`、`NaN`）、`DECIMAL` は `BigDecimal.toString`（`1.50`、`0E-8`。ANSI モードがオンの場合、Spark は代わりにプレーンな形を書きます。[既知の違い](#known-differences)を参照）、`DATE` は `yyyy-MM-dd`、`TIMESTAMP` は最後のゼロでない桁までの小数を伴う `yyyy-MM-dd HH:mm:ss`（`2026-01-02 03:04:05.123`）、`BOOLEAN` は `true` または `false` です。デフォルトの方言はこのキャストを引き続き拒否します。
- `DOUBLE` または `FLOAT` の単項マイナス（`negative`）: IEEE 754 の符号反転なので、`0.0` の列に対する `-f` と `negative(f)` は Spark と同じく `-0.0` です（`-(-f)` と `0 - f` は `0.0`、`(-f) / 3` は `-0.0`）。StarRocks の形式 `(-1) * f` は `0.0` を返していました。デフォルトの方言は変わりません。

### NaN、符号付きゼロ、結果の型 \{#nan-signed-zero-and-result-types}

方言は次のものを Spark と同じように計算します。これらの変更は、StarRocks の式（`CAST`、比較の `OR`、または Spark のバックエンド関数）である保存された定義を通じてビューに反映されるため、以前のビルドが作成したビューは、再作成するまで以前の動作を維持します。デフォルトの方言は変わりません。

- **`DOUBLE` と `FLOAT` の比較**: `=`、`<=>`、`!=`、`<`、`<=`、`>`、`>=`、`IN`、`BETWEEN`、単純 `CASE x WHEN v`、`nullif`、およびコンストラクターの検索 `map(...)[key]` では、`NaN` は `NaN` と等しく、他のすべての値より大きく、`-0.0` は `0.0` と等しくなります。2 つの式の比較は、StarRocks の比較と `x != x` のテストを組み合わせたもの（`x = y OR (x != x AND y != y)`）になり、定数 `NaN` との比較は他方の `NaN` テストになり、2 つの定数の比較は畳み込まれます。その他の定数との比較（`x > 1.5`）は StarRocks の述語を維持するため、引き続きストレージ層にプッシュダウンされます。`NaN` の値に対しては偽で、Spark では `NaN > 1.5` は真です。2 つの異なるテーブルの列の等値比較（結合キー。`WHERE` や相関サブクエリ内でも同じ）は `spark_float_key(x) = spark_float_key(y)`、つまり `-0.0` を `0.0` とし、すべての `NaN` を 1 つの値とした値の `BIGINT` のビットを比較するため、結合はハッシュ結合のままで、`NaN` は `NaN` に一致します。
- **`ARRAY` と `STRUCT` の比較**: 要素またはフィールドを 1 つずつ比較し、2 つの `NULL` 要素は等しく、`NULL` 要素は他のすべての値より小さくなります。そのため `array(1, NULL) = array(1, NULL)` は真、`array(1, NULL) < array(1, 2)` は真です。ある配列が別の配列の先頭部分と一致する場合は、短い方が小さくなります。要素の `NaN` と `-0.0` は上の項目のとおりに比較します。結果が `NULL` になるのは、オペランド全体が `NULL` の場合だけです。これは `=`、`!=`、`<`、`<=`、`>`、`>=`、`IN` リスト、単純 `CASE x WHEN v`、`nullif` に、すべてのネストの階層で適用され、`spark_complex_compare(x, y) = 0`（または `< 0` など）として実行されます。2 つの異なるテーブルの列の等値比較は `spark_complex_key(x) = spark_complex_key(y)` を比較するため、結合はハッシュ結合のままです。2 つの `STRUCT` 値の `<`、`<=`、`>`、`>=` と、`ARRAY` または `STRUCT` 値の `BETWEEN` は拒否されます。`MAP` 値の比較は Spark ではエラーですが、ここでは StarRocks の結果を維持します。デフォルトの方言は自身の比較を維持し、2 つの配列の同じ位置の要素がどちらも `NULL` の場合、`=` は `NULL` になります。
- **`DOUBLE` と `FLOAT` のキー**（Spark の `NormalizeFloatingNumbers`）: `GROUP BY`（`ROLLUP`、`CUBE`、`GROUPING SETS` と、`PIVOT` の暗黙のグループ化列を含む）、`SELECT DISTINCT`、`UNION`、`INTERSECT`、`EXCEPT`、およびウィンドウの `PARTITION BY` は、`-0.0` を `0.0` と、すべての `NaN` を一緒にグループ化し、グループの値を `0.0` と `NaN` として出力します（`spark_normalize_floating`）。`count(DISTINCT x)` も同じように値を数えます（`spark_float_key`）。`IN` サブクエリは `-0.0` を `0.0` に、`NaN` を `NaN` に一致させます。片側だけが `DOUBLE` または `FLOAT` の場合も同じです。結合の `USING` の列と `NATURAL` 結合の列も、共通の型（`FLOAT` と `DOUBLE`、`INT` と `DOUBLE`）で同じように一致し、結合は保存されたままの列を返します（`-0.0` は `-0.0`）。単一列の `NOT IN` サブクエリも同じように一致しますが、例外が 1 つあります。`WHERE`、`HAVING`、`ON` の最上位の `AND` 条件であり、相関がなく、左辺が列を参照する場合です。この場合 Spark は null aware anti join を使い、保存された値を、`NaN` だけを 1 つの値にして比較します。`WHERE x NOT IN (SELECT -0.0)` は `0.0` を残します（Spark 3.5.2 と 4.2.0 で計測。`NOT IN` のリストは `=` で比較し、`0.0 NOT IN (-0.0)` は偽）。デフォルトの方言はキーを維持します。`-0.0` と `0.0` は 2 つのグループで結合せず、`NaN` の結合キーは一致しません。
- **最上位の条件ではない `IN` と `NOT IN` サブクエリ**: `SELECT` リスト、`OR`、`CASE` などの位置では、Spark はこれらを existence join に書き換え、SQL の結果が `NULL` のときは `false` になります。`x IN (サブクエリ)` も `x NOT IN (サブクエリ)` も同じです。`NOT (x IN (サブクエリ))` は `x NOT IN (サブクエリ)` と同じです。左辺が `NULL` リテラルの場合、結果は `NULL` のままです。結合に残る `ON` 条件（両側を読むもの、または外部結合やアンチ結合が行を残す側を読むもの）は異なります。Spark 3.5 は `NULL` を維持し、Spark 4.2 では `IN` は `false`、`NOT IN` は `true` です。外部結合とアンチ結合で左辺が定数の場合は、どちらのバージョンでも `IN` は `NULL` を維持し、`NOT IN` は `true` です。
- **`DOUBLE` または `FLOAT` を含む `ARRAY` と `STRUCT` のキー**: 前の項目のキーは、このような値もすべてのネストの階層で同じように扱います。`GROUP BY`、`SELECT DISTINCT`、集合演算は正規化された値を返し、`array(-0.0)` は `[0.0]` になります（`spark_complex_normalize`）。`count(DISTINCT x)`、`PARTITION BY`、`IN` サブクエリ、`USING`、`NATURAL` は `spark_complex_key(x)` を比較します。上の例外の `NOT IN` サブクエリは StarRocks の比較を維持し、その結果は Spark と同じです。`DOUBLE` も `FLOAT` も含まないキーは StarRocks の計画を維持します。`STRUCT` の `PARTITION BY` と、`STRUCT` 列の `FULL JOIN ... USING` は拒否されます。
- **`DOUBLE` または `FLOAT` の `max`、`min`、`array_max`、`array_min`**（`spark_max`、`spark_min`、`spark_array_max`、`spark_array_min`）: `NaN` は最大の値なので、値に `NaN` があれば `max` は `NaN` で、`min` はすべての値が `NaN` でない限り `NaN` をスキップします。`-0.0` と `0.0` が同値の場合は先の値を保持し、`NULL` はスキップされます。これらの集約は zone map や列の統計からは答えないため（zone map は `NaN` を除外します）、そのような列の `max(x)` はデータから計算されます。デフォルトの方言は StarRocks の `max` と `min` を維持し、これらはすべての `NaN` をスキップします（`NaN` だけのグループでは `-1.7976931348623157E308` / `1.7976931348623157E308` を返します。[既知の違い](#known-differences)を参照）。
- **`DOUBLE` または `FLOAT` の要素の配列集合関数**（`spark_array_distinct`、`spark_array_intersect`、`spark_array_except`、`spark_arrays_overlap`）: `array_distinct`、`array_union`、`array_intersect`、`array_except`、`arrays_overlap` は Spark のバージョンに従います。どちらのバージョンでも、すべての `NaN` は 1 つの要素です。`spark_version` が 3.5 では、`-0.0` と `0.0` は 2 つの要素で、要素はそのまま書かれます（`array_distinct(array(-0.0, 0.0))` は `[-0.0, 0.0]`、`arrays_overlap(array(0.0), array(-0.0))` は `false`）。4.2 では、Spark 4.2 と同じく `-0.0` は `0.0` で、結果は正規化された値を持ちます（`array_distinct(array(-0.0, 0.0))` と `array_distinct(array(-0.0))` は `[0.0]`）。`arrays_overlap` は、共通の要素がなく、どちらの配列も空でなく、一方に `NULL` の要素がある場合に `NULL` を返します。整数または `DECIMAL` の配列と `FLOAT` または `DOUBLE` の配列の組み合わせは、より広い型で比較されます。その他の要素型の `array_except` と `arrays_overlap` は拒否され、その他の要素型の `array_distinct`、`array_union`、`array_intersect` は StarRocks の関数を維持します。ネストした配列や構造体の要素は正規化されません。`array_distinct(array(array(0.0), array(-0.0)))` は両方の要素を保持し、Spark は 1 つを保持します（既知の違い）。
- **`DOUBLE` または `FLOAT` の `array_contains`、`array_position`、`array_remove`、`map_contains_key`**（`spark_array_contains`、`spark_array_position`、`spark_array_remove`）: どちらのバージョンでも `NaN` は `NaN` と等しく、`-0.0` は `0.0` と等しくなります（`array_contains(array(NaN), NaN)` は `true`、`array_remove(array(NaN, 1.0), NaN)` は `[1.0]`）。`array_remove` はその他の要素をそのまま保持します。デフォルトの方言は StarRocks の関数を維持し、これらは `NaN` を見つけることがなく、`array_distinct` ではすべての `NaN` を保持し、`-0.0` を `0.0` として扱います。デフォルトの方言では、定数の配列はプランナーによっても畳み込まれ、その際は値のビットを比較するため、定数の `array_contains([0.0], -0.0)` は `false` で、同じ値を列に入れると `true` になります（既知の問題。[既知の違い](#known-differences)を参照）。
- **`NaN` の並び順**（両方の方言）: `ORDER BY`、`ORDER BY` を伴う `LIMIT`、ウィンドウの `ORDER BY`、`sort_array`、`array_sort` は、Spark と同じく `NaN` を他のすべての値の後に（`DESC` では最初に）並べ、`-0.0` を `0.0` と等しく扱います。以前のビルドはデフォルトの方言でも `NaN` を `0` として（負の値と正の値の間に）並べ、`NaN` を含む配列の `array_sort` は配列を並べ替えずに返すことがありました。
- **`DOUBLE` または `FLOAT` の `greatest` と `least`**（`spark_greatest`、`spark_least`）: `NaN` は最大の値で、`-0.0` と `0.0` が同値の場合は先の引数を保持し（`least(-0.0, 0.0)` は `-0.0`、`least(0.0, -0.0)` は `0.0`）、`NULL` の引数はスキップされます。その他の型は引数の `array_max` / `array_min` を維持します。
- **`BOOLEAN` の算術**: `BOOLEAN` のオペランドを伴う `+`、`-`、`*`、`/`、`%`、`div`、`try_add`、その他の `try_` 算術は `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]`（`("BOOLEAN" and "INT")`）を、2 つの `BOOLEAN` のオペランドでは `[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]` を報告します。`BOOLEAN`、`DATE`、`TIMESTAMP` の単項マイナス、`abs`、`negative`、`positive` は `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]` を報告します。単項プラス `+x` はパーサーが取り除くため、`BOOLEAN` の `+b` は受け付けられます。
- **`DATE` または `TIMESTAMP` から数値または `BOOLEAN` への `CAST`**: ANSI モードがオフの場合、`DATE` は数値としても `BOOLEAN` としても `NULL` です。オンの場合、および両方のモードの `TRY_CAST` では、キャストは `[DATATYPE_MISMATCH.CAST_WITH_FUNC_SUGGESTION]`（`BOOLEAN` では `CAST_WITH_CONF_SUGGESTION`）を報告します。`TIMESTAMP` は、セッションのタイムゾーンでのエポックからの秒数で、小数部分を伴います。`CAST(ts AS DOUBLE)` はマイクロ秒数を `1000000.0` で割ったもの（`Asia/Shanghai` での `1969-12-31 23:59:59.999999` は `-28800.000001`）、`FLOAT` はその値を縮小したもの、`DECIMAL` は `spark_version` が 3.5 ではその `DOUBLE` を変換したもの、4.2 では正確なマイクロ秒数、`BOOLEAN` はマイクロ秒数が `0` でないかどうか（ANSI モードがオンでは `CAST_WITH_CONF_SUGGESTION` を報告）です。StarRocks のキャストはこれらを `yyyyMMdd` の数字から計算していました。
- **`CAST(DOUBLE AS FLOAT)`**（`spark_double_to_float`）: `FLOAT` の範囲外の値は、Java の縮小変換と同じく `Infinity` または `-Infinity` になり、ANSI モードがオンでも同じです。StarRocks のキャストは `NULL` を返します。
- **`FLOAT` の算術**: `FLOAT` のオペランド（および ANSI モードがオフの場合の `FLOAT` と整数）の `+`、`-`、`*`、`%`、単項マイナスは、Spark と同じく `FLOAT` を返します。演算は `DOUBLE` の値で実行され、結果は Java と同じように `FLOAT` に縮小されるため、`FLOAT` の最大値の `2` 倍は `Infinity` で、`typeof(f + 1)` は `float` です。ANSI モードがオンの場合、`FLOAT` と整数は Spark と同じく `DOUBLE` の演算です。`/` は常に `DOUBLE` です。`FLOAT` の定数は、列と同じくその `FLOAT` の値で `DOUBLE`、`DECIMAL`、整数に変換されます。`cast(cast(0.1 as float) as double)` は `0.10000000149011612` で、`cast(0.1 as float) = 0.1D` は `false` です。`1e-1` のような指数リテラルは、Spark と同じく `DOUBLE` です。
- **文字列の単項マイナス**: 文字列の列の `-s` は `CAST(s AS DOUBLE)` の符号反転なので、`-'0'` は `-0.0` です。
- **結果の型**: `year`、`month`、`day`、`dayofmonth`、`hour`、`minute`、`second`、およびこれらのフィールドの `EXTRACT` / `date_part` は `INT` です。`EXTRACT(SECOND FROM x)` と `date_part('second', x)` は秒の小数部分を伴う `DECIMAL(8,6)`（`5.123456`）です。`row_number`、`rank`、`dense_rank`、`ntile` は `INT`、`grouping` は `TINYINT`、`size(NULL)` は `INT` の `-1`、`CAST('0' AS BIGINT) + 1` は `BIGINT` です。`INT` の結果はオーバーフロー時に Spark と同じくラップアラウンドします（2 行目の `row_number() OVER (...) * 2147483647` は `-2`）。ビューと `CREATE TABLE AS SELECT` はこれらの型を保存します。

- `months_between`（`spark_months_between`）: 2 つのタイムスタンプの間の完全な暦月の数を数え、残りの日数と時刻を 31 日の月の割合として加えます。両方の引数が月の同じ日にあるか、どちらもその月の最終日（2 月を含む）である場合、結果は整数の月数です。省略可能な第 3 引数 `roundOff`（デフォルトは `true`）は結果を小数点以下 8 桁に丸め、`false` は丸めない値を返します。結果は `DOUBLE` で、いずれかの引数が NULL なら NULL を返します。第 3 引数は `BOOLEAN` でなければならず、整数や文字列は Spark と同じく解析エラーになります。

これらの関数の次の違いは許容されます。

- 列であるフォーマット文字列は行ごとにコンパイルされ、サポートされないパターン文字は Spark のエラーを報告します。
- `z` パターン文字は、セッションのタイムゾーンの省略名を、プラットフォームのタイムゾーンデータベースが名付けたとおりに出力します。これは、デプロイのタイムゾーン以外のタイムゾーンでは Java が出力する省略名と異なることがあり、`zzzz` は Java の長いタイムゾーン名ではなく省略名を出力します。
- `spark_time_parser_policy = 'LEGACY'` では、`S` パターン文字は、Spark の LEGACY パーサーと同じく、ミリ秒数を文字数までゼロ埋めしたものなので、`...123456` の `DATETIME` 値は `ss.SSSSSS` で `.000123` を出力します。デフォルトのポリシーでは `.123456` を出力します。[Spark の日付パターンポリシー](#spark-date-pattern-policy-legacy-vs-corrected)を参照してください。
- グレゴリオ暦への切り替えの前後では、Spark の `LEGACY` はユリウス暦とグレゴリオ暦の混合暦から暦のフィールドを導出し、StarRocks は先発グレゴリオ暦を使うため、曜日、週、年の日の文字が異なることがあります。計測結果（リテラルのタイムスタンプの `date_format`、`Asia/Shanghai`）: 0999-02-09 は、StarRocks では `E` = `Sat`、`u` = `6`、Spark `LEGACY` では `Thu` と `4` です。1582-10-04 は、StarRocks では `E` = `Mon`、`w` = `41`、`W` = `2`、`u` = `1`、Spark `LEGACY` では `Thu`、`40`、`1`、`4` です。1582-10-15 は、StarRocks では `w` = `42`、`W` = `3`、`F` = `3`、`D` = `288`、Spark `LEGACY` では `40`、`1`、`1`、`278` です。Spark のデフォルトの `CORRECTED` ポリシーでは、2 つのエンジンはこれらのフィールドで一致します（0999-02-09 は `Sat`、1582-10-04 は `Mon`、1582-10-15 は `Fri`/`288`）が、`CORRECTED` は `LEGACY` だけの文字 `w`、`W`、`F`、`u` を拒否します。
- タイムゾーンの最初の切り替えより前のタイムスタンプでは、`z` と `Z` はセッションのタイムゾーンについてプラットフォームのタイムゾーンデータベースの過去のデータ（`Asia/Shanghai` では `LMT` と `+0805`）を出力し、Spark は現在の省略名とオフセット（`CST` と `+0800`）を出力します。これは上記の `zzzz` の長い名前の違いとは別です。
- `DECIMAL256` の値の `to_char` は、Spark 3.5 にその型がないため拒否されます。
- 第 2 引数（`timestampFormat` などのオプションの map）を伴う `to_json` は拒否されます。Spark はオプションを適用します。
- `to_json` は Spark と同じく空白なしでネストした JSON を書きますが、`get_json_object` と `json_tuple` は引き続きネストしたオブジェクトや配列を空白付きで再シリアライズして返すため（[許容されるセマンティクスの違い](#accepted-semantic-differences)を参照）、両者は同じ値を異なる形でフォーマットすることがあります。
- `format_number` は指数のパターン文字 `E` と通貨記号 `¤` を拒否します。`DECIMAL` の値は小数点以下最大 10000 桁でフォーマットされ、それより大きな `d` はエラーを報告します。`DOUBLE` または整数は、Java と同じく小数点以下最大 340 桁を保持します。
- `encode` は上記の 7 つの文字セットだけをサポートします。`spark_version` が 3.5 の場合、Spark はその他の任意の Java の文字セット（例: `encode('中', 'GBK')`）も受け付けますが、方言は異なるバイトを返す代わりにエラーを報告します。
- `map_from_entries`、`map(...)`、`map_from_arrays` は `spark.sql.mapKeyDedupPolicy=LAST_WIN` をサポートしません。重複したキーは常にエラーを報告します。
- サブクエリまたは CTE の列を通じて読まれる `map(...)` コンストラクターの検索 `m[key]`（`SELECT m[0] FROM (SELECT map(g, 'a', 0, 'b') m FROM t)` など）は、map を構築し、重複したキーに対して `[DUPLICATED_MAP_KEY]` を報告します。Spark のオプティマイザーは、まずサブクエリをマージし、次に上記の `map(...)[key]` で説明したとおりに検索を簡約するため、`a` を返します。`NaN` の検索キーは、Spark と同じく `NaN` のキーを見つけます。
- `INTERVAL` の要素を持つ `ARRAY`、`MAP`、`STRUCT` から `STRING` への `CAST` は使用できません。StarRocks にはインターバル型がありません（Spark は `[INTERVAL '1' DAY]` と書きます）。`DECIMAL` から `STRING` へのスカラーの `CAST` は StarRocks のテキスト（`0.00000000`）を維持し、複合値の要素と Spark は、調整後の指数が -6 未満の場合に `BigDecimal.toString`（`0E-8`）を書きます。
- 複合的な Spark 専用の書き換えである `acosh`、`asinh`、`atanh`、`expm1`、`log1p`、`sec`、`csc`、`hypot` は、バックエンドで Spark 3.5.2 の数式を実行し、Spark の `NaN`、`±Infinity`、定義域の境界の結果と一致するようになりました（`acosh(0.5)` は `NaN`、`atanh(1)` は `Infinity`、`expm1(710)` は `Infinity`、`sec(NaN)` は `NaN`、`csc(0)` は `Infinity`、`hypot(Infinity, NaN)` は `Infinity`、`x <= -1` の `log1p(x)` は `NULL`）。`NaN` の比較、並び順、グループ化は Spark に従います（[NaN、符号付きゼロ、結果の型](#nan-signed-zero-and-result-types)を参照）。
- デフォルトの StarRocks 方言は独自の結果の型を維持します（`sign` は `FLOAT` を返し、`DECIMAL` の `ceil` / `floor` は `BIGINT` を返します）。Spark 方言では、型は Spark 3.5.2 と一致します。`sign` はすべての引数型で `DOUBLE` を返し、整数の `ceil` / `floor` は `BIGINT` を返し、`DECIMAL` の引数は Spark の精度とスケールのルールに従います（たとえば `ceil(1.5)` は `DECIMAL(2,0)`、`ceil(DECIMAL(10,2))` は `DECIMAL(9,0)`）。

### Spark の日付パターンポリシー (LEGACY vs CORRECTED) \{#spark-date-pattern-policy-legacy-vs-corrected}

`date_format`、フォーマットを伴う `from_unixtime`、日付またはタイムスタンプの `to_char`（4.2）、およびフォーマットを伴う `to_date`、`to_timestamp`、`try_to_date`、`try_to_timestamp`、`to_unix_timestamp`、`unix_timestamp` は、`spark_time_parser_policy`（`spark.sql.legacy.timeParserPolicy`）に従います。デフォルトは Spark に従い、3.5 では `EXCEPTION`、4.2 では `CORRECTED` です。どちらも Spark の `java.time.format.DateTimeFormatter` のルールを使い、`LEGACY` は上記の各関数で説明した `java.text.SimpleDateFormat` のルールを使います。以前の StarRocks の動作（このリリースより前は唯一のルールだった `LEGACY` のルール）が必要なセッションは、`SET spark.sql.legacy.timeParserPolicy = LEGACY`（または `SET spark_time_parser_policy = 'LEGACY'`）を実行します。ビューのポリシーは、ビューとともに保存されたものです。

| 項目 | `LEGACY` | `CORRECTED` と `EXCEPTION`（デフォルト） |
| --- | --- | --- |
| `S` 小数秒 | ミリ秒を文字数までゼロ埋め: `...123456` の `SSSSSS` は `000123`。`ss.SSSSSS` で `12.1` を解析すると `.001` | 小数部分の最初の N 桁: `S` は `1`、`SSSSSS` は `123456`。解析では 1〜N 桁を小数として読む（`12.1` は `.1`） |
| 省略可能なセクション `[ ]` | リテラルの角括弧 | 省略可能: `to_timestamp('2019-10-06 10:11', 'yyyy-MM-dd HH:mm[:ss.SSSSSS]')` は解析できる |
| 解析 | 先頭の空白をスキップし、末尾のテキストを無視し、数値フィールドは任意の幅、`yy` は 80 年前からの 100 年 | 文字列全体が一致しなければならず、`MM`/`dd`/`HH` はちょうど 2 桁、`yyyy` は 4 桁（それ以上は符号付き）、`yy` は 2000..2099、区切り文字なしで可変幅フィールドに続くフィールドは幅を保持し（`yyyyMMdd`）、不正な値と矛盾するフィールド（`HH` と `a`、`DDD` と `MM-dd`）は不正 |
| タイムゾーン | `z`、`Z`、`X` | さらに `x`、`O`、`VV`、`ZZZZ`（`GMT+08:00`）、`ZZZZZ`。`z` はゾーン ID と一般的な短い名前（`PST`、`CST`: America/Chicago、`JST` など）を、`zzzz` は一般的な長い名前（`China Standard Time`）を解析する |
| `Q`、`q` 四半期 | 拒否 | フォーマットのみ（`2`、`02`、`Q2`、`2nd quarter`） |
| `F` | 月の週 | 3.5: 月内で揃えた曜日（2024-02-29 は `1`）。4.2: 月内で揃えた週（`5`） |
| `Y`、`w`、`W`、`u`、`e`、`c`、長すぎるスタイル（`MMMMM`、`EEEEE`、`ddd`、7 個以上の `y`、10 個以上の `S` など）、`#`、`{`、`}`、`[` のない `]` | SimpleDateFormat が受け付けるものは受け付ける | SimpleDateFormat がそのパターンを受け付ける場合は `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION]`、それ以外は Spark のパターンエラー（3.5: `Illegal pattern character: Q`、4.2: `[INVALID_DATETIME_PATTERN.*]`） |
| 解析時の `E`、`F`、`q`、`Q` | 受け付ける | 上記と同様に拒否 |
| パーサーが拒否する値 | `NULL`、ANSI では `[CANNOT_PARSE_TIMESTAMP]` | `CORRECTED` では同じ。`EXCEPTION` では、`LEGACY` パーサーがその値を受け付ける場合に、すべてのモード（`try_to_timestamp` を含む）で `[INCONSISTENT_BEHAVIOR_CROSS_VERSION.PARSE_DATETIME_BY_NEW_PARSER]`（例: `to_timestamp('2024-01-05 xx', 'yyyy-MM-dd')`） |

`CORRECTED` と `EXCEPTION` で残る違い: 1..9999 年の範囲外の解析またはフォーマットされた値は `NULL` です（Spark は `+10000-01-01` や 0 年の値を返します）。上記の一般的な名前以外のゾーン名は解析されず、StarRocks に長い名前のないゾーンの `zzzz` は省略名を出力します。`v` と `g` は拒否されます。1 引数の `unix_timestamp(string)` と `to_unix_timestamp(string)` も、Spark と同じくポリシーのもとで `yyyy-MM-dd HH:mm:ss` を解析します。定数のフォーマットは、Spark と同じく行を読む前にチェックされます。

## 既知の違い \{#known-differences}

次の違いは、このリリースで既知であり許容されています。各項目には、症状、適用範囲（Spark 方言、デフォルトの StarRocks 方言、または両方）、原因、および回避策がある場合は検証済みの回避策を記載しています。符号付きゼロの積や ANSI モードの境界など、前の節に記載した違いはここでは繰り返しません。

- **ネイティブのハッシュ、シリアライズ、exchange における浮動小数点のキー。**
  *症状*: デフォルトの方言では、`-0.0` と `0.0` は `GROUP BY` と `SELECT DISTINCT` の 2 つのグループで、等値結合はこれらを一致させず、ビットパターンの異なる 2 つの `NaN` は 2 つのキーです。このような値に対するウィンドウの `PARTITION BY` は、並列度に応じて `-0.0` と `0.0` を 1 つのパーティションに入れることも 2 つに分けることもあります。ハッシュ分散はこれらを分け、これらを等しいとみなすソートは 1 つのインスタンス内でこれらをまとめるためです。同じ理由で、このような値に対する `count(DISTINCT x)` の結果は計画によって変わることがあります。
  *適用範囲*: デフォルトの方言、および StarRocks のキーを維持する Spark 方言の部分: `DOUBLE` または `FLOAT` を含む `MAP` の値、およびこのリリースより前に作成されたビュー（[許容されるセマンティクスの違い](#accepted-semantic-differences)を参照）。
  *原因*: ハッシュ、シリアライズ、exchange のパーティショニングは `DOUBLE` または `FLOAT` の値のビットパターンを使い、ソートの比較器は `-0.0` を `0.0` として、すべての `NaN` を 1 つの値として扱います（[NaN、符号付きゼロ、結果の型](#nan-signed-zero-and-result-types)を参照）。ネイティブエンジンでこれらを一貫させる作業は延期されました。
- **デフォルトの方言で有限の値を持たないグループの `max` と `min`。**
  *症状*: 値がすべて `NaN` のグループの `max(x)` は `-1.7976931348623157E308`、`min(x)` は `1.7976931348623157E308` です。`-Infinity` だけのグループ、または `NaN` と `-Infinity` だけのグループの `max(x)` は、`-Infinity` ではなく `-1.7976931348623157E308` です。
  *適用範囲*: デフォルトの方言。Spark 方言は `spark_max` と `spark_min` を実行し、Spark と同じく `NaN` と `-Infinity` を返します。
  *原因*: ネイティブの集約は、反対の符号の最大の有限値から始め、`NaN` をスキップします。
  *回避策*: Spark 方言で集約を実行してください。
- **デフォルトの方言での `array_contains`、`array_position`、`array_remove` の定数畳み込み。**
  *症状*: 引数が定数の場合、`array_contains([cast(0 as double)], -cast(0 as double))` は `0` で、`array_remove([cast(0 as double), 1.0], -cast(0 as double))` は `0` を残しますが、同じ値を列から読むと `1` になり、削除されます。定数の `NaN` は定数の配列の中で見つかりますが、列の `NaN` は見つかりません。
  *適用範囲*: デフォルトの方言。Spark 方言は、プランナーが畳み込まない `spark_array_contains`、`spark_array_position`、`spark_array_remove` を実行します。
  *原因*: プランナーはこれら 3 つの関数を値のビットを比較して畳み込み（`-0.0` は `0.0` ではなく、`NaN` は `NaN`）、バックエンドは `==` で比較します（どちらのケースでも逆）。
  *回避策*: Spark 方言を使うか、値を列から読んでください。
- **ANSI モードがオンの場合に `ARRAY`、`MAP`、`STRUCT` 内のゼロの `DECIMAL` を `STRING` にキャストしたテキスト。**
  *症状*: `cast(array(cast(0 as decimal(10,8))) as string)` は `[0E-8]`、`cast(named_struct('a', cast(0.0000001 as decimal(20,10))) as string)` は `{1.000E-7}` です。ANSI モードがオンの場合、Spark はプレーンな形 `[0.00000000]` と `{0.0000001000}` を書きます。ANSI モードがオフの場合は、どちらも `BigDecimal.toString` を書きます。
  *適用範囲*: `spark_ansi_enabled` がオンの Spark 方言（`spark_version` 4.2 のデフォルト）。
  *原因*: `spark_complex_to_string` は常に `BigDecimal.toString` を書き、Spark は ANSI モードではプレーンな文字列に切り替えます。`DECIMAL` から `STRING` へのスカラーの `CAST` は StarRocks のテキスト（`0.00000000`）を維持し、これは ANSI の形です。
  *回避策*: 先に要素を `STRING` にキャストしてください。`cast(array(cast(v as string)) as string)` は、ANSI モードがオンの Spark と同じく `[0.00000000]` です。
- **デフォルトの方言で定数式である `percentile_cont` または `percentile_disc` のパーセンテージ（既知のリスク）。**
  *症状*: デフォルトの StarRocks 方言では、`p` が `pi() / 2` のようなリテラル以外の定数式で、その値が `[0, 1]` の外（または `NaN`）である `percentile_cont(x, p)` または `percentile_disc(x, p)` は、エラーを報告する代わりにバックエンドのプロセスをクラッシュさせることがあります。
  *適用範囲*: デフォルトの方言。Spark 方言は、リテラルまたは畳み込めるパーセンテージを文の解析中に評価し、範囲外の値に対して Spark のエラーを報告し、畳み込めない定数を拒否するため、このようなパーセンテージはバックエンドに届きません。
  *原因*: ネイティブの集約は、プランナーがリテラルに畳み込んでいないパーセンテージをチェックしません。
  *回避策*: パーセンテージをリテラルで書いてください。
- **Spark 方言が畳み込めないパーセンテージ。**
  *症状*: `percentile_cont(sqrt(0.25)) WITHIN GROUP (ORDER BY x)` と `percentile(x, abs(-0.5))` は `Spark SQL syntax is not supported yet: percentile_cont with a percentage that is a constant expression the Spark dialect cannot fold at analysis time` を報告しますが、Spark はパーセンテージを畳み込んでクエリを実行します（値 `1` と `2` に対して `1.5`）。`percentile(x, p)` が範囲外の場合、エラーは関数名を `percentile_cont(...)` と出力し、Spark は `percentile(x, p, 1)` と出力します。エラークラスは同じです。
  *適用範囲*: Spark 方言。
  *原因*: 方言は、リテラル、キャスト、算術、文字列、`pi()`、`e()` からのみパーセンテージを畳み込みます。その他の関数は解析時に評価されず、それをネイティブの集約に渡すのは安全ではありません（前の項目を参照）。
  *回避策*: パーセンテージをリテラルで書いてください。
- **Spark 4.2 の ANSI モードでの集合演算の暗黙の型変換。**
  *症状*: `UNION` または `UNION ALL` の一方の分岐がある位置に文字列の列を、別の分岐が同じ位置に数値の列を持つ場合（`SELECT map(1, 2), 'str' UNION ALL SELECT map(3, 4), 1` など）、ANSI モードがオンの Spark 4.2 は文字列を `BIGINT` にキャストして `'str'` に対して `[CAST_INVALID_INPUT]` を報告しますが、方言は分岐の StarRocks の共通の型でクエリを実行します。
  *適用範囲*: `spark_version` 4.2 で ANSI モードがオンの Spark 方言。
  *原因*: 集合演算の共通の型は StarRocks のアナライザーが計算し、Spark の ANSI の型強制ルールを適用しません。
  *回避策*: すべての分岐の列を目的の型にキャストしてください。
- **`CREATE VIEW` の生成された別名のチェックの 2 つのケース。**
  *症状*: 構造体のフィールド `s.a` に対する `CREATE VIEW v AS SELECT cast(s.a AS STRING) FROM t` は受け付けられますが、Spark は `[CREATE_PERMANENT_VIEW_WITHOUT_ALIAS]` を報告します。明示的な列名を生成された名前とまったく同じに書いた CTE（``WITH c (`(id + 1)`) AS (SELECT id + 1 FROM t) SELECT * FROM c`` など）は拒否されますが、Spark は受け付けます。
  *適用範囲*: `spark_allow_auto_generated_alias_for_view` がオフ（デフォルト）の、Spark 方言での `CREATE VIEW`。
  *原因*: 構文木では構造体のフィールド `s.a` と修飾された列 `t.a` を区別できず、アナライザーは CTE の列名をそのクエリの名前で埋めるため、生成された名前と等しい独自の名前を区別できません。
  *回避策*: Spark が推奨するとおり、式に別名を付けてください。
- **ビュー内のデータベースなしの関数。**
  *症状*: データベースのユーザー定義関数をデータベース名なしで呼び出す Spark のビュー（`my_udf(x)` など）は、現在のデータベースが別のデータベースであるセッションからクエリすると、関数を解決できないことがあります。データベースのないテーブルは、ビューを作成したデータベースで解決されます。
  *適用範囲*: Spark 方言で作成したビュー。
  *原因*: ビューを読むとき、方言はビューのデータベースをテーブル名にだけ追加し、関数名には追加しません。
  *回避策*: ビューのデータベースからビューをクエリしてください。
- **外部カタログ内のビュー。**
  *症状*: ビューを保存する外部カタログ（Iceberg カタログなど）で Spark 方言を使って作成したビューは、Spark テキストと設定を保持しません。解析済みクエリの StarRocks SQL を保存し、StarRocks のセマンティクスで読まれ、このリリースより前に作成されたビューと同じ違いを持ちます（[ANSI モード](#ansi-mode)のビューの項目を参照）。
  *適用範囲*: Spark 方言、外部カタログ。
  *原因*: 外部カタログのビューはコネクターのビュー定義を通じて書き込まれ、そこには Spark テキストのためのフィールドがありません。
- **`NaN` または無限大とゼロの積。**
  *症状*: `NaN`、`Infinity`、`-Infinity` である `DOUBLE` または `FLOAT` の `x` に対する `x * 0` は `0.0` で、`cast('Infinity' as double) * 0` も同じです。Spark は IEEE 754 と同じく `NaN` を返します。
  *適用範囲*: 両方の方言、ANSI モードのオン・オフを問わない。差分比較ハーネスはこれを `nz_nan_mul_zero` として記録しています。
  *原因*: 乗算はゼロのオペランドに対して乗算せずに `0` を返します。これは積の符号付きゼロと同じ原因です（[許容されるセマンティクスの違い](#accepted-semantic-differences)を参照）。性能のためにこの近道を残すことが許容されました。
- **`NaN` を含む外部 Parquet テーブルの `STRUCT` フィールドの統計（既知のリスク、未確認）。**
  *症状*: `STRUCT` 列の `DOUBLE` または `FLOAT` のフィールドに対する条件（`s.x > 1.5` など）は、Parquet ファイルが行グループに保存した最小値と最大値で評価されます。ファイルを書いたプログラムが `NaN` を最大値として保存した場合、一致する行を含む行グループがスキップされ、その行が結果から欠ける可能性があります。これは再現されていません。
  *適用範囲*: Parquet 形式の外部テーブル、両方の方言。ネイティブのテーブルは影響を受けません。ネイティブの `STRUCT` 列には zone map がありません。
  *原因*: Parquet リーダーは `s.x OP constant` をフィールドの述語に変え、`NaN` を特別に扱わずに統計で行グループをフィルタリングします。
  *回避策*: 検証済みの回避策はありません。このようなフィールドのデータに `NaN` が含まれうる場合は、これらの条件の結果を全件読み取りと照合してください。
- **`spark_unsupported_behavior` は効果がない。**
  *症状*: この変数は任意のテキストを受け付けますが、サポートされない機能は値にかかわらず常にエラーで拒否されます。
  *適用範囲*: Spark 方言。
  *原因*: この変数は予約されており、どのコードも読みません。既存の `SET` スクリプトが失敗しないように残されています。
  *回避策*: 不要です。
- **コンストラクターの `size` の残りのケース。**
  *症状*: [Spark の値で評価される関数](#functions-with-spark-values)の `map(...)` で説明した 2 つの違い（Spark がクエリにマージするサブクエリまたはビューの列、およびキー自体が `array(...)`、`map(...)`、`struct(...)` である map）に加え、次のケースでは、Spark が畳み込む場面で方言がコンストラクターを構築します。列と並ぶ、Spark が定数に畳み込む関数（`abs(-1)` や `coalesce(1, 2)` など）、ANSI モードで別の型にキャストされる文字列の定数、ラムダ内の `size`、文の解析後にコピーされる `size` の呼び出し、および Spark がクエリに伝播するサブクエリの定数列です。件数は同じで、結果が異なるのはキーが重複するか `NULL` の場合だけです。その場合、方言は `[DUPLICATED_MAP_KEY]` または `[NULL_MAP_KEY]` を報告し、Spark は件数を返します。
  *適用範囲*: Spark 方言。
  *原因*: 方言は、`map(...)` で説明した Spark のオプティマイザーの畳み込みの手順だけを再現します。
  *回避策*: キーまたは要素をリテラルで、または関数なしの列で書いてください。
- **式を伴う `LIMIT` と `OFFSET`。**
  *症状*: `LIMIT 3 OFFSET 2 + 3` のような定数式は `not supported: OFFSET with a non-literal value` で拒否されますが、Spark は畳み込んでクエリを実行します。列、`NULL`、文字列、`DECIMAL`（`OFFSET id`、`LIMIT null`、`OFFSET '2'`、`OFFSET 1.5`）は両方で拒否され、ここではそのメッセージ、Spark では `[INVALID_LIMIT_LIKE_EXPRESSION.*]` になります。負の値、`INT` 以外の型の整数リテラル（`LIMIT 1L`）、`2147483647` を超える `LIMIT` と `OFFSET` の和は Spark のエラーを報告します。
  *適用範囲*: Spark 方言。
  *原因*: 方言は文の解析時に `LIMIT` と `OFFSET` を整数リテラルとして読みます。
  *回避策*: 計算した値をリテラルで書いてください。
- **StarRocks カタログでの `CREATE TABLE` の最初の列。**
  *症状*: `CREATE TABLE t (f DOUBLE, id INT)`、`CREATE TABLE t (m MAP<INT, INT>, id INT)` のように、最初の列が
  `FLOAT`、`DOUBLE`、`ARRAY`、`MAP`、`STRUCT`、`JSON` などソートキーにできない型のテーブルは、`USING parquet` の有無に
  かかわらず `Data type of first column cannot be DOUBLE`（またはその型）で拒否されます。Spark では作成できます。
  最初の列を別の型にした `CREATE TABLE t (id INT, f DOUBLE)` は作成できます。
  *適用範囲*: Spark 方言とデフォルト方言の、StarRocks カタログのテーブル。外部カタログ（Hive、Iceberg）のテーブルは
  影響を受けません。
  *原因*: StarRocks のネイティブテーブルは先頭の列からなるキーで行をソートして保持し、これらの型はキーに含められません。
  *回避策*: 別の型の列（`id` など）を最初に置き、必要な順序で列を選択してください（またはビューを使ってください）。
- **`DOUBLE` または `FLOAT` の式の `CREATE TABLE ... AS SELECT`。**
  *症状*: StarRocks カタログで `CREATE TABLE ... AS SELECT` が `DOUBLE` または `FLOAT` の式に作成する列は
  `DECIMAL(38,9)` で、Spark では `DOUBLE` です。たとえば
  `CREATE TABLE c AS SELECT 1 AS id, c1 FROM VALUES (1.5D) t(c1)` の後、`typeof(c1)` は `decimal(38,9)`
  （Spark では `double`）で、挿入した `1.23456789012D` は `1.234567890` として読み出され、`CAST('NaN' AS DOUBLE)` や
  `DECIMAL(38,9)` を超える値の挿入は `Insert has filtered data` で失敗します。
  *適用範囲*: Spark 方言とデフォルト方言の、StarRocks カタログのテーブル。
  *原因*: `CREATE TABLE ... AS SELECT` はネイティブテーブルの列型を、どの列もソートキーにできるように導出しますが、
  浮動小数点型はキーにできません。
  *回避策*: 列リストを明示してテーブルを作成し（`CREATE TABLE c (id INT, c1 DOUBLE)`、最初の列はキーにできる型）、
  `INSERT INTO c SELECT ...` で書き込んでください。
- **結合の一方の側にある `USING` 名の 2 つ目の列。**
  *症状*: `JOIN ... USING (a)` の一方の側にすでに `a` 列が 2 つある場合（たとえば
  `m1 JOIN m2 ON m1.b = m2.b JOIN m3 USING (a)`）、結合は最初の列（`m1.a`）をキーにし、もう一方（`m2.a`）は
  `SELECT *` に現れません。Spark は列挙します。`m2.a` と `m2.*` では引き続き取得できます。両側のキー列（ネストした
  `USING` 結合や `NATURAL` 結合を含む）は修飾名（`m3.a`）で参照でき、修飾付きのスターに現れます。これは Spark と同じです。
  *適用範囲*: Spark 方言とデフォルト方言。
  *原因*: 修飾なしの `a` はマージされたキー列に解決される必要があるため、アナライザーは同名のもう一方の列を修飾名用に
  だけ保持します。
  *回避策*: 修飾名で列を選択してください。
- **`HAVING` の上の `ORDER BY` が集約内の列を参照する場合。**
  *症状*: `SELECT SUM(col2) FROM v1 JOIN v2 USING (col1) GROUP BY v1.col1 HAVING MAX(v2.col1) > 5 ORDER BY MAX(v2.col1)`
  は方言では集約で並べ替えて結果を返しますが、Spark 4.2.0 は `UNRESOLVED_COLUMN.WITH_SUGGESTION`（または
  `UNSUPPORTED_EXPR_FOR_OPERATOR`）を報告します。Spark のアナライザーは `HAVING` の上の `ORDER BY` で集約内の列を
  解決しないためです。
  *適用範囲*: Spark 方言。
  *原因*: StarRocks は `HAVING` の有無にかかわらず `ORDER BY` を `FROM` 句に対して解決します。
  *回避策*: 不要です。
- **Spark 4.2 で集約によって並べ替える、集約上のウィンドウ関数。**
  *症状*: 集約上のウィンドウ関数（`SUM(SUM(col1)) OVER (...)`）やグループ化した列と並ぶウィンドウ関数を含み、集約や
  グループ化式で並べ替えるクエリ（たとえば
  `SELECT col1 % 2, SUM(col1), SUM(SUM(col1)) OVER (PARTITION BY col1 % 2) FROM t GROUP BY col1, col1 % 2 ORDER BY SUM(col1)`）
  は、方言では結果を返しますが、Spark 4.2.0 は `UNSUPPORTED_EXPR_FOR_OPERATOR` または
  `UNRESOLVED_COLUMN.WITH_SUGGESTION` を報告します（Spark 3.5.2 は実行できます）。
  *適用範囲*: `spark_version = 4.2` の Spark 方言。
  *原因*: Spark 4.2 のアナライザーの制限で、方言はそれを再現しません。
  *回避策*: 不要です。
- **`BOOLEAN` かどうかを検査しない `FILTER` 条件。**
  *症状*: `count(*) FILTER (WHERE c)` と、`FILTER` に StarRocks の `<agg>_if` コンビネーターを残す集約（`first`、
  `last`、`any_value`、`collect_list`、`collect_set` など）は、条件が `BOOLEAN` でなくても Spark の
  `INVALID_AGGREGATE_FILTER.NOT_BOOLEAN`（3.5: `FILTER expression is not of type boolean`）を報告しません。条件は
  変換されるか、StarRocks のメッセージで拒否されます。その他の集約は Spark のエラーを報告します。
  *適用範囲*: Spark 方言。
  *原因*: コンビネーターは条件を通常の引数として受け取ります。
  *回避策*: `c = 'true'` のように `BOOLEAN` の条件を書きます。
- **`GROUP BY a, b GROUPING SETS (...)` で、どのグループ化セットにも含まれない列。**
  *症状*: `SELECT a, b, c, count(d) FROM t GROUP BY a, b, c GROUPING SETS ((a))` は
  `... must be an aggregate expression or appear in GROUP BY` で拒否されます。Spark は `b` と `c` に `NULL` を返します。
  *適用範囲*: Spark 方言。
  *原因*: StarRocks はグループ化セットの列だけでグループ化します。
  *回避策*: どのグループ化セットにも含まれない列は `CAST(NULL AS <type>) AS b` として選択します。
- **`HAVING` または `ORDER BY` の `GROUPING` と `GROUPING_ID`。**
  *症状*: `... GROUP BY CUBE(course, year) HAVING GROUPING(year) = 1`、`ORDER BY GROUPING(course)`、および `grouping__id`
  の同じ使い方は、それぞれ
  `HAVING clause cannot contain grouping`、`ORDER BY clause cannot contain grouping` で拒否されます。
  *適用範囲*: Spark 方言とデフォルト方言。
  *原因*: StarRocks のアナライザーはグループ化関数を選択リストでのみ受け付けます。
  *回避策*: 派生テーブルでグループ化関数を選択し、その外側で絞り込みや並べ替えを行います。
- **Spark 4.2 が解決できる重複した列名。**
  *症状*: `SELECT col1 AS a, col2 AS a ... GROUP BY col2, a`、および同じ列を大文字小文字だけが異なる名前で 2 回選択し、名前で再び読む CTE は `Column '...' is ambiguous` を報告
  します。Spark 4.2.0 はこれらを解決します。
  *適用範囲*: Spark 方言。
  *原因*: StarRocks は出力列をそれぞれ別の列として扱います。Spark は 2 つの名前が同じ列を指すことを知っています。
  *回避策*: 列に異なる別名を付けます。
- **4.2 の拡張のうち、まれな形。**
  *症状*: `spark_version = 4.2` では、`first_value`、`last_value` など `<agg>_if` コンビネーターを残す集約は、
  ウィンドウ上の `FILTER` で拒否されます（sum、count、avg、min、max など `NULL` を無視する集約は実行できます）。
  グループ化した列だけの数値関数を `HAVING` 条件にした場合（`HAVING abs(k)` など）は、
  `DATATYPE_MISMATCH.FILTER_NOT_BOOLEAN` を報告せず非ゼロとして受け付けます。テーブルを別名なしで自己結合した後
  （`t JOIN t`）、`t.c` は左側を読みますが、Spark は曖昧と報告します。
  *適用範囲*: Spark 方言。
  *原因*: 方言はこれらの形を再現しません。
  *回避策*: 不要です。

- **`all` という名前の選択別名や横方向の列別名を伴う `GROUP BY ALL`。**
  *症状*: `SELECT a AS all, b FROM v1 GROUP BY all` は実行され `a` と `b` でグループ化されますが、Spark は選択別名
  `all` を `GROUP BY ALL` より先に解決し、`b` に対して `MISSING_AGGREGATION` を報告します。
  `SELECT k AS lca, lca + 1 AS col FROM v1 GROUP BY all` は実行されますが、Spark は
  `UNSUPPORTED_FEATURE.LATERAL_COLUMN_ALIAS_IN_GROUP_BY` を報告します。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: 方言は解析後の選択リストから `GROUP BY ALL` を展開し、`all` という名前の選択別名や横方向の列別名を検査しません。
  *回避策*: 不要です。

- **`CHAR(n)` の値の空白埋め。**
  *症状*: `CHAR(n)` 列は末尾の空白なしの値（`NetEa`）を返しますが、Spark は読み取り時に `n` 文字まで埋めます
  （`NetEa  `）。その値の `length`、`base64`、`concat` などの関数も同様で、空白で埋めた文字列との等値比較
  （`c7 = 'NetEase               '`）は行を見つけません。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: StarRocks は `CHAR(n)` の値を末尾の空白なしで保存・比較し、方言は Spark の読み取り時の空白埋めを行いません。
  *回避策*: 埋めたテキストが必要な場合は `rpad(c, n, ' ')`。

- **型がサポートされない列への単項プラス。**
  *症状*: `DATE`、`TIMESTAMP`、`BOOLEAN`、`BINARY`、`ARRAY`、`MAP`、`STRUCT` の列の `+c` は値を返しますが、Spark は
  `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE` を報告します。リテラルとコンストラクタ（`+DATE '1999-01-01'`、`+map(1, 2)`）は
  Spark と同じくエラーになります。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: パーサーは列の型が決まる前に単項プラスを取り除きます。
  *回避策*: 不要です。

- **結果の `ARRAY`、`MAP`、`STRUCT` 列のテキスト。**
  *症状*: 結果セットの複合型の値の `DOUBLE` 要素は StarRocks の形（`[9.223372036854776e+18]`）で出力され、Spark の
  クライアントは `[9.223372036854776E18]` と出力します。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: 結果セットは複合型の値に StarRocks のテキストを使います。`CAST(... AS STRING)` と `to_json` は Spark のテキストを
  出力します。
  *回避策*: `CAST(c AS STRING)`。

- **`TIMESTAMP_NTZ` のセッション型と `to_timestamp` のタイムゾーン。**
  *症状*: `spark.sql.timestampType=TIMESTAMP_NTZ`（`timestampNTZ` のテストファイル）では、タイムゾーン付きの値
  （`'2019-10-06 10:11:12.123UTC'`）を `to_timestamp` がセッションのタイムゾーンに変換しますが、Spark はタイムゾーンを
  捨てます。`to_timestamp(1)`、`try_to_timestamp(1)`、`CAST(1 AS TIMESTAMP)` の数値はエポックからの秒数になりますが、
  Spark の `to_timestamp`/`try_to_timestamp` は `NULL` を返し（ANSI モードでは `to_timestamp` が `CAST_INVALID_INPUT`）、
  `CAST` は `DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION` で拒否されます。`timestamp_seconds(1)` は両者で同じです。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: 方言には `TIMESTAMP_NTZ` のセッション型がなく、`TIMESTAMP` はセッションローカルの型です。
  *回避策*: 文字列からタイムゾーンを除きます。

- **方言が残す定数のウィンドウ順序キー。**
  *症状*: `rank() OVER (ORDER BY 1)`、`lag(x) OVER (ORDER BY 1)`、`ROWS` フレームを持つ `ORDER BY 1` の集計は
  `Expressions in the ORDER BY clause must not be constant` で拒否されますが、Spark はすべての行をピアとして扱います。
  定数のパーティションキーと、既定のフレームまたは現在行を含む `RANGE` フレームでの集計の定数順序キーは、Spark と同じく
  受け付けられます。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: StarRocks は定数のウィンドウ順序キーを拒否します。方言は結果が順序に依存しない場合だけそれを除きます。
  *回避策*: 定数の順序キーを除きます。

- **StarRocks テーブルの `MSCK REPAIR TABLE` と `ALTER TABLE ... RECOVER PARTITIONS`。**
  *症状*: StarRocks カタログのテーブルでは `can not refresh external table ... which type is OLAP` で失敗しますが、
  Spark は何も修復せずに成功します。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: この文は StarRocks の `REFRESH EXTERNAL TABLE` で、外部テーブルだけを受け付けます。
  *回避策*: StarRocks テーブルではこの文を省きます。StarRocks テーブルにパーティションの修復は不要です。

- **1 年から 9999 年の範囲外の日付とタイムスタンプ。**
  *症状*: `make_date(999999, 3, 18)` は `DATETIME_FIELD_OUT_OF_BOUNDS` を報告し、`DATE '999999-03-18'`、
  `DATE '-0001-1-28'`、`TIMESTAMP '-1969-12-31 16:00:00'` は無効なリテラルですが、Spark は `+999999-03-18` などを返します。
  294247 年を超えると Spark は `long overflow` を報告しますが（`to_timestamp('294248', 'y')`）、方言は 9999 年を超える
  ほかの年と同じく `NULL` を返します。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: StarRocks の `DATE` と `DATETIME` 型は 1 年から 9999 年だけを表せます。
  *回避策*: ありません。

- **1 つの `LEGACY` パターンでの月内の日と年内の日。**
  *症状*: `spark_time_parser_policy = 'LEGACY'` では `to_timestamp('2020-30-365', 'yyyy-dd-DDD')` は `NULL` ですが、
  Spark は 2 つのフィールドが同じ日を指すため `2020-12-30 00:00:00` を返します（一致しない場合は Spark も `NULL`。例:
  `to_timestamp('2020-12-31', 'yyyy-dd-DDD')`）。ANSI が有効な場合、方言は代わりに `CANNOT_PARSE_TIMESTAMP` を報告します。
  *適用範囲*: Spark 方言、両バージョン、`LEGACY` ポリシー。
  *原因*: 方言の `SimpleDateFormat` 移植は日を 2 回設定するパターンを拒否します。
  *回避策*: どちらか一方のフィールドだけを使います。

- **`spark.sql.binaryOutputStyle` と `ARRAY` 内の `BINARY` 値。**
  *症状*: `BINARY` 値は `spark.sql.binaryOutputStyle` の設定にかかわらずバイト列として返されます（Spark 4.2 は `HEX`、
  `BASE64`、`HEX_DISCRETE`、`BASIC` で表示でき、たとえば `CAST('Spark' AS BINARY)` は `537061726B`）。`BINARY` の `ARRAY` は
  小文字 16 進のバイトを含む JSON テキスト（`["","537061726b"]`）で返されますが、Spark は `[,Spark]` と表示します。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: 値は StarRocks が `VARBINARY` を送る方法でクライアントに送られます。この設定は Spark クライアントの表示オプションです。
  *回避策*: `hex`、`base64`、`CAST(... AS STRING)` で変換します。

- **`json_object_keys` のキーの順序。**
  *症状*: `json_object_keys('{"b":1,"a":2}')` は `["a","b"]` で、重複するキーは 1 回だけ列挙されますが、Spark はテキスト内の
  順序で返します（`["b","a"]`、`'{"a":1,"a":2}'` は `["a","a"]`）。オブジェクトの後にテキストがある場合（`'{"k":1} x'` など）は
  `NULL` ですが、Spark は最初の値を読みます（`["k"]`）。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: キーはテキストの StarRocks `JSON` 値から取られ、そのキーはソート済みで一意です。
  *回避策*: ありません。

- **Spark 4.2 での `NULL` 値のフィールド。**
  *症状*: `SELECT col.a FROM (SELECT null AS col) t` は "Column '`col`.`a`' cannot be resolved" で失敗しますが、Spark 4.2 は
  `NULL` を返します（3.5 は `INVALID_EXTRACT_BASE_FIELD_TYPE` を報告）。このような値の添字 `col[0]`、`col['key']` は 4.2 では
  Spark と同じく `NULL` です。
  *適用範囲*: Spark 方言、4.2。
  *原因*: StarRocks は `col.a` をテーブル `col` の列 `a` として解決します。
  *回避策*: `CAST(NULL AS STRUCT<a: ...>)` で値に型を与えます。

- **`spark.sql.legacy.nullInEmptyListBehavior` での、定数 `NULL` と空のサブクエリの `IN`。**
  *症状*: `SELECT NULL IN (SELECT e FROM t_empty)` は `false`、`NULL NOT IN (...)` は `true` ですが、Spark は
  `spark.sql.legacy.nullInEmptyListBehavior` が `true` の場合に `NULL` を返します。これは Spark 3.5 のデフォルトであり、ANSI
  モードがオフの Spark 4.2 のデフォルトの動作でもあります。ANSI モードがオンの Spark 4.2 は同じく `false` と `true` を返します。
  *適用範囲*: Spark 方言、両方のバージョン。
  *原因*: 方言はこのキーを受け入れますが、無視します。SQL では、オペランドが何であっても 0 行に対する `IN` は `false` です。
  *回避策*: `CASE WHEN x IS NOT NULL THEN x IN (SELECT ...) END` は、オペランドが `NULL` の場合に `NULL` を返します。

- **キーが `ARRAY`、`MAP`、`STRUCT` の `MAP`。**
  *症状*: `map(array(1), 1)` は `Map key doesn't support type: ARRAY<BIGINT>` で失敗しますが、Spark は map を作ります。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: StarRocks の `MAP` のキーはスカラー型だけです。
  *回避策*: 文字列のキーを使います。例: `map(to_json(array(1)), 1)`。

- **`spark.sql.legacy.javaCharsets` と `spark.sql.legacy.codingErrorAction` での `encode`。**
  *症状*: Spark 4.2 の `SET spark.sql.legacy.javaCharsets = true` の後も `encode('hello', 'WINDOWS-1252')` は
  `INVALID_PARAMETER_VALUE.CHARSET` を報告し、`spark.sql.legacy.codingErrorAction = true` でも文字セットで表せない文字は
  `?` にならず `MALFORMED_CHARACTER_CODING` を報告します。
  *適用範囲*: Spark 方言、4.2。
  *原因*: この 2 つのキーはサポートされません。`encode` は上記の 7 つの文字セットと厳密な符号化のままです。
  *回避策*: ありません。

- **`ARRAY`、`MAP`、`STRUCT` への `CAST` のエラーの型名。**
  *症状*: `CAST('[1,2]' AS ARRAY<STRING>)` は Spark と同じく `DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION` を報告し、
  メッセージの変換先の型は StarRocks の書き方になります（`ARRAY<STRING>` は `ARRAY<VARCHAR(65533)>`）。
  *適用範囲*: Spark 方言、両バージョン。
  *原因*: メッセージは StarRocks の型から作られます。
  *回避策*: 不要です。

## セッション変数と設定 \{#session-variables-and-configuration}

次のセッション変数と `SET` のキーが Spark 方言を制御します。これらは方言とともに追加または変更されたもので、方言に属する FE（`fe.conf`）や BE（`be.conf`）の設定項目はありません。`sql_dialect` と `enable_dialect_downgrade` を除き、変数は `sql_dialect` が `spark` の間だけ有効です。`SET <変数> = <値>` で設定するか（新しいセッションすべてに対しては `SET GLOBAL`）、Spark 方言内では最後の列の Spark のキーでも設定できます。文が使う値は解析時に読み取られ、ビューはそれを保存します（[ビュー](#ansi-mode)を参照）。

| 変数 | デフォルト | 値 | 効果 | Spark のキー |
|---|---|---|---|---|
| `sql_dialect` | `StarRocks` | `StarRocks`、`spark`、`trino`（大文字と小文字を区別しない） | セッションのパーサー。それ以外の名前は StarRocks パーサーを選択します。 | - |
| `enable_dialect_downgrade` | `true` | `true`、`false` | Spark 方言で、Spark パーサーが読めない、式を含まないセッション文・管理文、または変数を読むだけのクエリを StarRocks パーサーに渡すかどうか（[方言のダウングレード](#dialect-downgrade)を参照）。クエリと書き込みは決して渡されません。`false` では何も渡されないため、Spark のセッションで `SHOW VARIABLES`、`KILL`、`EXECUTE AS` は失敗します。Trino 方言は引き続きすべての文を渡します。 | - |
| `spark_version` | `3.5` | `3.5`、`4.2` | 方言が合わせる Spark のリリース。[Spark バージョン](#spark-version)を参照してください。その他の値は `spark_version must be one of 3.5, 4.2` で拒否されます。 | - |
| `spark_ansi_enabled` | `default` | `default`、`true`、`false` | ANSI モード。`default` は 3.5 ではオフ、4.2 ではオンです。[ANSI モード](#ansi-mode)を参照してください。`RESET spark.sql.ansi.enabled` は `default` に戻します。 | `spark.sql.ansi.enabled` |
| `spark_time_parser_policy` | `default` | `default`、`LEGACY`、`CORRECTED`、`EXCEPTION` | 日付パターンのポリシー。`default` は 3.5 では `EXCEPTION`、4.2 では `CORRECTED` です。[Spark の日付パターンポリシー](#spark-date-pattern-policy-legacy-vs-corrected)を参照してください。 | `spark.sql.legacy.timeParserPolicy` |
| `spark_cte_precedence_policy` | `default` | `default`、`CORRECTED`、`EXCEPTION` | 外側の `WITH` が同じ名前の CTE を定義しているとき、ネストした `WITH` の名前がどの定義を指すか。`CORRECTED` は内側の定義を使い、`EXCEPTION` は `[AMBIGUOUS_ALIAS_IN_NESTED_CTE]` を報告します。`default` は 3.5 では `EXCEPTION`、4.2 では `CORRECTED` です。`LEGACY` は拒否されます。 | `spark.sql.legacy.ctePrecedencePolicy` |
| `spark_legacy_size_of_null` | `true` | `true`、`false` | オンで ANSI モードがオフの場合、`size(NULL)` と `cardinality(NULL)` は `-1` を、それ以外では `NULL` を返します。 | `spark.sql.legacy.sizeOfNull` |
| `spark_case_sensitive` | `false` | `true`、`false` | `false` は、Spark と同じく、Spark の文のデータベース名、テーブル名、別名を大文字と小文字を区別せずに解決します。`spark.sql.caseSensitive = true` は拒否されます。変数に設定した `true` は StarRocks の名前解決を維持します。 | `spark.sql.caseSensitive`（`false` のみ） |
| `spark_allow_auto_generated_alias_for_view` | `false` | `true`、`false` | `true` にすると、`CREATE VIEW` は `CREATE_PERMANENT_VIEW_WITHOUT_ALIAS` を報告せずに Spark が生成する列名を保持します。 | `spark.sql.legacy.allowAutoGeneratedAliasForView` |
| `spark_default_catalog` | `default_catalog` | カタログ名 | `spark_catalog` とカタログなしのデータベース名が指すカタログ。 | `spark.sql.defaultCatalog` |
| `spark_partition_overwrite_mode` | `static` | `static`、`dynamic` | パーティション値のない `INSERT OVERWRITE`（`PARTITION` 句がない、または値のない句）: `static` はテーブル全体を、`dynamic` はクエリが書き込むパーティションだけを置き換えます。Spark のキーはこれらの値だけを受け付けます。変数に直接設定した値は `INSERT OVERWRITE` の実行時にチェックされます。 | `spark.sql.sources.partitionOverwriteMode` |
| `spark_strict_conf` | `false` | `true`、`false` | `true` にすると、未知の `spark.*` キーの `SET` は無視されずに失敗します。 | - |
| `spark_unsupported_behavior` | `error` | 任意のテキスト | 予約済み。方言はこれを読みません。サポートされない機能は常に拒否されます。 | - |

Spark 方言での `SET key = value` のその他のキー:

- `spark.sql.session.timeZone` は `time_zone` を設定します。
- 負の値の `spark.sql.autoBroadcastJoinThreshold` は `broadcast_row_limit = -1`（ブロードキャスト結合なし）を設定します。その他の値は無視されます。StarRocks はコストで結合の方式を選び、ブロードキャストするテーブルを行数で制限するためです。
- `spark.sql.parser.escapedStringLiterals = true` は拒否され、`false` は無視されます。
- 方言が Spark のデフォルトでのみ実装している、クエリの意味を変えるキーは、そのデフォルトでは受け付けて無視され、それ以外の値は `Spark SQL syntax is not supported yet: <key>=<value>, the Spark dialect always runs with the default <default>` で拒否されます: `spark.sql.groupByOrdinal`（`true`）、`spark.sql.orderByOrdinal`（`true`）、`spark.sql.groupByAliases`（`true`）、`spark.sql.legacy.setopsPrecedence.enabled`（`false`）、`spark.sql.decimalOperations.allowPrecisionLoss`（`true`）、`spark.sql.legacy.parser.havingWithoutGroupByAsWhere`（`false`）、`spark.sql.legacy.allowParameterlessCount`（`false`）、`spark.sql.legacy.exponentLiteralAsDecimal.enabled`（`false`）、`spark.sql.ansi.enforceReservedKeywords`（`false`）、`spark.sql.ansi.doubleQuotedIdentifiers`（`false`）、`spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled`（`true`）、`spark.sql.prioritizeOrdinalResolutionInSort.enabled`（`true`）。この文は StarRocks パーサーに渡されません。
- `spark.executor.*`、`spark.driver.*`、`spark.sql.adaptive.*`、`spark.sql.shuffle.partitions`、`spark.sql.parquet.*`、`spark.hadoop.*`、`hive.exec.dynamic.partition*`、`mapreduce.*` など、StarRocks に効果のないキーは、`spark_strict_conf = true` でも受け付けて無視されます。未知のキーも、`spark_strict_conf` がオンでない限り無視されます。4.1 ブランチには `SHOW WARNINGS` のチャネルがないため、無視したキーの通知は FE ログに書き込まれます。
- ドットを含まないキーは StarRocks の変数なので、Spark 方言でも `SET query_timeout = 600` と `SET spark_version = '4.2'` は動作します。

例:

```sql
SET sql_dialect = 'spark';
SET spark_version = '4.2';                       -- Spark 4.2 のセマンティクス、デフォルトで ANSI オン
SET spark.sql.ansi.enabled = false;              -- SET spark_ansi_enabled = 'false' と同じ
SET spark.sql.sources.partitionOverwriteMode = dynamic;
SET spark.sql.defaultCatalog = hive_catalog;     -- spark_catalog.db.t と db.t は hive_catalog.db.t を読む
SET sql_dialect = 'starrocks';                   -- StarRocks パーサーに戻る
```
