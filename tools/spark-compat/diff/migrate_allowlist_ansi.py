#!/usr/bin/env python3
"""One-off migration: add the ``ansi`` column (after ``version``) to allowlist.csv.

Every existing row was recorded with ansi=false, so it is filled with ``false``.
Idempotent: a file that already has the column is left untouched.

Usage:
  python3 migrate_allowlist_ansi.py [path/to/allowlist.csv]
"""
import csv
import sys
from pathlib import Path

DEFAULT_PATH = Path(__file__).resolve().parent / "allowlist.csv"
FILL = "false"


def migrate(path):
    """Rewrite *path* in place; return True when it changed."""
    path = Path(path)
    with path.open(encoding="utf-8", newline="") as handle:
        rows = list(csv.reader(handle))
    if not rows or "ansi" in rows[0]:
        return False
    if rows[0][0] != "probe" or "version" not in rows[0]:
        raise SystemExit(f"{path}: unexpected header {rows[0]!r}; "
                         "run migrate_allowlist_version.py first")
    index = rows[0].index("version") + 1
    migrated = [rows[0][:index] + ["ansi"] + rows[0][index:]]
    migrated += [row[:index] + [FILL] + row[index:] for row in rows[1:] if row]
    with path.open("w", encoding="utf-8", newline="") as handle:
        csv.writer(handle, lineterminator="\n").writerows(migrated)
    return True


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_PATH
    print(f"{target}: " + ("migrated" if migrate(target) else "already has an ansi column"))
