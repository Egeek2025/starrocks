// Mirror of the row loop of StringFunctions::spark_split (be/src/exprs/string_functions.cpp) over the real
// RegexpSplit and spark_kernels::split_empty_regex, for a NON empty regex (std::regex stand-in for RE2).
// Prints in the format of the split_re section of oracle.sql.
#include <cstdio>
#include <fstream>
#include <memory>
#include <sstream>
#include <string>
#include <vector>
#include "exprs/regexp_split.h"
#include "exprs/spark_dialect_kernels.h"
using namespace starrocks;
static std::string unhex(const std::string& s) { std::string r; for (size_t i = 1; i + 1 < s.size() + 0; i += 2) r += (char)std::stoi(s.substr(i, 2), nullptr, 16); return r; }
static std::string hex(const char* d, size_t n) { static const char* h = "0123456789ABCDEF"; std::string s; for (size_t i = 0; i < n; ++i) { s += h[(unsigned char)d[i] >> 4]; s += h[(unsigned char)d[i] & 15]; } return s; }
int main(int argc, char** argv) {
    std::ifstream in(std::string(argc > 1 ? argv[1] : ".") + "/split_re.tsv"); std::string line;
    while (std::getline(in, line)) {
        std::istringstream ls(line); std::string hs, hr; int limit; ls >> hs >> hr >> limit;
        std::string value = unhex(hs), pattern = unhex(hr);
        std::unique_ptr<re2::RE2> re(pattern.empty() ? nullptr : new re2::RE2(pattern));
        std::vector<std::string> toks; RegexpSplit splitter; const char *tb, *te;
        if (!re) { spark_kernels::split_empty_regex(value.data(), value.size(), limit, false, [&](const char* d, size_t n) { toks.push_back(hex(d, n)); }); }
        else {
            splitter.init(re.get(), limit > 0 ? limit : -1);              // same two lines as spark_split
            splitter.set(value.data(), value.data() + value.size());
            while (splitter.get(tb, te)) toks.push_back(hex(tb, te - tb));
        }
        std::string j; for (size_t i = 0; i < toks.size(); ++i) { if (i) j += '|'; j += toks[i]; }
        printf("%s\t%s\t%d\t%zu\t%s\n", hs.c_str(), hr.c_str(), limit, toks.size(), j.c_str());
    }
}
