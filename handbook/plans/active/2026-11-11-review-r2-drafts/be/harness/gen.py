import random, struct, sys
random.seed(20261111)
d=[]; f=[]
def db(x): return struct.unpack('<q', struct.pack('<d', x))[0] & 0xFFFFFFFFFFFFFFFF
def fb(x): return struct.unpack('<I', struct.pack('<f', x))[0]
for x in [0.0,-0.0,float('nan'),float('inf'),-float('inf'),1.0,1.5,0.1,0.2,0.3,1e7,9999999.0,9999999.999999998,1e-3,0.001,9.99e-4,0.0009999999999999998,1e23,2e-3,4.35e-5,123456789.0,2707772172257312768.0,
          2.0**53,2.0**53+2,2.0**53-1,2.0**54,2.0**63,2.0**64,1.7976931348623157e308,5e-324,2.2250738585072014e-308,2.225073858507201e-308,1e-323,4.9e-322,
          100.0,1234567.0,12345678.0,0.5,0.25,0.125,3.141592653589793,2.718281828459045,1e21,1e22,1e16,1e17,-1.0,-123.456,9007199254740993.0,1.0E-5,5e-5,1e300,1e-300,8.41e21,5.0e-324*3, 4.8726570057E288, 2.82879384806159E17, 1.387364135037754E18, 1.45800632428665E17]:
    d.append(db(x))
for e in range(-330,310):
    for m in (1.0, 2.0, 5.0, 9.999999999999998):
        try: d.append(db(m*10.0**e))
        except OverflowError: pass
for k in range(-1074, 1024, 7): d.append(db(2.0**k) if k>-1075 else 0)
for _ in range(300000): d.append(random.getrandbits(64))
for _ in range(100000):
    x=random.uniform(-1e10,1e10); d.append(db(x))
for _ in range(50000): d.append(db(random.random()))
for _ in range(50000): d.append(db(float(random.randint(-2**60,2**60))))
for i in range(-2000,2000): d.append(db(2.0**53 + i)); d.append(db(float(2**53+i*2)))
for i in range(1,5000): d.append(i)  # subnormals
for i in range(5000): d.append(random.getrandbits(52))  # random subnormals
for x in [0.0,-0.0,float('nan'),float('inf'),-float('inf'),1.0,0.1,1.0e10,1e7,9999999.0,1e-3,9.99e-4,3.4028235e38,1.4e-45,1.17549435e-38,16777216.0,16777217.0,0.3,2.5,100.0,1.0e-10,123456.789,8388608.5]:
    f.append(fb(x))
for _ in range(300000): f.append(random.getrandbits(32))
for _ in range(100000): f.append(fb(random.uniform(-1e8,1e8)))
for i in range(1,3000): f.append(i)
for e in range(-46,39):
  for m in (1.0,3.0,9.999999):
    try: f.append(fb(m*10.0**e))
    except OverflowError: pass
with open('d.txt','w') as o:
    for b in d: o.write('%x\n'%(b & 0xFFFFFFFFFFFFFFFF))
with open('f.txt','w') as o:
    for b in f: o.write('%x\n'%(b & 0xFFFFFFFF))
print(len(d), len(f))
