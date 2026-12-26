from verify import *
import time,signal,traceback,statistics,datetime,resource
from codes import *
from datetime import datetime
owner=json.loads((D/'owner2.json').read_text())
marker=T.parent/'phase3/timing-window-active'
lock='/tmp/dynamis-gpu-benchmark.lock'
# Requests per warm batch, scored batch and diagnostic probe, then single-request latencies.
# Warm-up is eight times that of the earlier kits, because Java still compiled the packed encoder at the old length.
# Repeated batches are longer, so the fastest encoders stay near a millisecond or more per interval.
# The repeated probes are two and four times longer than in the earlier kit, where short probes of Burr spread up to 17%.
# The 32K repeated warm-up is twice as long, so that it includes the first garbage collection.
WORK={'4096-repeat':(512,128,512,1024),'32768-repeat':(128,16,128,128),'4096-unseen':(512,16,128,768),'32768-unseen':(64,2,16,96)}
WARM,BATCHES=16,48
# macOS top occasionally prints an impossible negative CPU figure and the registered check then fails closed.
# That is no verdict on the host, so the same unmodified check runs again. A busy verdict is never retried.
GARBLED,GARBLED_LIMIT='unparsed top line',5
seed=20261216
cool=15
until=owner['deadline']-300
def now():return datetime.now().astimezone().isoformat(timespec='milliseconds')
def call(*args):
    p=subprocess.run(args,text=True,capture_output=True,timeout=45)
    if p.returncode:raise RuntimeError((str(args[0]),p.returncode,p.stderr[-300:]))
    return p.stdout.strip()
def require(ok,what):
    if not ok:raise RuntimeError(what)
def filehash(p):
    with Path(p).open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def log(s):
    with (D/'progress.log').open('a') as f:print(now(),s,file=f)
    print(now(),s,flush=True)
def checkowner():
    os.kill(owner['pid'],0)
    require(not (D/'STOP').exists() and marker.read_text()==owner['marker'],'window no longer owned')
    require(time.time()<until,'deadline')
    require(str(owner['pid']) in call('/usr/sbin/lsof','-t',lock).split(),'lost lock')
def host():
    checkowner()
    p=subprocess.run(['/usr/bin/pgrep','-f','bin/Runner[.](Worker|Listener)'],text=True,capture_output=True,timeout=5)
    require(p.returncode==1 and not p.stdout and not p.stderr,'CI processes or probe failed')
    services=call('/bin/launchctl','list')
    require('Label' in services and 'actions.runner' not in services,'CI')
    batt=call('pmset','-g','batt');power=call('pmset','-g')
    if 'AC Power' not in batt:raise Interrupted(POWER_LOSS,'AC power lost')
    require(re.search(r'^\s*powermode\s+2\s*$',power,re.M),'High Power mode lost')
    wake=call('bash',T/'require_wake_assertion.sh')
    ps=call('/bin/ps','-axo','pid,etime,%cpu,comm').splitlines()[1:]
    require(len(ps)>10,'process list')
    for line in ps:
        a=line.split(None,3)
        if len(a)<4:continue
        x=Path(a[-1]).name.lower()
        if x in ['java','javac','gradle','mvn','ninja','clang++','xcodebuild','mlx','native'] or x.startswith(('llama-','mlx_','mlx.')) or x.startswith(('llama-bench','gpu-bench','mlx-bench')):raise RuntimeError('conflict '+line)
    return dict(timestamp=now(),batt=batt,power=power,thermal=call('pmset','-g','therm'),wake=wake,busiest=sorted(ps,key=lambda l:float(l.split()[2]),reverse=True)[:8])
def events():
    # Count from the end of the settling period. Nothing is measured before it.
    since=datetime.fromisoformat(json.loads((D/'settled.json').read_text())['settled']).timestamp()
    lines=call('pmset','-g','log').splitlines()
    require(len(lines)>0,'power log missing')
    bad=[]
    for line in lines:
        m=re.match(r'^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d [+-]\d{4})\s+(Notification\s+Display is turned on|Sleep\s+Entering Sleep|Wake\s+Wake from|.*Using BATT)',line)
        if m and datetime.strptime(m[1],'%Y-%m-%d %H:%M:%S %z').timestamp()>=since:bad.append(line)
    return bad
def setup():
    checkowner()
    libdir=O/'src/build/bin'
    artifacts=json.loads((D/'e2/artifacts.json').read_text())
    files=[D/'native',D/'native.cpp',D/'Measure.java',D/'MeasureLibrary.java',D/'MeasureRelease.java',*sorted(p for p in (D/'lib').rglob('*') if p.is_file()),D/'timing.py',D/'verify.py',D/'prepare.py',java,java.parent.parent/'lib/server/libjvm.dylib',O/'tools/tokenizer-oracle',O/'build-manifest.json',Path('bench/evaluation/evidence.py'),Path('bench/evaluation/Score.java'),*list((D/'classes').glob('*.class')),*[D/'prompts'/i for i in ('tokens-4k.csv','tokens-32k.csv','extra-prefix.txt','short-prefix.txt')],*list(libdir.glob('libggml*.dylib')),libdir/'libllama.dylib',*[p for m in [*JVM,*PYTHON] for p in software(m)],*sorted((D/'unseen').iterdir()),*sorted(X.glob('*.py')),*sorted(X.glob('*.java')),D/'scope.json']
    for p in files:artifacts[str(p.resolve())]=filehash(p)
    for name in ['require_cpu_idle.py','require_wake_assertion.sh','MEASUREMENT-PROTOCOL.md','HOST-GUIDE-FOR-BURR-BENCHMARKS.md','cpu-idle-thresholds.json']:artifacts[str((T/name).resolve())]=filehash(D/name)
    for f,h in artifacts.items():require(filehash(f)==h,'artifact '+f)
    require(filehash(M)==json.loads((D/'parity.json').read_text())['model_sha256'],'model')
    save(D/'initial.json',dict(measurement_protocol='v2',window=owner,work_cutoff=datetime.fromtimestamp(until).astimezone().isoformat(),settled=json.loads((D/'settled.json').read_text()),handoff='Larry for EI at the return time',cooldown_seconds=cool,sw_vers=call('sw_vers'),jdk=subprocess.check_output([java,'-version'],stderr=subprocess.STDOUT,text=True),mac=call('sh','bench/evaluation/mac-info.sh'),seed=seed,flags={m:list(map(str,javaflags(m))) for m in BURR},artifacts=artifacts,revision=call('git','rev-parse','HEAD'),model_stat=[M.stat().st_size,M.stat().st_mtime_ns],model_sha256=filehash(M),host=host(),work=WORK,plan='unscored diagnostic. Sixteen warm batches, empty loop, half probe, five full probes per fresh process. Abort on idle failure or loss of isolation.',warmup='16 equal batches after verified canary. Each timed interval is the sum of the next 48 batches, with results checked between batches outside the timer'))
def launch(key,mode,workload,action):
    env=json.loads((D/'initial.json').read_text())
    for f,h in env['artifacts'].items():require(filehash(f)==h,'changed artifact '+f)
    require(env['model_stat']==[M.stat().st_size,M.stat().st_mtime_ns],'model changed')
    require(time.time()+420<until,'no room for process')
    woke=events()
    if woke:raise Interrupted(classify(woke),'isolation lost before '+key+': '+woke[-1][:90])
    d=D/'runs'/key;d.mkdir(parents=True)
    warm,n,probe,tails=WORK[workload]
    cmd=command(mode,action,workload,*WORK[workload])
    if action=='diagnostic' and mode in [*BURR,*JVM]:cmd.insert(1,'-Xlog:jit+compilation=debug:file='+str(d/'jit.log')+':uptime')
    rec=dict(process=key,mode=mode,workload=workload,action=action,cmd=list(map(str,cmd)),start=now(),before=host())
    save(d/'launch.json',rec)
    t=time.monotonic()
    # Read-only covariates before cooldown. Allow indexing or Photos to finish before starting protocol v2.
    import importlib.util
    spec=importlib.util.spec_from_file_location('idle',T/'require_cpu_idle.py')
    idle_module=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(idle_module)
    quiet_samples=0
    while time.time()+420<until:
        try:top,load=idle_module.sample(5,idle_module.ancestors())
        except RuntimeError as e:
            if GARBLED not in str(e):raise
            log('top returned a garbled line, sampling again '+key)
            continue
        with (d/'covariates.jsonl').open('a') as f:print(json.dumps(dict(at=now(),busiest=top[:5],load=load)),file=f)
        quiet_samples=quiet_samples+1 if top[0]['avg_cpu']<=20 and load[0]<=3 else 0
        if quiet_samples>=(3 if not (D/'processes.jsonl').exists() else 1):break
        checkowner()
        host()
        time.sleep(15)
    else:raise RuntimeError('deadline')
    time.sleep(cool)
    checkowner()
    call('pmset','displaysleepnow')
    rec['garbled_idle_checks']=[]
    for attempt in range(GARBLED_LIMIT):
        with (d/'idle.log').open('a') as out:
            p=subprocess.run([sys.executable,'-I',T/'require_cpu_idle.py','--out',d/'idle.json'],stdout=out,stderr=subprocess.STDOUT,timeout=260)
        idle=json.loads((d/'idle.json').read_text())
        if p.returncode==0 or GARBLED not in idle['verdict']:break
        rec['garbled_idle_checks'].append(idle)
        log('idle check hit a garbled top line, running it again '+key)
    require(GARBLED not in idle['verdict'],'top keeps returning garbled lines '+key)
    if p.returncode==1 and idle['tries'] and not idle['pass']:raise Interrupted(IDLE_FAILED,'v2 idle failure '+key+': '+idle['verdict'][:200])
    require(p.returncode==0,'idle probe malfunction '+key)
    require(idle['pass'] is True and idle['protocol']=='v2' and idle['tries'],'invalid idle record')
    require(marker.read_text()==owner['marker'] and time.time()+125<until,'ownership or time')
    os.kill(owner['pid'],0)
    rec.update(idle=idle,started=now())
    with (d/'stdout').open('x') as out,(d/'stderr').open('x') as err:
        p=subprocess.Popen(cmd,stdout=out,stderr=err)
        rec['pid']=p.pid
        try:
            end=time.monotonic()+120
            while True:
                pid,status,usage=os.wait4(p.pid,os.WNOHANG)
                if pid:
                    p.returncode=os.waitstatus_to_exitcode(status);break
                if time.monotonic()>=end or not marker.exists() or (D/'STOP').exists():raise RuntimeError('interrupted process')
                time.sleep(.1)
        finally:
            if p.returncode is None:p.kill();p.wait()
    rec.update(ended=now(),peak_rss_bytes=usage.ru_maxrss,exit=p.returncode,after=host(),events=events(),elapsed_s=time.monotonic()-t)
    save(d/'environment.json',rec)
    if rec['events']:raise Interrupted(classify(rec['events']),'isolation lost during '+key+': '+rec['events'][-1][:90])
    require(p.returncode==0,'process failed '+key)
    rows=[json.loads(l) for l in (d/'stdout').read_text().splitlines() if l.startswith('{')]
    require([r['kind'] for r in rows]==['warm']*WARM+({'diagnostic':['empty','half']+['probe']*5,'sample':['measure']*BATCHES,'tail':['latency']*tails}[action]),'intervals')
    # A zero tick is left-censored ONLY for unscored clock overhead, never for tokenization.
    for r in rows:
        if r['kind']=='empty' and r['ns']==0:log('empty overhead below timer resolution '+key)
        require(r['n']==dict(latency=1,half=probe//2,probe=probe,warm=warm,empty=n,measure=n)[r['kind']] and (r['ns']>0 or (r['ns']==0 and r['kind']=='empty' and action=='diagnostic')),'invalid batch size or duration')
        if mode in ('START','DEFAULT','KEEP','LENIENT','STRICT','DIRECT','RELEASE'):require(r['vector']>0 and r['scalar']==r['reference']==0,'not the vector path')
        if mode=='DEFAULTSCALAR':require(r['scalar']>0 and r['vector']==r['reference']==0,'not the scalar path')
    save(d/'rows.json',rows)
    with (D/'processes.jsonl').open('a') as f:print(json.dumps(rec),file=f)
    log(f"{key} {mode} {workload} {len(idle['tries'])} idle sample(s), {rec['elapsed_s']:.1f}s")
    return rows
def abort(error):
    log('STOP '+repr(error));(D/'STOP').touch()
def signals(sig,frame):raise SystemExit(str(sig))
for sig in (signal.SIGTERM,signal.SIGHUP,signal.SIGINT):signal.signal(sig,signals)
if __name__=='__main__':
    try:
        setup()
        schedule=[(a,d) for a in [*modes,'NATIVE'] for d in WORK]
        random.Random(seed).shuffle(schedule)
        save(D/'diagnostic-plan.json',schedule)
        for mode,d in schedule:
            launch(f'diag-{mode}-{d}',mode,d,'diagnostic')
        log('diagnostics complete')
    except BaseException as e:
        if (D/'runs').exists():abort(e)
        raise
