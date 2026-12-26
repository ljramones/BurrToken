"""Regenerate verified tables locally. Never launch an encoder or touch the host."""
import sys,subprocess,statistics,json,csv,io,math
from pathlib import Path
root=Path.cwd()
sys.path.insert(0,str(root/'bench/evaluation'))
import evidence
from review import summarize
D=Path(__file__).resolve().parent
out=io.StringIO()
index=D/(sys.argv[1] if len(sys.argv)>1 else 'index.json')
evidence.replay(index,'report',out)
arch=evidence.Archive(index)
rows=list(csv.DictReader(io.StringIO(out.getvalue()),delimiter='\t'))
public=[]
for rec in rows:
    cell=rec['cell_sha256']
    comparison=arch.read(cell)
    res=arch.read(arch.index['results'][cell])
    raw=arch.read(res['chronology_sha256'])
    stats=summarize(raw)
    row={x:rec[x] for x in ['study','workload','reference','candidate','valid','rejected','pairs','aa_signed_us','aa_absolute_us','aa_min_us','aa_max_us','A_median_us','B_median_us','A_p95_us','B_p95_us','A_peak_rss_bytes','B_peak_rss_bytes','ratio','saved_us','recommendation','cell_sha256']}
    row.update({x:round(stats[x],4) for x in ['a_us','b_us','min_us','max_us']})
    row.update({k+'_us':round(v,4) for k,v in stats['by_order'].items()})
    samples=[]
    for r in raw:
        samples.extend((arm,key) for arm,key in zip(r['order'],r['process_ids']))
    for x in 'AB':
        data=[]
        for a,p in samples:
            if x!=a:continue
            timed=[r for r in json.loads((D/'runs'/p/'rows.json').read_bytes()) if r['kind']=='measure']
            data.append({k:(max if k=='scratch' else sum)(r[k] for r in timed) for k in timed[0] if k not in ('kind','lanes')})
        for key in ['bytes','gc','vector','scalar','reference','scratch']:
            r=[i[key]/(1 if key in ['scratch','gc'] else i['n']) for i in data if key in i]
            row[x+'_'+key]=(sum(r) if key=='gc' else statistics.median(r)) if r else None
    public.append(row)
w=csv.DictWriter(sys.stdout,fieldnames=list(public[0]),delimiter='\t',lineterminator='\n')
w.writeheader();w.writerows(public)
