#!/usr/bin/env python3
"""ddl.py <create.sql>  ->  stdout: the same 24 tables with SF100 bucket counts (create.sql has 5 or so buckets,
sized for tiny data). Only the 'buckets N' number changes; columns, keys and replication_num = 1 stay."""
import re, sys
BUCKETS = {"store_sales": 96, "catalog_sales": 64, "web_sales": 32, "inventory": 32, "store_returns": 16,
           "catalog_returns": 16, "web_returns": 8, "customer": 8, "customer_address": 4,
           "customer_demographics": 4, "item": 4}
sql = open(sys.argv[1]).read()
out = []
for stmt in sql.split(";"):
    m = re.search(r"create table\s+(\w+)", stmt, re.I)
    if not m:
        continue
    t = m.group(1).lower()
    if t in BUCKETS:
        stmt = re.sub(r"buckets\s+\d+", f"buckets {BUCKETS[t]}", stmt, flags=re.I)
    out.append(stmt.strip() + ";")
print("\n\n".join(out))
print(f"-- {len(out)} tables", file=sys.stderr)
