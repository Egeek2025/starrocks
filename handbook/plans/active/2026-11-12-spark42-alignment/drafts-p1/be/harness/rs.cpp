// Repro of r2 N-I9 against the real be/src/exprs/regexp_split.cpp (old or fixed copy given on the command line).
// regexp_split('abcd', '', 2) etc. with an iteration cap, so the unbounded loop shows up as "LOOP" instead of OOM.
#include <cstdio>
#include <string>
#include <vector>
#include "exprs/regexp_split.h"
using namespace starrocks;
static std::string run(const std::string& s, int max_split) {
    RegexpSplit sp; sp.init(nullptr, max_split); sp.set(s.data(), s.data() + s.size());
    const char *b, *e; std::string out = "["; int n = 0;
    while (sp.get(b, e)) {
        // the old code returns a token that starts at nullptr (and, via nullptr + 1, ends at address 1): it never stops
        if (b == nullptr || ++n > 50) return "LOOP(token_begin=nullptr after " + std::to_string(n) + " token(s), the real BE appends it until the query exceeds the memory limit)";
        if (n > 1) out += ","; out += std::string(b, e - b);
    }
    return out + "]";
}
int main() {
    struct { const char* s; int n; const char* want; } t[] = {
        {"abcd", 1, "[abcd]"}, {"abcd", 2, "[a,bcd]"}, {"abcd", 3, "[a,b,cd]"}, {"abcd", 4, "[a,b,c,d]"}, {"abcd", 5, "[a,b,c,d]"},
        {"abcd", -1, "[a,b,c,d]"}, {"ab", 2, "[a,b]"}, {"a", 1, "[a]"}, {"a", 2, "[a]"}};
    int bad = 0;
    for (auto& c : t) { std::string got = run(c.s, c.n); bool ok = got == c.want; bad += !ok;
        printf("%s split('%s','',%d) = %s%s%s\n", ok ? "ok  " : "FAIL", c.s, c.n, got.c_str(), ok ? "" : "  want ", ok ? "" : c.want); }
    return bad;
}
