"""Make the library builds for today's screen from the committed library. See PLAN.md.

Usage: make_arms.py NAME=CHANGES...      for example: make_arms.py A= B=x8a C=x10 D=x8a,x10 E=x8a,x10,x11
"""
import hashlib,io,subprocess,sys,tarfile
from pathlib import Path
HERE=Path(__file__).resolve().parent
REPO=HERE.parents[2]/'split-work/scratch/burr-encoder'
BASE='9db49c2af1a5163e83aca244e838001726adad83'
SRC='src/main/java/org/dynamisengine/burr'
# Source hashes of the reviewed patches, from Codex's handoff. They prove these edits are the same changes.
REVIEWED={'':'7bb85b63601f1251fa2ed64903354da2b432b6e22128650012b7541a0bacd80c',
    'x8a':'bbd4037caf58fc4faa5a16a8bb1b81de68c648b1c64270f3327d5239a874bfe9',
    'x10':'b0a05d83733909e086238352ace4b694b6a16d11c37c29aa930b36ad6d253432',
    'x8a,x10':'933a3260060bd3f8b0ef0567afba8cd58911a3adba26e94359ca4a5a8ba48802'}
EDITS=dict(
x8a=[('''        out[size + 1] = (int) (ids >>> 20) & 0xfffff;
        out[size + 2] = (int) (ids >>> 40) & 0xfffff;
        int count = (int) (ids >>> 60);
''','''        int count = (int) (ids >>> 60);
        if (count == 1) return size + 1;
        out[size + 1] = (int) (ids >>> 20) & 0xfffff;
        out[size + 2] = (int) (ids >>> 40) & 0xfffff;
''')],
x10=[('''        long high = (long) LONG.get(b, start + 8) & KEEP_HIGH[length] | (long) length << 56;
''','''        long high = (long) length << 56;
        if (length > 8) high |= (long) LONG.get(b, start + 8) & KEEP_HIGH[length];
''')],
x11=[('''    private final int[][] longIds;
''','''    private final int[][] longIds;
    // Without that memory, long pieces of the text being encoded. Two longs each: where the piece is in the input with
    // its length, then where its IDs are in the output with their count. Made for the first one and reset for each text.
    private long[] places;
    private boolean placed;
'''),('''        heap = new long[0];
        size = 0;
''','''        heap = new long[0];
        places = null;
        size = 0;
'''),('''        room(n);
        size = pieces(input, n, output, size);
''','''        room(n);
        if (placed) {
            Arrays.fill(places, 0);
            placed = false;
        }
        size = pieces(input, n, output, size);
'''),('''        int slot = (int) (hash >>> 52);
        byte[] key = longKeys == null ? null : longKeys[slot];
''','''        if (longKeys == null) return repeatedPiece(b, start, end, hash, out, size);
        int slot = (int) (hash >>> 52);
        byte[] key = longKeys[slot];
'''),('''        if (longKeys != null && end - start <= 256) {
''','''        if (end - start <= 256) {
'''),('''    private static long hashRange(byte[] b, int start, int end) {
''','''    /** Merge a long piece, or copy the IDs of an equal one earlier in this text. Those IDs never change once written. */
    private int repeatedPiece(byte[] b, int start, int end, long hash, int[] out, int size) {
        int length = end - start, shift = Math.min(63, recentShift + 3), slot = (int) (hash >>> shift) << 1;
        if (places == null) places = new long[2 << 64 - shift];
        long piece = places[slot], ids = places[slot + 1];
        int first = (int) (piece >>> 32), count = (int) ids;
        if ((int) piece == length && Arrays.equals(b, first, first + length, b, start, end)) {
            System.arraycopy(out, (int) (ids >>> 32), out, size, count);
            return size + count;
        }
        count = merge(b, start, end, out, size);
        places[slot] = (long) start << 32 | length;
        places[slot + 1] = (long) size << 32 | count;
        placed = true;
        return size + count;
    }

    private static long hashRange(byte[] b, int start, int end) {
''')])
# X12: most pieces are one token, so look at their first place in the vocabulary before the recent table. The per-call
# table then holds only the rest and shrinks. X13: size the output for usual text and check the room once per window.
EDITS['x12']=[('''        long hash = hash(low, high);
        int slot = (int) (hash >>> recentShift) << 2;
        long[] recent = this.recent;
''','''        long hash = hash(low, high);
        // Most pieces are one token and sit at their first place in the vocabulary.
        long[] table = vocabulary.table;
        int home = (int) (hash >>> vocabulary.shift) << 2;
        if (table[home] == low && table[home + 1] == high) {
            out[size] = (int) table[home + 2];
            return size + 1;
        }
        int slot = (int) (hash >>> recentShift) << 2;
        long[] recent = this.recent;
''')]
EDITS['x13']=[('''        room(n);
''','''        room(n / 3 + WINDOW);
'''),('''    /** Every byte gives at most one ID, and a short piece writes up to six before it knows its count. */
    private void room(int ids) {
        int needed = Math.addExact(size, ids + 8);
        if (output.length < needed) output = Arrays.copyOf(output, size == 0 ? needed : Math.max(needed, size + (size >>> 1)));
    }
''','''    /** Every byte gives at most one ID, and a short piece writes up to six before it knows its count. */
    private int[] room(int ids) {
        int needed = Math.addExact(size, ids + 8);
        if (output.length < needed) output = Arrays.copyOf(output, size == 0 ? needed : Math.max(needed, size + (size >>> 1)));
        return output;
    }

    private int[] more(int size, int ids) {
        this.size = size;
        return room(ids);
    }
'''),('''        while (base < n) {
            // Every window opens''','''        while (base < n) {
            if (out.length - size < WINDOW + 8) out = more(size, WINDOW);
            // Every window opens'''),('''            int end = pieceEnd(b, base, n, (long) LONG.get(b, base));
            size = piece(''','''            int end = pieceEnd(b, base, n, (long) LONG.get(b, base));
            if (out.length - size < end - base + 8) out = more(size, end - base);
            size = piece('''),('''    private static final int SHORT = 15, PAD = 192,''','''    private static final int SHORT = 15, PAD = 192, WINDOW = 64,''')]
# X12 for the forgetting call only. A remembering encoder finds nearly every piece in its recent table.
EDITS['x12f']=[(EDITS['x12'][0][0],EDITS['x12'][0][1].replace('''        // Most pieces are one token and sit at their first place in the vocabulary.
        long[] table = vocabulary.table;
        int home = (int) (hash >>> vocabulary.shift) << 2;
        if (table[home] == low && table[home + 1] == high) {
            out[size] = (int) table[home + 2];
            return size + 1;
        }
''','''        if (longKeys == null) {
            // Nothing is remembered yet. Most pieces are one token and sit at their first place in the vocabulary.
            long[] table = vocabulary.table;
            int home = (int) (hash >>> vocabulary.shift) << 2;
            if (table[home] == low && table[home + 1] == high) {
                out[size] = (int) table[home + 2];
                return size + 1;
            }
        }
'''))]
# Per-call table sizes that go with X12. A request has about one piece outside the vocabulary per 45 characters.
TABLES={'t6':(6,'recentShift + 1'),'t5':(5,'recentShift + 2'),'t4':(4,'recentShift + 3')}
java=subprocess.check_output(['/usr/libexec/java_home','-v','25'],text=True).strip()
archive=subprocess.check_output(['git','-C',str(REPO),'archive',BASE])
for arg in sys.argv[1:]:
    name,changes=arg.split('=');home=HERE/'arms'/name;home.mkdir(parents=True)
    with tarfile.open(fileobj=io.BytesIO(archive)) as t:t.extractall(home/'library',filter='data')
    p=home/'library'/SRC/'PackedEncoder.java';text=p.read_text()
    for change in filter(None,changes.split(',')):
        if change in TABLES:
            drop,places=TABLES[change];text=text.replace('recentShift + 3',places)
            q=home/'library'/SRC/'Tokenizer.java';t=q.read_text();assert t.count('length >>> 3')==1
            q.write_text(t.replace('length >>> 3',f'length >>> {drop}'));continue
        for old,new in EDITS[change]:
            assert text.count(old)==1,(name,change,text.count(old),old[:70]);text=text.replace(old,new)
    p.write_text(text);digest=hashlib.sha256(p.read_bytes()).hexdigest()
    assert REVIEWED.get(changes,digest)==digest,'not the reviewed change: '+arg
    sources=sorted(map(str,(home/'library'/SRC).glob('*.java')))
    subprocess.run([java+'/bin/javac','-proc:none','--release','25','--add-modules','jdk.incubator.vector','-encoding','UTF-8','-d',str(home/'classes'),*sources],check=True,stderr=subprocess.DEVNULL)
    print(name,changes or 'as committed','matches the review' if changes in REVIEWED else 'new',digest[:16])
