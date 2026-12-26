from pathlib import Path
import difflib,shutil
root=Path('src/main/java/org/dynamisengine/burrtoken')
file=root/'PackedEncoder.java'
a=(Path('pristine')/file).read_text()
b=a
for after,call in [('void append(int id) {','Trace.control(id);'),('private int piece(byte[] b, int start, int end, int[] out, int size) {','Trace.ordinary(b, start, end);')]:
    assert b.count(after)==1
    b=b.replace(after,after+'\n        '+call)
(Path('research')/file).write_text(b)
shutil.copyfile('package/Trace.java',Path('research')/root/'Trace.java')
diff=[]
for f in (file,root/'Trace.java'):
    clean=Path('pristine')/f
    diff.extend(difflib.unified_diff(clean.read_text().splitlines(True) if clean.exists() else [],
        (Path('research')/f).read_text().splitlines(True),'a/'+str(f) if clean.exists() else '/dev/null','b/'+str(f)))
Path('package/instrumentation.patch').write_text(''.join(diff))
