// Host-side stand-in for re2/re2.h, only what regexp_split.cpp touches, backed by std::regex (ECMAScript).
// Good enough for the simple patterns of the harness; the real RE2 runs in the BE unit tests.
#pragma once
#include <regex>
#include <string>
#include <string_view>
#include <vector>
namespace re2 {
using StringPiece = std::string_view;
class RE2 {
public:
    enum Anchor { UNANCHORED };
    struct Options { void set_log_errors(bool) {} void set_longest_match(bool) {} void set_dot_nl(bool) {} };
    explicit RE2(const std::string& p) : _re(p) {}
    unsigned NumberOfCapturingGroups() const { return _re.mark_count(); }
    bool Match(StringPiece text, size_t startpos, size_t endpos, Anchor, StringPiece* submatch, int n) const {
        std::cmatch m;
        if (!std::regex_search(text.data() + startpos, text.data() + endpos, m, _re)) return false;
        for (int i = 0; i < n; ++i) {
            if (i < (int)m.size() && m[i].matched) submatch[i] = StringPiece(m[i].first, m[i].length());
            else submatch[i] = StringPiece();
        }
        return true;
    }
private:
    std::regex _re;
};
} // namespace re2
