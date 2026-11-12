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

#include "exprs/regexp_split.h"

#include <gtest/gtest.h>

#include <string>
#include <vector>

namespace starrocks {

namespace {

// Collects the tokens of RegexpSplit without a regex (the empty pattern). The token count is capped and a token
// that starts at nullptr is reported, so that the endless loop of r2 N-I9 fails an assertion instead of running
// the test process out of memory.
struct SplitResult {
    std::vector<std::string> tokens;
    bool terminated = true;
};

SplitResult split_empty_pattern(const std::string& value, int32_t max_splits) {
    SplitResult result;
    RegexpSplit splitter;
    splitter.init(nullptr, max_splits);
    splitter.set(value.data(), value.data() + value.size());
    const char* token_begin = nullptr;
    const char* token_end = nullptr;
    while (splitter.get(token_begin, token_end)) {
        if (token_begin == nullptr || result.tokens.size() >= 100) {
            result.terminated = false;
            break;
        }
        result.tokens.emplace_back(token_begin, token_end - token_begin);
    }
    return result;
}

} // namespace

// r2 N-I9: regexp_split('abcd', '', 2) took the rest of the string as the last token, set _pos to nullptr and the
// next get() neither returned false (nullptr != _end) nor moved forward, until the query exceeded its memory limit
// ("try consume 140737488355328"). Every limit smaller than the number of characters hit it.
TEST(RegexpSplitTest, emptyPatternEndsAfterTheLimitedToken) {
    struct Case {
        std::string value;
        int32_t max_splits;
        std::vector<std::string> expected;
    };
    const std::vector<Case> cases = {
            {"abcd", 1, {"abcd"}},
            {"abcd", 2, {"a", "bcd"}},
            {"abcd", 3, {"a", "b", "cd"}},
            {"abcd", 4, {"a", "b", "c", "d"}},
            {"abcd", 5, {"a", "b", "c", "d"}},
            {"abcd", -1, {"a", "b", "c", "d"}},
            {"ab", 2, {"a", "b"}},
            {"a", 1, {"a"}},
            {"a", 2, {"a"}},
    };
    for (const auto& c : cases) {
        const SplitResult result = split_empty_pattern(c.value, c.max_splits);
        EXPECT_TRUE(result.terminated) << "'" << c.value << "' limit " << c.max_splits << " did not end";
        EXPECT_EQ(c.expected, result.tokens) << "'" << c.value << "' limit " << c.max_splits;
    }
}

// The empty input yields no token here; spark_split handles the empty string (one empty token) itself.
TEST(RegexpSplitTest, emptyPatternOfAnEmptyString) {
    const SplitResult result = split_empty_pattern("", 2);
    EXPECT_TRUE(result.terminated);
    EXPECT_TRUE(result.tokens.empty());
}

// get() without set() must not read through an uninitialized pointer.
TEST(RegexpSplitTest, getBeforeSetReturnsFalse) {
    RegexpSplit splitter;
    splitter.init(nullptr, 2);
    const char* token_begin = nullptr;
    const char* token_end = nullptr;
    EXPECT_FALSE(splitter.get(token_begin, token_end));
}

} // namespace starrocks
