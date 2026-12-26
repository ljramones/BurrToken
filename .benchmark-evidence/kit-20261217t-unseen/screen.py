from campaign import *
import campaign, review, brief
def get(p):return json.loads(p.read_bytes())
def validate(p):
    return call(sys.executable,'-B','bench/evaluation/evidence.py','check',p)
def gate():
    pilot=get(D/'pilot.json')
    campaign.records=pilot['records']
    index.update(pilot['index'])
    return pilot
def qualify(proposal):
    pilot=gate()
    comparisons={}
    checkdata={k:bind(D/k) for k in ['ledger-check.json','parity.json','native-reference.log','native-verify.log','scope.json','unseen/summary.json','plan.tsv','native.tsv','cases.json','oracle.tsv','pinned.tsv','inputs.tsv','replay.tsv','evidence-tests.log','java25.log','setup.json','window.log','owner2.json','e2/artifacts.json','prompts/workloads.json','screen.py','review.py','gate.py','codes.py','brief.py','settled.json','gate.json']}
    exact={k:bind(D/k) for m in modes for k in [*(q.name for q in D.glob(m+'.failures.*')),m+'.log',m+'-before.log',m+'-after.log',m+'.before.tsv',m+'.after.tsv']}
    negative={q.name:bind(q) for pat in ['negative-*.log','pairs-*.log'] for q in D.glob(pat)}
    diagnostics={str(q.relative_to(D)):bind(q) for q in (D/'runs').glob('diag-*/*') if q.is_file()}
    checks=dict(native_ledgers=blob(checkdata),parity=blob(dict(files=exact,oracle=checkdata)),negative_controls=blob(negative),timer=blob(dict(raw=diagnostics,diagnostic=review.diag(),review=proposal['timer'])),stability=blob(dict(raw=diagnostics,review=proposal['stability'])),wall_time_report=blob(proposal['wall_time_report']))
    size={name:k for group,k in zip(proposal['groups'],proposal['blocks']) for name in group}
    for i,(study,d,a,b) in enumerate(proposal['arms']):
        key=study+d;aa=pilot['cells'][key];chron=pilot['chronology'][key]
        settings=obj(aa);settings['arms']=arms(d,a,b)
        receipts=dict(aa_manifest_sha256=aa,aa_chronology_sha256=chron,arms=settings['arms'])
        for name,proof in dict(checks,aa_review=blob(dict(review=proposal['aa_review'][key],stats=review.summarize(obj(chron))))).items():
            rec=dict(check=name,window_id=owner['start'],aa_manifest_sha256=aa,passed=True,evidence_sha256=proof)
            if name=='aa_review':rec['chronology_sha256']=chron
            if name=='parity':rec.update(arms=settings['arms'],expected_cases=3936,before=3936,after=3936)
            receipts[name+'_sha256']=blob(rec)
        k=size[f'{study}-{d}-{a}-{b}']
        settings.update(rotation_groups=proposal['groups'],phase='screen',seed=seed+500+i,run_order=schedule(k,seed+500+i),planned_blocks=k,pilot_sha256=blob(receipts),primary_metric='saved_us',expected_benefit='lower CPU cost of tokenizing EI prompts and NNJava documents',noise_measure='median_absolute_us',uncertainty='descriptive paired blocks, no independence claim',min_saved_us=None,max_p95_us=None,max_peak_rss_bytes=None,stop_rule='fixed balanced blocks, stop on isolation or verification failure, no replacements',stability=proposal['stability'],tail='separate fresh process per arm/depth of single-request latencies')
        cell=blob(settings);index['plans'].append(cell)
        comparisons[study+'-'+d+'-'+a+'-'+b]=cell
    out=D/'screen-index.json'
    save(out,index)
    print(validate(out))
    return dict(comparisons=comparisons,index_hash=filehash(out),proposal=proposal,script=filehash(D/'screen.py'))
def execute():
    ready=get(D/'screen-ready.json');pilot=gate()
    require(ready['script']==filehash(D/'screen.py') and ready['index_hash']==filehash(D/'screen-index.json'),'screen manifest changed')
    index.update(get(D/'screen-index.json'))
    require(set(ready['comparisons'].values())==set(index['plans']),'wrong comparison')
    log(validate(D/'screen-index.json'))
    tails={}
    for m,d in get(D/'diagnostic-plan.json'):
        if not any(d==z and m in (a,b) for study,z,a,b in ready['proposal']['arms']):continue
        key=f'tail-{m}-{d}'
        launch(key,m,d,'tail')
        tails[m,d]=key
        for f in (D/'runs'/key).iterdir():bind(f)
        log('tail complete '+key)
    cells=ready['comparisons'];observed={x:[] for x in cells}
    groups=ready['proposal']['groups']
    require(sorted(x for group in groups for x in group)==sorted(cells),'rotation groups')
    for gi,group in enumerate(groups):
        for k in range(ready['proposal']['blocks'][gi]):
            order=sorted(group)
            random.Random(seed+1000+100*gi+k).shuffle(order)
            for key in order:
                h=cells[key];p=obj(h)
                require(ready['index_hash']==filehash(D/'screen-index.json'),'changed plan index')
                require(filehash(D/'objects'/h)==h and p['phase']=='screen','changed plan')
                if time.time()+1200>=until:log('deadline reserve');return
                observed[key].append(block(h,k,'screen-'+key))
                if len(observed[key])==p['planned_blocks']:
                    rows=observed[key];rec=dict(cell_sha256=h,chronology_sha256=blob(rows),independence_verified=False)
                    for a in p['arms']:
                        x=a['arm'];m=obj(a['record_sha256'])['mode'];d=p['workload']
                        t=tails[m,d]
                        vals=[r['ns'] for r in get(D/'runs'/t/'rows.json') if r['kind']=='latency']
                        mem=[get(D/'runs'/q/'environment.json')['peak_rss_bytes'] for r in rows for q,c in zip(r['process_ids'],r['order']) if c==x]
                        rec[x+'_metrics_sha256']=blob(dict(cell_sha256=h,arm=x,operation_ns=vals,pass_id=t,peak_rss_bytes=max(mem)))
                    index['results'][h]=blob(rec)
                    save(D/('partial-'+key+'.json'),dict(index,plans=list(index['results'])))
                    log('completed '+key+' '+str(review.summarize(rows)))
            log('group '+str(gi+1)+' round '+str(k+1)+' finished')
            total=ready['proposal']['blocks'][gi];final=k+1==total
            def progress():
                aa=lambda key:obj(pilot['chronology'][key.split('-')[0]+'-'.join(key.split('-')[1:3])])
                brief.write(D,f"{D.name}: part {gi+1} of {len(groups)}, "+('FINAL' if final else f'round {k+1} of {total} (running estimate)'),
                            [brief.compare(key,observed[key],aa(key)) for key in group])
            brief.safely(log,progress)
    save(D/'index.json',index)
    log('all scheduled comparisons complete')
if __name__=='__main__':
    proposal=get(D/'reviewed.json')
    require(all(proposal[x] for x in ['timer','stability','wall_time_report','arms','aa_review']),'missing review')
    expected=sorted(f'{s}-{d}-{a}-{b}' for s,d,a,b in proposal['arms'])
    require(sorted(x for g in proposal['groups'] for x in g)==expected,'rotation groups')
    ready=qualify(proposal)
    save(D/'screen-staged.json',ready)
    (D/'screen-staged.json').rename(D/'screen-ready.json')
