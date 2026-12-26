package org.dynamisengine.burr;

import java.io.*;
import java.lang.invoke.*;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import jdk.incubator.vector.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Merging alone, on the pieces that really reach it. Usage: VecLab KIT ID DOCS */
public class VecLab {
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

    /** The library's merge, copied. */
    static final class Mask {
        final PackedEncoder.Vocabulary vocabulary; final int[] partsA = new int[64], ranksA = new int[64];
        Mask(PackedEncoder.Vocabulary v) { vocabulary = v; }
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
        static final VectorSpecies<Integer> S = IntVector.SPECIES_128;
        private static int least(int[] v, int i) {
            return IntVector.fromArray(S, v, i).min(IntVector.fromArray(S, v, i + 4)).min(IntVector.fromArray(S, v, i + 8).min(IntVector.fromArray(S, v, i + 12))).reduceLanes(VectorOperators.MIN);
        }
    }

    static final class Wide {
        final PackedEncoder.Vocabulary vocabulary; final int[] partsA = new int[64], ranksA = new int[64];
        Wide(PackedEncoder.Vocabulary v) { vocabulary = v; }
        static final VectorSpecies<Integer> S = IntVector.SPECIES_128;
        static final IntVector P0 = IntVector.fromArray(S, new int[]{0, 1, 2, 3}, 0), P1 = P0.add(4), P2 = P0.add(8), P3 = P0.add(12);
        private long small(long live) {
            int[] parts = partsA, order = ranksA; long[] pairs = vocabulary.pairs; int shift = vocabulary.pairShift;
            IntVector a = IntVector.fromArray(S, order, 0), b = IntVector.fromArray(S, order, 4), c = IntVector.fromArray(S, order, 8), d = IntVector.fromArray(S, order, 12);
            while (true) {
                int best = a.min(b).min(c.min(d)).reduceLanes(VectorOperators.MIN);
                if (best >= NONE << 6) return live;
                int at = best & 15, id = best >>> 6 + TIE;
                long after = live & -2L << at;
                int gone = Long.numberOfTrailingZeros(after);
                live ^= 1L << gone;
                after &= after - 1;
                int previous = 63 - Long.numberOfLeadingZeros(live & (1L << at) - 1);
                int next = Long.numberOfTrailingZeros(after);
                parts[at] = id;
                IntVector x = IntVector.broadcast(S, PackedEncoder.Vocabulary.rank(pairs, shift, id, parts[next & 63]) << 6 | at);
                IntVector y = IntVector.broadcast(S, PackedEncoder.Vocabulary.rank(pairs, shift, parts[previous & 63], id) << 6 | previous);
                IntVector m = IntVector.broadcast(S, Integer.MAX_VALUE), i = IntVector.broadcast(S, at), j = IntVector.broadcast(S, previous), g = IntVector.broadcast(S, gone);
                a = a.blend(x, P0.eq(i)).blend(y, P0.eq(j)).blend(m, P0.eq(g));
                b = b.blend(x, P1.eq(i)).blend(y, P1.eq(j)).blend(m, P1.eq(g));
                c = c.blend(x, P2.eq(i)).blend(y, P2.eq(j)).blend(m, P2.eq(g));
                d = d.blend(x, P3.eq(i)).blend(y, P3.eq(j)).blend(m, P3.eq(g));
            }
        }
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
            if (n < 16) live = small(live);
            else while (true) {
                int best = Mask.least(order, 0);
                for (int i = 16; i < blocks; i += 16) best = Math.min(best, Mask.least(order, i));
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

    /** The library's merge, copied. */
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
        long sink = 0; var m = new Mask(v); var w = new Wide(v);
        for (int i = 0, s = 0; i < n; s = end[i++]) { int a = old.merge(b, s, end[i], x, 0); for (int q = 0; q < 2; q++) { int c = q == 0 ? m.merge(b, s, end[i], y, 0) : w.merge(b, s, end[i], y, 0); if (a != c || Arrays.mismatch(x, 0, a, y, 0, c) >= 0) throw new AssertionError(); } }
        for (int round = 0; round < 8; round++) {
            long z = System.nanoTime(); for (int i = 0, s = 0; i < n; s = end[i++]) sink += old.merge(b, s, end[i], x, 0); double o = (System.nanoTime() - z) / (double) n;
            z = System.nanoTime(); for (int i = 0, s = 0; i < n; s = end[i++]) sink += m.merge(b, s, end[i], x, 0); double q = (System.nanoTime() - z) / (double) n;
            z = System.nanoTime(); for (int i = 0, s = 0; i < n; s = end[i++]) sink += w.merge(b, s, end[i], x, 0); double r = (System.nanoTime() - z) / (double) n;
            if (round > 4) System.out.printf("merge %.0f ns, vector reads %.0f ns, in registers %.0f ns%n", o, q, r);
        }
        System.out.println(sink == 1 ? "" : "done");
    }
}
