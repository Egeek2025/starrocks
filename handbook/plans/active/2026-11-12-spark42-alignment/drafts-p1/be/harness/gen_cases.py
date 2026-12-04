# Generates the case files shared by the Spark oracle (spark.sh) and the C++ driver (h1.cpp). Deterministic.
import random
random.seed(20261112)

# ---- ts.tsv: epoch seconds of a session wall clock (the argument of timestamp_seconds_to_integral) ----
LO, HI = -62135596800, 253402300799          # DATETIME 0001-01-01 .. 9999-12-31 (UTC seconds, close enough for narrowing)
edges = [0, 1, -1, 127, 128, -128, -129, 32767, 32768, -32768, -32769, 255, 256, 65535, 65536,
         2**31 - 1, 2**31, -2**31, -2**31 - 1, 2**32 - 1, 2**32, 2**32 + 127, 2**32 + 128, -2**32 - 129,
         10413763200, -2209017943, 2**40 + 5, -2**40 - 5, LO, HI]
secs = list(edges)
for _ in range(4000):
    secs.append(random.randint(LO, HI))
for _ in range(2000):
    secs.append(random.randint(-2**33, 2**33))
for _ in range(1000):
    secs.append(random.randint(-40000, 40000))
with open('ts.tsv', 'w') as o:
    for s in secs:
        o.write('%d\n' % s)

# ---- shift.tsv: width(i|l) value distance ----
shift = []
ivals = [0, 1, -1, 2, -2, 5, -8, 64, 127, -128, 2**31 - 1, -2**31, 2**30, -2**30, 123456789, -123456789]
lvals = [0, 1, -1, 5, -8, 2**63 - 1, -2**63, 2**62, -2**62, 2**31, -2**31, 2**32 + 1, 123456789012345, -123456789012345]
dists = [0, 1, 2, 5, 31, 32, 33, 63, 64, 65, 127, 128, 129, -1, -2, -31, -32, -33, -63, -64, -65, 2**31 - 1, -2**31]
for v in ivals:
    for d in dists:
        shift.append(('i', v, d))
for v in lvals:
    for d in dists:
        shift.append(('l', v, d))
for _ in range(3000):
    shift.append(('i', random.randint(-2**31, 2**31 - 1), random.randint(-2**31, 2**31 - 1)))
    shift.append(('l', random.randint(-2**63, 2**63 - 1), random.randint(-2**31, 2**31 - 1)))
    shift.append(('i', random.randint(-2**31, 2**31 - 1), random.randint(-70, 70)))
    shift.append(('l', random.randint(-2**63, 2**63 - 1), random.randint(-70, 70)))
with open('shift.tsv', 'w') as o:
    for k, v, d in shift:
        o.write('%s\t%d\t%d\n' % (k, v, d))

# ---- split.tsv: hex(UTF-8 of the string) limit ----
words = ['', 'a', 'ab', 'abcd', 'abcde', '你好', '你好世界', 'a你b', '😀😀x', 'é', 'éx', 'hello world', ' ', '  ', '\n', 'a,b,c']
splits = []
for w in words:
    for lim in [-5, -1, 0, 1, 2, 3, 4, 5, 6, 10, 2**31 - 1]:
        splits.append((w, lim))
alphabet = ['a', 'b', 'é', '你', '😀', 'z', ' ']
for _ in range(1500):
    w = ''.join(random.choice(alphabet) for _ in range(random.randint(0, 9)))
    splits.append((w, random.choice([-3, -1, 0, 1, 2, 3, 4, 5, 7, 12])))
with open('split.tsv', 'w') as o:
    for w, lim in splits:
        o.write('x%s\t%d\n' % (w.encode('utf-8').hex(), lim))

# ---- cset.tsv: id then the tokens of one group (see the vocabulary in h1.cpp) ----
vocab = ['NaN', 'Infinity', '-Infinity', '0.0', '-0.0', '1.5', '-1.5', '2.0']
groups = [
    ['NaN', 'NaN', '0.0', '-0.0'],            # the evidence case
    ['-0.0', '0.0'], ['0.0', '-0.0'], ['-0.0'], ['0.0'], ['-0.0', '-0.0'],
    ['NaN'], ['NaN', 'NaN'], ['NaN', 'NaN', 'NaN'], ['NaN', '1.5', 'NaN', '1.5'],
    ['Infinity', 'Infinity', '-Infinity', '-Infinity'], ['1.5', '2.0', '1.5', '-1.5', '2.0'],
    ['-0.0', 'NaN', '0.0', 'NaN', '-0.0', '1.5'],
]
for _ in range(300):
    groups.append([random.choice(vocab) for _ in range(random.randint(1, 8))])
with open('cset.tsv', 'w') as o:
    for i, g in enumerate(groups):
        o.write('%d\t%s\n' % (i, ' '.join(g)))
print(len(secs), len(shift), len(splits), len(groups))

# ---- split_re.tsv: x<hex str> x<hex regex> limit (non empty regular expressions) ----
strs = ['a,b,c', ',a,,b,', '', ',', 'abab', 'a;b,c', 'a  b', 'axbxc', 'a.b.c', 'xx', 'hello', '你,好,世界']
regexes = [',', '[,;]', ' +', 'ab', 'a|b', 'x', '\\.', '.', '(,)', ',+', ';']
rows = []
for sv in strs:
    for rg in regexes:
        if rg == '.' and any(ord(c) > 127 for c in sv):
            continue    # the std::regex stand-in of re2 works on bytes, the real RE2 on code points
        for lim in [-1, 0, 1, 2, 3, 5]:
            rows.append((sv, rg, lim))
with open('split_re.tsv', 'w') as o:
    for sv, rg, lim in rows:
        o.write('x%s\tx%s\t%d\n' % (sv.encode('utf-8').hex(), rg.encode('utf-8').hex(), lim))
print(len(rows))
