"""Frozen acceptance rules for the pilot, written before any sample of the window they judge.

They replace a hand-written review so an unattended window can proceed. A workload that fails is dropped, never
re-run or relaxed. The limits were chosen after seeing the aborted pilots of 16 December, which are never pooled.
"""
from campaign import *
import review

RULES=dict(
    empty_loop_pct=0.1,        # empty harness interval as a share of the median full batch
    half_batch_pct=10,         # per-operation cost of a half batch against a full batch
    probe_spread_pct=15,       # range of the five full batches after warm-up
    warm_drift_pct=10,         # median of the last four warm batches against the median full batch
    aa_signed_pct=5,           # median signed A/A difference: position bias
    aa_absolute_pct=10,        # median absolute A/A difference: noise
    seconds_per_process=46,    # 38.7 s observed with one batch, plus the longer interval
    blocks=[12,10,8],          # largest count that fits both groups, otherwise the first group alone
    blocks_first_group=[12,10,8,6,4],
    reserve_seconds=1500)
PRIMARY=[('E0','NATIVE','REFERENCE'),('E2','NATIVE','SCALAR'),('E2','NATIVE','VECTOR')]
SECONDARY=[('E2','REFERENCE','SCALAR'),('E2','REFERENCE','VECTOR'),('E2','SCALAR','VECTOR')]

def judge(diag,pilot):
    arms_ok={}
    for m in names:
        for d in ops:
            x=diag[f'diag-{m}-{d}'];mid=x['probe_us']
            seen=dict(empty_loop_pct=x['overhead_pct'],half_batch_pct=100*abs(x['half_us']-mid)/mid,
                      probe_spread_pct=x['spread_pct'],warm_drift_pct=100*abs(statistics.median(x['warm'][-4:])-mid)/mid)
            arms_ok[f'{m}-{d}']=dict(observed=seen,passed=all(v<=RULES[k] for k,v in seen.items()))
    aa_ok={}
    for key,chron in pilot['chronology'].items():
        s=review.summarize(obj(chron))
        seen=dict(aa_signed_pct=100*abs(s['signed_us'])/s['a_us'],aa_absolute_pct=s['pct_noise'])
        aa_ok[key]=dict(observed=seen,by_order=s['by_order'],passed=all(v<=RULES[k] for k,v in seen.items()))
    return arms_ok,aa_ok

def fit(groups,room):
    def cost(blocks,use):
        cells=sum(map(len,use));tails=len({(m,d) for g in use for s,d,a,b in g for m in (a,b)})
        return (4*blocks*cells+tails)*RULES['seconds_per_process']+RULES['reserve_seconds']
    groups=[g for g in groups if g]
    for use,choices in ((groups,RULES['blocks']),(groups[:1],RULES['blocks_first_group'])):
        for blocks in choices:
            if use and cost(blocks,use)<=room:return use,blocks,cost(blocks,use)
    raise RuntimeError('No comparison fits the remaining window')

if __name__=='__main__':
    pilot=json.loads((D/'pilot.json').read_bytes())
    index.update(pilot['index'])
    arms_ok,aa_ok=judge(review.diag(),pilot)
    def keep(s,d,a,b):return aa_ok[s+str(d)]['passed'] and arms_ok[f'REFERENCE-{d}']['passed'] and all(arms_ok[f'{m}-{d}']['passed'] for m in (a,b))
    groups=[[(s,d,a,b) for s,a,b in pairs for d in ops if keep(s,d,a,b)] for pairs in (PRIMARY,SECONDARY)]
    dropped=[f'{s}-{d}-{a}-{b}' for s,a,b in PRIMARY+SECONDARY for d in ops if not keep(s,d,a,b)]
    verdict=dict(rules=RULES,arms=arms_ok,aa=aa_ok,dropped=dropped)
    save(D/'gate.json',verdict)
    require(any(groups),'Pilot rejected every workload. See gate.json')
    use,blocks,cost=fit(groups,until-time.time())
    note='Automatic review by the frozen rules in gate.py. No person reviewed this pilot before scoring.'
    save(D/'reviewed.json',dict(
        timer=dict(note=note,arms=arms_ok),stability=dict(note=note,rules=RULES,arms=arms_ok),
        wall_time_report=dict(estimate_seconds=cost,processes=4*blocks*sum(map(len,use)),until=until),
        aa_review={k:dict(note=note,**v) for k,v in aa_ok.items()},
        arms=[x for g in use for x in g],groups=[[f'{s}-{d}-{a}-{b}' for s,d,a,b in g] for g in use],blocks=blocks))
    print(f'{sum(map(len,use))} comparisons, {blocks} blocks each, about {cost/3600:.1f} h. Dropped: {dropped or "none"}')
