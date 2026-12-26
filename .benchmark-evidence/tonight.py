"""Wait for a start time, check that the frozen kits are unchanged, then run one command in their place.

Usage: tonight.py START_ISO KIT CANCEL_FILE COMMAND...      Cancel before the start: touch CANCEL_FILE
Nothing is paused or locked while it waits. night.py and overnight.py do that after the start.
"""
import hashlib,json,os,sys,time
from datetime import datetime
from pathlib import Path
E=Path(__file__).resolve().parent;start=datetime.fromisoformat(sys.argv[1]);kit,cancel,command=sys.argv[2],Path(sys.argv[3]),sys.argv[4:]
assert start.utcoffset() is not None and command
h=lambda p:hashlib.sha256(Path(p).read_bytes()).hexdigest()
def say(x):print(datetime.now().astimezone().isoformat(timespec='seconds'),x,flush=True)
def check():
    for kind in ('unseen','repeat'):
        K=E/f'{kit}-{kind}'
        if h(K/'kit.json') not in (E/f'driver-{kit}-{kind}.py').read_text():sys.exit('driver does not match '+K.name)
        for f,x in json.loads((K/'kit.json').read_text()).items():
            if h(K/f)!=x:sys.exit('changed kit file '+f)
        for p,x in json.loads((K/'e2/artifacts.json').read_text()).items():
            if h(p.replace('@KIT@',str(K)))!=x:sys.exit('changed source or library '+p)
check();say('kits unchanged, waiting until '+start.isoformat())
while time.time()<start.timestamp():
    if cancel.exists():say('cancelled before the start');sys.exit(0)
    time.sleep(min(10,max(.1,start.timestamp()-time.time())))
check();say('starting '+' '.join(command))
os.execv(command[0],command)
