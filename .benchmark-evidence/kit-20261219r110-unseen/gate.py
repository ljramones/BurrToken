"""Frozen acceptance rules for the pilot, written before any sample of the window they judge.

They replace a hand-written review so an unattended window can proceed. A workload that fails is dropped, never
re-run or relaxed. The limits were chosen after unscored sizing runs of every tokenizer on 17 December and after the
earlier windows. None of those samples is pooled. This kit adds the packed encoder. Its design was tuned with unscored
runs on other documents, and its warm-up and batch sizes were set after unscored runs on these workloads.
In the afternoon of 17 December the packed encoder became the library. This kit times the packaged library, and its
default call is the build timed against itself. The last changes were chosen on other documents (trial-20261217-library).
Those documents now also warm up every tokenizer. None of them is scored. Unscored runs of this kit set the new
warm-up and probe lengths. No limit below was changed.
The packed encoder's hash changed from two multiplications to one, chosen on other documents and then confirmed with
unscored runs on these workloads. tuetoken was added the same day, after unscored runs on these workloads.
X13 companion kit, 18 December: the same rules, unchanged, judge four calls of one X13 prototype jar: a ready-made String
(burr-full) and three routes from UTF-8 bytes. No limit was changed. Before the window, only a functional
rehearsal with shortened batches ran on these documents, to check every arm and action. Its times were not read.
1.1.0 regression kit, 19 December: the same rules, unchanged, judge the scored X13 prototype's encodeUtf8 (burr-full,
timed against itself in the pilot) against the staged 1.1.0 jar's public encodeUtf8. No limit was changed. Before the
window, only a functional rehearsal with shortened batches ran, to check both arms and every action. Its times were not
read.
"""
from campaign import *
import review

COMMON=dict(
    empty_loop_pct=0.5,        # empty harness interval against the median probe, per request. A Python loop costs about 30 ns
    aa_signed_pct=5,           # median signed A/A difference: position bias
    aa_absolute_pct=10)        # median absolute A/A difference: noise
RULES=dict(
    repeat=dict(COMMON,
        half_batch_pct=10,     # per-request cost of a half probe against a full probe
        probe_spread_pct=15,   # range of the five full probes after warm-up
        warm_drift_pct=10),    # median of the last four warm batches against the median probe
    # Every probe holds different documents and some libraries keep learning words, so a half probe or the recycled
    # warm set says nothing about the timer. Every process still times the same documents in the same order.
    # The probe limit was 35 in the earlier kit. Unscored runs of the packed encoder reached 30 at 32K, because each
    # probe holds different documents, so it was raised to 45 before any scored sample.
    unseen=dict(COMMON,probe_spread_pct=45),
    seconds_per_process=44,    # observed 43 s in the scored rounds of 17 December
    reserve_seconds=1500)

def judge(diag,pilot):
    arms_ok={}
    for w in scope['workloads']:
        rules=RULES[w.split('-')[1]]
        for m in used[w]:
            x=diag[f'diag-{m}-{w}'];mid=x['probe_us']
            seen=dict(empty_loop_pct=x['overhead_pct'],half_batch_pct=100*abs(x['half_us']-mid)/mid,
                      probe_spread_pct=x['spread_pct'],warm_drift_pct=100*abs(statistics.median(x['warm'][-4:])-mid)/mid)
            arms_ok[f'{m}-{w}']=dict(observed=seen,passed=all(seen[k]<=rules[k] for k in seen if k in rules))
    aa_ok={}
    for key,chron in pilot['chronology'].items():
        s=review.summarize(obj(chron));rules=RULES[key.split('-')[1]]
        seen=dict(aa_signed_pct=100*abs(s['signed_us'])/s['a_us'],aa_absolute_pct=s['pct_noise'])
        aa_ok[key]=dict(observed=seen,by_order=s['by_order'],passed=all(v<=rules[k] for k,v in seen.items()))
    return arms_ok,aa_ok

def fit(groups,room):
    """Take the first block plan in scope.json that fits the time left. Later groups are the first to go."""
    for plan in scope['block_plans']:
        use=[(g,k) for g,k in zip(groups,plan) if g]
        if not use:continue
        tails=len({(m,w) for g,k in use for s,w,a,b in g for m in (a,b)})
        cost=(sum(4*k*len(g) for g,k in use)+tails)*RULES['seconds_per_process']+RULES['reserve_seconds']
        if cost<=room:return [g for g,k in use],[k for g,k in use],cost
    raise RuntimeError('No comparison fits the remaining window')

if __name__=='__main__':
    pilot=json.loads((D/'pilot.json').read_bytes())
    index.update(pilot['index'])
    arms_ok,aa_ok=judge(review.diag(),pilot)
    def keep(s,w,a,b):return aa_ok[s+w]['passed'] and all(arms_ok[f'{m}-{w}']['passed'] for m in ('DEFAULT',a,b))
    groups=[[tuple(x) for x in g if keep(*x)] for g in scope['groups']]
    dropped=['-'.join(x) for g in scope['groups'] for x in g if not keep(*x)]
    save(D/'gate.json',dict(rules=RULES,arms=arms_ok,aa=aa_ok,dropped=dropped))
    require(any(groups),'Pilot rejected every workload. See gate.json')
    use,blocks,cost=fit(groups,until-time.time())
    note='Automatic review by the frozen rules in gate.py. No person reviewed this pilot before scoring.'
    save(D/'reviewed.json',dict(
        timer=dict(note=note,arms=arms_ok),stability=dict(note=note,rules=RULES,arms=arms_ok),
        wall_time_report=dict(estimate_seconds=cost,processes=sum(4*k*len(g) for g,k in zip(use,blocks)),until=until),
        aa_review={k:dict(note=note,**v) for k,v in aa_ok.items()},
        arms=[x for g in use for x in g],groups=[['-'.join(x) for x in g] for g in use],blocks=blocks))
    print(f'{sum(map(len,use))} comparisons in {len(use)} groups, blocks {blocks}, about {cost/3600:.1f} h. Dropped: {dropped or "none"}')
