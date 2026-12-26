"""Run the new-text and same-prompt windows in turn until both finish or the time runs out.

Each turn is one attempt by bench/evaluation/overnight.py, which owns the lock, the CI services and the restoration.
An interrupted window keeps the comparison groups it finished. The other window goes next, then the unfinished one again.
Usage: night.py OUT RETURN_BY [KIT]      Stop early: touch OUT/STOP
KIT defaults to kit-20261218. The drivers are driver-KIT-unseen.py and driver-KIT-repeat.py.
"""
import json,subprocess,sys,time
from datetime import datetime
from pathlib import Path
B=Path(__file__).resolve().parent
out=Path(sys.argv[1]).resolve();back=datetime.fromisoformat(sys.argv[2]);assert back.utcoffset() is not None
kit=sys.argv[3] if len(sys.argv)>3 else 'kit-20261218'
assert all((B/f'driver-{kit}-{k}.py').exists() for k in ('unseen','repeat'))
out.mkdir(mode=0o700);summary=out/'summary.txt';summary.touch()
# Shortest useful window: pilot, tails and two blocks of every llama.cpp comparison.
NEED=dict(unseen=9600,repeat=8400)
todo=['unseen','repeat'];turn=0
def say(text):
    with summary.open('a') as f:f.write(f"[{datetime.now().strftime('%H:%M')}] {text}\n\n")
while todo:
    kind=todo.pop(0);turn+=1
    if time.time()+NEED[kind]>=back.timestamp()-1800:say(f'{kind}: not enough time left');continue
    d=out/f'{turn:02d}-{kind}'
    p=subprocess.Popen([sys.executable,'-B',str(B.parent/'bench/evaluation/overnight.py'),'--driver',str(B/f'driver-{kit}-{kind}.py'),'--out',str(d),'--return-by',sys.argv[2],'--minimum-seconds',str(NEED[kind]),'--attempts','1'],cwd=B.parent)
    while not d.exists() and p.poll() is None:time.sleep(.2)
    if d.exists():(d/'summary.txt').symlink_to(summary)
    while p.poll() is None:
        if (out/'STOP').exists() and d.exists() and not (d/'STOP').exists():(d/'STOP').touch()
        time.sleep(5)
    last=json.loads((d/'history.jsonl').read_text().splitlines()[-1])['state'] if (d/'history.jsonl').exists() else 'never started'
    say(f'{kind} window: {last}')
    if last in ('complete','cutoff'):continue
    if last=='attempts exhausted':todo.append(kind);continue
    sys.exit(f'{kind} stopped with {last}. Nothing further starts until that is understood')
