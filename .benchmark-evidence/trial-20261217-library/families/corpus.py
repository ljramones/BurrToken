import random,struct,sys
docs=sys.argv[1];conf=sys.argv[2];out=sys.argv[3]
lines=[]
d=open(docs,'rb').read();at=0;n=0
while at<len(d) and n<300:
    k=struct.unpack_from('>I',d,at)[0];x=d[at+4:at+4+k];at+=4+k
    try: x.decode('utf-8');lines.append(x.hex());n+=1
    except UnicodeDecodeError: pass
for l in open(conf):
    h=l.rstrip('\n').split('\t')[1]
    try: bytes.fromhex(h).decode('utf-8');lines.append(h)
    except Exception: pass
R=random.Random(20261217)
words=['the','The','THE','cup','coffee',"don't","I'm","we'll","SHE'S","it'S","they'VE",'naïve','café','Ünïcödé','straße','ΑΒΓ','αβγδ','Москва','привет','שלום','مرحبا','नमस्ते','हिन्दी','สวัสดี','東京','中文字符','漢字','こんにちは','カタカナ','한국어','안녕하세요','ﬁne','ǅemal','ᾈ','x²','½','Ⅻ','١٢٣','٣','𝔘𝔫𝔦','𝟘𝟙','😀','👩‍💻','🇨🇦','✓','€','$','£','¥','©','™','→','∑','≥','·','…','—','–','«','»','“','”','„','‘','’','¿','¡','é','ạ̈','क्ष','‍','‌','﻿','­','<|endoftext|>','<|im_start|>','<|im_end|>','<tool_call>','<think>','<|begin_of_text|>','<|eot_id|>','<|channel|>','<fim_prefix>','<reponame>','<s>','</s>','<unk>','[MASK]']
nums=['0','7','42','123','1234','12345','3.14159','1,000,000','2026-12-17','0x1F','٣٤٥','१२३','①','²³']
spaces=[' ',' ',' ',' ','  ','   ','\t','\n','\n\n','\r\n','\r',' ',' ','　',' ','\u0085','\u000b','\u000c',' \n ','\t\t',' \t\n']
punct=list('.,;:!?()[]{}<>"\'`~@#%^&*-_=+|\\/')+['...','--','::','->','=>','```','//','/*','*/','!=','==']
ctrl=['\x00','\x01','\x04','\x06','\x13','\x14','\x16','\x1d','\x1f','\x7f','\x80','\x9f']
pools=[(words,40),(nums,12),(spaces,25),(punct,15),(ctrl,2)]
for i in range(4000):
    n=R.choice([1,2,3,5,8,13,30,80,200])
    parts=[]
    for _ in range(n):
        pool=R.choices([p for p,_ in pools],[w for _,w in pools])[0]
        s=R.choice(pool)
        if R.random()<0.15: s=s.upper() if R.random()<0.5 else s.capitalize()
        parts.append(s)
    t=''.join(parts) if R.random()<0.5 else ''.join(p+(R.choice(spaces) if R.random()<0.6 else '') for p in parts)
    if R.random()<0.05: t=''.join(chr(R.randint(0x20,0x2FFFF)) for _ in range(R.randint(1,60)))
    t=''.join(c for c in t if not 0xD800<=ord(c)<=0xDFFF)
    if t: lines.append(t.encode('utf-8').hex())
open(out,'w').write('\n'.join(lines)+'\n');print(len(lines),'texts',sum(len(l)//2 for l in lines),'bytes')
