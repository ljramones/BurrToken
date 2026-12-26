"""Start a companion campaign only after tonight's run has completed in full.

Usage: after-tonight.py PID HISTORY KIT DRIVER CANCEL_FILE LATEST_START_ISO COMMAND...

Waits, without pausing or locking anything, until process PID (tonight's supervisor) has gone. Then it runs COMMAND
in its place only if all of these hold, and otherwise records why and exits without timing anything:
- the last state in tonight's HISTORY is "complete", recorded after the host was released, and its window logged
  "all scheduled comparisons complete";
- the cancel file does not exist and the time is before LATEST_START_ISO;
- the companion KIT matches its manifest, the manifest matches DRIVER, and every pinned artifact is unchanged.
COMMAND is overnight.py, which itself waits for AC power and an untouched Mac, checks that the marker, the lock and
the five CI runners are released, refuses to start without its minimum time, and restores CI when it ends.
"""
import hashlib,json,os,sys,time
from datetime import datetime
from pathlib import Path

pid=int(sys.argv[1]);history,kit,driver,cancel=map(Path,sys.argv[2:6])
latest=datetime.fromisoformat(sys.argv[6]);command=sys.argv[7:]
assert latest.utcoffset() is not None and command
TERMINAL=('complete','cutoff','cancelled','attempts exhausted')
h=lambda p:hashlib.sha256(Path(p).read_bytes()).hexdigest()
def say(x):print(datetime.now().astimezone().isoformat(timespec='seconds'),x,flush=True)
def alive():
    try:os.kill(pid,0)
    except ProcessLookupError:return False
    except PermissionError:return True
    return True
def states():
    if not history.exists():return []
    return [json.loads(l) for l in history.read_text().splitlines() if l.strip()]
def check_kit():
    raw=(kit/'kit.json').read_bytes()
    if hashlib.sha256(raw).hexdigest() not in driver.read_text():sys.exit('driver does not match '+kit.name)
    for f,x in json.loads(raw).items():
        if h(kit/f)!=x:sys.exit('changed kit file '+f)
    for p,x in json.loads((kit/'e2/artifacts.json').read_text()).items():
        if h(p.replace('@KIT@',str(kit)))!=x:sys.exit('changed source or library '+p)

check_kit();say(f'companion kit unchanged; waiting for process {pid} to finish')
ended=None
while alive():
    if cancel.exists():say('cancelled while waiting');sys.exit(0)
    s=states()
    # A finished supervisor exits at once. If its PID is still taken two minutes later, it belongs to someone else.
    if s and s[-1]['state'] in TERMINAL:
        ended=ended or time.monotonic()
        if time.monotonic()-ended>120:break
    time.sleep(60)
s=states()
say('tonight ended: '+(s[-1]['state'] if s else 'no history'))
if cancel.exists():say('cancelled');sys.exit(0)
if not s or s[-1]['state']!='complete' or len(s)<2 or s[-2]['state']!='released':
    sys.exit('tonight did not complete with the host released, so the companion does not start')
window=[x for x in s if x['state']=='starting'][-1]['directory']
progress=history.parent/window/'progress.log'
if not progress.exists() or 'all scheduled comparisons complete' not in progress.read_text():
    sys.exit('tonight completed without every scheduled comparison, so the companion does not start')
if datetime.now().astimezone()>=latest:sys.exit('too late to start the companion')
check_kit();say('starting '+' '.join(command))
os.execv(command[0],command)
