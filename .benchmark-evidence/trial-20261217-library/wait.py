"""X14 on top of build K: pieces that need merging wait, merge side by side, and join the result at the end."""
import sys
from pathlib import Path
F=Path(sys.argv[1])/'src/main/java/org/dynamisengine/burr';p=F/'PackedEncoder.java';s=p.read_text()
def sub(a,b,n=1):
    global s
    assert s.count(a)==n,(s.count(a),a[:90]);s=s.replace(a,b)
def cut(a,z,new):
    """Replace from the first text up to, not including, the second."""
    global s
    assert s.count(a)==1,(s.count(a),a[:90]);i=s.index(a);j=s.index(z,i+len(a));s=s[:i]+new+s[j:]
# Fields
cut('''    // Without that memory, long pieces of the text being encoded.''','''    private long[] planes''','''    // Without that memory, long pieces of the text being encoded. Two longs each: where the piece is in the input with
    // its length, then its number among the merged pieces. Made for the first one and reset for each text.
    private long[] places;
    private boolean placed;
    // Pieces that need merging. They wait until the text ends or the queue is full, then merge side by side, because
    // one merge alone mostly waits for its own last step. Each has a number, its IDs go to the pool, and the output
    // holds a place for it that the result fills in.
    private long[] waiting = new long[0];
    private int[] slots = new int[0];
    private int queue, waitingBytes;
    private long[] spans = new long[0], gaps = new long[0];
    private int[] pool = new int[0];
    private int merged, filled, holes;
    private final int[] lanePiece = new int[LANES], laneBlocks = new int[LANES];
    private final long[] laneLive = new long[LANES];
    private int[] parts = new int[0], order = new int[0];
    private int upcoming, busy;
''')
sub('''    private int[] parts = new int[64], ranks = new int[64];
    private int[] previous''','''    private int[] chain = new int[0];
    private int[] previous''')
sub('''SMALL_MERGE = 62, TIE = 7;''','''SMALL_MERGE = 62, TIE = 7;
    /** Pieces merged side by side, and how many may wait. A lane is 64 ints, one for each byte and an edge on either side. */
    private static final int LANES = 3, WAITING = 256;''')
sub('''        parts = new int[64];
        ranks = new int[64];
        previous = next = new int[0];
''','''        chain = previous = next = parts = order = pool = slots = new int[0];
        waiting = spans = gaps = new long[0];
''')
sub('''    void begin() { size = 0; }''','''    void begin() { size = merged = filled = holes = 0; }''')
sub('''    int[] result() { return Arrays.copyOf(output, size); }
''','''    int[] result() {
        if (holes == 0) return Arrays.copyOf(output, size);
        int total = size - holes;
        for (int i = 0; i < holes; i++) total += (int) spans[(int) gaps[i]];
        int[] ids = new int[total];
        int from = 0, to = 0;
        for (int i = 0; i < holes; i++) {
            int hole = (int) (gaps[i] >>> 32), plain = hole - from;
            long span = spans[(int) gaps[i]];
            copy(output, from, ids, to, plain);
            to += plain;
            from = hole + 1;
            int count = (int) span;
            copy(pool, (int) (span >>> 32), ids, to, count);
            to += count;
        }
        System.arraycopy(output, from, ids, to, size - from);
        return ids;
    }

    /** Copy a few ints. With room to spare it copies whole blocks, because what follows is written later. */
    private static void copy(int[] from, int at, int[] to, int start, int count) {
        if (Math.min(from.length - at, to.length - start) < count + 4) {
            System.arraycopy(from, at, to, start, count);
            return;
        }
        for (int k = 0; k < count; k += 4) {
            to[start + k] = from[at + k];
            to[start + k + 1] = from[at + k + 1];
            to[start + k + 2] = from[at + k + 2];
            to[start + k + 3] = from[at + k + 3];
        }
    }
''')
# The output field is current after pieces(), because more() updates it.
sub('''        size = pieces(input, n, output, size);
        return true;
''','''        size = pieces(input, n, output, size);
        mergeWaiting(input);
        return true;
''')
# A known piece whose IDs are still to come
sub('''            out[size + 5] = (int) (ids >>> 40) & 0xfffff;
        }
        return size + count;
''','''            out[size + 5] = (int) (ids >>> 40) & 0xfffff;
        }
        if (count == 0) {
            hole(size, (int) ids);
            return size + 1;
        }
        return size + count;
''')
sub('    private static int emit(','    private int emit(')
cut('''        int count = 1, id = vocabulary.shortPiece(low, high, hash);''','''    /** Where a new recent piece goes.''','''        int id = vocabulary.shortPiece(low, high, hash), slot = place(hash);
        recent[slot] = low;
        recent[slot + 1] = high;
        if (id >= 0) {
            out[size] = id;
            recent[slot + 2] = 1L << 60 | id;
            if (words != null) words.add(low, high, hash, 1L << 60 | id, 0);
            return size + 1;
        }
        // No count yet, only its number. A repeat before the merge finds that and leaves another place.
        hole(size, recent[slot + 2] = later(b, start, end - start, slot));
        return size + 1;
    }

    /** Queue a piece of up to 61 bytes for merging and return its number in this request. */
    private int later(byte[] b, int start, int length, int slot) {
        if (queue == WAITING) mergeWaiting(b);
        if (queue == waiting.length) {
            waiting = Arrays.copyOf(waiting, WAITING);
            slots = Arrays.copyOf(slots, WAITING);
        }
        waiting[queue] = (long) start << 32 | length;
        slots[queue] = slot;
        waitingBytes += length;
        return merged + queue++;
    }

    /** The output holds a place at {@code size} for the IDs of a merged piece. */
    private void hole(int size, long number) {
        if (holes == gaps.length) gaps = Arrays.copyOf(gaps, Math.max(512, 2 * holes));
        gaps[holes++] = (long) size << 32 | number;
    }

''')
cut('''            count = longerPiece(b, start, end, out, size) - size;
            words.add(k0''','''    private int longerPiece(''','''            return longerPiece(b, start, end, out, size);
        }
        return size + count;
    }

''')
cut('''        int count = merge(b, start, end, out, size);
        if (end - start <= 256) {''','''    private static long hashRange(''','''        if (end - start < SMALL_MERGE) {
            hole(size, later(b, start, end - start, -1));
            return size + 1;
        }
        int count = mergeLong(b, start, end - start, out, size);
        if (end - start <= 256) {
            longKeys[slot] = Arrays.copyOfRange(b, start, end);
            longIds[slot] = Arrays.copyOfRange(out, size, size + count);
        }
        return size + count;
    }

    /** Merge a long piece, or leave a place for the IDs of an equal one earlier in this text. */
    private int repeatedPiece(byte[] b, int start, int end, long hash, int[] out, int size) {
        int length = end - start, shift = Math.min(63, recentShift + 1), slot = (int) (hash >>> shift) << 1;
        if (length >= SMALL_MERGE) return size + mergeLong(b, start, length, out, size);
        if (places == null) places = new long[2 << 64 - shift];
        long piece = places[slot];
        int first = (int) (piece >>> 32);
        if ((int) piece != length || !Arrays.equals(b, first, first + length, b, start, end)) {
            places[slot] = (long) start << 32 | length;
            places[slot + 1] = later(b, start, length, -1);
            placed = true;
        }
        hole(size, places[slot + 1]);
        return size + 1;
    }

''')
cut('''    /** Byte-pair merging by rank, then leftmost. Returns the ID count written at {@code size}. */''','''    private int mergeLong(''','''    /** Merge every waiting piece, then remember the IDs. */
    private void mergeWaiting(byte[] b) {
        if (queue == 0) return;
        if (spans.length < merged + queue) spans = Arrays.copyOf(spans, Math.max(merged + queue, 2 * spans.length));
        if (pool.length < filled + waitingBytes) pool = Arrays.copyOf(pool, Math.max(filled + waitingBytes, 2 * pool.length));
        if (order.length == 0) {
            order = new int[LANES << 6];
            parts = new int[LANES << 6];
            // A lane without a piece must show nothing to merge. A finished one already does.
            Arrays.fill(order, Integer.MAX_VALUE);
        }
        upcoming = busy = 0;
        for (int lane = 0; lane < LANES; lane++) {
            lanePiece[lane] = -1;
            laneBlocks[lane] = 0;
            fillLane(b, lane);
        }
        // Each lane has its own copy of the step, so the processor does not make one wait for another.
        while (busy > 0) {
            step(b, 0);
            step(b, 1);
            step(b, 2);
        }
        for (int i = 0; i < queue; i++) remember(b, i);
        merged += queue;
        queue = waitingBytes = 0;
    }

    private void fillLane(byte[] b, int lane) {
        if (upcoming == queue) return;
        int piece = upcoming++, start = (int) (waiting[piece] >>> 32), n = (int) waiting[piece], base = lane << 6;
        int[] parts = this.parts, order = this.order, single = vocabulary.single, bytePairs = vocabulary.bytePairs;
        // Parts stay at their first byte, counted from 1. Set bits mark live parts, with an edge on either side that no
        // rule joins, so each step does the same work whatever it finds.
        int blocks = n + 16 & -16, left = b[start] & 255;
        Arrays.fill(order, base, base + blocks, Integer.MAX_VALUE);
        parts[base] = parts[base + n + 1] = EDGE;
        parts[base + 1] = single[left];
        for (int i = 2; i <= n; i++) {
            int right = b[start + i - 1] & 255;
            parts[base + i] = single[right];
            order[base + i - 1] = bytePairs[left << 8 | right] << 6 | i - 1;
            left = right;
        }
        laneLive[lane] = -1L >>> 62 - n;
        laneBlocks[lane] = blocks;
        lanePiece[lane] = piece;
        busy++;
    }

    /** One merge in one lane, by rank and then leftmost. A finished lane takes the next waiting piece. */
    private void step(byte[] b, int lane) {
        int[] order = this.order;
        int base = lane << 6, best = least(order, base), blocks = laneBlocks[lane];
        if (blocks > 16) best = least(order, base, blocks, best);
        if (best >= NONE << 6) {
            if (lanePiece[lane] >= 0) finish(b, lane);
            return;
        }
        int[] parts = this.parts;
        int at = best & 63, id = best >>> 6 + TIE;
        long live = laneLive[lane], after = live & -2L << at;
        int gone = Long.numberOfTrailingZeros(after);
        live ^= 1L << gone;
        laneLive[lane] = live;
        after &= after - 1;
        int previous = 63 - Long.numberOfLeadingZeros(live & (1L << at) - 1), next = Long.numberOfTrailingZeros(after);
        parts[base + at] = id;
        order[base + gone] = Integer.MAX_VALUE;
        order[base + at] = vocabulary.rank(id, parts[base + next]) << 6 | at;
        order[base + previous] = vocabulary.rank(parts[base + previous], id) << 6 | previous;
    }

    private void finish(byte[] b, int lane) {
        int base = lane << 6, at = filled;
        long live = laneLive[lane];
        // Without the two edges.
        for (live = live & live - 1 & ~Long.highestOneBit(live); live != 0; live &= live - 1) {
            pool[at++] = parts[base + Long.numberOfTrailingZeros(live)];
        }
        spans[merged + lanePiece[lane]] = (long) filled << 32 | at - filled;
        filled = at;
        lanePiece[lane] = -1;
        busy--;
        fillLane(b, lane);
    }

    private int least(int[] v, int i) { return vector ? VectorPlanes.least(v, i) : leastOf(v, i); }

    private int least(int[] v, int base, int blocks, int best) {
        for (int i = 16; i < blocks; i += 16) best = Math.min(best, least(v, base + i));
        return best;
    }

    private static int leastOf(int[] v, int i) {
        int a = Math.min(Math.min(v[i], v[i + 1]), Math.min(v[i + 2], v[i + 3]));
        int b = Math.min(Math.min(v[i + 4], v[i + 5]), Math.min(v[i + 6], v[i + 7]));
        int c = Math.min(Math.min(v[i + 8], v[i + 9]), Math.min(v[i + 10], v[i + 11]));
        int d = Math.min(Math.min(v[i + 12], v[i + 13]), Math.min(v[i + 14], v[i + 15]));
        return Math.min(Math.min(a, b), Math.min(c, d));
    }

    /** Put the IDs of a merged piece where the next equal one is found. */
    private void remember(byte[] b, int i) {
        int start = (int) (waiting[i] >>> 32), length = (int) waiting[i], slot = slots[i], number = merged + i;
        int at = (int) (spans[number] >>> 32), count = (int) spans[number];
        if (slot >= 0) {
            long low = (long) LONG.get(b, start) & KEEP_LOW[length];
            long high = (long) LONG.get(b, start + 8) & KEEP_HIGH[length] | (long) length << 56;
            boolean still = recent[slot] == low && recent[slot + 1] == high;
            if (count > 6) {
                // Too many IDs for an entry.
                if (still) recent[slot] = recent[slot + 1] = 0;
                return;
            }
            long first = (long) count << 60, second = 0;
            for (int k = 0; k < count; k++) {
                if (k < 3) first |= (long) pool[at + k] << 20 * k;
                else second |= (long) pool[at + k] << 20 * (k - 3);
            }
            if (still) {
                recent[slot + 2] = first;
                recent[slot + 3] = second;
            }
            if (words != null) words.add(low, high, hash(low, high), first, second);
        } else if (longKeys != null) {
            int place = (int) (hashRange(b, start, start + length) >>> 52);
            longKeys[place] = Arrays.copyOfRange(b, start, start + length);
            longIds[place] = Arrays.copyOfRange(pool, at, at + count);
            if (words != null && length <= 2 * SHORT + 1) {
                long k0 = (long) LONG.get(b, start), k1 = (long) LONG.get(b, start + 8);
                long k2 = (long) LONG.get(b, start + 16) & KEEP_LOW[length - 16];
                long k3 = (long) LONG.get(b, start + 24) & KEEP_HIGH[length - 16] | (long) length << 56;
                words.add(k0, k1, k2, k3, WordTable.hash(k0, k1, k2, k3), pool, at, count);
            }
        }
    }

    /** The same merging for a piece of 62 bytes or more, with a heap. Returns the ID count written at {@code size}. */
''')
sub('''        int[] ids = parts.length < n ? parts = new int[n] : parts;
        if (ranks.length < n) ranks = new int[n];
''','''        int[] ids = chain.length < n ? chain = new int[n] : chain;
''')
p.write_text(s)
v=F/'VectorPlanes.java';t=v.read_text()
a='''    private static IntVector load(long[] planes, int at) {'''
assert t.count(a)==1
t=t.replace(a,'''    /** The least of 16 ints. */
    static int least(int[] v, int i) {
        var a = IntVector.fromArray(INTS, v, i).min(IntVector.fromArray(INTS, v, i + 4));
        var b = IntVector.fromArray(INTS, v, i + 8).min(IntVector.fromArray(INTS, v, i + 12));
        return a.min(b).reduceLanes(MIN);
    }

'''+a)
k='import static jdk.incubator.vector.VectorOperators.XOR;';assert t.count(k)==1
t=t.replace('import static jdk.incubator.vector.VectorOperators.LSHR;','import static jdk.incubator.vector.VectorOperators.LSHR;\nimport static jdk.incubator.vector.VectorOperators.MIN;')
v.write_text(t)
