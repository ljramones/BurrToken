"""Convert the pinned GGUF vocabulary for the external libraries and prove the conversion loses nothing.

Reads only GGUF metadata. Independent of Burr's classes and of its exported definition.
Outputs: ranks.tsv (hex bytes, id), specials.tsv (hex text, id), tokenizer.json (Hugging Face layout), definition.json.
"""
import hashlib,json,mmap,struct,sys
from pathlib import Path
D=Path(__file__).resolve().parent
MODEL=Path(sys.argv[1])
# Llama 3 splitting rule as published in Meta's tokenizer.py.
PATTERN=r"(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\r\n\p{L}\p{N}]?\p{L}+|\p{N}{1,3}| ?[^\s\p{L}\p{N}]+[\r\n]*|\s*[\r\n]+|\s+(?!\S)|\s+"

def metadata(path):
    fmt={0:'<B',1:'<b',2:'<H',3:'<h',4:'<I',5:'<i',6:'<f',7:'<?',10:'<Q',11:'<q',12:'<d'}
    with path.open('rb') as f,mmap.mmap(f.fileno(),0,access=mmap.ACCESS_READ) as m:
        pos=0
        def take(code):
            nonlocal pos
            v=struct.unpack_from(code,m,pos)[0];pos+=struct.calcsize(code);return v
        def text():
            nonlocal pos
            n=take('<Q');b=m[pos:pos+n];pos+=n;return b.decode()
        def value(t):
            if t==8:return text()
            if t==9:
                inner=take('<I');n=take('<Q');return [value(inner) for _ in range(n)]
            return take(fmt[t])
        assert m[:4]==b'GGUF';pos=4
        assert take('<I')==3
        take('<Q');count=take('<Q');out={}
        for _ in range(count):
            k=text();out[k]=value(take('<I'))
        return out

def alphabet():
    table,extra={},256
    for b in range(256):
        if 33<=b<=126 or 161<=b<=172 or b>=174:table[b]=chr(b)
        else:table[b]=chr(extra);extra+=1
    return table

def main():
    meta=metadata(MODEL)
    tokens,types,merges=(meta['tokenizer.ggml.'+k] for k in ('tokens','token_type','merges'))
    assert meta['tokenizer.ggml.model']=='gpt2' and meta['tokenizer.ggml.pre']=='llama-bpe' and len(tokens)==128256
    to_byte={c:b for b,c in alphabet().items()}
    raw=lambda s:bytes(to_byte[c] for c in s)
    normal=[i for i,t in enumerate(types) if t==1];special=[i for i,t in enumerate(types) if t==3]
    assert normal==list(range(128000)) and special==list(range(128000,128256))
    ranks={raw(tokens[i]):i for i in normal}
    assert len(ranks)==128000 and all(bytes([b]) in ranks for b in range(256))

    # GGUF ranks pairs of pieces. tiktoken and JTokkit rank the joined bytes. They agree only if three things hold.
    pairs={}
    for r,m in enumerate(merges):
        a,b=m.split(' ');pairs[raw(a),raw(b)]=r
    assert len(pairs)==len(merges)
    joined=[ranks[a+b] for a,b in pairs]
    first={}
    for (a,b),r in pairs.items():first.setdefault(ranks[a+b],r)
    ids_in_rank_order=sorted(first,key=first.get)
    # 1. Merge priority follows ID order of the joined piece.
    assert joined==sorted(joined),'pair order differs from ID order'
    assert ids_in_rank_order==sorted(ids_in_rank_order)
    # 2. Every multi-byte piece is reachable by a merge.
    unmerged=[i for p,i in ranks.items() if len(p)>1 and i not in first]
    # 3. Every split of a piece into two known pieces is either a listed merge or recorded here.
    missing=0;examples=[]
    for p in ranks:
        for k in range(1,len(p)):
            if p[:k] in ranks and p[k:] in ranks and (p[:k],p[k:]) not in pairs:
                missing+=1
                if len(examples)<5:examples.append([p[:k].hex(),p[k:].hex(),ranks[p]])
    (D/'ranks.tsv').write_text(''.join(f'{p.hex()}\t{i}\n' for p,i in ranks.items()))
    (D/'specials.tsv').write_text(''.join(f'{tokens[i].encode().hex()}\t{i}\n' for i in special))
    hf=dict(version='1.0',truncation=None,padding=None,
        added_tokens=[dict(id=i,content=tokens[i],single_word=False,lstrip=False,rstrip=False,normalized=False,special=True) for i in special],
        normalizer=None,
        pre_tokenizer=dict(type='Sequence',pretokenizers=[
            dict(type='Split',pattern=dict(Regex=PATTERN),behavior='Isolated',invert=False),
            dict(type='ByteLevel',add_prefix_space=False,trim_offsets=True,use_regex=False)]),
        post_processor=dict(type='TemplateProcessing',
            single=[dict(SpecialToken=dict(id=tokens[128000],type_id=0)),dict(Sequence=dict(id='A',type_id=0))],
            pair=[dict(SpecialToken=dict(id=tokens[128000],type_id=0)),dict(Sequence=dict(id='A',type_id=0)),dict(SpecialToken=dict(id=tokens[128000],type_id=1)),dict(Sequence=dict(id='B',type_id=1))],
            special_tokens={tokens[128000]:dict(id=tokens[128000],ids=[128000],tokens=[tokens[128000]])}),
        decoder=dict(type='ByteLevel',add_prefix_space=True,trim_offsets=True,use_regex=True),
        model=dict(type='BPE',dropout=None,unk_token=None,continuing_subword_prefix=None,end_of_word_suffix=None,fuse_unk=False,byte_fallback=False,
            ignore_merges=True,vocab={tokens[i]:i for i in normal},merges=[m.split(' ') for m in merges]))
    (D/'tokenizer.json').write_text(json.dumps(hf,ensure_ascii=False))
    sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
    with MODEL.open('rb') as f:model=hashlib.file_digest(f,'sha256').hexdigest()
    report=dict(model_sha256=model,normal=len(normal),special=len(special),merges=len(merges),pattern=PATTERN,
        merge_priority_follows_ids=True,pieces_without_a_merge=unmerged[:20],pieces_without_a_merge_count=len(unmerged),
        unlisted_splits=missing,unlisted_examples=examples,files={n:sha(D/n) for n in ('ranks.tsv','specials.tsv','tokenizer.json')})
    (D/'definition.json').write_text(json.dumps(report,indent=1)+'\n')
    print(json.dumps({k:v for k,v in report.items() if k!='pattern'},indent=1))
main()
