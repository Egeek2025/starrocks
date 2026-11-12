#!/usr/bin/env python3
"""One-off migration: add the ``version`` column (after ``probe``) to allowlist.csv.

Every existing row was recorded against Spark 3.5.2, so it is filled with
``3.5``.  Idempotent: a file that already has the column is left untouched.

Usage:
  python3 migrate_allowlist_version.py [path/to/allowlist.csv]
"""
import csv
import sys
from pathlib import Path

DEFAULT_PATH = Path(__file__).resolve().parent / "allowlist.csv"
FILL = "3.5"


def migrate(path):
    """Rewrite *path* in place; return True when it changed."""
    path = Path(path)
    with path.open(encoding="utf-8", newline="") as handle:
        rows = list(csv.reader(handle))
    if not rows or "version" in rows[0]:
        return False
    if rows[0][0] != "probe":
        raise SystemExit(f"{path}: unexpected header {rows[0]!r}")
    migrated = [[rows[0][0], "version", *rows[0][1:]]]
    migrated += [[row[0], FILL, *row[1:]] for row in rows[1:] if row]
    with path.open("w", encoding="utf-8", newline="") as handle:
        csv.writer(handle, lineterminator="\n").writerows(migrated)
    return True


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_PATH
    print(f"{target}: " + ("migrated" if migrate(target) else "already has a version column"))
