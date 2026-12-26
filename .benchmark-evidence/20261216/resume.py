"""Fresh lockdown after a display interruption. Never pool samples across windows."""
import sys,time,os,subprocess,shutil,json,datetime,hashlib
from pathlib import Path
os.umask(0o077)
root=Path(__file__).resolve().parent
deadline=datetime.datetime.fromisoformat('2026-12-17T07:00:00-05:00').timestamp()
def log(m):
    with (root/'overnight.log').open('a') as out:print(datetime.datetime.now().astimezone().isoformat(),m,file=out)
    print(m,flush=True)
def clean():
    if Path('../split-work/phase3/timing-window-active').exists():raise RuntimeError('marker present')
    p=subprocess.run(['/usr/sbin/lsof','/tmp/dynamis-gpu-benchmark.lock'],text=True,capture_output=True,timeout=25)
    if p.returncode!=1 or p.stdout.strip() or p.stderr.strip():raise RuntimeError('lock unavailable')
    p=subprocess.run(['/usr/bin/pgrep','-f','bin/Runner[.]Worker'],capture_output=True,timeout=10)
    if p.returncode!=1 or p.stderr or p.stdout:raise RuntimeError('CI worker or probe failed')
    listeners=subprocess.check_output(['/usr/bin/pgrep','-f','bin/Runner[.]Listener'],timeout=10).split()
    services=subprocess.check_output(['/bin/launchctl','list'],timeout=15)
    if len(set(listeners))!=5 or services.count(b'actions.runner.')!=5:raise RuntimeError('CI restoration incomplete')
for i in range(5,20):
    if time.time()+1800>=deadline or (root/'STOP').exists():break
    clean()
    log('watching for a quiet host before attempting a fresh window')
    import importlib.util
    spec=importlib.util.spec_from_file_location('idle',Path('../split-work/tools/require_cpu_idle.py'))
    idle=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(idle)
    while time.time()+1800<deadline and not (root/'STOP').exists():
        top,load=idle.sample(5,idle.ancestors())
        log('preflight only '+str(top[0])+' load '+str(load[0]))
        if top[0]['avg_cpu']<=20 and load[0]<=3:break
        time.sleep(20)
    else:break
    clean()
    folder=root.parent/('20261216-timing-'+str(i))
    if folder.exists():raise RuntimeError('existing attempt')
    shutil.copytree(root,folder,ignore=shutil.ignore_patterns('runs','objects','owner2.json','aa-plan.json','diagnostic-plan.json','initial.json','window2.log','overnight.log','overnight.py','__pycache__'))
    art=folder/'e2/artifacts.json'
    artifacts=json.loads(art.read_text())
    for name,h in artifacts.items():
        if hashlib.sha256(Path(name.replace(str(root),str(folder))).read_bytes()).hexdigest()!=h:raise RuntimeError('artifact changed '+name)
    art.write_text(art.read_text().replace(str(root),str(folder)))
    log('preflight '+folder.name)
    cmd=[sys.executable,'../ExpressoInference/scripts/with-benchmark-lock.py','--','/usr/bin/caffeinate','-i','-s',sys.executable,'-B',folder/'window2.py']
    with (folder/'controller.log').open('x') as x:
        result=subprocess.run(cmd,stdout=x,stderr=subprocess.STDOUT)
    log('controller exit '+str(result.returncode)+' '+folder.name)
    report=(folder/'controller.log').read_text()
    clean()
    log('confirmed no marker or lock holder and all five runners restored')
    if not result.returncode:break
    if 'RuntimeError: AC or High Power lost' in report or 'RuntimeError: power' in report:
        log('Power interruption. Restored all services, waiting for stable AC.')
        while time.time()+1800<deadline and not (root/'STOP').exists():
            if 'AC Power' in subprocess.check_output(['pmset','-g','batt'],text=True):break
            time.sleep(30)
        time.sleep(120)
        continue
    if 'RuntimeError: v2 idle failure' in report:
        fails=[json.loads(p.read_text()) for p in (folder/'runs').glob('*/idle.json') if not json.loads(p.read_text())['pass']]
        if not fails or not fails[-1]['tries']:raise RuntimeError('idle probe malfunction')
        log('campaign stopped per v2 '+fails[-1]['verdict']+'; no reuse of pilot or measurements; waiting for a quiet host')
        time.sleep(120)
        continue
    if 'RuntimeError: wake, sleep or battery event' not in report:raise RuntimeError(report[-650:])
    if not list((folder/'runs').glob('*/environment.json')):raise RuntimeError('missing interruption evidence')
    last=max((folder/'runs').glob('*/environment.json'),key=lambda f:f.stat().st_mtime_ns)
    events=json.loads(last.read_text())['events']
    if not events:raise RuntimeError('missing power event')
    log('display or power interrupted window, retaining evidence, waiting 120s for new lockdown')
    time.sleep(120)
else:raise RuntimeError('display interruptions exceeded recovery allowance')
