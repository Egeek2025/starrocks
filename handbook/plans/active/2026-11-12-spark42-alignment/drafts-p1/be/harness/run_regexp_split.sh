#!/bin/bash
# red/green for the RegexpSplit empty-regex fix: compiles the OLD (git HEAD) and the FIXED regexp_split.cpp
# of the worktree against the std::regex stand-in and runs the same cases.
D=$(dirname $(readlink -f $0)); SRC=${1:-/tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/p1-be}
mkdir -p $D/tmp-old/exprs && git -C $SRC show HEAD:be/src/exprs/regexp_split.cpp > $D/tmp-old/exprs/regexp_split.cpp
git -C $SRC show HEAD:be/src/exprs/regexp_split.h > $D/tmp-old/exprs/regexp_split.h
echo "== RED: regexp_split.cpp @ HEAD"; g++ -std=c++20 -include cstdint -include string -include vector -I$D/tmp-old -I$D/inc -o $D/rs-old $D/rs.cpp $D/tmp-old/exprs/regexp_split.cpp && $D/rs-old
echo "== GREEN: regexp_split.cpp with the fix"; g++ -std=c++20 -include cstdint -include string -include vector -I$SRC/be/src -I$D/inc -o $D/rs-new $D/rs.cpp $SRC/be/src/exprs/regexp_split.cpp && $D/rs-new; echo "exit=$?"
rm -rf $D/tmp-old
