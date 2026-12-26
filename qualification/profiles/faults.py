# Plant one fault at a time in a copy of the branch, build it, and run the llama.cpp checks. Every fault must be caught.
import subprocess, shutil, sys, pathlib, re
# Usage: python3 -I faults.py <work dir> <oracle dir> <Qwen3 GGUF>. The work dir is scratch space; the oracle dir holds
# all.hex and the outputs of any, dec and attr, named as in check-all.sh.
import os
W = pathlib.Path(__file__).resolve().parents[2]
S, F = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
M = pathlib.Path(os.path.expanduser('~/.cache/expresso-oracle/llama.cpp-1579b0254527/src/models'))
Q = pathlib.Path(sys.argv[3])
B = 'src/main/java/org/dynamisengine/burr/'
FAULTS = [
    ('GPT-2 digits in threes', B + 'Profile.java', r'| ?\\p{N}+| ?[^', r'| ?\\p{N}{1,3}| ?[^'),
    ('contractions any case (fast)', B + 'PackedEncoder.java', "if (x == 's' || x == 't' || x == 'm' || x == 'd') return p + 2;", "if ((x | 32) == 's' || x == 't' || x == 'm' || x == 'd') return p + 2;"),
    ('space not joined to next word (window)', B + 'PackedEncoder.java', 'long attached = runs & spaces << 1;', 'long attached = 0;'),
    ('SmolLM2 digits not cut (window)', B + 'PackedEncoder.java', 'if (digitsAlone) start |= digits | digits << 1;', ''),
    ('missing bytes sent to packed path', B + 'GeneralEncoder.java', 'if (!anyMissing) return false;', 'if (true) return false;'),
    ('</s> not promoted by name', B + 'GeneralEncoder.java', '"<|endoftext|>", "</s>", "<|eom_id|>"', '"<|endoftext|>", "<|eom_id|>"'),
    ('SmolLM2 tidies spaces on decode', B + 'Profile.java', '"smollm", new Profile("smollm", false, false,', '"smollm", new Profile("smollm", false, true,'),
    ('merge ties go right', B + 'GeneralEncoder.java', 'Long.compare(a[0], b[0]) : Long.compare(a[1], b[1])', 'Long.compare(a[0], b[0]) : Long.compare(b[1], a[1])'),
    ('white run keeps its last space', B + 'PackedEncoder.java', 'return edge || count == 1 ? i : last;', 'return i;'),
]
CHECKS = [
    ('gguf', M / 'ggml-vocab-gpt-2.gguf', 'all.hex', 'all-gpt-2-0.oracle', 'all-gpt-2-1.oracle'),
    ('gguf', F / 'ggml-vocab-smollm2.gguf', 'all.hex', 'all-smollm2-0.oracle', 'all-smollm2-1.oracle'),
    ('gguf', Q, 'all.hex', 'real-qwen3-0.oracle', 'real-qwen3-1.oracle'),
    ('attrs', Q, 'qwen3.attr'),
    ('decode', F / 'ggml-vocab-smollm2.gguf', 'all-smollm2-1.oracle', 'all-smollm2-1.dec0', 'all-smollm2-1.dec1'),
    ('fuzz', M / 'ggml-vocab-gpt-2.gguf', '30000', '7'),
    ('fuzz', M / 'ggml-vocab-gpt-2.gguf', '4000', '8', 'long'),
    ('fuzz', F / 'ggml-vocab-smollm2.gguf', '30000', '9'),
    ('fuzz', F / 'ggml-vocab-smollm2.gguf', '4000', '10', 'long'),
]
caught = 0
for name, path, old, new in FAULTS:
    root = S / 'fault'
    shutil.rmtree(root, ignore_errors=True)
    shutil.copytree(W, root, ignore=shutil.ignore_patterns('target', '.git', 'qualification', 'docs', 'bench'))
    target = root / path
    text = target.read_text()
    assert text.count(old) == 1, (name, text.count(old))
    target.write_text(text.replace(old, new))
    cls = root / 'cls'
    sources = [str(p) for p in (root / 'src/main/java').rglob('*.java')]
    subprocess.run(['javac', '--release', '25', '--add-modules', 'jdk.incubator.vector', '-nowarn', '-d', str(cls), *sources], check=True, capture_output=True)
    subprocess.run(['javac', '--release', '25', '-cp', str(cls), '-d', str(root / 'check'), str(W / 'qualification/profiles/ProfileCheck.java')], check=True, capture_output=True)
    found = []
    for check in CHECKS:
        args = ['java', '-Xss8m', '--add-modules', 'jdk.incubator.vector', '-cp', f'{cls}:{root / "check"}', 'org.dynamisengine.burr.ProfileCheck', check[0], *map(str, check[1:])]
        run = subprocess.run(args, cwd=F, capture_output=True, text=True)
        out = run.stdout + run.stderr
        bad = [int(x) for x in re.findall(r'(?:differ|differs)=(\d+)', out)]
        if run.returncode != 0 or any(bad):
            found.append(f'{check[0]} {pathlib.Path(check[1]).name}: ' + ('crash' if run.returncode else ' '.join(re.findall(r'\w+=\d+', out.splitlines()[-1]))))
    tests = subprocess.run(['mvn', '-q', '-o', 'test'], cwd=root, capture_output=True, text=True)
    if tests.returncode != 0:
        failed = sorted(set(re.findall(r'ProfileTest\.(\w+)|TokenizerTest\.(\w+)|EncoderTest\.(\w+)', tests.stdout)))
        names = sorted({next(x for x in f if x) for f in failed} - {'java'})
        found.append('unit tests: ' + ', '.join(names))
    caught += bool(found)
    print(('CAUGHT ' if found else 'MISSED ') + name + ('\n    ' + '\n    '.join(found) if found else ''), flush=True)
print(f'{caught} of {len(FAULTS)} planted faults caught')
