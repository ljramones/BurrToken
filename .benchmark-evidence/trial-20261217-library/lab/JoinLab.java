package org.dynamisengine.burr;

import java.io.*;
import java.lang.invoke.*;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Merging alone, on the pieces that really reach it. Usage: JoinLab KIT ID DOCS */
public class JoinLab {
    static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    static final long MIX = 0x9e3779b97f4a7c15L, SECOND = 0xff51afd7ed558ccdL;
    static final int TIE = 7, NONE = (1 << 17 + TIE) - 1, ID = (1 << 17) - 1;
    static final long[] KEEP = new long[9];
    static { for (int n = 1; n <= 8; n++) KEEP[n] = -1L >>> (64 - 8 * n); }

    static final class Direct {
        final PackedEncoder.Vocabulary v;
        final long[] tokens = new long[1 << 19];
        static final int SHIFT = 45;
        final long[] lows, highs;
        /** Order of the last merge that made each token above the ID of its right or left part. Zero order for one byte. */
        final long[] rightOf, leftOf;
        final long[] longStarts = new long[1 << 11];
        int unreachable, unsorted, longTokens;

        Direct(PackedEncoder.Vocabulary v, int size, java.util.function.IntFunction<byte[]> bytes) {
            this.v = v;
            lows = new long[size]; highs = new long[size]; rightOf = new long[size]; leftOf = new long[size];
            for (int id = 0; id < size; id++) {
                byte[] raw = bytes.apply(id);
                if (raw.length == 0) continue;
                byte[] b = Arrays.copyOf(raw, raw.length + 16);
                if (raw.length > 1) {
                    if (!history(id, raw)) { unreachable++; continue; }
                }
                if (raw.length > 15) {
                    longTokens++;
                    long h = start((long) LONG.get(b, 0), (long) LONG.get(b, 8));
                    longStarts[(int) (h >>> 53)] |= 1L << (h >>> 47);
                    continue;
                }
                lows[id] = (long) LONG.get(b, 0);
                highs[id] = (long) LONG.get(b, 8) | (long) raw.length << 56;
                long entry = hash(lows[id], highs[id]) & ~ID | id;
                int slot = (int) (entry >>> SHIFT);
                for (int moves = 0; ; moves++) {
                    if (moves == 1000) throw new Error("full");
                    long other = tokens[slot];
                    tokens[slot] = entry;
                    if (other == 0) break;
                    entry = other;
                    slot ^= (int) (entry >>> SHIFT) ^ second(entry);
                }
            }
        }

        /** Merge the token's own bytes and keep its last step. False if its bytes do not give the token back. */
        private boolean history(int id, byte[] raw) {
            int n = raw.length;
            int[] part = new int[n];
            for (int i = 0; i < n; i++) part[i] = v.single[raw[i] & 255];
            int last = -1;
            while (n > 1) {
                int best = NONE, at = -1;
                for (int i = 0; i + 1 < n; i++) {
                    int r = v.rank(part[i], part[i + 1]);
                    if (r < best) { best = r; at = i; }
                }
                if (at < 0) return false;
                if (best < last) unsorted++;
                last = best;
                if (n == 2) {
                    if (best >>> TIE != id) return false;
                    leftOf[id] = (long) best << 17 | part[0];
                    rightOf[id] = (long) best << 17 | part[1];
                }
                part[at] = best >>> TIE;
                System.arraycopy(part, at + 2, part, at + 1, n - at - 2);
                n--;
            }
            return true;
        }

        static long hash(long low, long high) { return (low ^ Long.rotateLeft(high, 29)) * MIX; }
        static long start(long w0, long w1) { return (w0 ^ Long.rotateLeft(w1, 23)) * SECOND; }
        static int second(long h) { return (int) ((h >>> 17) * SECOND >>> SHIFT); }

        /** True if the two tokens stay as they are when their bytes are merged together. */
        boolean joins(int left, int right) {
            int r = left, l = right, bad = v.rank(r, l) - NONE;
            long a = rightOf[r], b = leftOf[l];
            while ((a | b) >>> 17 != 0) {
                int fa = (int) (a >>> 17), fb = (int) (b >>> 17);
                // All ones when the left token was made later. Equal steps go left first, so the right one is undone first.
                int m = fb - fa >> 31;
                r ^= (r ^ (int) a & ID) & m;
                l ^= (l ^ (int) b & ID) & ~m;
                bad |= v.rank(r, l) - (fa & m | fb + 1 & ~m);
                a = rightOf[r];
                b = leftOf[l];
            }
            return bad >= 0;
        }

        final int[] lengths = new int[64];
        long tries, pops, fallbacks;

        /** IDs of a piece of 2 to 62 bytes, or zero if it needs the general merge. */
        int encode(byte[] b, int start, int end, int[] out, int size) {
            int at = start, count = 0, longest = 15;
            while (at < end) {
                int rest = end - at;
                long w0 = (long) LONG.get(b, at), w1 = (long) LONG.get(b, at + 8);
                if (rest > 15) {
                    long h = start(w0, w1);
                    if ((longStarts[(int) (h >>> 53)] >>> (h >>> 47) & 1) != 0) return 0;
                }
                int length = Math.min(rest, longest), id;
                longest = 15;
                for (; length > 0; length--) {
                    id = find(w0, w1, length);
                    if (id >= 0 && (count == 0 || joins(out[size + count - 1], id))) {
                        out[size + count] = id;
                        lengths[count++] = length;
                        break;
                    }
                }
                if (length == 0) {
                    if (count == 0) return 0;
                    // No token fits after the last one, so a shorter one belongs there.
                    count--;
                    length = lengths[count];
                    at -= length;
                    longest = length - 1;
                    if (longest == 0) { if (!back(at, count)) return 0; longest = 0; }
                    continue;
                }
                at += length;
            }
            return count;
        }
        private boolean back(int at, int count) { return count > 0; }

        int find(long w0, long w1, int length) {
            long low, high;
            if (length <= 8) { low = w0 & KEEP[length]; high = (long) length << 56; }
            else { low = w0; high = w1 & KEEP[length - 8] | (long) length << 56; }
            long h = hash(low, high), e = tokens[(int) (h >>> SHIFT)];
            if ((e ^ h) >>> 17 != 0) {
                e = tokens[second(h)];
                if ((e ^ h) >>> 17 != 0) return -1;
            }
            int id = (int) e & ID;
            return lows[id] == low && highs[id] == high ? id : -1;
        }
    }

    /** The library's merge, copied. */
    static final class Old {
        final PackedEncoder.Vocabulary vocabulary; final int[] partsA = new int[64], ranksA = new int[64];
        Old(PackedEncoder.Vocabulary v) { vocabulary = v; }
        static final int EDGE = (1 << 17) - 1;
        int merge(byte[] b, int start, int end, int[] out, int size) {
            int n = end - start;
            int[] parts = partsA, order = ranksA, single = vocabulary.single, bytePairs = vocabulary.bytePairs;
            long[] pairs = vocabulary.pairs;
            int shift = vocabulary.pairShift, blocks = n + 16 & -16;
            Arrays.fill(order, 0, blocks, Integer.MAX_VALUE);
            int left = b[start] & 255;
            parts[0] = parts[n + 1] = EDGE;
            parts[1] = single[left];
            for (int i = 2; i <= n; i++) {
                int right = b[start + i - 1] & 255;
                parts[i] = single[right];
                order[i - 1] = bytePairs[left << 8 | right] << 6 | i - 1;
                left = right;
            }
            long live = -1L >>> 62 - n;
            while (true) {
                int best = least(order, 0);
                for (int i = 16; i < blocks; i += 16) best = Math.min(best, least(order, i));
                if (best >= NONE << 6) break;
                int at = best & 63, id = best >>> 6 + TIE;
                long after = live & -2L << at;
                int gone = Long.numberOfTrailingZeros(after);
                live ^= 1L << gone;
                after &= after - 1;
                int previous = 63 - Long.numberOfLeadingZeros(live & (1L << at) - 1);
                int next = Long.numberOfTrailingZeros(after);
                parts[at] = id;
                order[gone] = Integer.MAX_VALUE;
                order[at] = PackedEncoder.Vocabulary.rank(pairs, shift, id, parts[next]) << 6 | at;
                order[previous] = PackedEncoder.Vocabulary.rank(pairs, shift, parts[previous], id) << 6 | previous;
            }
            int count = 0;
            for (live &= (1L << n + 1) - 2; live != 0; live &= live - 1) out[size + count++] = parts[Long.numberOfTrailingZeros(live)];
            return count;
        }
        private static int least(int[] v, int i) {
            int a = Math.min(Math.min(v[i], v[i + 1]), Math.min(v[i + 2], v[i + 3]));
            int b = Math.min(Math.min(v[i + 4], v[i + 5]), Math.min(v[i + 6], v[i + 7]));
            int c = Math.min(Math.min(v[i + 8], v[i + 9]), Math.min(v[i + 10], v[i + 11]));
            int d = Math.min(Math.min(v[i + 12], v[i + 13]), Math.min(v[i + 14], v[i + 15]));
            return Math.min(Math.min(a, b), Math.min(c, d));
        }
    }

    /** Known tokens first, with an exact check of every join. Zero means the general merge must decide. */
    static final class Join {
        static final long[] KEEP_LOW = new long[16], KEEP_HIGH = new long[16];
        static { for (int n = 0; n < 16; n++) { KEEP_LOW[n] = KEEP[Math.min(n, 8)]; KEEP_HIGH[n] = KEEP[Math.max(n - 8, 0)]; } }
        static final int FILTER = Integer.getInteger("filter", 20);
        final Direct d; final Old old; final long[] present = new long[1 << FILTER - 6]; final long[] tokens, lows, highs;
        long badJoins, longDone, longSeen, splitTries, splitDone, chunks, whole;
        Join(Direct d, Old old) { this.d = d; this.old = old; tokens = d.tokens; lows = d.lows; highs = d.highs;
            for (int id = 0; id < lows.length; id++) if (highs[id] != 0) { long h = Direct.hash(lows[id], highs[id]); present[(int) (h >>> 70 - FILTER)] |= 1L << (h >>> 64 - FILTER); } }
        long has(long h) { return present[(int) (h >>> 70 - FILTER)] >>> (h >>> 64 - FILTER); }
        /** An ID whose tag matches, or a negative number. The caller compares the bytes. */
        int tagged(long h) {
            long a = tokens[(int) (h >>> Direct.SHIFT)], b = tokens[Direct.second(h)];
            long m = ((a ^ h) >>> 17) - 1 >> 63, o = ((b ^ h) >>> 17) - 1 >> 63;
            return (int) (a & ID & m | b & ID & o | ~(m | o));
        }
        int encode(byte[] b, int start, int end, int[] out, int size) {
            int n = end - start;
            return n < 16 ? split(b, start, n, out, size) : parts(b, start, n, out, size);
        }
        int split(byte[] b, int start, int n, int[] out, int size) {
            long low = (long) LONG.get(b, start), high = (long) LONG.get(b, start + 8), both = 0;
            for (int k = 1, m = n - 1; m > 0; k++, m--) {
                long p = Direct.hash(low & KEEP_LOW[k], high & KEEP_HIGH[k] | (long) k << 56);
                long q = Direct.hash((long) LONG.get(b, start + k) & KEEP_LOW[m], (long) LONG.get(b, start + k + 8) & KEEP_HIGH[m] | (long) m << 56);
                both |= (has(p) & has(q) & 1) << k;
            }
            while (both != 0) {
                int best = Integer.MAX_VALUE, left = 0, right = 0, cut = 0;
                long rest = both;
                do {
                    int k = Long.numberOfTrailingZeros(rest), m = n - k;
                    int x = tagged(Direct.hash(low & KEEP_LOW[k], high & KEEP_HIGH[k] | (long) k << 56));
                    int y = tagged(Direct.hash((long) LONG.get(b, start + k) & KEEP_LOW[m], (long) LONG.get(b, start + k + 8) & KEEP_HIGH[m] | (long) m << 56));
                    int sum = (x + y | (x | y) >> 31) & Integer.MAX_VALUE;
                    if (sum < best) { best = sum; left = x; right = y; cut = k; }
                    rest &= rest - 1;
                } while (rest != 0);
                if (best == Integer.MAX_VALUE) return 0;
                int m = n - cut;
                long wrong = lows[left] ^ low & KEEP_LOW[cut] | highs[left] ^ (high & KEEP_HIGH[cut] | (long) cut << 56)
                        | lows[right] ^ (long) LONG.get(b, start + cut) & KEEP_LOW[m] | highs[right] ^ ((long) LONG.get(b, start + cut + 8) & KEEP_HIGH[m] | (long) m << 56);
                if (wrong == 0 && d.joins(left, right)) { out[size] = left; out[size + 1] = right; return 2; }
                both ^= 1L << cut;
            }
            return 0;
        }
        static final long HIGH = 0x8080808080808080L;
        static long gather(long tops) { return ((tops & HIGH) >>> 7) * 0x0102040810204080L >>> 56; }
        /** A longer piece is usually a name. Cut it at its capitals and check each join. */
        int parts(byte[] b, int start, int n, int[] out, int size) {
            longSeen++;
            long upper = 0, lower = 0;
            for (int i = 0; i < n; i += 8) {
                long raw = (long) LONG.get(b, start + i), x = raw & ~HIGH;
                upper |= gather(x + 0x3f3f3f3f3f3f3f3fL & ~(x + 0x2525252525252525L) & ~raw) << i;
                lower |= gather(x + 0x1f1f1f1f1f1f1f1fL & ~(x + 0x0505050505050505L) & ~raw) << i;
            }
            long cuts = upper & (~(upper << 1) | lower >>> 1) & (1L << n) - 1 & ~3L | 1L << n;
            int at = 0, count = 0;
            do {
                int end = Long.numberOfTrailingZeros(cuts), length = end - at;
                if (length > 15) return 0;
                chunks++;
                long low = (long) LONG.get(b, start + at) & KEEP_LOW[length], high = (long) LONG.get(b, start + at + 8) & KEEP_HIGH[length] | (long) length << 56;
                int id = tagged(Direct.hash(low, high)), made = 1, first = size + count;
                if (id >= 0 && lows[id] == low && highs[id] == high) { out[first] = id; whole++; }
                else {
                    made = split(b, start + at, length, out, first);
                    if (made == 0) made = old.merge(b, start + at, start + end, out, first);
                }
                if (count > 0 && !d.joins(out[first - 1], out[first])) { badJoins++; return 0; }
                count += made;
                at = end;
                cuts &= cuts - 1;
            } while (cuts != 0);
            longDone++;
            return count;
        }
    }

    public static void main(String[] args) throws Exception {
        var t = Tokenizer.prepare(Qualify.definition(Path.of(args[0])), args[1]);
        var f = Tokenizer.class.getDeclaredField("vocabulary"); f.setAccessible(true);
        var v = (PackedEncoder.Vocabulary) f.get(t);
        for (int i = 0; i < 4; i++) { long z = System.nanoTime(); var d = new Direct(v, t.vocabularySize(), id -> t.tokenBytes(id, false));
            System.out.printf("tables %.0f ms, %d tokens never made by merging, %d steps out of order, %d tokens over 15 bytes%n", (System.nanoTime() - z) / 1e6, d.unreachable, d.unsorted, d.longTokens); }
        var d = new Direct(v, t.vocabularySize(), id -> t.tokenBytes(id, false)); var old = new Old(v);
        var pieceEnd = Tokenizer.class.getDeclaredMethod("pieceEnd", int[].class, int[].class, int.class); pieceEnd.setAccessible(true);
        var known = new HashSet<String>(); for (int id = 0; id < t.vocabularySize(); id++) known.add(new String(t.tokenBytes(id, false), java.nio.charset.StandardCharsets.ISO_8859_1));
        var data = new ByteArrayOutputStream(); var ends = new ArrayList<Integer>(); int docs = 0;
        try (var in = Qualify.in(Path.of(args[2]))) {
            while (in.available() > 0) { String s = new String(in.readNBytes(in.readInt()), UTF_8); docs++; int[] p = s.codePoints().toArray(), k = new int[p.length];
                for (int i = 0; i < p.length; i++) k[i] = Llama3CharacterClasses.of(p[i]); var seen = new HashSet<String>();
                for (int i = 0, e; i < p.length; i = e) { e = (int) pieceEnd.invoke(null, p, k, i); String w = new String(p, i, e - i); byte[] b = w.getBytes(UTF_8);
                    if (b.length > 62 || known.contains(new String(b, java.nio.charset.StandardCharsets.ISO_8859_1)) || !seen.add(w)) continue; data.writeBytes(b); ends.add(data.size()); } } }
        byte[] b = Arrays.copyOf(data.toByteArray(), data.size() + 64); int n = ends.size(); int[] end = ends.stream().mapToInt(x -> x).toArray(), x = new int[100], y = new int[100];
        long fallback = 0, bytes = b.length - 64, ids = 0; int[] byCount = new int[8]; int wrong = 0;
        for (int i = 0, s = 0; i < n; s = end[i++]) { int a = old.merge(b, s, end[i], x, 0), c = d.encode(b, s, end[i], y, 0); ids += a; byCount[Math.min(a, 7)]++; if (c == 0) fallback++; else if (a != c || Arrays.mismatch(x, 0, a, y, 0, c) >= 0) { if (wrong++ < 5) System.out.println("WRONG " + new String(b, s, end[i] - s) + Arrays.toString(Arrays.copyOf(x, a)) + Arrays.toString(Arrays.copyOf(y, c))); } }
        System.out.printf("%d pieces from %d documents, %.1f bytes and %.2f IDs each, counts %s, %d wrong, %d need the general merge%n", n, docs, bytes / (double) n, ids / (double) n, Arrays.toString(byCount), wrong, fallback);
        long sink = 0; var e = new Join(d, old); int took = 0, none = 0;
        for (int i = 0, s = 0; i < n; s = end[i++]) { int a = old.merge(b, s, end[i], x, 0), c = e.encode(b, s, end[i], y, 0); if (c == 0) none++; else { took++; if (a != c || Arrays.mismatch(x, 0, a, y, 0, a) >= 0) throw new AssertionError(new String(b, s, end[i] - s)); } }
        System.out.printf("new way took %d, left %d. long %d of %d done, %d bad joins, %d chunks, %d whole tokens%n", took, none, e.longDone, e.longSeen, e.badJoins, e.chunks, e.whole);
        for (int only = 0; only < 3; only++) for (int round = 0; round < 8; round++) { double o = 0, q = 0; int used = 0;
            for (int turn = 0; turn < 2; turn++) { long z = System.nanoTime(); for (int i = 0, s = 0; i < n; s = end[i++]) { int len = end[i] - s; if (only == 1 && len > 15 || only == 2 && len < 16) continue; used++; int c = turn == 1 ? e.encode(b, s, end[i], x, 0) : 0; sink += c != 0 ? c : old.merge(b, s, end[i], x, 0); } if (turn == 0) o = System.nanoTime() - z; else q = System.nanoTime() - z; }
            used /= 2; if (round > 5) System.out.printf("%s: merge %.0f ns a piece, %.1f us a document. New %.0f ns, %.1f us%n", new String[]{"all", "under 16 bytes", "16 bytes and over"}[only], o / used, o / docs / 1000, q / used, q / docs / 1000); }
        System.out.println(sink == 1 ? "" : "done");
    }
}
