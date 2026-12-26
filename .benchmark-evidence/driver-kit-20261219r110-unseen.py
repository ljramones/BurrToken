"""Window driver for bench/evaluation/overnight.py. Copies the frozen kit into a fresh window and becomes its controller."""
import argparse,hashlib,json,os,shutil,sys
from pathlib import Path

KIT=Path(__file__).resolve().parent/'kit-20261219r110-unseen'
MANIFEST='c420526a2615d287c95b799981b3ed268e4c6bb1ab543526e9eaab2a948da7f3'
p=argparse.ArgumentParser()
p.add_argument('--out',type=Path,required=True)
p.add_argument('--cutoff',type=float,required=True)
a=p.parse_args()
os.umask(0o077)
out=a.out.resolve(strict=True)
raw=(KIT/'kit.json').read_bytes()
if hashlib.sha256(raw).hexdigest()!=MANIFEST:raise SystemExit('kit manifest changed')
files=json.loads(raw)
for name,h in files.items():
    (out/name).parent.mkdir(parents=True,exist_ok=True)
    shutil.copy(KIT/name,out/name)
    if hashlib.sha256((out/name).read_bytes()).hexdigest()!=h:raise SystemExit('kit file changed '+name)
art=out/'e2/artifacts.json'
art.write_text(art.read_text().replace('@KIT@',str(out)))
os.execv(sys.executable,[sys.executable,'-B',str(out/'window2.py'),str(a.cutoff)])
