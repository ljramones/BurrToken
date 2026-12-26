"""Wait for a start time, check that one frozen kit and its driver are unchanged, then run one command in their place.

Usage: start-at.py START_ISO KIT_DIR DRIVER CANCEL_FILE COMMAND...      Cancel before the start: touch CANCEL_FILE
tonight.py does the same for a pair of kits (unseen and repeat). Nothing is paused or locked while it waits.
"""
import hashlib,json,os,sys,time
from datetime import datetime
from pathlib import Path
start=datetime.fromisoformat(sys.argv[1]);K,driver,cancel,command=Path(sys.argv[2]),Path(sys.argv[3]),Path(sys.argv[4]),sys.argv[5:]
assert start.utcoffset() is not None and command
h=lambda p:hashlib.sha256(Path(p).read_bytes()).hexdigest()
def say(x):print(datetime.now().astimezone().isoformat(timespec='seconds'),x,flush=True)
def check():
    if h(K/'kit.json') not in driver.read_text():sys.exit('driver does not match '+K.name)
    for f,x in json.loads((K/'kit.json').read_text()).items():
        if h(K/f)!=x:sys.exit('changed kit file '+f)
    for p,x in json.loads((K/'e2/artifacts.json').read_text()).items():
        if h(p.replace('@KIT@',str(K)))!=x:sys.exit('changed source or library '+p)
check();say(K.name+' unchanged, waiting until '+start.isoformat())
while time.time()<start.timestamp():
    if cancel.exists():say('cancelled before the start');sys.exit(0)
    time.sleep(min(10,max(.1,start.timestamp()-time.time())))
check();say('starting '+' '.join(command))
os.execv(command[0],command)
