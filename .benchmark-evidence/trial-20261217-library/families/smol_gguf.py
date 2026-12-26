# Build a vocabulary-only GGUF for SmolLM2 the way llama.cpp's converter would, reusing the model settings of a llama vocab file.
import json,struct,sys
base,hf,out=sys.argv[1:4]
b=open(base,'rb').read();at=0
def u32():
    global at;v=struct.unpack_from('<I',b,at)[0];at+=4;return v
def u64():
    global at;v=struct.unpack_from('<Q',b,at)[0];at+=8;return v
def skip(t):
    global at
    size={0:1,1:1,2:2,3:2,4:4,5:4,6:4,7:1,10:8,11:8,12:8}
    if t==8: n=u64();at+=n
    elif t==9:
        et=u32();n=u64()
        for _ in range(n): skip(et)
    else: at+=size[t]
assert b[:4]==b'GGUF';at=4;ver=u32();nt=u64();nk=u64()
keep=[]
for _ in range(nk):
    s=at;n=u64();key=b[at:at+n].decode();at+=n;t=u32();skip(t)
    if not key.startswith('tokenizer.') and key!='llama.vocab_size': keep.append(b[s:at])
assert nt==0
def S(x):x=x.encode();return struct.pack('<Q',len(x))+x
def kv_str(k,v):return S(k)+struct.pack('<I',8)+S(v)
def kv_u32(k,v):return S(k)+struct.pack('<I',4)+struct.pack('<I',v)
def kv_arr_str(k,a):return S(k)+struct.pack('<IIQ',9,8,len(a))+b''.join(S(x) for x in a)
def kv_arr_i32(k,a):return S(k)+struct.pack('<IIQ',9,5,len(a))+struct.pack('<%di'%len(a),*a)
j=json.load(open(hf+'/tokenizer.json'));cfg=json.load(open(hf+'/config.json'))
vocab=j['model']['vocab'];n=cfg['vocab_size'];rev={i:t for t,i in vocab.items()}
added={a['id']:a for a in j['added_tokens']}
for i,a in added.items(): rev[i]=a['content']
toks=[];types=[]
for i in range(n):
    if i not in rev: toks.append('[PAD%d]'%i);types.append(5);continue
    toks.append(rev[i]);types.append(3 if i in added and added[i]['special'] else 4 if i in added else 1)
merges=[m if isinstance(m,str) else ' '.join(m) for m in j['model']['merges']]
ids={t:i for i,t in enumerate(toks)};tc=json.load(open(hf+'/tokenizer_config.json'))
new=[kv_str('tokenizer.ggml.model','gpt2'),kv_str('tokenizer.ggml.pre','smollm'),kv_arr_str('tokenizer.ggml.tokens',toks),
     kv_arr_i32('tokenizer.ggml.token_type',types),kv_arr_str('tokenizer.ggml.merges',merges)]
for k in ('bos','eos','unk'):
    t=tc.get(k+'_token')
    if isinstance(t,str) and t in ids: new.append(kv_u32('tokenizer.ggml.%s_token_id'%k,ids[t]))
body=b'GGUF'+struct.pack('<IQQ',ver,0,len(keep)+len(new))+b''.join(keep)+b''.join(new)
body+=b'\0'*((-len(body))%32)
open(out,'wb').write(body);print(out,len(toks),'tokens',len(merges),'merges',dict((t,types.count(t)) for t in set(types)))
