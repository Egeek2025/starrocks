// "Red" model of the CURRENT spark_collect_set dedup (be/src/exprs/agg/array_agg.h @ dfb652d5ecc finalize_to_column):
// byte wise fnv hash of the value + FixedLengthColumn::compare_at (SorterComparator<double>: NaN compares as 0),
// the first row of an equal pair stays. Same output format as h1 cset_*, to be diffed against the Spark oracle.
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <map>
#include <set>
#include <sstream>
#include <string>
#include <vector>
static uint32_t fnv_hash(const void* data, int bytes, uint32_t hash) {   // HashUtil::fnv_hash
    const uint8_t* p = (const uint8_t*)data; while (bytes--) { hash = (*p ^ hash) * 0x01000193; ++p; } return hash;
}
template <typename T> static int sorter_compare(T l, T r) { l = std::isnan(l) ? 0 : l; r = std::isnan(r) ? 0 : r; return l == r ? 0 : (l < r ? -1 : 1); }
template <typename T> static std::string fmt(T v) {
    if (std::isnan(v)) return "NaN"; if (std::isinf(v)) return v > 0 ? "Infinity" : "-Infinity";
    if (v == 0) return std::signbit(v) ? "-0.0" : "0.0"; char b[64]; snprintf(b, sizeof b, "%.1f", (double)v); return b; }
template <typename T> static void run(const std::string& file) {
    static const std::map<std::string, double> vocab = {{"NaN", NAN}, {"Infinity", INFINITY}, {"-Infinity", -INFINITY}, {"0.0", 0.0}, {"-0.0", -0.0}, {"1.5", 1.5}, {"-1.5", -1.5}, {"2.0", 2.0}};
    std::ifstream in(file); std::string line;
    while (std::getline(in, line)) {
        size_t tab = line.find('\t'); std::istringstream ts(line.substr(tab + 1)); std::string tok; std::vector<T> v;
        while (ts >> tok) v.push_back((T)vocab.at(tok));
        std::vector<uint32_t> hash(v.size()); for (size_t i = 0; i < v.size(); ++i) hash[i] = fnv_hash(&v[i], sizeof(T), 0);
        std::set<uint32_t> sets; std::vector<std::string> out;
        for (size_t i = 0; i < v.size(); ++i) {
            bool dup = false;
            if (!sets.count(hash[i])) sets.insert(hash[i]);
            else for (size_t j = 0; j < i; ++j) if (hash[i] == hash[j] && sorter_compare(v[j], v[i]) == 0) { dup = true; break; }
            if (!dup) out.push_back(fmt(v[i]));
        }
        std::sort(out.begin(), out.end()); std::string j; for (size_t i = 0; i < out.size(); ++i) { if (i) j += ' '; j += out[i]; }
        printf("%s\t%s\n", line.substr(0, tab).c_str(), j.c_str());
    }
}
int main(int argc, char** argv) { std::string t = argv[1]; if (t == "double") run<double>(argv[2]); else run<float>(argv[2]); }
