import re,json,sys
src=open(sys.argv[1],encoding='utf-8').read()
def unc(s):
    o=[];i=0
    while i<len(s):
        c=s[i]
        if c=='\\':
            n=s[i+1]
            if n in 'nrt': o.append({'n':'\n','r':'\r','t':'\t'}[n]);i+=2;continue
            if n in '\\"\'?': o.append(n);i+=2;continue
            if n=='u': o.append(chr(int(s[i+2:i+6],16)));i+=6;continue
            if n=='x':
                m=re.match(r'[0-9a-fA-F]+',s[i+2:]);o.append(chr(int(m.group(),16)));i+=2+len(m.group());continue
            raise ValueError(s[i:i+8])
        o.append(c);i+=1
    return ''.join(o)
sw=src.index('switch (vocab.get_pre_type())');end=src.index('regex_exprs = {',src.index('default:',sw))
end=src.index('};',end)+2
blk=src[sw:end];out={};cur=[];body=None
for line in blk.splitlines():
    m=re.match(r'\s*(?:case LLAMA_VOCAB_PRE_TYPE_(\w+)|(default)):',line)
    if m:
        if body is not None: cur=[];body=None
        cur.append(m.group(1) or 'DEFAULT');continue
    if 'regex_exprs = {' in line: body={'regex':[],'byte_encode':True}; [out.__setitem__(k,body) for k in cur]
    s=line.strip()
    if body is not None and s.startswith('"'):
        lits=re.findall(r'"((?:[^"\\]|\\.)*)"',s.split('//')[0] if not s.startswith('"//') else '')
        if lits: body['regex'].append(unc(''.join(lits)))
    if body is not None and 'byte_encode = false' in line: body['byte_encode']=False
# name chain
ld=src.index('tokenizer_pre.empty()');ldend=src.index('LLAMA_LOG_WARN',src.index('unknown pre-tokenizer type',ld)) if 'unknown pre-tokenizer type' in src[ld:] else ld+40000
names={};pend=[]
chunk=src[ld:ldend]
for tok in re.finditer(r'tokenizer_pre == "([^"]+)"|pre_type\s*=\s*LLAMA_VOCAB_PRE_TYPE_(\w+);|(clean_spaces|ignore_merges|add_bos|escape_whitespaces|treat_whitespace_as_suffix)\s*=\s*(true|false);',chunk):
    if tok.group(1):
        if pend and pend[-1][0]=='done': pend=[]
        pend.append(('name',tok.group(1)))
    elif tok.group(2):
        t=tok.group(2);ns=[p[1] for p in pend if p[0]=='name'];rec={'type':t}
        for n in ns: names[n]=rec
        pend=[('done',rec)]
    elif pend and pend[-1][0]=='done':
        pend[-1][1][tok.group(3)]=tok.group(4)=='true'
names['']={'type':'DEFAULT'}
json.dump({'pre':names,'rules':out},open(sys.argv[2],'w'),ensure_ascii=False,indent=0)
print(len(out),'rule sets',len(names),'names');
for n in ['gpt-2','smollm','llama-bpe','qwen2','qwen35','gpt-4o','default','falcon','deepseek-llm','command-r','starcoder','tekken','deepseek-v3']: print(n,names.get(n))
print(repr(out['QWEN2']['regex']),repr(out['DEFAULT']['regex'])[:300])
