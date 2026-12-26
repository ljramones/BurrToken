"""Cut local documents into request-sized texts that no worker has seen. Local storage only, never committed.

Usage: unseen.py ROOT PROMPTS OUT
"""
import hashlib,json,os,random,struct,sys
from pathlib import Path
root,prompts,out=map(Path,sys.argv[1:4])
SEED=20261218
# Bytes per request match the repeated prompts. Scored texts are each used once per process.
SIZES={4096:(14233,256,768),32768:(115519,32,96)}
SKIP={'target','node_modules','build','split-work','venv','Burr','airllm','mlx','third_party','vendor'}
KINDS=('.md','.java')

seen=set()
def lines(text):return {l.strip() for l in text.split('\n') if len(l.strip())>=20}
for f in sorted(prompts.rglob('*')):
    if f.is_file() and f.suffix in ('.txt','.java','.md'):seen|=lines(f.read_bytes().decode(errors='ignore'))
blocked=len(seen)
files=[]
for folder,names,found in os.walk(root):
    names[:]=sorted(d for d in names if d not in SKIP and not d.startswith('.') and not (Path(folder)/d/'.git').is_file())
    files+=[Path(folder)/f for f in sorted(found) if f.endswith(KINDS)]
random.Random(SEED).shuffle(files)
kept={k:[] for k in KINDS};used=dropped=0
for f in files:
    try:text=f.read_bytes().decode()
    except UnicodeDecodeError:dropped+=1;continue
    own=lines(text)
    # Skip a file when more than a tenth of its substantial lines already appeared in a prompt or an earlier file.
    if len(text)<400 or not own or len(own&seen)>len(own)/10:dropped+=1;continue
    seen|=own;used+=1;kept[f.suffix].append(text)
def cut(stream,size):
    data='\n\n'.join(stream).encode();pos=0
    while pos+size<=len(data):
        end=pos+size
        while data[end:end+1] and data[end]&0xC0==0x80:end-=1
        yield data[pos:end];pos=end
summary=dict(seed=SEED,files=used,dropped=dropped,prompt_lines_blocked=blocked,sets={})
for depth,(size,warm,scored) in SIZES.items():
    docs=[list(cut(kept[k],size)) for k in KINDS]
    need=(warm+scored+1)//2
    print(depth,'available',{k:len(d) for k,d in zip(KINDS,docs)},'needed of each',need)
    pick=[d[:need] for d in docs]
    assert all(len(p)==need for p in pick),'not enough text'
    # Warm and scored sets come from different files, in equal shares of prose and code.
    w=[x for p in pick for x in p[:warm//2]];s=[x for p in pick for x in p[warm//2:]]
    for name,group in (('warm',w),('scored',s)):
        random.Random(SEED+depth).shuffle(group)
        assert len(set(group))==len(group)
        p=out/f'{depth}-{name}.docs';p.write_bytes(b''.join(struct.pack('>I',len(x))+x for x in group))
        summary['sets'][p.name]=dict(documents=len(group),bytes=sum(map(len,group)),sha256=hashlib.sha256(p.read_bytes()).hexdigest())
(out/'summary.json').write_text(json.dumps(summary,indent=1)+'\n')
print(json.dumps(summary,indent=1))
