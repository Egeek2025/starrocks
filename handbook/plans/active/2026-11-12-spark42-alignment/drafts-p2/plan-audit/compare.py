#!/usr/bin/env python3
"""Compare the three-session EXPLAIN COSTS dumps (native / legacy / ansi) of one run directory.

Usage: compare.py <run dir with native/ legacy/ ansi/> [--detail q24a]
Prints one line per query and session pair with the categories that differ, then a count per category.
Categories: ERR (one side failed), JOIN (join order: sequence of equal join conjuncts), DIST (join op /
distribution), SCANPRED (scan predicates, function names normalised spark_x -> x), PART (partitionsRatio /
tabletsRatio), AGG (aggregate phases), RF (runtime filters built / probed), DICT (low cardinality decode),
CARD (cardinality of the joins and scans differs by more than 10%), FN (only spark_ function names differ in
the scan predicates).
"""
import os
import re
import sys
from collections import Counter, defaultdict

HEADER = re.compile(r'^\s*(?:\|[\s|-]*)?(\d+):([A-Z][A-Za-z\- ]*(?:\([^)]*\))?)\s*$')


def norm(s, strip_spark=True):
    s = re.sub(r'\[\d+: ([^,\]]+)(?:, [^\]]*)?\]', r'\1', s)   # [12: col, TYPE, true] -> col
    s = re.sub(r'\b\d+: ', '', s)
    s = re.sub(r'\(\d+: ', '(', s)
    s = re.sub(r'; args: [^\]]*', '', s)                          # verbose function signature
    s = re.sub(r'(VARCHAR|CHAR|DECIMAL\d*)\(\d+(,\s*\d+)?\)', r'\1', s)
    if strip_spark:
        s = re.sub(r'\bspark_(string_to_|cast_|decimal_to_|timestamp_to_)\w+', 'CAST', s)
        s = re.sub(r'\bspark_(decimal_)?', '', s)
        s = re.sub(r'\bdecimal_check\[\(([^,]+(?:\([^)]*\))?)[^\]]*\]', r'\1', s)
        s = re.sub(r'\bsubstr\b', 'substring', s)
    return s.strip()


def eqconj(s):
    parts = [x.strip() for x in s.split(' = ', 1)]
    return ' = '.join(sorted(parts))


def parse(path):
    text = open(path, errors='replace').read()
    if 'PLAN FRAGMENT' not in text:
        return {'err': text.strip().splitlines()[-1][:200] if text.strip() else 'empty'}
    nodes = []
    cur = None
    for line in text.splitlines():
        m = HEADER.match(line)
        if m:
            cur = {'id': int(m.group(1)), 'kind': m.group(2).strip(), 'attrs': []}
            nodes.append(cur)
            continue
        if line.startswith('PLAN FRAGMENT'):
            cur = None
            continue
        if cur is not None:
            a = re.sub(r'^[\s|]*', '', line)
            if a.startswith('* ') or not a:
                continue
            cur['attrs'].append(a)
    p = {'joins': [], 'joinpred': [], 'dist': [], 'scans': [], 'aggs': [], 'rf_build': 0, 'rf_probe': 0, 'dict': 0,
         'card': [], 'scanpred_raw': []}
    for n in nodes:
        attrs = n['attrs']
        card = next((a.split(':', 1)[1].strip() for a in attrs if a.startswith('cardinality:')), None)
        if 'JOIN' in n['kind']:
            conj = sorted(eqconj(norm(a.split(':', 1)[1])) for a in attrs if a.startswith('equal join conjunct:'))
            other = sorted(norm(a.split(':', 1)[1]) for a in attrs if a.startswith('other join predicates:'))
            op = next((a.split(':', 1)[1].strip() for a in attrs if a.startswith('join op:')), n['kind'])
            p['joins'].append(tuple(conj))
            p['joinpred'].append(tuple(other))
            p['dist'].append(op)
            if card:
                p['card'].append(('J', tuple(conj), float(card)))
        if n['kind'].startswith('OlapScanNode') or 'SCAN' in n['kind'].upper():
            table = next((a.split(':', 1)[1].split(',')[0].strip() for a in attrs if a.startswith('table:')), '?')
            preds = next((a.split(':', 1)[1].strip() for a in attrs if a.startswith('Predicates:')), '')
            ratio = next((a for a in attrs if a.startswith('partitionsRatio')), '')
            p['scans'].append((table, norm(preds), ratio))
            p['scanpred_raw'].append((table, norm(preds, strip_spark=False)))
            if card:
                p['card'].append(('S', table, float(card)))
        if n['kind'].startswith('AGGREGATE'):
            p['aggs'].append(n['kind'])
        if n['kind'].lower().startswith('decode') or any('dict' in a.lower() for a in attrs):
            p['dict'] += 1
        p['rf_build'] += sum(1 for a in attrs if a.startswith('- filter_id') and 'build_expr' in a)
        p['rf_probe'] += sum(1 for a in attrs if a.startswith('- filter_id') and 'probe_expr' in a)
    p['scans'].sort()
    p['scanpred_raw'].sort()
    return p


def card_differs(a, b):
    if len(a) != len(b):
        return True
    for x, y in zip(a, b):
        if x[:2] != y[:2]:
            return True
        hi, lo = max(x[2], y[2]), min(x[2], y[2])
        if hi > 0 and (hi - lo) / hi > 0.10:
            return True
    return False


def diff(a, b):
    if 'err' in a or 'err' in b:
        return ['ERR'] if ('err' in a) != ('err' in b) else ['ERR-BOTH']
    cats = []
    if a['joins'] != b['joins']:
        cats.append('JOIN')
    elif a['dist'] != b['dist']:
        cats.append('DIST')
    if a['joinpred'] != b['joinpred']:
        cats.append('JOINPRED')
    if [(t, pr) for t, pr, _ in a['scans']] != [(t, pr) for t, pr, _ in b['scans']]:
        cats.append('SCANPRED')
    elif a['scanpred_raw'] != b['scanpred_raw']:
        cats.append('FN')
    if [r for _, _, r in a['scans']] != [r for _, _, r in b['scans']]:
        cats.append('PART')
    if a['aggs'] != b['aggs']:
        cats.append('AGG')
    if (a['rf_build'], a['rf_probe']) != (b['rf_build'], b['rf_probe']):
        cats.append('RF')
    if a['dict'] != b['dict']:
        cats.append('DICT')
    if 'JOIN' not in cats and card_differs(a['card'], b['card']):
        cats.append('CARD')
    return cats


def main():
    run = sys.argv[1]
    detail = sys.argv[sys.argv.index('--detail') + 1] if '--detail' in sys.argv else None
    qs = sorted(f[:-4] for f in os.listdir(os.path.join(run, 'native')) if f.endswith('.txt'))
    total = defaultdict(Counter)
    per = defaultdict(lambda: defaultdict(list))
    for q in qs:
        base = parse(os.path.join(run, 'native', q + '.txt'))
        for m in ('legacy', 'ansi'):
            other = parse(os.path.join(run, m, q + '.txt'))
            cats = diff(base, other)
            for c in cats:
                total[m][c] += 1
                per[m][c].append(q)
            if detail == q:
                for k in ('joins', 'joinpred', 'dist', 'scans', 'aggs', 'rf_build', 'rf_probe', 'dict', 'card', 'err'):
                    if base.get(k) != other.get(k):
                        print(f'--- {q} {k}\n native: {base.get(k)}\n {m}: {other.get(k)}')
            print(f'{q:6s} native-vs-{m:6s} {",".join(cats) or "same"}')
    for m in ('legacy', 'ansi'):
        print(f'\n== native vs {m}: {len(qs)} queries')
        for c, n in total[m].most_common():
            print(f'  {c:9s} {n:3d}  {" ".join(per[m][c])}')


if __name__ == '__main__':
    main()
