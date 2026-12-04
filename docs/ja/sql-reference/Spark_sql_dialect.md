---
displayed_sidebar: docs
description: "StarRocks で Spark SQL 方言を使用する方法: サポートされる文、拒否される機能、許容されるセマンティクスの違い。"
---

# Spark SQL 方言

`sql_dialect` を `spark` に設定すると、StarRocks は Spark 構文の SQL を解析できます。

```sql
SET sql_dialect = 'spark';
```

この方言は Spark 3.5 を対象としています。Spark の文を同等の StarRocks の文に変換し、StarRocks エンジンで実行します。StarRocks の既存機能が基準です。StarRocks に既にある機能は StarRocks の同等機能にマップし、StarRocks にない機能は、異なる結果を黙って返すのではなく、明確なメッセージとともに拒否します。

`spark_*` セッション変数で方言の動作を調整できます。デフォルト値については [システム変数](System_variable.md) を参照してください。

## サポートされる機能

次の文は変換されて実行されます。

- クエリ: CTE、結合（`LEFT SEMI JOIN` と `LEFT ANTI JOIN` を含む）、集合演算、サブクエリ、ウィンドウ関数と名前付きウィンドウ、`explode` / `posexplode` / `json_tuple` / `stack` を使用する `LATERAL VIEW [OUTER]`、SELECT リスト内のジェネレーター関数、`SORT BY` / `CLUSTER BY` / `DISTRIBUTE BY`、`TABLESAMPLE (n ROWS)`、`PIVOT`、INTERVAL 演算、ラムダ、`TRY_CAST`、`CAST` 内の Spark 型名、および StarRocks が時点指定で参照できるテーブル型でのタイムトラベル `[FOR] VERSION AS OF` / `[FOR] TIMESTAMP AS OF` を含む `SELECT`。
- DML: `INSERT INTO` と `INSERT OVERWRITE [TABLE]`（オプションの `PARTITION (...)` 句と列リスト、`INSERT ... BY NAME` を含む）、および主キーテーブルに対する `UPDATE` と `DELETE`。4.1 ブランチは `MERGE INTO` をサポートせず、明示的なエラーで拒否します。
- DDL: `CREATE TABLE`（`USING` / `STORED AS`、`PARTITIONED BY`、`TBLPROPERTIES` を含む）、CTAS、`CREATE TABLE LIKE`、`CREATE VIEW`、`DROP TABLE`、`DROP VIEW`、`TRUNCATE TABLE`、`ALTER TABLE ... RENAME TO`、`ALTER TABLE ... ADD COLUMNS`、`CREATE DATABASE`、および `DROP DATABASE`。
- コマンド: `EXPLAIN`（`EXTENDED`、`COST`、`FORMATTED` を含む）、`USE`、`SET CATALOG`、`SET TIME ZONE`、`SET key=value`、`SET` / `RESET`、`REFRESH TABLE`、`MSCK REPAIR TABLE`、`ALTER TABLE ... RECOVER PARTITIONS`、および `ANALYZE TABLE ... COMPUTE STATISTICS`。
- `SHOW TABLES`、`SHOW DATABASES` / `SHOW SCHEMAS` / `SHOW NAMESPACES`、`SHOW COLUMNS`、`SHOW CREATE TABLE`、`DESCRIBE`、`SHOW PARTITIONS`（`PARTITION (...)` フィルターなし）、および `SHOW [USER|SYSTEM|ALL] FUNCTIONS`。
- `CACHE TABLE`、`UNCACHE TABLE`、`CLEAR CACHE` は受け付けられますが無視されます。StarRocks には、これらのコマンドで埋めたり消したりするテーブルキャッシュがないためです。
- 結果セットの列名: 別名のない式は Spark 3.5 と同じ名前になります（例: `(tc + 1)`、`count(1)`、`CASE WHEN (tc > 0) THEN 1 ELSE 0 END`）。CTAS とビューの列名にも同じ名前が使われます。

`spark_*` セッション変数は `sql_dialect` が `spark` の間だけ有効です。Spark 方言では Spark の構文を使用してください。たとえば StarRocks の配列リテラル `[1, 2, 3]` ではなく `array(1, 2, 3)` を使い、型名は `CAST(x AS TIMESTAMP)` のように Spark のものを使います。`DATETIME` と `LARGEINT` は StarRocks の型名で、`CAST(x AS DATETIME)` はエラーになります。

## 方言のダウングレード

`enable_dialect_downgrade` が有効な場合（デフォルトで有効）、Spark パーサーが読めない**管理文**は StarRocks パーサーに渡されます。対象は、システム変数の `SET`（値にサブクエリを含まないもの）、ユーザー変数をリテラルに設定する `SET`、`SHOW`、`DESC`、`USE`、`ADMIN`、`KILL`、トランザクション文、ユーザーと権限の文、およびクエリを含まない DDL（StarRocks 構文の `CREATE TABLE`、`ALTER TABLE` など）です。

**クエリと書き込みが StarRocks パーサーに渡されることはありません。** 同じテキストでも意味が異なる場合があるためです（`||` は論理 OR、配列の添字は 1 始まり、`length` はバイト数）。Spark パーサーが読めない場合は、`enable_dialect_downgrade = false` のときと同じく Spark パーサーのエラーになります。対象は次のとおりです。

- `SELECT`、`WITH`、`VALUES`、およびクエリや書き込みに対する `EXPLAIN`
- `INSERT`、`UPDATE`、`DELETE`、`MERGE`、各種ロード、Routine Load、Pipe、`EXPORT`
- `CREATE TABLE ... AS SELECT`（`PROPERTIES` などの StarRocks の句を含む場合も）、`CREATE VIEW`、`ALTER VIEW`
- `SUBMIT TASK`、`PREPARE`、`EXECUTE`、`DEALLOCATE PREPARE`
- ユーザー変数を計算値やサブクエリに設定する `SET`、およびシステム変数をサブクエリに設定する `SET`
- 式を持つ、またはデータを処理するその他の文（`CALL`、`TRANSLATE`、`CREATE FUNCTION ... RETURNS <式>`、`ALTER MATERIALIZED VIEW ... ADD COLUMN` など）
- `FILES(...)` や `TABLE(generate_series(...))` などのテーブル関数を読む文。`SET sql_dialect = 'StarRocks'` を実行してから実行してください

複数の文を含むリクエストは、すべての文が管理文の場合にのみダウングレードされます。それ以外の場合はリクエスト全体がエラーになり、どの文も実行されません。StarRocks 構文の管理文とクエリを 1 つのリクエストで送った場合もエラーになるため、分けて送ってください。

`CREATE MATERIALIZED VIEW` のオプションは StarRocks 構文として読まれ、クエリ部分は Spark SQL として解析されます。ダウングレードに依存するため、`enable_dialect_downgrade = false` では使用できません。`SHOW VARIABLES` など、ダウングレードが必要な他の管理文も同様です。

JDBC のサーバーサイドプリペアドステートメント（`useServerPrepStmts=true`）では、Spark 方言で `?` パラメータを含む文はエラーになります。ドライバーのデフォルトであるクライアントサイドのプリペアドステートメントには影響しません。

## サポートされない機能

次の Spark 機能は明確なエラーとともに拒否されます。StarRocks のセマンティクスでエミュレートされることはありません。

- `CREATE [OR REPLACE] [GLOBAL] TEMPORARY VIEW`: 一時ビューには StarRocks にないセッションレベルのレジストリが必要です。代わりに永続的な `CREATE VIEW` または CTE を使用してください。
- `CREATE [TEMPORARY] FUNCTION ... AS 'class' [USING JAR ...]`: UDF は `CREATE GLOBAL FUNCTION` で登録してください。
- `UNPIVOT`。
- `TRANSFORM ... USING`。
- `INSERT OVERWRITE [LOCAL] DIRECTORY`: StarRocks の `INSERT INTO FILES(...)` はアンロードであり、上書き（ディレクトリのクリア）のセマンティクスがなく、TEXTFILE/JSON 形式にも対応していません。
- パーセンテージ、`BUCKET`、バイト数による `TABLESAMPLE`。サポートされるのは `TABLESAMPLE (n ROWS)` のみです。
- `UPDATE` または `DELETE` での対象テーブルの別名、すべての `MERGE INTO` 文（4.1 ブランチには MERGE INTO 文がありません）、対象テーブル名で修飾した代入列（`SET t.c1 = ...` など）、および定数でない `TIMESTAMP AS OF`。StarRocks に対応する機能がないため、黙って無視せず明示的にエラーにします。
- 同じセマンティクスを持つ同等機能がない関数。エラーメッセージには理由が含まれます。たとえば `hash` と `xxhash64`（Spark はシード 42 と独自の型ルールを使用）、`from_json` / `parse_json`（スキーマと VARIANT のセマンティクス）、`sha` / `sha1`、`aggregate` / `reduce`、`zip_with`、`skewness` / `kurtosis` / `mode`、`bit_and` / `bit_or` / `bit_xor`、`regr_*`、`ceil(expr, scale)` / `floor(expr, scale)`、`initcap`、`arrays_overlap`、`arrays_zip`、`get_json_object`、およびシード付きの `rand(seed)` / `random(seed)` / `randn(seed)` などです。

`ADD JAR`、`ADD FILE`、`LIST JAR` は互換性のために受け付けられますが、無視され、FE ログに通知が書き込まれます（4.1 ブランチには `SHOW WARNINGS` がありません）。セッションに JAR は登録されないため、一時関数の定義には使用できません。

## 許容されるセマンティクスの違い

StarRocks に同等機能があるものの動作が同一でない場合、この方言は StarRocks のセマンティクスを使用し、StarRocks エンジンは変更しません。

- **DECIMAL の精度とスケール**: Spark は修飾なしの `DECIMAL` を `DECIMAL(10,0)` とみなし、Spark のルールで中間精度とスケールを導出します。この方言は StarRocks の精度、スケール、算術ルールを使用するため、中間型と丸めが異なる場合があります。`avg`、`ceil`、`floor` の戻り値の型は例外で、[Spark の値で評価される関数](#spark-の値で評価される関数)を参照してください。
- **キャストの寛容さ**: この方言は StarRocks のキャストと暗黙的な型変換のルールを使用します。`spark_ansi_enabled` は ANSI モードを `sql_mode` のオーバーフローとゼロ除算のビットにのみマップし、Spark の厳格な ANSI キャストの動作はエミュレートしません。
- **TIMESTAMP の精度とタイムゾーン**: `TIMESTAMP`、`TIMESTAMP_LTZ`、`TIMESTAMP_NTZ` はタイムゾーンを持たない `DATETIME` にマップされます。小数秒の精度は Spark の固定マイクロ秒精度ではなく StarRocks の `DATETIME` 型に従います。セッションのタイムゾーンに依存する変換は `time_zone` 変数を使用し、Spark のタイムスタンプの瞬間（instant）セマンティクスは保持されません。
- **`hash` と `xxhash64`**: Spark はシード 42 と独自の型ルールを使用して異なる値を返すため、実行せずに拒否します。
- **`array_intersect`**: どちらも重複を除いた共通要素を返し NULL を保持しますが、Spark は要素の順序を定義せず、StarRocks も最初の配列の順序を保持しません。
- **`version()`**: Spark のバージョンではなく StarRocks のバージョン文字列を返します。

## Spark の値で評価される関数

次の関数は StarRocks の式では正確に再現できないため、この方言は Spark のルールを実装したバックエンド関数を実行します。同名の関数は他の方言では StarRocks の動作を維持します。`spark_*` は内部のバックエンド組み込み関数です。`SHOW FUNCTIONS` はユーザー定義関数のみを表示するため、これらは `EXPLAIN` とクエリプロファイルに現れます。引数と戻り値の型は安定したインターフェースではないため、Spark 方言を通してのみ呼び出してください。

- `collect_list` と `collect_set`（`spark_collect_list`、`spark_collect_set`）: NULL 値は破棄され、空のグループまたは全 NULL のグループは空の配列を返します。
- `DECIMAL` 引数の `avg`: 結果は `DECIMAL(min(p + 4, 38), min(s + 4, 38))` で、最後の除算でのみ HALF_UP で 1 回丸めます。その他の引数型は StarRocks の集約関数を使用します。
- `DECIMAL` 引数の `avg` と `sum` はオーバーフロー時に `NULL` を返します: アキュムレータは `DECIMAL(min(p + 10, 38), s)` で、収まらない合計は partial/final の両方の集約段階で `NULL` のままです。`avg` は、累積和がこの型に収まらない場合、または丸め後の商が結果型に収まらない場合に `NULL` を返します。`sum` は `DECIMAL(min(p + 10, 38), s)` を返し、空のグループと全 NULL のグループはどちらも `NULL` です。
- `DECIMAL` 引数の `ceil` と `floor`: 結果は `DECIMAL(min(p - s + 1, 38), 0)`、スケールが 0 の場合は `DECIMAL(p, 0)` で、HALF_EVEN のキャストを経由せず引数自身の桁から計算します。`DOUBLE` 引数は `spark_ceil_double` / `spark_floor_double` を実行し、`NaN` は `0`、範囲外の値は `BIGINT` の境界に飽和します（Spark と同じ）。
- `sqrt`、`asin`、`acos`、`sin`、`cos`、`tan`、`atan`、`sinh`、`cosh`、`tanh`、`cbrt`、`exp`、`pow` / `power`、`atan2`、`cot`、`log(base, value)`、`log2`、`sign` / `signum`: これらの関数は `NaN` と `±Infinity` を値として保持し（`sqrt(-1)` は `NaN`、`exp(710)` は `Infinity`、`cot(0)` は `Infinity`、`log2(0)` と `log2(-1)` は `NULL`、`log(1, 2)` は `Infinity`、`sign(NaN)` は `NaN`）、StarRocks の関数はこれらの境界で `NULL` を返します。`ln` と `log10` は既に一致するためネイティブのままです。
- `split_part`: 空の区切り文字では分割せず、part が `1` または `-1` の場合は元の文字列を、それ以外の part は `''` を返します。part が `0` の場合は実行時にエラーになり、いずれかの引数が NULL の場合は NULL を返します。
- フォーマット文字列を伴う `date_format`、`from_unixtime`、`to_date`、`to_timestamp`、`to_unix_timestamp`、`unix_timestamp`: LEGACY パーサポリシーの `java.text.SimpleDateFormat` でフォーマットと解析を行い、`S`（小数秒の桁数）、`u` / `D` / `F` / `W` / `Y` / `w`、`a` / `h` / `k` / `K`、`z` / `Z` / `X` のパターン文字を含みます。定数のフォーマット文字列が MySQL の形式に正確に対応する場合はネイティブ関数を維持するため、パーティション列の `date_format` でもパーティションのプルーニングが適用されます。
- 数値引数の `to_char` と `to_varchar`: Spark の数値フォーマット（`0 9 . D , G $ S MI PR`）でフォーマットし、その値がフォーマットで表現できない場合は各桁を `#` で埋めます（例: `##.#`）。Spark 3.5 と同様に数値引数のみを受け付け、日付、タイムスタンプ、バイナリの引数は解析時にエラーになります。

これらの関数の次の違いは許容されます。

- フォーマット文字列が列の場合は行ごとにコンパイルされ、サポートされないパターン文字は Spark と同じエラーになります。
- `z` パターン文字はセッションのタイムゾーンの省略名を、プラットフォームのタイムゾーンデータベースの表記で出力します。デプロイで想定するタイムゾーン以外では、Java が出力する省略名と異なる場合があり、`zzzz` は Java の長いタイムゾーン名ではなく省略名を出力します。
- `S` パターン文字はミリ秒数を文字数に合わせてゼロ埋めしたもので、Spark の LEGACY パーサと一致します。そのため `...123456` の `DATETIME` 値は `ss.SSSSSS` で `.000123` を出力し、`.123456` にはなりません。
- `DECIMAL256` 引数の `to_char` は、Spark 3.5 にその型がないため拒否されます。
- 複合的な Spark 専用の書き換えである `acosh`、`asinh`、`atanh`、`expm1`、`log1p`、`sec`、`csc`、`hypot` はバックエンドで Spark 3.5.2 の数式を実行し、Spark の `NaN`、`±Infinity`、定義域境界の結果と一致するようになりました（`acosh(0.5)` は `NaN`、`atanh(1)` は `Infinity`、`expm1(710)` は `Infinity`、`sec(NaN)` は `NaN`、`csc(0)` は `Infinity`、`hypot(Infinity, NaN)` は `Infinity`、`log1p(x)` は `x <= -1` のとき `NULL`）。`NaN` の比較・順序・グループ化のセマンティクス（D1 の第 2 段階）は未実装で、`NaN = NaN` は依然として偽であり、`NaN` が最大値としてソートされることもありません。
- デフォルトの StarRocks 方言は独自の型を保ちます（`sign` は `FLOAT` を返し、`DECIMAL` の `ceil` / `floor` は `BIGINT` を返します）。Spark 方言では戻り値の型が Spark 3.5.2 と一致します。`sign` はすべての引数型で `DOUBLE` を返し、整数引数の `ceil` / `floor` は `BIGINT` を返し、`DECIMAL` 引数は Spark の精度とスケールの規則に従います（例: `ceil(1.5)` は `DECIMAL(2,0)`、`ceil(DECIMAL(10,2))` は `DECIMAL(9,0)`）。
