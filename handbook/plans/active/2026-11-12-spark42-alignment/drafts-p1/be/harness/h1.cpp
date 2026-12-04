// Driver: runs the production kernels (be/src/exprs/spark_dialect_kernels.h, included from the patched worktree)
// over the case files and prints rows in the format of oracle.sql, so `diff` against the Spark output is the test.
//   h1 <section> <mode>     section: ts | shift | split | cset_double | cset_float
//   mode: 35 (null_on_overflow=false, legacy_truncate=true, dedup_nan=false) or 42 (true, false, true) or 42legacy
#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <map>
#include <memory>
#include <sstream>
#include <string>
#include <vector>

#include "exprs/spark_dialect_kernels.h"

namespace sk = starrocks::spark_kernels;

static std::string hex(const char* d, size_t n) {
    static const char* h = "0123456789ABCDEF";
    std::string s;
    for (size_t i = 0; i < n; ++i) { s += h[(unsigned char)d[i] >> 4]; s += h[(unsigned char)d[i] & 15]; }
    return s;
}
static std::string unhex(const std::string& s) {
    std::string r;
    for (size_t i = 0; i + 1 < s.size(); i += 2) r += (char)std::stoi(s.substr(i, 2), nullptr, 16);
    return r;
}
template <typename T>
static void print_narrow(int64_t s, bool null_on_overflow) {
    T v;
    if (sk::timestamp_seconds_to_integral<T>(s, null_on_overflow, &v)) printf("\t%lld", (long long)v);
    else printf("\tNULL");
}
template <typename F, typename T>
static std::string fmt_float(T v) {
    if (std::isnan(v)) return "NaN";
    if (std::isinf(v)) return v > 0 ? "Infinity" : "-Infinity";
    if (v == 0) return std::signbit(v) ? "-0.0" : "0.0";
    char b[64]; snprintf(b, sizeof b, "%.1f", (double)v); return b; // the vocabulary has one decimal only
}
template <typename T>
static void cset(const std::string& file, bool dedup_nan) {
    static const std::map<std::string, double> vocab = {{"NaN", NAN}, {"Infinity", INFINITY}, {"-Infinity", -INFINITY},
        {"0.0", 0.0}, {"-0.0", -0.0}, {"1.5", 1.5}, {"-1.5", -1.5}, {"2.0", 2.0}};
    std::ifstream in(file); std::string line;
    while (std::getline(in, line)) {
        size_t tab = line.find('\t'); std::string id = line.substr(0, tab);
        std::istringstream ts(line.substr(tab + 1)); std::string tok; std::vector<T> v;
        while (ts >> tok) v.push_back((T)vocab.at(tok));
        std::unique_ptr<uint8_t[]> dup(new uint8_t[v.size()]);
        sk::mark_floating_duplicates<T>(v.data(), v.size(), dedup_nan, dup.get());
        std::vector<std::string> out;
        for (size_t i = 0; i < v.size(); ++i) {
            if (dup[i]) continue;
            // dedup_nan (Spark 4.2) outputs the normalized value, otherwise the first occurrence as it came
            out.push_back(fmt_float<void, T>(dedup_nan ? sk::normalize_floating(v[i]) : v[i]));
        }
        std::sort(out.begin(), out.end());
        std::string j; for (size_t i = 0; i < out.size(); ++i) { if (i) j += ' '; j += out[i]; }
        printf("%s\t%s\n", id.c_str(), j.c_str());
    }
}

int main(int argc, char** argv) {
    std::string section = argv[1], mode = argv[2], dir = argc > 3 ? argv[3] : ".";
    const bool v42 = mode != "35"; const bool legacy_split = mode == "35" || mode == "42legacy";
    std::ifstream in;
    std::string line;
    if (section == "ts") {
        in.open(dir + "/ts.tsv");
        while (std::getline(in, line)) {
            int64_t s = std::stoll(line);
            printf("%lld", (long long)s);
            print_narrow<int32_t>(s, v42); print_narrow<int16_t>(s, v42); print_narrow<int8_t>(s, v42);
            print_narrow<int64_t>(s, v42); printf("\n");
        }
    } else if (section == "shift") {
        in.open(dir + "/shift.tsv");
        while (std::getline(in, line)) {
            std::istringstream ls(line); std::string k; long long v; long long d; ls >> k >> v >> d;
            int32_t dist = (int32_t)d;
            printf("%s\t%lld\t%lld", k.c_str(), v, d);
            if (k == "i") {
                int32_t a = (int32_t)v;
                printf("\t%d\t%d\t%d\n", sk::shift_left<int32_t>(a, dist), sk::shift_right<int32_t>(a, dist),
                       sk::shift_right_unsigned<int32_t>(a, dist));
            } else {
                int64_t a = v;
                printf("\t%lld\t%lld\t%lld\n", (long long)sk::shift_left<int64_t>(a, dist),
                       (long long)sk::shift_right<int64_t>(a, dist), (long long)sk::shift_right_unsigned<int64_t>(a, dist));
            }
        }
    } else if (section == "split") {
        in.open(dir + "/split.tsv");
        while (std::getline(in, line)) {
            size_t tab = line.find('\t'); std::string h = line.substr(0, tab); int32_t limit = std::stoi(line.substr(tab + 1));
            std::string s = unhex(h.substr(1)); std::vector<std::string> toks;
            sk::split_empty_regex(s.data(), s.size(), limit, legacy_split,
                                  [&](const char* d, size_t n) { toks.push_back(hex(d, n)); });
            std::string j; for (size_t i = 0; i < toks.size(); ++i) { if (i) j += '|'; j += toks[i]; }
            printf("%s\t%d\t%zu\t%s\n", h.c_str(), limit, toks.size(), j.c_str());
        }
    } else if (section == "cset_double") {
        cset<double>(dir + "/cset.tsv", v42);
    } else if (section == "cset_float") {
        cset<float>(dir + "/cset.tsv", v42);
    }
    return 0;
}
