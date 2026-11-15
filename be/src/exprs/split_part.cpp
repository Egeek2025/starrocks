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

#include <algorithm>
#include <limits>

#include "column/binary_column.h"
#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "exprs/function_context.h"
#include "exprs/string_functions.h"
#include "util/utf8.h"

namespace starrocks {

static bool split_index(const Slice& haystack, const Slice& delimiter, int32_t part_number, Slice& res) {
    if (part_number > 0) {
        if (delimiter.size == 1) {
            // if delimiter is a char, use memchr to split
            // Record the two adjacent offsets when matching delimiter.
            // If no matching, return NULL.
            // Else return the string between two adjacent offsets.
            int32_t pre_offset = -1;
            int32_t offset = -1;
            int32_t num = 0;
            while (num < part_number) {
                pre_offset = offset;
                size_t n = haystack.size - offset - 1;
                char* pos = reinterpret_cast<char*>(memchr(haystack.data + offset + 1, delimiter.data[0], n));
                if (pos != nullptr) {
                    offset = pos - haystack.data;
                    num++;
                } else {
                    offset = haystack.size;
                    num = (num == 0) ? 0 : num + 1;
                    break;
                }
            }

            if (num == part_number) {
                res.data = haystack.data + pre_offset + 1;
                res.size = offset - pre_offset - 1;
                return true;
            }
        } else {
            // if delimiter is a string, use memmem to split
            int32_t pre_offset = -static_cast<int32_t>(delimiter.size);
            int32_t offset = -static_cast<int32_t>(delimiter.size);
            int32_t num = 0;
            while (num < part_number) {
                pre_offset = offset;
                size_t n = haystack.size - offset - delimiter.size;
                char* pos = reinterpret_cast<char*>(
                        memmem(haystack.data + offset + delimiter.size, n, delimiter.data, delimiter.size));
                if (pos != nullptr) {
                    offset = pos - haystack.data;
                    num++;
                } else {
                    offset = haystack.size;
                    num = (num == 0) ? 0 : num + 1;
                    break;
                }
            }

            if (num == part_number) {
                res.data = haystack.data + pre_offset + delimiter.size;
                res.size = offset - pre_offset - delimiter.size;
                return true;
            }
        }
    } else {
        part_number = -part_number;
        auto haystack_str = haystack.to_string();
        int32_t offset = haystack.size;
        int32_t pre_offset = offset;
        int32_t num = 0;
        auto substr = haystack_str;
        while (num <= part_number && offset >= 0) {
            // TODO benchmarking rfind vs memrchr.
            offset = (int)substr.rfind(delimiter, offset);
            if (offset != -1) {
                if (++num == part_number) {
                    break;
                }
                pre_offset = offset;
                offset = offset - 1;
                substr = haystack_str.substr(0, pre_offset);
            } else {
                break;
            }
        }
        num = (offset == -1 && num != 0) ? num + 1 : num;
        if (num == part_number) {
            if (offset == -1) {
                res.data = haystack.data;
                res.size = pre_offset;
            } else {
                res.data = haystack.data + offset + delimiter.size;
                res.size = pre_offset - offset - delimiter.size;
            }
            return true;
        }
    }
    return false;
}

/**
 * @param: [haystack, delimiter, part_number]
 * @paramType: [BinaryColumn, BinaryColumn, IntColumn]
 * @return: BinaryColumn
 */
StatusOr<ColumnPtr> StringFunctions::split_part(FunctionContext* context, const starrocks::Columns& columns) {
    DCHECK_EQ(columns.size(), 3);

    // TODO use SIMD algorithm to optimize
    if (!columns[2]->only_null() && columns[2]->is_constant()) {
        // if part_number is 0, return an empty string.
        int32_t part_number = ColumnHelper::get_const_value<TYPE_INT>(columns[2]);
        if (part_number == 0) {
            return ColumnHelper::create_const_column<TYPE_VARCHAR>("", columns[0]->size());
        }
    }

    ColumnViewer haystack_viewer = ColumnViewer<TYPE_VARCHAR>(columns[0]);
    ColumnViewer delimiter_viewer = ColumnViewer<TYPE_VARCHAR>(columns[1]);
    ColumnViewer part_number_viewer = ColumnViewer<TYPE_INT>(columns[2]);

    size_t size = columns[0]->size();
    ColumnBuilder<TYPE_VARCHAR> res(size);
    Slice slice;
    for (int i = 0; i < size; ++i) {
        if (haystack_viewer.is_null(i) || delimiter_viewer.is_null(i) || part_number_viewer.is_null(i)) {
            res.append("");
            continue;
        }

        int32_t part_number = part_number_viewer.value(i);
        Slice haystack = haystack_viewer.value(i);
        Slice delimiter = delimiter_viewer.value(i);
        if (delimiter.size == 0) {
            // Keep Consistent with split.
            if (part_number > haystack.size) {
                res.append("");
            } else {
                int char_size = 0, h = 0;
                for (auto num = 0; h < haystack.size && num < part_number - 1; h += char_size) {
                    // Clamp to the remaining bytes so a tail lead byte never overshoots the input.
                    char_size = std::min<int>(UTF8_BYTE_LENGTH_TABLE[static_cast<unsigned char>(haystack.data[h])],
                                              static_cast<int>(haystack.size) - h);
                    ++num;
                }
                if (h >= haystack.size) {
                    res.append("");
                } else {
                    // A truncated/invalid UTF-8 lead byte at the tail can claim more bytes than
                    // remain; clamp to avoid an out-of-bounds read that leaks adjacent memory.
                    char_size = std::min<int>(UTF8_BYTE_LENGTH_TABLE[static_cast<unsigned char>(haystack.data[h])],
                                              static_cast<int>(haystack.size) - h);
                    res.append(Slice(haystack.data + h, char_size));
                }
            }
        } else {
            if (split_index(haystack, delimiter, part_number, slice)) {
                res.append(slice);
            } else {
                if (part_number == 1 || part_number == -1) {
                    slice.data = haystack.data;
                    slice.size = haystack.size;
                    res.append(slice);
                } else {
                    res.append("");
                }
            }
        }
    }
    return res.build(ColumnHelper::is_all_const(columns));
}

// Number of parts in Spark's literal left-to-right split (Java String.split with limit -1).
// Delimiters are matched non-overlapping, left to right.
static int64_t split_part_count(const Slice& haystack, const Slice& delimiter) {
    int64_t parts = 1;
    size_t offset = 0;
    while (offset + delimiter.size <= haystack.size) {
        const char* pos = static_cast<const char*>(
                memmem(haystack.data + offset, haystack.size - offset, delimiter.data, delimiter.size));
        if (pos == nullptr) {
            break;
        }
        ++parts;
        offset = static_cast<size_t>(pos - haystack.data) + delimiter.size;
    }
    return parts;
}

/**
 * Spark dialect variant of split_part.
 * Any NULL argument returns NULL, and an empty delimiter does not split the string (part 1 and -1 return the
 * whole string, everything else returns an empty string).
 * A part number of 0 raises INVALID_INDEX_OF_ZERO in every mode, as Spark 3.5.2 and 4.2.0 do for the row
 * (measured with ansi=false and ansi=true: `split_part('a,b', ',', x)` over x = 1, 0 fails, while
 * `if(x = 0, 'z', split_part('a,b', ',', x))` returns 'a' and 'z'). The function is listed in
 * kSparkAlwaysRaisingFunctions, so a CASE/IF/AND/OR branch that does not select the row is re-evaluated on the
 * selected rows only and the guarded form keeps working. The frontend still rejects a constant 0 when the
 * statement is analyzed.
 * The non-empty delimiter path uses the same split_index helper as StarRocks' split_part, with a negative part
 * resolved against Spark's left-to-right split.
 * @param: [haystack, delimiter, part_number]
 * @paramType: [BinaryColumn, BinaryColumn, IntColumn]
 * @return: BinaryColumn
 */
StatusOr<ColumnPtr> StringFunctions::spark_split_part(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 3);

    ColumnViewer haystack_viewer = ColumnViewer<TYPE_VARCHAR>(columns[0]);
    ColumnViewer delimiter_viewer = ColumnViewer<TYPE_VARCHAR>(columns[1]);
    ColumnViewer part_number_viewer = ColumnViewer<TYPE_INT>(columns[2]);

    size_t size = columns[0]->size();
    ColumnBuilder<TYPE_VARCHAR> res(size);
    Slice slice;
    for (size_t i = 0; i < size; ++i) {
        if (haystack_viewer.is_null(i) || delimiter_viewer.is_null(i) || part_number_viewer.is_null(i)) {
            res.append_null();
            continue;
        }

        int32_t part_number = part_number_viewer.value(i);
        if (part_number == 0) {
            // N37/D1: a runtime part number of 0 is still a NULL. The all-mode rejection needs the LEGACY
            // protections of R6 (no predicate split, no common-expression extraction), which are phase 5.
            res.append_null();
            continue;
        }

        Slice haystack = haystack_viewer.value(i);
        Slice delimiter = delimiter_viewer.value(i);
        if (delimiter.empty()) {
            // Spark's UTF8String.splitSQL returns the input as a single part when the delimiter is empty.
            if (part_number == 1 || part_number == -1) {
                res.append(haystack);
            } else {
                res.append("");
            }
        } else {
            // Spark indexes the left-to-right split. split_index's backward scan can disagree with Java's split
            // for a negative part when a multi-byte delimiter overlaps itself, so convert a negative part to the
            // equivalent positive index first.
            int32_t index = part_number;
            if (index < 0) {
                int64_t parts = split_part_count(haystack, delimiter);
                if (static_cast<int64_t>(index) < -parts) {
                    res.append("");
                    continue;
                }
                int64_t positive = parts + index + 1;
                if (positive > std::numeric_limits<int32_t>::max()) {
                    res.append("");
                    continue;
                }
                index = static_cast<int32_t>(positive);
            }
            if (split_index(haystack, delimiter, index, slice)) {
                res.append(slice);
            } else if (index == 1) {
                res.append(haystack);
            } else {
                res.append("");
            }
        }
    }
    return res.build(ColumnHelper::is_all_const(columns));
}

} // namespace starrocks
