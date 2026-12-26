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
# burr-full names the build that is timed against itself. In this X13 companion kit that is the X13 prototype called
# with a ready-made String. The three other arms are the same jar called from the document's UTF-8 bytes.
names={'DEFAULT':'burr-full','LENIENT':'burrtoken-x13-bytes-new-string','STRICT':'burrtoken-x13-bytes-strict-decode','DIRECT':'burrtoken-x13-bytes-direct'}
# What each arm's timer covers, from resident input to owned IDs.
INPUT={'DEFAULT':'encode one whole document from a ready-made String','LENIENT':'new String(bytes, UTF_8), then encode one whole document',
       'STRICT':'decode the UTF-8 bytes with a reporting decoder, then encode one whole document','DIRECT':'encodeUtf8 on one whole document\'s UTF-8 bytes'}
# scope.json fixes the workloads, the ordered comparison groups and the block counts tried for them.
scope=json.loads((D/'scope.json').read_text())
used={w:sorted({'DEFAULT'}|{m for g in scope['groups'] for s,x,a,b in g if x==w for m in (a,b)}) for w in scope['workloads']}
FORGETS=('DEFAULT','LENIENT','STRICT','DIRECT')
def arms(w,a,b):
    return [dict(arm=x,candidate_id=names[m],record_sha256=records[m],cache_state=('repeated prepared prompt' if w.endswith('repeat') else 'unseen documents')+(', nothing kept between calls' if m in FORGETS else ', words kept within the process'),output_ownership='owned complete IDs',timed_operation='encode plus 32K assembly if applicable' if w.endswith('repeat') else INPUT[m],total_cpu_budget=1,options_and_control_policy_sha256=bind(D/'policies.json')) for x,m in zip('AB',(a,b))]
def schedule(k,s):
    a=['ABBA','BAAB']*(k//2);random.Random(s).shuffle(a);return a
def plan(study,w,s):
    env=json.loads((D/'initial.json').read_text())
    args=dict(window_id=owner['start'],study=study,workload=w,phase='pilot',ops=WORK[w][1]*BATCHES,protocol_revision='v2',common_profile_id=info['profile'],warmup=env['warmup'],seed=s,run_order=schedule(4,s),planned_blocks=4,max_retries=0,exclusions=['lost_isolation','wrong_output','process_failure'],arms=arms(w,'DEFAULT','DEFAULT'),canary='one verified encode',discards='none after warmup',host_manifest_sha256=bind(D/'initial.json'),lockdown_sha256=bind(D/'HOST-GUIDE-FOR-BURR-BENCHMARKS.md'),protocol_sha256=bind(D/'MEASUREMENT-PROTOCOL.md'),idle_thresholds_sha256=bind(D/'cpu-idle-thresholds.json'),harness_sha256=blob({f:bind(D/f) for f in ['Measure.java','MeasureLibrary.java','native.cpp','native','timing.py','campaign.py','codes.py','brief.py','gate.py','screen.py','window2.py','verify.py','review.py','scope.json','classes/Measure.class','classes/Measure$Texts.class',*sorted(str(p.relative_to(D)) for p in (D/'lib').rglob('*') if p.is_file()),'external/external.py','external/MeasureExternal.java','external/definition.py','external/unseen.py','external/tuetoken.sb']}),scorer_sha256=blob({f:bind(Path('bench/evaluation')/f) for f in ['Score.java','evidence.py']}),workload_manifest_sha256=blob(dict(workload=w,source=bind(D/'prompts/workloads.json'),ordered=bind(D/'ledger-check.json'),unseen={p.name:bind(p) for p in sorted((D/'unseen').iterdir())},batches=WORK[w],boundary='resident prepared input (a String for DEFAULT, the document UTF-8 bytes for the other arms) through caller-owned token IDs. UTF-8 conversion and validation are timed for the byte arms. No disk, IPC, tokenizer construction or result checking; 32K extra then short omitting second BOS')),case_input_hashes_sha256=bind(D/'plan.tsv'),case_policies_sha256=bind(D/'policies.json'),authorized_spans_sha256=bind(D/'spans.json'))
    return blob(args)
def block(cell,k,prefix):
    p=obj(cell);order=p['run_order'][k];w=p['workload']
    rec=dict(cell_sha256=cell,window_id=owner['start'],phase=p['phase'],order=order,ops=p['ops'],ns=[],rejection=None,loaded_records=[],pair_id=prefix+'-'+str(k),process_ids=[],idle_sha256=[],output_verified=True)
    for j,x in enumerate(order):
        a=p['arms']['AB'.index(x)];m=obj(a['record_sha256'])['mode']
        require(records[m]==a['record_sha256'] and names[m]==a['candidate_id'],'record')
        key=f'{prefix}-{k}-{j}-{x}'
        rows=launch(key,m,w,'sample')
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
    runtime=[p for p in env['artifacts'] if p.endswith(('/bin/java','libjvm.dylib'))]
    for m in names:
        if m=='NATIVE':paths=[p for p in env['artifacts'] if p.endswith('/native') or (p.endswith('.dylib') and str(O) in p)]
        elif m in BURR:paths=[str(p.resolve()) for p in software(m)]+runtime
        else:paths=[str(p.resolve()) for p in software(m)]+(runtime if m in JVM else [])
        require(paths and all(p in env['artifacts'] for p in paths),'artifacts for '+m)
        records[m]=blob(dict(mode=m,candidate_id=names[m],profile=info['profile'],model_sha256=env['model_sha256'],software=dict(artifacts=[dict(path=p,sha256=bind(p)) for p in paths]),flags=env['flags'][m] if m in BURR else list(map(str,heap)) if m in JVM else ['vocab_only','cpu','zero GPU layers'] if m=='NATIVE' else ['python -I -B','RAYON_NUM_THREADS=1','TOKENIZERS_PARALLELISM=false'],route=scope['routes'].get(m,'direct library call'),runtime='independent fresh CPU process'))
    cells={'E0'+w:plan('E0',w,seed+i) for i,w in enumerate(scope['workloads'])}
    diag=[(m,w) for w in scope['workloads'] for m in used[w]];random.Random(seed).shuffle(diag)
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
            [f"  Same-build noise at {brief.workload_name(k[2:])}: up to {brief.noise_pct(obj(h)):.1f}%" for k,h in p['chronology'].items()]+
            [f"  {len(r['arms'])} comparisons, rounds per group {r['blocks']}. Dropped: {', '.join(g['dropped']) or 'none'}"])
    brief.safely(log,started)
    while time.time()<until-420 and not (D/'STOP').exists():
        host()
        if (D/'screen-ready.json').exists():
            import screen
            screen.execute()
            break
        time.sleep(10)
    log('timing finished')

