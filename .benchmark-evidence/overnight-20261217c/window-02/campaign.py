from timing import *
index={'files':{},'plans':[],'results':{}}
def bind(p):
    p=Path(p).resolve()
    h=filehash(p)
    index['files'][os.path.relpath(p,D)]=h
    return h
def blob(obj):
    b=(json.dumps(obj,sort_keys=True,indent=1)+'\n').encode()
    h=sha(b);q=D/'objects'/h
    q.parent.mkdir(exist_ok=True)
    if not q.exists():q.write_bytes(b)
    require(bind(q)==h,'blob changed')
    return h
def obj(h):return json.loads((D/'objects'/h).read_text())
names={'REFERENCE':'burr-full','SCALAR':'burr-java25-scalar','VECTOR':'burr-java25-vector','NATIVE':'llama.cpp'}
def arms(a,b):
    return [dict(arm=x,candidate_id=names[m],record_sha256=records[m],cache_state='repeated prepared prompt',output_ownership='owned complete IDs',timed_operation='encode plus 32K assembly if applicable',total_cpu_budget=1,options_and_control_policy_sha256=bind(D/'policies.json')) for x,m in zip('AB',(a,b))]
def schedule(k,s):
    a=['ABBA','BAAB']*(k//2);random.Random(s).shuffle(a);return a
def plan(study,d,s):
    env=json.loads((D/'initial.json').read_text())
    args=dict(window_id=owner['start'],study=study,workload=str(d)+'-repeat',phase='pilot',ops=ops[d]*BATCHES,protocol_revision='v2',common_profile_id=info['profile'],warmup=env['warmup'],seed=s,run_order=schedule(4,s),planned_blocks=4,max_retries=0,exclusions=['lost_isolation','wrong_output','process_failure'],arms=arms('REFERENCE','REFERENCE'),canary='one verified encode',discards='none after warmup',host_manifest_sha256=bind(D/'initial.json'),lockdown_sha256=bind(D/'HOST-GUIDE-FOR-BURR-BENCHMARKS.md'),protocol_sha256=bind(D/'MEASUREMENT-PROTOCOL.md'),idle_thresholds_sha256=bind(D/'cpu-idle-thresholds.json'),harness_sha256=blob({f:bind(D/f) for f in ['Measure.java','native.cpp','native','timing.py','campaign.py','codes.py','brief.py','gate.py','screen.py','window2.py','classes/Measure.class']}),scorer_sha256=blob({f:bind(Path('bench/evaluation')/f) for f in ['Score.java','evidence.py']}),workload_manifest_sha256=blob(dict(depth=d,source=bind(D/'prompts/workloads.json'),ordered=bind(D/'ledger-check.json'),boundary='resident prepared input through caller-owned token IDs, no disk, IPC, tokenizer construction or validation; 32K extra then short omitting second BOS')),case_input_hashes_sha256=bind(D/'plan.tsv'),case_policies_sha256=bind(D/'policies.json'),authorized_spans_sha256=bind(D/'spans.json'))
    return blob(args)
def block(cell,k,prefix):
    p=obj(cell);order=p['run_order'][k];d=int(p['workload'].split('-')[0])
    rec=dict(cell_sha256=cell,window_id=owner['start'],phase=p['phase'],order=order,ops=p['ops'],ns=[],rejection=None,loaded_records=[],pair_id=prefix+'-'+str(k),process_ids=[],idle_sha256=[],output_verified=True)
    for j,x in enumerate(order):
        a=p['arms']['AB'.index(x)];m=obj(a['record_sha256'])['mode']
        require(records[m]==a['record_sha256'] and names[m]==a['candidate_id'],'record')
        key=f'{prefix}-{k}-{j}-{x}'
        rows=launch(key,m,d,'sample')
        rec['ns'].append(sum(r['ns'] for r in rows if r['kind']=='measure'));rec['process_ids'].append(key)
        rec['idle_sha256'].append(bind(D/'runs'/key/'idle.json'))
        rec['loaded_records'].append(records[m])
        for f in ['environment.json','rows.json','stdout','stderr','launch.json','idle.log']:bind(D/'runs'/key/f)
    save(D/(rec['pair_id']+'.json'),rec)
    return rec
def pilot():
    global records
    setup()
    env=json.loads((D/'initial.json').read_text())
    records={}
    for m in names:
        paths=[p for p in env['artifacts'] if (p.endswith(('.class','.jar','.bin','/java','libjvm.dylib')) if m!='NATIVE' else p.endswith(('.dylib','/native')))]
        records[m]=blob(dict(mode=m,candidate_id=names[m],profile=info['profile'],model_sha256=env['model_sha256'],software=dict(artifacts=[dict(path=p,sha256=bind(p)) for p in paths]),flags=env['flags'] if m!='NATIVE' else ['vocab_only','cpu','zero GPU layers'],runtime='independent fresh CPU process'))
    cells={s+str(d):plan(s,d,seed+i) for i,(s,d) in enumerate([(s,d) for s in ['E0','E2'] for d in ops])}
    diag=[(m,d) for m in names for d in ops];random.Random(seed).shuffle(diag)
    save(D/'diagnostic-plan.json',diag)
    save(D/'aa-plan.json',dict(records=records,cells=cells,index=index))
    for m,d in diag:launch(f'diag-{m}-{d}',m,d,'diagnostic')
    log('diagnostics complete')
    rows={x:[] for x in cells}
    for k in range(4):
        order=list(cells);random.Random(seed+100+k).shuffle(order)
        for x in order:
            rows[x].append(block(cells[x],k,'aa-'+x))
            if k==3:log('A/A complete '+x)
    evidence={x:blob(a) for x,a in rows.items()}
    save(D/'pilot.json',dict(records=records,cells=cells,index=index,chronology=evidence))
    log('pilot complete')
def run_window():
    pilot()
    # The frozen rules in gate.py review the pilot. screen.py then runs the offline evidence check and stages the plan.
    for step in ('gate.py','screen.py'):log(step+' '+call(sys.executable,'-B',D/step))
    import brief
    def started():
        g=json.loads((D/'gate.json').read_text());r=json.loads((D/'reviewed.json').read_text());p=json.loads((D/'pilot.json').read_text())
        brief.write(D,D.name+': warm-up phase passed, scored timing starts',
            [f"  Same-build noise at {brief.depth_name(k[2:])}: up to {brief.noise_pct(obj(h)):.1f}%" for k,h in p['chronology'].items() if k.startswith('E2')]+
            [f"  {len(r['arms'])} comparisons, {r['blocks']} rounds each. Dropped: {', '.join(g['dropped']) or 'none'}"])
    brief.safely(log,started)
    while time.time()<until-420 and not (D/'STOP').exists():
        host()
        if (D/'screen-ready.json').exists():
            import screen
            screen.execute()
            break
        time.sleep(10)
    log('timing finished')

