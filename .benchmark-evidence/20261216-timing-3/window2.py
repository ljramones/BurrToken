"""Reserve the authorized Burr window and always restore CI on exit."""
import os, re, sys, json, subprocess, time, signal, fcntl, traceback
from datetime import datetime
from pathlib import Path

ROOT=Path.cwd()
OUT=Path(__file__).resolve().parent
BASE=ROOT.parent
TOOLS=BASE/'split-work/tools'
MARKER=BASE/'split-work/phase3/timing-window-active'
LOCK=Path('/tmp/dynamis-gpu-benchmark.lock')
FD=int(os.environ['DYNAMISGPU_BENCHMARK_LOCK_FD'])
DEADLINE=datetime.fromisoformat('2026-12-17T07:10:00-05:00').timestamp()
RUNNERS=Path.home()/'actions-runner'
NAMES=['expresso','nnjava','dynamis-ml-kernels','dynamisgpu','nnjava-bridge']
labels={name:Path((RUNNERS/name/'.service').read_text().strip()).stem for name in NAMES}
def now():
    return datetime.now().astimezone().isoformat(timespec='seconds')
def log(msg):
    with (OUT/'window2.log').open('a') as f:
        print(now(), msg, file=f, flush=True)
    print(now(),msg,flush=True)
def call(*args,cwd=ROOT,timeout=30):
    p=subprocess.run(args,cwd=cwd,timeout=timeout,text=True,capture_output=True)
    if p.returncode:
        raise RuntimeError((str(args[0]),p.returncode,p.stdout[-350:],p.stderr[-350:]))
    return p.stdout.strip()
def pids(kind):
    p=subprocess.run(['/usr/bin/pgrep','-f','bin/Runner[.]'+kind],text=True,capture_output=True,timeout=10)
    if p.returncode==1 and not p.stdout.strip() and not p.stderr.strip(): return []
    if p.returncode!=0 or not p.stdout.strip() or p.stderr.strip(): raise RuntimeError('pgrep failed')
    return list(map(int,p.stdout.split()))
def services():
    data=call('/bin/launchctl','list')
    if 'Label' not in data: raise RuntimeError('launchctl unreadable')
    return {row.split()[-1] for row in data.splitlines() if 'actions.runner.' in row}
def idle_ci():
    if pids('Worker'): raise RuntimeError('CI worker active')
def power():
    if 'AC Power' not in call('pmset','-g','batt') or not re.search(r'^\s*powermode\s+2\s*$',call('pmset','-g'),re.M):
        raise RuntimeError('AC or High Power lost')
def owner():
    if not os.path.samestat(os.fstat(FD),LOCK.stat()): raise RuntimeError('lock inode changed')
    fcntl.flock(FD,fcntl.LOCK_EX|fcntl.LOCK_NB)
    if time.time()>=DEADLINE: raise RuntimeError('work cutoff')
def conflicts():
    for line in call('/bin/ps','-axo','pid,etime,%cpu,comm').splitlines()[1:]:
        cols=line.split(None,3)
        if len(cols)<4:continue
        name=Path(cols[-1]).name.lower()
        if name in ('java','javac','mvn','gradle','mlx','xcodebuild','ninja','clang++') or name.startswith(('llama-','mlx_','mlx.')):
            raise RuntimeError('competing process '+line)
def run_setup(name,cmd):
    owner()
    log('start '+name)
    with (OUT/(name+'.log')).open('x') as output:
        p=subprocess.run(cmd,stdout=output,stderr=subprocess.STDOUT,timeout=min(600,DEADLINE-time.time()),pass_fds=(FD,))
    log(name+' exit '+str(p.returncode))
    return p.returncode
def stop(sig,frame):
    raise SystemExit('signal '+str(sig))
for s in (signal.SIGINT,signal.SIGTERM,signal.SIGHUP):signal.signal(s,stop)
os.umask(0o077)
touched=[]
identity=None
message=None
try:
    log(call('/bin/bash',TOOLS/'require_wake_assertion.sh'))
    owner()
    power()
    log(call(sys.executable,'-I',TOOLS/'require_timemachine_idle.py',timeout=75))
    conflicts()
    idle_ci()
    if services()!=set(labels.values()) or len(pids('Listener'))!=5: raise RuntimeError('unexpected initial CI state')
    message=f'Burr session | tokenizer comparisons | {now()} | PID {os.getpid()} | {OUT.name}\n'
    with MARKER.open('x') as file:
        identity=os.fstat(file.fileno())
        file.write(message)
    log(message.strip())
    (OUT/'owner2.json').write_text(json.dumps({'marker':message,'pid':os.getpid(),'deadline':DEADLINE,'start':now()}))
    for name in NAMES:
        idle_ci()
        touched.append(name)
        call('./svc.sh','stop',cwd=RUNNERS/name)
        log('stopped '+name)
    time.sleep(5)
    idle_ci()
    if services() or pids('Listener'):raise RuntimeError('runner shutdown incomplete')
    conflicts()
    log('host reserved, preflight complete')
    if (OUT/'runs').exists():raise RuntimeError('existing timing evidence')
    log("settle the host with display off before the measurement protocol")
    call("pmset","displaysleepnow")
    time.sleep(60)
    owner()
    power()
    idle_ci()
    conflicts()
    import campaign
    campaign.run_window()

finally:
    for s in (signal.SIGINT,signal.SIGTERM,signal.SIGHUP): signal.signal(s,signal.SIG_IGN)
    if identity:
        try:
            if os.path.samestat(identity,MARKER.stat()) and MARKER.read_text()==message:
                MARKER.unlink()
                log('Burr marker removed')
            else:log('foreign marker present')
        except Exception:traceback.print_exc()
    for name in touched:
        try:
            if labels[name] not in services():
                call('./svc.sh','start',cwd=RUNNERS/name,timeout=40)
            log('restored '+name)
        except Exception:traceback.print_exc()
    if touched:
        for i in range(30):
            if services()==set(labels.values()) and len(pids('Listener'))==5:break
            time.sleep(2)
        log(f'restored services {len(services())}, listeners {len(pids("Listener"))}')
    log('window controller exiting')
