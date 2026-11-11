import re,sys
cases=[l.strip() for l in open('an.sql') if l.strip()]
def sp(f):
    d={}
    for l in open(f):
        m=re.match(r'^(OK|ERR) +\| (.*?) \| (.*)$',l.rstrip('\n'))
        if m:
            v=m.group(3)
            if m.group(1)=='ERR':
                e=re.search(r'\[([A-Z_\.]+)\]',v); v='ERR '+(e.group(1) if e else v[:60])
            else:
                t,r=v.split(' | ',1); v=f"{r[:40]} :{t}"
            d[m.group(2)]=v
    return d
def sr(f):
    out=[];cur=None
    for l in open(f):
        l=l.rstrip('\n')
        if l=='#': cur=[];out.append(cur);continue
        if cur is None: continue
        if l.startswith('ERROR'):
            l='ERR '+re.sub(r'.*Detail message: ','',l)[:60]
        cur.append(l)
    return [' / '.join(x)[:60] for x in out]
a=sp('out-an352t.txt');b=sp('out-an42f.txt');c=sp('out-an42t.txt');s0=sr('out-an-sr-false.txt');s1=sr('out-an-sr-true.txt')
for i,q in enumerate(cases):
    print(f"{i+1:02d} {q}\n   352t={a.get(q)}\n   42f ={b.get(q)}\n   42t ={c.get(q)}\n   SRf ={s0[i] if i<len(s0) else '?'}\n   SRt ={s1[i] if i<len(s1) else '?'}")
