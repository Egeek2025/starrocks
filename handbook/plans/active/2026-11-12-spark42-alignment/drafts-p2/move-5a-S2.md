# 第 5a 批搬家清单 · 流水线 S2(BE 函数)

需求负责人派发，按 HEAD `cfdbe59aff5` 逐行核对(上游基线 `19dcb0cfb24`)。施工说明 `batch5a-isolation.md` §1.1 的 B13、B14、B17、B18b;钩子以 `audit-b5a-hooks.md` 第 1 节为准(第 1.1 节 R1–R6 都是 FE 项，和 S2 无关;第 1.2 节 B13 行"不新增，沿用")。

所有命令都在工作树根目录 `/home/app/workspaces/starrocks/sr-worktrees/port41` 下执行。行号都是 HEAD 行号;脚本用 `git show cfdbe59aff5:<文件>` 取原文，所以**改动顺序不影响行号**,但仍按"同一文件从底部往上"写(sed 的多段 `-e '..d'` 按 HEAD 行号同时生效)。

## 0. 总览

| # | 类 | 流水线 | 结果 | 提交(§4) |
|---|---|---|---|---|
| B13 | b | S2 | **不改**。契约 1.2 定为沿用 `spark_suppress_function_context_error()`,只做核对 | 2(无改动) |
| B14 | a | S2 | `math_functions.cpp` 恢复成基线逐字相同;新文件 `exprs/spark_native_math_functions.cpp` | 1 |
| B17 | a | S2 | `split_part.cpp` 恢复成基线逐字相同;正文进 `spark_string_functions.cpp` | 1 |
| B18b | a | S2 | `string_functions.cpp` 只剩 B18a(`spark_upper/spark_lower`,2152-2162)一处差异;正文进 `spark_string_functions.cpp` | 1 |

**交给 S1 登记的新文件(S2 不改 CMake)**:`be/src/exprs/CMakeLists.txt` 第 95 行 `  spark_math_functions.cpp` 之后加一行 `  spark_native_math_functions.cpp`(字母序在 `spark_math_functions.cpp` 和 `spark_number_format_functions.cpp` 之间)。只有这一个文件。

**本流水线改动的全部文件**:
- 修改:`be/src/exprs/math_functions.cpp`、`be/src/exprs/split_part.cpp`、`be/src/exprs/string_functions.cpp`、`be/src/exprs/spark_string_functions.cpp`
- 新建:`be/src/exprs/spark_native_math_functions.cpp`
- 不动:`be/src/exprs/function_context.cpp`(B13)、`math_functions.h`、`string_functions.h`(B15/B19 c 类)、`gensrc/script/functions.py`、全部测试

和其他流水线的文件交集：无。`spark_dialect_kernels.h` S1(B3c)会改，S2 只 include 它，不改它。

## 1. B13(b,S2):`function_context.cpp` 的抑制钩子

1. **源**:`be/src/exprs/function_context.cpp`,HEAD 第 23 行 `#include "exprs/spark_error_suppression.h"`,第 151-156 行(起 `    // The only Spark hook in this native path: a conditional expression is evaluating the subtree eagerly and`,止 `    }`),第 154 行 `    if (spark_suppress_function_context_error(this, error_msg, is_udf)) {`。
2. **目标**:无。契约 `audit-b5a-hooks.md` §1.2 B13 行：不新增钩子，沿用 `spark_error_suppression.h:40` 的 `spark_suppress_function_context_error()`;`spark_dialect_hooks.h` 的 B13 段也写明 "Unchanged"。施工说明里"改调 `spark_hooks::` 下的同名函数(可选)"**不做**。
3. **源处留下什么**:原样。
4. **配套改动**:无。
5. **验证**:
   ```bash
   git diff --quiet cfdbe59aff5 -- be/src/exprs/function_context.cpp && echo B13-unchanged
   git diff -U0 19dcb0cfb24 -- be/src/exprs/function_context.cpp | grep -c '^+[^+]'   # 期望 7(1 行 include + 6 行钩子)
   ```

## 2. B14(a,S2):`MathFunctions::spark_*` 搬进 `spark_native_math_functions.cpp`

### 2.1 源

文件 `be/src/exprs/math_functions.cpp`(HEAD 2257 行)。要搬走或删掉的 6 段，从底部往上:

| 段 | HEAD 行 | 起始行原文 | 结束行原文 | 内容 | 处理 |
|---|---|---|---|---|---|
| ⑥ | 1486-1493 | `StatusOr<ColumnPtr> MathFunctions::spark_ceil(FunctionContext* context, const Columns& columns) {` | 1493 空行(1492 为 `}`;1494 是保留的 `StatusOr<ColumnPtr> MathFunctions::round_up_to_decimal128(...`) | `spark_ceil`、`spark_floor` | 1486-1492 搬走，1486-1493 删除 |
| ⑤ | 466-899 | `// ====== D1: the Spark dialect keeps NaN and +/-Infinity as values ======` | 898 `template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>(FunctionContext*, const Columns&);`,899 空行(900 是保留的 `// Iceberg truncate/bucket transforms use the second argument (truncate width /`) | 三角/对数/sign/ceil_double/floor_double、复合函数(acosh…hypot)、pmod(含两个匿名命名空间块和 9 个显式实例化)、shift(6 个显式实例化)、decimal_to_integral(4 个显式实例化) | 466-898 搬走，466-899 删除 |
| ④ | 194-197 | `DEFINE_UNARY_FN_WITH_IMPL(LessThanMinusOneCheck, value) {` | 196 `}`,197 空行 | `LessThanMinusOneCheck` | 194-196 搬走，194-197 删除 |
| ③ | 76-170 | ``// Exact ceil/floor of a DECIMAL128 value whose unscaled representation is `value` with`` | 169 `}`,170 空行(171 是保留的 `} // namespace`) | 匿名命名空间里的 `spark_decimal_round_one`、`spark_decimal_ceil_floor` | 76-169 搬走，76-170 删除 |
| ② | 32-34 | `#include "exprs/spark_decimal_cast.h"` | `#include "exprs/spark_errors.h"`(中间是 `spark_dialect_kernels.h`) | 3 个 Spark include | 删除 |
| ① | 24 | `#include <limits>` | 同行 | 一期加的 include(原生代码在基线里没有它也能编译，见验证) | 删除 |

新文件还要**复制**(不删)这些原生文件内定义，因为它们是 `math_functions.cpp` 的文件内宏或文件内结构体，Spark 段落用到了:

| HEAD 行 | 内容 | Spark 里的使用处 |
|---|---|---|
| 200-210 | `#define DEFINE_MATH_UNARY_FN` | 8 处 + 下面的 WITH_IMPL |
| 258-260 | `#define DEFINE_MATH_UNARY_FN_WITH_IMPL` | 13 处 |
| 266-270 | `#define DEFINE_MATH_BINARY_FN` | 被 278 引用 |
| 278-280 | `#define DEFINE_MATH_BINARY_FN_WITH_IMPL` | `spark_atan2`、`spark_hypot` |
| 178-180 | `NonPositiveCheck` | `spark_log2`(HEAD 499) |
| 341-343 | `log2Impl` | `spark_log2`(HEAD 499) |
| 413-415 | `cotImpl` | `spark_cot`(HEAD 493) |
| 446-458 | `powImpl` | `spark_pow`(HEAD 487) |

(已用 `sed -n 466,898p | grep -oE '\b\w+(Impl|Check)\b'` 核对：段内引用的 Impl/Check 只有上面 4 个是段外定义的，其余都在段内。)

四个结构体复制进新文件的**匿名命名空间**:原生 TU 里同名结构体是外部链接的，放进匿名命名空间就不会和它构成 ODR 重复定义。`LessThanMinusOneCheck` 是搬走(原生已不再有)，按原文放在 `namespace starrocks` 下。

### 2.2 目标:新建 `be/src/exprs/spark_native_math_functions.cpp`

用下面的脚本生成，不要手抄(脚本已在草稿区对 HEAD 试跑过，产出 648 行)。骨架顺序:license(HEAD 1-13 行原文)→ 文件说明注释 → include → `namespace starrocks {` → 匿名命名空间包住段③ → 段④ → 4 个宏副本 → 匿名命名空间包住 4 个结构体副本 → 段⑤ → 段⑥ → `} // namespace starrocks`。新文件**不** include `gen_cpp/opcode/MathFunctions.inc`(它留在 math_functions.cpp 末尾，那里引用的 `MathFunctions::spark_*` 符号在链接时由本文件提供;模板版本由段⑤里的显式实例化提供，已核对 functions.py 和 be/test 用到的实例化全在这 19 个之内)。

保存为 `/tmp/gen-s2-math.sh` 后执行 `bash /tmp/gen-s2-math.sh`:

```bash
#!/usr/bin/env bash
# 在 port41 工作树根目录运行:从 HEAD cfdbe59aff5 逐段生成 be/src/exprs/spark_native_math_functions.cpp
set -euo pipefail
H=cfdbe59aff5
M=be/src/exprs/math_functions.cpp
OUT=${1:-be/src/exprs/spark_native_math_functions.cpp}
src() { git show "$H:$M" | sed -n "$1"; }
{
src '1,13p'
cat <<'EOF'

// The Spark dialect members of MathFunctions (phase 2 batch 5a, item B14). They are declared in
// exprs/math_functions.h and registered in gensrc/script/functions.py under their MathFunctions:: names, so the
// tests and the generated MathFunctions.inc are unchanged; only the definitions live here, out of the native
// math_functions.cpp.

#include <runtime/decimalv3.h>
#include <types/logical_type.h>
#include <util/decimal_types.h>

#include <algorithm>
#include <cmath>
#include <limits>
#include <string>
#include <type_traits>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "exprs/function_helper.h"
#include "exprs/math_functions.h"
#include "exprs/spark_decimal_cast.h"
#include "exprs/spark_dialect_kernels.h"
#include "exprs/spark_errors.h"
#include "gutil/casts.h"

namespace starrocks {

namespace {

EOF
src '76,169p'
cat <<'EOF'

} // namespace

EOF
src '194,196p'
cat <<'EOF'

// ====== copies of the file-local helpers of math_functions.cpp that the Spark functions below use ======
// The macros are #define'd in math_functions.cpp only; the Impl/Check structs are copied into an unnamed namespace,
// so they cannot clash with the native definitions of the same names.
EOF
src '200,210p'; echo
src '258,260p'; echo
src '266,270p'; echo
src '278,280p'
cat <<'EOF'

namespace {

EOF
src '178,180p'; echo
src '341,343p'; echo
src '413,415p'; echo
src '446,458p'
cat <<'EOF'

} // namespace

EOF
src '466,898p'
echo
src '1486,1492p'
cat <<'EOF'

} // namespace starrocks
EOF
} > "$OUT"
```

### 2.3 源处留下什么

段①–⑥整段删除，什么也不留。删完以后 `math_functions.cpp` 和基线 `19dcb0cfb24` **逐字节相同**(已在草稿区验证)。保存为 `/tmp/strip-s2.sh`,B14/B17/B18b 共用，执行 `bash /tmp/strip-s2.sh`(原地覆盖三个原生文件):

```bash
#!/usr/bin/env bash
# 在 port41 工作树根目录运行;每个文件都从底部往上删(sed 的地址都按 HEAD 行号，一条 sed 内多段地址同时生效，不漂移)。
# 可选参数:输出目录(默认原地改工作树)。
set -euo pipefail
H=cfdbe59aff5
O=${1:-}
out() { if [ -n "$O" ]; then echo "$O/$(basename "$1")"; else echo "$1"; fi; }
# B14 math_functions.cpp:删 1486-1493、466-899、194-197、76-170、32-34、24
git show "$H:be/src/exprs/math_functions.cpp" | sed -e '1486,1493d' -e '466,899d' -e '194,197d' -e '76,170d' -e '32,34d' -e '24d' > "$(out be/src/exprs/math_functions.cpp)"
# B17 split_part.cpp:删 191-286、16
git show "$H:be/src/exprs/split_part.cpp" | sed -e '191,286d' -e '16d' > "$(out be/src/exprs/split_part.cpp)"
# B18b string_functions.cpp:删 4291-4358、52
git show "$H:be/src/exprs/string_functions.cpp" | sed -e '4291,4358d' -e '52d' > "$(out be/src/exprs/string_functions.cpp)"
```

### 2.4 配套改动

- include:新文件的 include 已在脚本里;原生文件删掉的 4 行 include 见段①②。
- 可见性：不需要。声明仍在 `math_functions.h`(B15,c 类),都是 public static 成员。
- 标识符替换：无。宏、结构体都是逐字复制;段内代码一个字不改。
- 头文件、`functions.py`、测试：不改。
- CMake:交给 S1(见 §0)。

### 2.5 验证

```bash
# 原生文件回到基线
git diff --quiet 19dcb0cfb24 -- be/src/exprs/math_functions.cpp && echo B14-native-is-baseline
# 新文件和从 HEAD 重新生成的结果逐字相同
bash /tmp/gen-s2-math.sh /tmp/s2-math.expected && diff /tmp/s2-math.expected be/src/exprs/spark_native_math_functions.cpp && echo B14-target-ok
# 每个 Spark 成员只定义一次，且都在新文件里
grep -n 'MathFunctions::spark_\|DEFINE_MATH_[A-Z_]*(spark_' be/src/exprs/math_functions.cpp | wc -l          # 期望 0
grep -c '^StatusOr<ColumnPtr> MathFunctions::spark_\|^DEFINE_MATH_[A-Z_]*(spark_' be/src/exprs/spark_native_math_functions.cpp   # 期望 35(草稿区试跑值)
grep -c '^template StatusOr<ColumnPtr> MathFunctions::spark_' be/src/exprs/spark_native_math_functions.cpp   # 期望 19
# 移动着色:段③④⑤⑥应全部是"移动"色,未着色的 + 行只有 license、说明注释、include、命名空间行和复制的宏/结构体
git add -N be/src/exprs/spark_native_math_functions.cpp
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change cfdbe59aff5 -- be/src/exprs/math_functions.cpp be/src/exprs/spark_native_math_functions.cpp
```

注:复制的宏和结构体在 `--color-moved` 下会显示为未着色的 `+`(原处没删)。这属于施工说明 B14 明文允许的"复制一份"。

## 3. B17(a,S2):`spark_split_part` 搬进 `spark_string_functions.cpp`

### 3.1 源

文件 `be/src/exprs/split_part.cpp`(HEAD 287 行),从底部往上:

| 段 | HEAD 行 | 起始行原文 | 结束行原文 | 内容 | 处理 |
|---|---|---|---|---|---|
| ② | 191-286 | `// Number of parts in Spark's literal left-to-right split (Java String.split with limit -1).` | 285 `}`,286 空行(287 是保留的 `} // namespace starrocks`) | `static int64_t split_part_count(...)`、`StringFunctions::spark_split_part` | 191-285 搬走，191-286 删除 |
| ① | 16 | `#include <limits>` | 同行 | 只为 HEAD 269 行的 `std::numeric_limits` 加的 | 删除(目标文件已有 `<limits>`) |

另外**复制**(不删)第 28-117 行 `static bool split_index(...)`(起 `static bool split_index(const Slice& haystack, const Slice& delimiter, int32_t part_number, Slice& res) {`,止第 117 行 `}`),在目标里改名 `spark_split_index`。

### 3.2 目标:`be/src/exprs/spark_string_functions.cpp`(已有，HEAD 1783 行)

插入位置锚点：第 1780 行 `}`(`SparkStringFunctions::parse_url` 的结尾)和第 1781 行 `} // namespace starrocks` 之间。也就是插在 `} // namespace starrocks` 这一行**之前**,不要插到第 1783 行 `#include "gen_cpp/opcode/SparkStringFunctions.inc"` 之后。插入内容依次是：说明注释、`spark_split_index` 副本、段②、B18b 的段落(§4)。脚本见 §4.2,B17 和 B18b 一起插入。

### 3.3 源处留下什么

整段删除，什么也不留(`/tmp/strip-s2.sh` 里的 split_part 那一行)。删完后 `split_part.cpp` 和基线逐字节相同。

### 3.4 配套改动(机械替换，逐条)

1. 复制来的 `split_index` 第 1 行:`static bool split_index(` → `static bool spark_split_index(`(只此一处，函数体不变)。
2. 段② HEAD 第 275 行:`            if (split_index(haystack, delimiter, index, slice)) {` → `            if (spark_split_index(haystack, delimiter, index, slice)) {`。
3. 段②里第 218、258 行注释提到的 `split_index` **不改**(说的是原生 helper,保持移动原文)。
4. 目标文件新增 include(§4.2 脚本第 2 步一起做):`column/array_column.h`、`column/binary_column.h`、`column/nullable_column.h`、`exprs/regexp_split.h`、`exprs/spark_dialect_kernels.h`、`exprs/string_functions.h`。B17 本身用到的 `<cstring>`(memmem)、`<limits>`、`column_builder.h`、`column_viewer.h`、`column_helper.h` 已在目标里。
5. 名字冲突已核对：目标文件里没有 `split_part_count`、`spark_split_index`;`string_functions.h` 里的类型(`StringFunctionsState`、`PadState` 等)在目标文件里都没有同名定义。

### 3.5 验证

```bash
git diff --quiet 19dcb0cfb24 -- be/src/exprs/split_part.cpp && echo B17-native-is-baseline
grep -c 'spark_split_part\|split_part_count' be/src/exprs/split_part.cpp                       # 期望 0
grep -n 'StringFunctions::spark_split_part\|static int64_t split_part_count\|static bool spark_split_index' be/src/exprs/spark_string_functions.cpp   # 期望 3 行
```

目标文件的整体核对见 §4.5。

## 4. B18b(a,S2):`StringFunctions::spark_split` 搬进 `spark_string_functions.cpp`

### 4.1 源

文件 `be/src/exprs/string_functions.cpp`(HEAD 5243 行),从底部往上:

| 段 | HEAD 行 | 起始行原文 | 结束行原文 | 内容 | 处理 |
|---|---|---|---|---|---|
| ② | 4291-4358 | `// Spark dialect split(str, regex, limit, legacy_truncate), see the declaration. The constant regex is compiled by` | 4357 `}`,4358 空行(4289 `}` 是 `regexp_split` 的结尾，4359 是保留的 `Status StringFunctions::regexp_count_prepare(...`) | `StringFunctions::spark_split` | 4291-4357 搬走，4291-4358 删除 |
| ① | 52 | `#include "exprs/spark_dialect_kernels.h"` | 同行 | 只给 4324 行的 `spark_kernels::split_empty_regex` 用(`grep -n spark_kernels` 只有这一处) | 删除 |

不动：第 2152-2162 行 `spark_upper/spark_lower`(B18a,c 类，留下)。`regexp_extract_prepare`/`regexp_close`(spark_split 在 functions.py 里登记的 prepare/close)是原生成员，不动。

### 4.2 目标与脚本

目标同 §3.2。保存为 `/tmp/gen-s2-string.sh`,执行 `bash /tmp/gen-s2-string.sh`(原地改 `spark_string_functions.cpp`;第 1 步插正文，第 2 步在文件顶部补 include,所以先改底部再改顶部):

```bash
#!/usr/bin/env bash
# 在 port41 工作树根目录运行:把 B17、B18b 的段落插进 be/src/exprs/spark_string_functions.cpp 的
# `} // namespace starrocks`(HEAD 第 1781 行)之前;第 1-2 步只改 include,第 3 步插正文。
set -euo pipefail
H=cfdbe59aff5
T=${1:-be/src/exprs/spark_string_functions.cpp}
git show "$H:be/src/exprs/spark_string_functions.cpp" > "$T.orig"
# 断言目标仍是 HEAD 原样(1783 行,1781 行是命名空间结束)
[ "$(sed -n 1781p "$T.orig")" = "} // namespace starrocks" ]
BODY=$(mktemp)
{
cat <<'EOF'

// ====== moved from split_part.cpp and string_functions.cpp (phase 2 batch 5a, items B17 and B18b) ======
// StringFunctions::spark_split_part and StringFunctions::spark_split stay members of StringFunctions (declared in
// exprs/string_functions.h, registered in functions.py under those names); only the definitions live here.

// Copy of the file-local split_index of split_part.cpp (renamed, the native one is untouched).
EOF
git show "$H:be/src/exprs/split_part.cpp" | sed -n '28,117p' | sed '1s/^static bool split_index(/static bool spark_split_index(/'
echo
git show "$H:be/src/exprs/split_part.cpp" | sed -n '191,285p' | sed 's/^            if (split_index(haystack, delimiter, index, slice)) {$/            if (spark_split_index(haystack, delimiter, index, slice)) {/'
echo
git show "$H:be/src/exprs/string_functions.cpp" | sed -n '4291,4357p'
} > "$BODY"
{
  sed -n '1,1780p' "$T.orig"
  cat "$BODY"
  sed -n '1781,$p' "$T.orig"
} > "$T"
rm -f "$T.orig" "$BODY"
# 第 2 步(在文件顶部，正文已插好，行号漂移不影响锚点替换):补 include,保持字母序
sed -i 's|^#include "column/column_builder.h"$|#include "column/array_column.h"\n#include "column/binary_column.h"\n#include "column/column_builder.h"|' "$T"
sed -i 's|^#include "column/column_viewer.h"$|#include "column/column_viewer.h"\n#include "column/nullable_column.h"|' "$T"
sed -i 's|^#include "exprs/spark_decimal_cast.h"$|#include "exprs/regexp_split.h"\n#include "exprs/spark_decimal_cast.h"\n#include "exprs/spark_dialect_kernels.h"|' "$T"
sed -i 's|^#include "exprs/spark_errors.h"$|#include "exprs/spark_errors.h"\n#include "exprs/string_functions.h"|' "$T"
```

脚本已在草稿区对 HEAD 试跑：结果 2049 行,include 块按字母序排列，插入段落在 `} // namespace starrocks` 之前。

### 4.3 源处留下什么

整段删除(`/tmp/strip-s2.sh` 里的 string_functions 那一行)。删完后 `string_functions.cpp` 和基线只差 B18a 一个 hunk。

### 4.4 配套改动

- include:见 §3.4 第 4 条。spark_split 用到的 `StringFunctionsState` 在 `string_functions.h`;`RegexpSplit` 在 `regexp_split.h`(带 `<re2/re2.h>`);`RETURN_IF_COLUMNS_ONLY_NULL` 在 `function_helper.h`(`spark_string_functions.h` 已 include);`ConstColumn` 经 `column_helper.h` 可见;`ArrayColumn`、`NullableColumn`、`BinaryColumn` 显式 include。
- 标识符替换：无。
- 可见性：不需要(`StringFunctionsState` 是头文件里的 public struct)。

### 4.5 验证

```bash
# 原生只剩 B18a 一个 hunk(基线 2150 行之后插 11 行)
git diff -U0 19dcb0cfb24 -- be/src/exprs/string_functions.cpp | grep '^@@'        # 期望只有一行: @@ -2150,0 +2151,11 @@ ...
grep -c 'spark_split\b\|spark_kernels\|spark_dialect_kernels' be/src/exprs/string_functions.cpp   # 期望 0
# 目标文件与从 HEAD 重新生成的结果逐字相同(B17 + B18b 一起核)
git show cfdbe59aff5:be/src/exprs/spark_string_functions.cpp > /tmp/s2-string.expected
bash /tmp/gen-s2-string.sh /tmp/s2-string.expected && diff /tmp/s2-string.expected be/src/exprs/spark_string_functions.cpp && echo B17-B18b-target-ok
# 目标文件相对 HEAD 只有新增行，没有删除行
git diff cfdbe59aff5 -- be/src/exprs/spark_string_functions.cpp | grep -c '^-[^-]'  # 期望 0
# 移动着色
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change cfdbe59aff5 -- \
  be/src/exprs/split_part.cpp be/src/exprs/string_functions.cpp be/src/exprs/spark_string_functions.cpp
```

`--color-moved` 下未着色的 `+` 行应只有：说明注释 4 行、6 行 include、`spark_split_index` 副本(复制，不是移动)、第 275 行的改名行。

## 5. 全流水线一次做完的顺序

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
bash /tmp/gen-s2-math.sh          # 新建 spark_native_math_functions.cpp(从 HEAD 取原文，和下一步先后无关)
bash /tmp/gen-s2-string.sh        # spark_string_functions.cpp:先插底部正文，再补顶部 include
bash /tmp/strip-s2.sh             # 三个原生文件各自从底部往上删
```

然后跑 §1.5、§2.5、§3.5、§4.5 的验证。汇总一条:

```bash
for f in math_functions split_part; do git diff --quiet 19dcb0cfb24 -- be/src/exprs/$f.cpp && echo "$f == baseline"; done
git diff --stat 19dcb0cfb24 -- be/src/exprs/{math_functions,split_part,string_functions,function_context}.cpp
# 期望:math_functions、split_part 不出现;string_functions.cpp 11 +;function_context.cpp 7 +
```

## 6. 单独编译(只写命令，由实施者执行)

前提:S1 已把 `spark_native_math_functions.cpp` 登记进 `be/src/exprs/CMakeLists.txt`。新增源文件要重新生成构建文件，在 UT 容器 `sr-port41-ut` 的工作树根目录下:

```bash
# 只编本流水线涉及的 5 个 TU(Makefile 生成器的目标文件目标;cmake --build 会先重跑配置以识别新文件)
cmake --build be/ut_build_Release --target Exprs -j16 2>&1 | tee /tmp/s2-be-build.log
# 想只看这 5 个对象文件时:
make -C be/ut_build_Release/src/exprs math_functions.cpp.o split_part.cpp.o string_functions.cpp.o \
     spark_string_functions.cpp.o spark_native_math_functions.cpp.o
# 链接核对(符号没有丢、没有重复定义):
cmake --build be/ut_build_Release --target starrocks_test -j16 2>&1 | tee /tmp/s2-be-link.log
# 涉及的测试(不改测试，只回归)
be/ut_build_Release/test/starrocks_test --gtest_filter='*MathFunctions*:*SparkCeilFloor*:*SparkPmod*:*SparkShift*:*SparkSplitPart*:*SparkStringFunctions*:*SplitPart*:*StringFunctions*Split*'
```

`make ... spark_native_math_functions.cpp.o` 在 cmake 重新配置之前不存在，先跑一次 `cmake --build ... --target Exprs`(或 `cmake be/ut_build_Release`)。gtest 过滤器按现有测试名的通配写，实际以 `--gtest_list_tests | grep -i 'spark\|split\|math'` 为准。

## 7. 待与契约核对的钩子名

无。S2 唯一的 (b) 项 B13 按 `audit-b5a-hooks.md` §1.2 沿用 `spark_suppress_function_context_error()`(`spark_error_suppression.h:40`),不新增、不改名;第 1.1 节 R1–R6 都是 FE 项，S2 没有要落实的偏差。

## 8. 风险和需要需求负责人知道的事

1. **复制而不是移动的代码**:B14 复制了 4 个宏和 4 个结构体(共约 40 行),B17 复制了 `split_index`(90 行)为 `spark_split_index`。这是施工说明 B14、B17 明文的做法;副本以后不会随原生修复同步，审查时在 `--color-moved` 里会显示为未着色的 `+`。
2. **ODR**:复制的 `NonPositiveCheck/log2Impl/cotImpl/powImpl` 放在匿名命名空间里，避免和原生 TU 的同名外部链接结构体重复定义。段⑤里原有的 `spark_*Impl` 结构体本来就是外部链接、全仓只此一份，搬家不改变。
3. **模板实例化**:`spark_pmod/spark_shift_*/spark_decimal_to_integral` 的模板定义离开了 `math_functions.cpp`,`MathFunctions.inc`(留在 math_functions.cpp)对它们的引用靠新文件里 19 个显式实例化在链接时解析。已核对 functions.py 与 be/test 用到的实例化都在这 19 个之内;以后新增类型时必须同时加显式实例化，否则是链接错误(不会静默)。
4. **include 清理**:`math_functions.cpp` 删掉 `<limits>` 后，第 1291、1569-1584 行的原生代码仍用 `std::numeric_limits`,靠传递包含获得，和基线完全一样(基线就是这样编译通过的)。
