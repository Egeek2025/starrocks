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

#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <string>
#include <vector>

namespace starrocks {

// Java's `Double.compare`, which is the `Ordering[Double]` used by Scala's `Array[Double].sorted`
// (and therefore by Spark's QuantileSummaries head buffer). It is a total order: -0.0 < +0.0 and
// every NaN compares greater than every other value and equal to every other NaN.
inline int spark_java_double_compare(double a, double b) {
    if (a < b) {
        return -1;
    }
    if (a > b) {
        return 1;
    }
    if (std::isnan(a)) {
        return std::isnan(b) ? 0 : 1;
    }
    if (std::isnan(b)) {
        return -1;
    }
    int64_t a_bits = 0;
    int64_t b_bits = 0;
    std::memcpy(&a_bits, &a, sizeof(a_bits));
    std::memcpy(&b_bits, &b, sizeof(b_bits));
    if (a_bits == b_bits) {
        return 0;
    }
    return a_bits < b_bits ? -1 : 1;
}

// One entry of the Greenwald-Khanna summary: `value` is a sampled observation, `g` the minimum rank
// jump from the previous entry and `delta` the uncertainty of that rank.
struct SparkQuantileStats {
    double value = 0;
    int64_t g = 1;
    int64_t delta = 0;
};

// Exact port of Spark 3.5.2 `org.apache.spark.sql.catalyst.util.QuantileSummaries`
// (sql/catalyst/src/main/scala/org/apache/spark/sql/catalyst/util/QuantileSummaries.scala).
//
// The algorithm, the buffer sizes, the floating point operations and the tie breaking of the merge
// are reproduced operation for operation, so the digest produced here is byte-identical to Spark's
// after the same sequence of inserts/merges. In particular:
//  * the head buffer holds the last `defaultHeadSize` raw values and is only flushed when it is full,
//    when the digest is compressed, serialized or queried;
//  * the samples are compressed by `compressImmut` with `mergeThreshold = 2 * relativeError * count`;
//  * `delta` for samples flushed from the head buffer is `floor(2 * relativeError * count)`;
//  * `targetError` is computed in 64-bit integer arithmetic and only then widened to double;
//  * NaN comparisons use IEEE semantics (a NaN sample never satisfies `<=`).
class SparkQuantileSummaries {
public:
    static constexpr int32_t DEFAULT_COMPRESS_THRESHOLD = 10000;
    static constexpr int32_t DEFAULT_HEAD_SIZE = 50000;

    SparkQuantileSummaries() = default;

    // Spark's PercentileDigest starts with an empty, already compressed summary.
    SparkQuantileSummaries(int32_t compress_threshold, double relative_error, bool compressed = true)
            : _compress_threshold(compress_threshold), _relative_error(relative_error), _compressed(compressed) {}

    int32_t compress_threshold() const { return _compress_threshold; }
    double relative_error() const { return _relative_error; }
    // The count only covers the samples already flushed into `_sampled`, exactly like Spark's field.
    int64_t count() const { return _count; }
    const std::vector<SparkQuantileStats>& sampled() const { return _sampled; }
    bool compressed() const { return _compressed; }
    // No observation was ever inserted (neither in the samples nor in the head buffer).
    bool empty() const { return _sampled.empty() && _head_sampled.empty(); }

    // Resident bytes of the two buffers, so the aggregate can report its memory usage.
    size_t mem_usage() const {
        return _sampled.capacity() * sizeof(SparkQuantileStats) + _head_sampled.capacity() * sizeof(double);
    }

    void insert(double x) {
        _head_sampled.push_back(x);
        _compressed = false;
        if (static_cast<int32_t>(_head_sampled.size()) >= DEFAULT_HEAD_SIZE) {
            with_head_buffer_inserted_inplace();
            if (static_cast<int32_t>(_sampled.size()) >= _compress_threshold) {
                compress();
            }
        }
    }

    // Spark's QuantileSummaries.compress(): flush the head buffer and run the GK COMPRESS step.
    void compress() {
        with_head_buffer_inserted_inplace();
        _sampled = compress_immut(_sampled, 2 * _relative_error * static_cast<double>(_count));
        _compressed = true;
    }

    // Spark's PercentileDigest.merge(): both sides are compressed first, then the summaries are merged
    // rank by rank. When one side is empty the result is a shallow copy of the other side, so in the
    // "empty self" case the receiver adopts the other side's threshold and relative error as well.
    void merge(const SparkQuantileSummaries& other) {
        if (!other._compressed || !other._head_sampled.empty()) {
            SparkQuantileSummaries other_copy = other;
            other_copy.compress();
            merge_compressed(other_copy);
            return;
        }
        merge_compressed(other);
    }

    // Returns false when the summary is empty (`query` returns None in Spark).
    bool query(const std::vector<double>& percentiles, std::vector<double>* result) const {
        if (_sampled.empty()) {
            return false;
        }
        int64_t max_delta_g = std::numeric_limits<int64_t>::min();
        for (const auto& stats : _sampled) {
            // Long arithmetic first: `foldLeft(Long.MinValue)(max(delta + g)) / 2`.
            max_delta_g = std::max(max_delta_g, stats.delta + stats.g);
        }
        const double target_error = static_cast<double>(max_delta_g / 2);

        size_t index = 0;
        int64_t min_rank = _sampled[0].g;

        // `percentiles.zipWithIndex.sortBy(_._1)` is a stable sort on the percentile value.
        std::vector<size_t> order(percentiles.size());
        for (size_t i = 0; i < order.size(); ++i) {
            order[i] = i;
        }
        std::stable_sort(order.begin(), order.end(),
                         [&](size_t lhs, size_t rhs) { return percentiles[lhs] < percentiles[rhs]; });

        std::vector<double> values(percentiles.size());
        for (size_t pos : order) {
            const double percentile = percentiles[pos];
            if (percentile <= _relative_error) {
                values[pos] = _sampled.front().value;
            } else if (percentile >= 1 - _relative_error) {
                values[pos] = _sampled.back().value;
            } else {
                double value = 0;
                find_approx_quantile(index, min_rank, target_error, percentile, &index, &min_rank, &value);
                values[pos] = value;
            }
        }
        *result = std::move(values);
        return true;
    }

    // Spark's PercentileDigestSerializer layout, in native byte order:
    //   [int32 compressThreshold][double relativeError][int64 count][int32 sampledLength]
    //   ([double value][int64 g][int64 delta]) * sampledLength
    // `serialize` requires a compressed summary; callers compress a copy first.
    void serialize(std::string* out) const {
        out->clear();
        append_bytes(out, &_compress_threshold, sizeof(_compress_threshold));
        append_bytes(out, &_relative_error, sizeof(_relative_error));
        append_bytes(out, &_count, sizeof(_count));
        const int32_t sampled_size = static_cast<int32_t>(_sampled.size());
        append_bytes(out, &sampled_size, sizeof(sampled_size));
        out->reserve(out->size() + _sampled.size() * (sizeof(double) + 2 * sizeof(int64_t)));
        for (const auto& stats : _sampled) {
            append_bytes(out, &stats.value, sizeof(stats.value));
            append_bytes(out, &stats.g, sizeof(stats.g));
            append_bytes(out, &stats.delta, sizeof(stats.delta));
        }
    }

    // Returns false when `data` does not hold a complete summary.
    bool deserialize(const char* data, size_t size) {
        _sampled.clear();
        _head_sampled.clear();
        size_t offset = 0;
        int32_t compress_threshold = 0;
        double relative_error = 0;
        int64_t count = 0;
        int32_t sampled_size = 0;
        if (!read_bytes(data, size, &offset, &compress_threshold, sizeof(compress_threshold)) ||
            !read_bytes(data, size, &offset, &relative_error, sizeof(relative_error)) ||
            !read_bytes(data, size, &offset, &count, sizeof(count)) ||
            !read_bytes(data, size, &offset, &sampled_size, sizeof(sampled_size)) || sampled_size < 0) {
            return false;
        }
        if (size - offset < static_cast<size_t>(sampled_size) * (sizeof(double) + 2 * sizeof(int64_t))) {
            return false;
        }
        _sampled.resize(sampled_size);
        for (auto& stats : _sampled) {
            read_bytes(data, size, &offset, &stats.value, sizeof(stats.value));
            read_bytes(data, size, &offset, &stats.g, sizeof(stats.g));
            read_bytes(data, size, &offset, &stats.delta, sizeof(stats.delta));
        }
        _compress_threshold = compress_threshold;
        _relative_error = relative_error;
        _count = count;
        // A deserialized summary is compressed and has an empty head buffer.
        _compressed = true;
        return true;
    }

private:
    static void append_bytes(std::string* out, const void* value, size_t size) {
        out->append(static_cast<const char*>(value), size);
    }

    static bool read_bytes(const char* data, size_t size, size_t* offset, void* value, size_t n) {
        if (*offset + n > size) {
            return false;
        }
        std::memcpy(value, data + *offset, n);
        *offset += n;
        return true;
    }

    // Spark's withHeadBufferInserted(): sort the head buffer (total order) and merge it into the
    // sampled buffer, assigning each new sample a delta of floor(2 * relativeError * count) unless it
    // is the first or the last entry of the whole summary.
    void with_head_buffer_inserted_inplace() {
        if (_head_sampled.empty()) {
            return;
        }
        std::stable_sort(_head_sampled.begin(), _head_sampled.end(),
                         [](double a, double b) { return spark_java_double_compare(a, b) < 0; });
        std::vector<SparkQuantileStats> new_samples;
        new_samples.reserve(_sampled.size() + _head_sampled.size());
        int64_t current_count = _count;
        size_t sample_idx = 0;
        const size_t head_size = _head_sampled.size();
        for (size_t ops_idx = 0; ops_idx < head_size; ++ops_idx) {
            const double current_sample = _head_sampled[ops_idx];
            while (sample_idx < _sampled.size() && _sampled[sample_idx].value <= current_sample) {
                new_samples.push_back(_sampled[sample_idx]);
                ++sample_idx;
            }
            ++current_count;
            int64_t delta = 0;
            if (new_samples.empty() || (sample_idx == _sampled.size() && ops_idx == head_size - 1)) {
                delta = 0;
            } else {
                delta = static_cast<int64_t>(std::floor(2 * _relative_error * static_cast<double>(current_count)));
            }
            new_samples.push_back(SparkQuantileStats{current_sample, 1, delta});
        }
        while (sample_idx < _sampled.size()) {
            new_samples.push_back(_sampled[sample_idx]);
            ++sample_idx;
        }
        _sampled = std::move(new_samples);
        _count = current_count;
        _head_sampled.clear();
        _compressed = false;
    }

    // Spark's compressImmut(): keeps the last sample, folds samples into the head while the rank
    // span stays below `merge_threshold` and re-adds the minimum when it is not the last head.
    static std::vector<SparkQuantileStats> compress_immut(const std::vector<SparkQuantileStats>& current_samples,
                                                          double merge_threshold) {
        std::vector<SparkQuantileStats> result;
        if (current_samples.empty()) {
            return result;
        }
        // Built back to front (Spark's ListBuffer.prepend), then reversed at the end.
        SparkQuantileStats head = current_samples.back();
        int64_t i = static_cast<int64_t>(current_samples.size()) - 2;
        while (i >= 1) {
            const SparkQuantileStats& sample1 = current_samples[i];
            if (sample1.g + head.g + head.delta < merge_threshold) {
                head.g += sample1.g;
            } else {
                result.push_back(head);
                head = sample1;
            }
            --i;
        }
        result.push_back(head);
        const SparkQuantileStats& current_head = current_samples.front();
        if (current_head.value <= head.value && current_samples.size() > 1) {
            result.push_back(current_head);
        }
        std::reverse(result.begin(), result.end());
        return result;
    }

    void merge_compressed(const SparkQuantileSummaries& other) {
        if (!_compressed || !_head_sampled.empty()) {
            compress();
        }
        if (other._count == 0) {
            // `this.shallowCopy`: the receiver already holds everything that is kept.
            return;
        }
        if (_count == 0) {
            // `other.shallowCopy`: the receiver becomes the other side's summary, including its
            // compressThreshold and relativeError.
            _sampled = other._sampled;
            _count = other._count;
            _relative_error = other._relative_error;
            _compress_threshold = other._compress_threshold;
            _compressed = other._compressed;
            return;
        }

        std::vector<SparkQuantileStats> merged;
        merged.reserve(_sampled.size() + other._sampled.size());
        const double merged_relative_error = std::max(_relative_error, other._relative_error);
        const int64_t merged_count = _count + other._count;
        const int64_t additional_self_delta =
                static_cast<int64_t>(std::floor(2 * other._relative_error * static_cast<double>(other._count)));
        const int64_t additional_other_delta =
                static_cast<int64_t>(std::floor(2 * _relative_error * static_cast<double>(_count)));

        size_t self_idx = 0;
        size_t other_idx = 0;
        while (self_idx < _sampled.size() && other_idx < other._sampled.size()) {
            // Primitive `<`, like Spark: false for NaN, so the other side is taken.
            if (_sampled[self_idx].value < other._sampled[other_idx].value) {
                SparkQuantileStats next = _sampled[self_idx];
                ++self_idx;
                if (other_idx > 0) {
                    next.delta += additional_self_delta;
                }
                merged.push_back(next);
            } else {
                SparkQuantileStats next = other._sampled[other_idx];
                ++other_idx;
                if (self_idx > 0) {
                    next.delta += additional_other_delta;
                }
                merged.push_back(next);
            }
        }
        while (self_idx < _sampled.size()) {
            merged.push_back(_sampled[self_idx++]);
        }
        while (other_idx < other._sampled.size()) {
            merged.push_back(other._sampled[other_idx++]);
        }

        _sampled = compress_immut(merged, 2 * merged_relative_error * static_cast<double>(merged_count));
        _count = merged_count;
        _relative_error = merged_relative_error;
        // Spark keeps the other side's compressThreshold on merge.
        _compress_threshold = other._compress_threshold;
        _compressed = true;
    }

    void find_approx_quantile(size_t index, int64_t min_rank_at_index, double target_error, double percentile,
                              size_t* out_index, int64_t* out_min_rank, double* out_value) const {
        SparkQuantileStats cur_sample = _sampled[index];
        const int64_t rank = java_double_to_long(std::ceil(percentile * static_cast<double>(_count)));
        size_t i = index;
        int64_t min_rank = min_rank_at_index;
        while (i < _sampled.size() - 1) {
            const double max_rank = static_cast<double>(min_rank + cur_sample.delta);
            if (max_rank - target_error <= static_cast<double>(rank) &&
                static_cast<double>(rank) <= static_cast<double>(min_rank) + target_error) {
                *out_index = i;
                *out_min_rank = min_rank;
                *out_value = cur_sample.value;
                return;
            }
            ++i;
            cur_sample = _sampled[i];
            min_rank += cur_sample.g;
        }
        *out_index = _sampled.size() - 1;
        *out_min_rank = 0;
        *out_value = _sampled.back().value;
    }

    // Java's `(long) doubleValue`: NaN maps to 0 and out of range values saturate.
    static int64_t java_double_to_long(double value) {
        if (std::isnan(value)) {
            return 0;
        }
        if (value >= 9223372036854775808.0) {
            return std::numeric_limits<int64_t>::max();
        }
        if (value <= -9223372036854775808.0) {
            return std::numeric_limits<int64_t>::min();
        }
        return static_cast<int64_t>(value);
    }

    int32_t _compress_threshold = DEFAULT_COMPRESS_THRESHOLD;
    double _relative_error = 1.0 / 10000;
    std::vector<SparkQuantileStats> _sampled;
    int64_t _count = 0;
    bool _compressed = true;
    std::vector<double> _head_sampled;
};

} // namespace starrocks
