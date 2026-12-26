"""Plain-language progress summaries. Runs between timed processes and never influences the schedule."""
from datetime import datetime
import review

NAMES = {'RELEASE': '1.1.0', 'LENIENT': 'new String', 'STRICT': 'strict UTF-8', 'DIRECT': 'UTF-8 bytes', 'NATIVE': 'llama.cpp', 'REFERENCE': 'Burr 0.1.0', 'DEFAULT': 'X13 proto', 'DEFAULTSCALAR': 'Burr scalar', 'KEEP': 'Burr keeping', 'START': 'Burr 9 a.m.',
         'HISTORICAL': 'EI original', 'JTOKKIT': 'JTokkit', 'TIKTOKEN': 'tiktoken', 'HUGGINGFACE': 'Hugging Face',
         'GIGATOKEN': 'Gigatoken', 'TUETOKEN': 'tuetoken'}


def workload_name(w):
    depth, kind = w.split('-')
    return f"{int(depth) // 1024}K {'same prompt' if kind == 'repeat' else 'new text'}"


def duration(us):
    return f'{us / 1000:.2f} ms' if us >= 1000 else f'{us:.0f} us'


def noise_pct(aa):
    """Largest difference seen when the same build was timed against itself."""
    s = review.summarize(aa)
    return 100 * max(map(abs, s['sequence_us'])) / s['a_us']


def compare(key, rows, aa):
    """Call a difference clear only if every block agrees on the direction and it exceeds the same-build noise."""
    _, depth, kind, a, b = key.split('-')
    s = review.summarize(rows)
    pct = 100 * s['signed_us'] / s['a_us']
    noise = noise_pct(aa)
    agree = all(x > 0 for x in s['sequence_us']) or all(x < 0 for x in s['sequence_us'])
    verdict = 'clear' if agree and abs(pct) > noise else 'too close to call'
    size = f"{s['ratio']:.1f}x faster" if s['ratio'] >= 2 else f"{abs(pct):.1f}% {'faster' if pct > 0 else 'slower'}"
    return (f"  {workload_name(depth + '-' + kind):<14} {NAMES[b]:<12} {duration(s['b_us']):>8}  vs  {NAMES[a]:<10} {duration(s['a_us']):>8}"
            f"   {size:<14} (noise {noise:.1f}%, {verdict})")


def write(folder, title, lines):
    text = f"[{datetime.now().strftime('%H:%M')}] {title}\n" + '\n'.join(lines) + '\n\n'
    with (folder.parent / 'summary.txt').open('a') as out:
        out.write(text)


def safely(log, action):
    """A summary problem must never end a measurement window."""
    try:
        action()
    except Exception as error:
        log('summary skipped ' + repr(error)[:200])
