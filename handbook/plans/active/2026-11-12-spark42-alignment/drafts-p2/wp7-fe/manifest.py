#!/usr/bin/env python3
"""manifest.py <root> <list>  ->  stdout: one line per listed path, '<sha256>  <path>' for a file,
'LINK:<target>  <path>' for a symlink, 'MISSING  <path>' when it is not there. Used on dev03 and hpdev."""
import hashlib, os, sys
root, lst = sys.argv[1], sys.argv[2]
for p in open(lst).read().split("\n"):
    if not p:
        continue
    f = os.path.join(root, p)
    if os.path.islink(f):
        print(f"LINK:{os.readlink(f)}  {p}")
    elif os.path.isfile(f):
        h = hashlib.sha256()
        with open(f, "rb") as fh:
            for b in iter(lambda: fh.read(1 << 20), b""):
                h.update(b)
        print(f"{h.hexdigest()}  {p}")
    else:
        print(f"MISSING  {p}")
