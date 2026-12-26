import os,json,hashlib,subprocess,sys,struct,shutil,random
from pathlib import Path
D=Path(__file__).resolve().parent
os.umask(0o077)
O=Path.home()/'.cache/expresso-oracle/llama.cpp-1579b0254527'
M=Path(json.loads((D/'prompts/workloads.json').read_text())['commands'][0][-2])
T=Path('../split-work/tools')
def sha(b):return hashlib.sha256(b).hexdigest()
def save(p,obj):p.write_text(json.dumps(obj,indent=2,sort_keys=True)+'\n')
def ids(depth):
    rows=(D/'prompts'/('tokens-4k.csv' if depth==4096 else 'tokens-32k.csv')).read_text().splitlines()[1:depth+1]
    assert len(rows)==depth
    assert all(int(l.split(',')[0])==i for i,l in enumerate(rows))
    return list(map(lambda x:int(x.split(',')[1]),rows))
def digest(*s):
    return sha(b''.join(struct.pack('>Q',len(x))+x for x in (v.encode() for v in s)))
if __name__=='__main__':
    assert not any(json.loads((D/'setup.json').read_text()).values())
    for f in ['HOST-GUIDE-FOR-BURR-BENCHMARKS.md','MEASUREMENT-PROTOCOL.md','cpu-idle-thresholds.json','require_cpu_idle.py','require_wake_assertion.sh','require_timemachine_idle.py']:
        shutil.copyfile(T/f,D/f)
    v=json.loads(Path('qualification/scalar/identity-vector.json').read_text())
    profile=v['definition_id']
    bos,eos=struct.unpack('>ii',(D/'e2/definition.bin').read_bytes()[:8])
    print('model roles',bos,eos,flush=True)
    assert bos==128000 and eos in (128001,128009)
    data=[json.loads(l) for l in Path('bench/evaluation/cases.jsonl').read_text().splitlines()]
    assert len(data)==119 and len(set(x['session'] for x in data))==23
    for i,f in enumerate(['docs/concept/Burr-Concept.md','docs/design/Burr-Design.md','docs/roadmap/Burr-Roadmap.md']):
        data.append(dict(id='heldout.'+str(i),policy='raw',text=Path(f).read_bytes().decode(),source=f))
    for s in ['short','extra']:
        data.append(dict(id=s,policy='bos',text=(D/'prompts'/(s+'-prefix.txt')).read_bytes().decode()))
    save(D/'cases.json',data)
    span={r['id']:[[0,len(r['text'].encode())]] if r['policy']=='control' else [] for r in data}
    save(D/'spans.json',span)
    S=sha((D/'spans.json').read_bytes())
    save(D/'policies.json',dict(bos=bos,eos=eos,control=128009,units='UTF-8 bytes',policies={x['id']:x['policy'] for x in data}))
    (D/'inputs.tsv').write_text(''.join(r['id']+'\t'+r['text'].encode().hex()+'\n' for r in data))
    with (D/'oracle.log').open('x') as log:
        subprocess.run([O/'tools/tokenizer-oracle',M,D/'inputs.tsv',D],stdout=log,stderr=subprocess.STDOUT,check=True,timeout=120)
    oracle={}
    for row in (D/'oracle.tsv').read_text().splitlines()[1:]:
        cid,b,p,x,out,hid,vis=row.split('\t')
        oracle[cid,b,p]=x,[int(i) for i in out.split(',') if i],hid,vis
    assert len(oracle)==4*len(data)
    plan='case\tinput_sha256\n'; ref='case\tinput_sha256\tids\n'; replay=''; expect={}
    for r in data:
        cid,t,policy=r['id'],r['text'],r['policy']
        x,y,hid,vis=oracle[cid,str(int('bos' in policy)),str(int(policy=='control'))]
        assert bytes.fromhex(x)==t.encode()
        if policy=='control':assert y==[128009] and t=='<|eot_id|>'
        if 'eos' in policy:
            y=y+[eos]
            vis+=oracle['same-visible.02','0','1'][3] if eos==128009 else '<|end_of_text|>'.encode().hex()
        expect[cid]=y
        h=digest(cid,profile,policy,S,bytes.fromhex(x).decode())
        plan+=cid+'\t'+h+'\n'
        ref+=cid+'\t'+h+'\t'+(' '.join(map(str,y)) or '-')+'\n'
        replay+='\t'.join([cid,policy,x,hid,vis])+'\n'
    assert expect['short']==ids(4096) and expect['extra']+expect['short'][1:]==ids(32768)
    for n,s in [('plan.tsv',plan),('native.tsv',ref),('replay.tsv',replay)]: (D/n).write_text(s)
    save(D/'ledger-check.json',dict(ordered_ids=[4096,32768],native=True,holdout=[x['source'] for x in data if 'source' in x],cases=len(data),spans=S,profile=profile,eos=eos))
    print('Native reconstruction verified at both depths. Cases:',len(data))
