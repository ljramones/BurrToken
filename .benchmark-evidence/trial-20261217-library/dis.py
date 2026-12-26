"""Turn the JVM's hexadecimal print of one compiled method into assembly. Usage: dis.py PRINT OUT"""
import re,struct,subprocess,sys,collections
t=open(sys.argv[1]).read()
b=[b for b in re.split(r'(?=\n=+ C2-compiled nmethod)',t) if 'C2-compiled' in b[:60] and '%' not in b[:700].split('[MachCode]')[0][60:]]
print(len(b),'C2 methods');b=b[-1];words=[]
for l in b[b.index('[MachCode]'):b.index('[/MachCode]')].splitlines():
    m=re.match(r'\s*0x[0-9a-f]+:\s*([0-9a-f |]+)$',l)
    if m:
        h=re.sub(r'[^0-9a-f]','',m[1]);words+=[h[i:i+8] for i in range(0,len(h)//8*8,8)]
raw=b''.join(bytes.fromhex(w) for w in words);o=sys.argv[2]
open(o+'.s','w').write('.text\n.globl _f\n_f:\n'+''.join('.long 0x%08x\n'%struct.unpack('<I',raw[i:i+4])[0] for i in range(0,len(raw),4)))
subprocess.run(['clang','-c','-arch','arm64',o+'.s','-o',o+'.o'],check=True)
d=subprocess.run(['otool','-tv',o+'.o'],capture_output=True,text=True).stdout
open(o,'w').write(d);print(len(d.splitlines()),'instructions')
print(collections.Counter(l.split('\t')[1] for l in d.splitlines() if l.count('\t')>=2).most_common(24))
