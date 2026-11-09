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

方言が変換しない文は StarRocks パーサーにフォールバックします（方言のダウングレード）。`spark_*` セッション変数は `sql_dialect` が `spark` の間だけ有効です。フォールバックした文は StarRocks SQL として解析されるため、Spark の関数変換は適用されません。たとえば `[1, 2, 3]` は Spark の構文ではなく StarRocks の配列リテラルです。Spark 方言では `array(1, 2, 3)` を使用してください。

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

- **DECIMAL の精度とスケール**: Spark は修飾なしの `DECIMAL` を `DECIMAL(10,0)` とみなし、Spark のルールで中間精度とスケールを導出します。この方言は StarRocks の精度、スケール、算術ルールを使用するため、中間型と丸めが異なる場合があります。
- **キャストの寛容さ**: この方言は StarRocks のキャストと暗黙的な型変換のルールを使用します。`spark_ansi_enabled` は ANSI モードを `sql_mode` のオーバーフローとゼロ除算のビットにのみマップし、Spark の厳格な ANSI キャストの動作はエミュレートしません。
- **TIMESTAMP の精度とタイムゾーン**: `TIMESTAMP`、`TIMESTAMP_LTZ`、`TIMESTAMP_NTZ` はタイムゾーンを持たない `DATETIME` にマップされます。小数秒の精度は Spark の固定マイクロ秒精度ではなく StarRocks の `DATETIME` 型に従います。セッションのタイムゾーンに依存する変換は `time_zone` 変数を使用し、Spark のタイムスタンプの瞬間（instant）セマンティクスは保持されません。
- **`hash` と `xxhash64`**: Spark はシード 42 と独自の型ルールを使用して異なる値を返すため、実行せずに拒否します。
- **`array_intersect`**: どちらも重複を除いた共通要素を返し NULL を保持しますが、Spark は要素の順序を定義せず、StarRocks も最初の配列の順序を保持しません。
- **`version()`**: Spark のバージョンではなく StarRocks のバージョン文字列を返します。

`collect_list` と `collect_set` はネイティブの `spark_collect_list` / `spark_collect_set` 集約関数として実装されています。NULL 値は破棄され、空のグループまたは全 NULL のグループは Spark と同様に空の配列を返します。その他の Spark セマンティクスのバックエンド関数（`spark_*`）は実装されていません。それらを必要とする関数は理由とともに拒否され、異なるセマンティクスで黙って実行されることはありません。
