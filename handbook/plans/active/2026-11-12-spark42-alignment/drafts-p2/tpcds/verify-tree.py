#!/usr/bin/env python3
"""verify-tree.py <root> <manifest>: every file in the manifest ("mode blobsha<TAB>path", from git ls-tree) must
exist under root with the same git blob hash; reports files under root that are not in the manifest
(ignoring target/ and build output dirs). Exit 1 on any mismatch/missing."""
import hashlib, os, sys
root, man = sys.argv[1], sys.argv[2]
want = {}
for l in open(man):
    a, p = l.rstrip("\n").split("\t"); want[p] = a.split()
bad = miss = 0
for p, (mode, sha) in want.items():
    f = os.path.join(root, p)
    if not os.path.lexists(f):
        miss += 1; print("MISSING", p); continue
    data = os.readlink(f).encode() if os.path.islink(f) else open(f, "rb").read()
    h = hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()
    if h != sha:
        bad += 1; print("DIFF", p)
extra = []
top = {p.split("/")[0] for p in want}
for t in top:
    base = os.path.join(root, t)
    if os.path.isfile(base): continue
    for d, ds, fs in os.walk(base):
        ds[:] = [x for x in ds if x not in ("target", "build", ".git")]
        for f in fs:
            r = os.path.relpath(os.path.join(d, f), root)
            if r not in want: extra.append(r)
print(f"checked {len(want)} files: {bad} differ, {miss} missing, {len(extra)} extra (outside target/build)")
for e in extra[:20]: print("EXTRA", e)
sys.exit(1 if bad or miss else 0)
