package org.dynamisengine.burrtoken;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.function.IntFunction;

/**
 * Encodes ordinary text. Reads UTF-8 bytes once and finds whole pieces by a packed 16-byte key.
 *
 * <p>The design follows ideas published by Gigatoken (Marcel Rød, MIT), Hugging Face Tokenizers 1.0 (Apache-2.0) and
 * tuetoken (Vadim Borisov, MIT): piece starts as 64-bit masks, packed keys for short pieces with their IDs beside the
 * key, a table of recent pieces, merge order packed with the merged ID, and one word table shared by many workers. The
 * code is Burr's own.
 *
 * <p>Three things make an encoder fast that remembers nothing. It looks for a whole token in the vocabulary first, which
 * is most of any text. It merges the other pieces side by side at the end. And it merges a long piece once per text.
 *
 * <p>The Vector API classifies the text when its module is present. Otherwise plain 64-bit arithmetic does the same
 * work, and nothing loads the incubator module.
 *
 * <p>{@link Vocabulary} is immutable and holds only model data. Confine each encoder to one worker. Its tables hold
 * pieces of the text it has encoded. They compare every byte, so they can change speed but never IDs.
 */
final class PackedEncoder {
    private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    static final int MOST_RECENT_BITS = 16;
    private static final int SHORT = 15, PAD = 192, WINDOW = 64, SMALL_MERGE = 62, TIE = 7;
    /** Pieces merged side by side, and how many may wait. A lane is 64 ints, one for each byte and an edge on either side. */
    private static final int LANES = 3, WAITING = 256;
    // Two 18-bit IDs and a 25-bit order fit in a positive long. The order plus
    // six lane-position bits still fits in a nonnegative int, including NONE.
    private static final int ID_BITS = 18, ORDER_BITS = ID_BITS + TIE;
    /** A pair that no rule merges. It sorts after every rule. */
    private static final int NONE = (1 << ORDER_BITS) - 1, EDGE = (1 << ID_BITS) - 1;
    private static final long MIX = 0x9e3779b97f4a7c15L, HIGH = 0x8080808080808080L;
    private static final int OTHER = 0, LETTER = 1, NUMBER = 2, SPACE = 3, NEWLINE = 4, QUOTE = 5, MULTI = 6, END = 7;
    /** Splitting rules: Llama 3, GPT-2, SmolLM2, GGUF Qwen2 and GPT-OSS. */
    static final int LLAMA3_RULES = 0, GPT2_RULES = 1, SMOLLM_RULES = 2, QWEN2_RULES = 3, OSS_RULES = 4;
    /** Places of the classes in each block of eight longs. The vector kernel finds letters in two parts. */
    static final int LETTERS = 0, CONTROLS = 1, MORE_LETTERS = 2, BREAKS = 3;
    static final int DIGITS = 4, QUOTES = 5, SPACES = 6, WIDE = 7;
    /** Low {@code n} bytes of a word. */
    private static final long[] KEEP = new long[9];
    private static final long[] KEEP_LOW = new long[SHORT + 1], KEEP_HIGH = new long[SHORT + 1];
    private static final byte[] KIND = new byte[256];
    private static final byte[] BMP = new byte[0x10000];
    static {
        for (int n = 1; n <= 8; n++) KEEP[n] = -1L >>> (64 - 8 * n);
        for (int n = 0; n <= SHORT; n++) {
            KEEP_LOW[n] = KEEP[Math.min(n, 8)];
            KEEP_HIGH[n] = KEEP[Math.max(n - 8, 0)];
        }
        for (int cp = 0; cp < BMP.length; cp++) BMP[cp] = (byte) Llama3CharacterClasses.of(cp);
        Arrays.fill(KIND, (byte) MULTI);
        System.arraycopy(BMP, 0, KIND, 0, 128);
        KIND['\n'] = KIND['\r'] = NEWLINE;
        KIND['\''] = QUOTE;
        KIND[0xff] = END;
    }

    private final Vocabulary vocabulary;
    private final WordTable words;
    private final boolean vector;
    // Recent pieces, two per set. Four longs each: 8 key bytes, 7 key bytes plus length, then up to six 20-bit IDs
    // with a count.
    private final int recentShift;
    private final long[] recent;
    private final byte[][] longKeys;
    private final int[][] longIds;
    // Without that memory, long pieces of the text being encoded. Two longs each: where the piece is in the input with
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
    private long[] planes = new long[0];
    private byte[] input = new byte[0];
    private int[] output = new int[0];
    private int[] chain = new int[0];
    private int[] previous = new int[0], next = new int[0];
    private long[] heap = new long[0];
    private int queued, size;

    /** Keep up to {@code 1 << recentBits} short pieces. Larger tables also keep some long ones. */
    PackedEncoder(Vocabulary vocabulary, WordTable words, int recentBits, boolean vector) {
        this.vocabulary = vocabulary;
        this.words = words;
        this.vector = vector;
        recentShift = 64 - recentBits;
        recent = new long[4 << recentBits];
        boolean keepLong = recentBits >= MOST_RECENT_BITS;
        longKeys = keepLong ? new byte[4096][] : null;
        longIds = keepLong ? new int[4096][] : null;
    }

    static boolean vectorModule() { return ModuleLayer.boot().findModule("jdk.incubator.vector").isPresent(); }

    /**
     * Forget every piece. Zero the buffers that held text or IDs, then let them go. Buffers already replaced by larger
     * ones, and copies a moving garbage collector made, are not zeroed: this limits what stays in memory, no more.
     */
    void clear() {
        Arrays.fill(recent, 0);
        if (longKeys != null) {
            for (byte[] key : longKeys) if (key != null) Arrays.fill(key, (byte) 0);
            for (int[] ids : longIds) if (ids != null) Arrays.fill(ids, 0);
            Arrays.fill(longKeys, null);
            Arrays.fill(longIds, null);
        }
        // A call that failed inside may have left any of them unset.
        if (input != null) Arrays.fill(input, (byte) 0);
        for (int[] buffer : new int[][] {output, chain, previous, next, parts, order, pool, slots}) {
            if (buffer != null) Arrays.fill(buffer, 0);
        }
        for (long[] buffer : new long[][] {planes, waiting, spans, gaps, heap, places}) if (buffer != null) Arrays.fill(buffer, 0);
        planes = new long[0];
        input = new byte[0];
        output = new int[0];
        chain = previous = next = parts = order = pool = slots = new int[0];
        waiting = spans = gaps = new long[0];
        heap = new long[0];
        places = null;
        placed = false;
        Arrays.fill(lanePiece, 0);
        Arrays.fill(laneBlocks, 0);
        Arrays.fill(laneLive, 0);
        size = queue = waitingBytes = merged = filled = holes = 0;
    }

    /** Start a new result. */
    void begin() {
        // Pieces still wait only if an error ended the last call. Their entries have no IDs, so forget everything.
        if (queue > 0) clear();
        size = merged = filled = holes = 0;
    }

    void append(int id) {
        room(1);
        output[size++] = id;
    }

    /** Append the IDs of ordinary text given as UTF-8. Return -1, or the index in {@code src} where the first malformed sequence starts. */
    int appendUtf8(byte[] src, int from, int length) {
        int n = loadUtf8(src, from, length);
        if (n < 0) return -1 - n;
        room(n / 3 + WINDOW);
        if (placed) {
            Arrays.fill(places, 0);
            placed = false;
        }
        size = pieces(input, n, output, size);
        mergeWaiting(input);
        return -1;
    }

    /**
     * Check strict UTF-8 (RFC 3629, with the same verdicts and positions as Java's reporting decoder) while copying it
     * with padding. Return the length, or -1 - index of the first malformed sequence.
     */
    int loadUtf8(byte[] src, int from, int length) {
        if (input.length < length + PAD) input = new byte[length + (length >>> 4) + PAD];
        byte[] to = input;
        int i = from, end = from + length, at = 0;
        while (i < end) {
            while (i + 32 <= end) {
                long w = (long) LONG.get(src, i), x = (long) LONG.get(src, i + 8);
                long y = (long) LONG.get(src, i + 16), z = (long) LONG.get(src, i + 24);
                LONG.set(to, at, w);
                LONG.set(to, at + 8, x);
                LONG.set(to, at + 16, y);
                LONG.set(to, at + 24, z);
                if (((w | x | y | z) & HIGH) != 0) break;
                i += 32;
                at += 32;
            }
            if (i + 8 <= end) {
                long word = (long) LONG.get(src, i);
                LONG.set(to, at, word);
                int run = Long.numberOfTrailingZeros(word & HIGH) >>> 3;
                i += run;
                at += run;
                if (run == 8) continue;
            }
            if (i == end) break;
            int b = src[i];
            if (b >= 0) {
                to[at++] = (byte) b;
                i++;
                continue;
            }
            int lead = b & 0xff, size, low = 0x80, high = 0xbf;
            if (lead < 0xc2) return -1 - i;
            else if (lead < 0xe0) size = 2;
            else if (lead < 0xf0) {
                size = 3;
                if (lead == 0xe0) low = 0xa0;
                else if (lead == 0xed) high = 0x9f;
            } else if (lead < 0xf5) {
                size = 4;
                if (lead == 0xf0) low = 0x90;
                else if (lead == 0xf4) high = 0x8f;
            } else return -1 - i;
            if (end - i < size) return -1 - i;
            int second = src[i + 1] & 0xff;
            if (second < low || second > high) return -1 - i;
            for (int k = 2; k < size; k++) if ((src[i + k] & 0xc0) != 0x80) return -1 - i;
            for (int k = 0; k < size; k++) to[at + k] = src[i + k];
            i += size;
            at += size;
        }
        Arrays.fill(to, at, (at + 128) & -64, (byte) 0xff);
        return at;
    }

    /** Append the IDs of ordinary text. False if it holds an unpaired surrogate. */
    boolean append(String text) {
        int n = load(text);
        if (n < 0) return false;
        // Enough for usual text. More is made when a window needs it.
        room(n / 3 + WINDOW);
        if (placed) {
            Arrays.fill(places, 0);
            placed = false;
        }
        size = pieces(input, n, output, size);
        mergeWaiting(input);
        return true;
    }

    /** Include deferred merges without expanding them into an output array. */
    int count() {
        int total = size - holes;
        for (int i = 0; i < holes; i++) total += (int) spans[(int) gaps[i]];
        return total;
    }

    /** The IDs, with those of the merged pieces in their places. */
    int[] result() {
        if (holes == 0) return Arrays.copyOf(output, size);
        int[] ids = new int[count()];
        int from = 0, to = 0;
        for (int i = 0; i < holes; i++) {
            int hole = (int) (gaps[i] >>> 32), plain = hole - from;
            long span = spans[(int) gaps[i]];
            System.arraycopy(output, from, ids, to, plain);
            to += plain;
            from = hole + 1;
            int at = (int) (span >>> 32), count = (int) span;
            for (int k = 0; k < count; k++) ids[to + k] = pool[at + k];
            to += count;
        }
        System.arraycopy(output, from, ids, to, size - from);
        return ids;
    }

    /** Every byte gives at most one ID, and a short piece writes up to six before it knows its count. */
    private int[] room(int ids) {
        int needed = Math.addExact(size, ids + 8);
        if (output.length < needed) output = Arrays.copyOf(output, size == 0 ? needed : Math.max(needed, size + (size >>> 1)));
        return output;
    }

    private int[] more(int size, int ids) {
        this.size = size;
        return room(ids);
    }

    private int pieces(byte[] b, int n, int[] out, int size) {
        if (vocabulary.rules == OSS_RULES) {
            for (int start = 0; start < n;) {
                int end = ossEnd(b, start, n, vector);
                if (out.length - size < end - start + 8) out = more(size, end - start);
                size = piece(b, start, end, out, size);
                start = end;
            }
            return size;
        }
        boolean qwen = vocabulary.rules == QWEN2_RULES;
        if (!qwen && vocabulary.rules != LLAMA3_RULES) return gptPieces(b, n, out, size);
        int blocks = (n + 128) >>> 6;
        if (planes.length < blocks * 8) planes = new long[blocks * 8 + (blocks & -8)];
        if (vector) VectorPlanes.fill(b, blocks, planes);
        else fill(b, blocks, planes);
        int base = 0;
        while (base < n) {
            if (out.length - size < WINDOW + 8) out = more(size, WINDOW);
            // Every window opens at the start of a piece, so it needs nothing from the text before it.
            if (((long) LONG.get(b, base) & 0x8080) == 0) {
                long starts = starts(planes, b, base, qwen);
                if (starts != 0) {
                    int start = base;
                    do {
                        int end = base + Long.numberOfTrailingZeros(starts);
                        size = piece(b, start, end, out, size);
                        start = end;
                        starts &= starts - 1;
                    } while (starts != 0);
                    base = start;
                    continue;
                }
            }
            int end = qwen ? qwenEnd(b, base, n) : pieceEnd(b, base, n, (long) LONG.get(b, base));
            if (out.length - size < end - base + 8) out = more(size, end - base);
            size = piece(b, base, end, out, size);
            base = end;
        }
        return size;
    }

    /**
     * Piece starts after {@code base}, one bit per byte, for the part of the next 64 bytes that this window settles.
     * Zero means the general rules must find the next end.
     */
    private static long starts(long[] planes, byte[] b, int base, boolean qwen) {
        int at = base >>> 6 << 3, shift = base & 63;
        long wide = window(planes, at + WIDE, shift);
        // Bytes from the first non-ASCII byte on are unknown.
        long known = (wide & -wide) - 1;
        long letters = (window(planes, at + LETTERS, shift) | window(planes, at + MORE_LETTERS, shift)) & known;
        long digits = window(planes, at + DIGITS, shift) & known, spaces = window(planes, at + SPACES, shift);
        long breaks = window(planes, at + BREAKS, shift) & known, quotes = window(planes, at + QUOTES, shift);
        long white = (spaces | window(planes, at + CONTROLS, shift)) & known;
        long others = known & ~(letters | digits | white);

        long otherStart = others & ~(others << 1) & ~(spaces << 1);
        // Letters take one character before them: any white space except a line break, or a symbol that starts a piece.
        long start = otherStart | letters & ~(letters << 1 | (white & ~breaks) << 1 | otherStart << 1);
        if (qwen) {
            start |= digits;
        } else {
            long digitStart = digits & ~(digits << 1), fourth = digits & digits << 1 & digits << 2 & digits << 3;
            while (digitStart != 0) {
                start |= digitStart;
                digitStart = digitStart << 3 & fourth;
            }
        }
        // Line breaks right after symbols belong to the symbols.
        long carried = breaks + (breaks & others << 1);
        long absorbed = breaks & ~carried;
        white &= ~absorbed;
        breaks &= ~absorbed;
        // A run of white space ends after its last line break. Otherwise its last character joins what follows.
        long runStart = white & ~(white << 1);
        start |= runStart;
        long blank = white & ~breaks, reversed = Long.reverse(blank);
        long inner = Long.reverse(reversed & ~(reversed + Long.reverse(blank & breaks >>> 1)));
        long tail = blank & ~inner;
        start |= tail & (breaks << 1 | ~(white >>> 1));
        // Only the start of white space that reaches the edge is settled.
        long gap = known & ~white;
        long settled = gap == 0 ? 0 : -1L >>> Math.max(0, Long.numberOfLeadingZeros(gap) - 1);
        start &= settled & known;
        for (quotes &= otherStart; quotes != 0; quotes &= quotes - 1) {
            int quote = Long.numberOfTrailingZeros(quotes);
            int c = b[base + quote + 1] | 32, d = b[base + quote + 2] | 32;
            int length = c == 's' || c == 't' || c == 'm' || c == 'd' ? 2
                    : c == 'r' && d == 'e' || c == 'v' && d == 'e' || c == 'l' && d == 'l' ? 3 : 0;
            if (length > 0 && quote + length < 64) start |= 1L << quote + length & known & settled;
        }
        return start & ~1L;
    }

    /** 64 bits of one class from any byte offset. */
    private static long window(long[] planes, int at, int shift) {
        return planes[at] >>> shift | planes[at + 8] << 1 << 63 - shift;
    }

    /** Classify whole blocks of 64 bytes. Each block gives eight longs, one bit per byte, in the order named below. */
    private static void fill(byte[] b, int blocks, long[] planes) {
        for (int block = 0; block < blocks; block++) {
            long letters = 0, digits = 0, spaces = 0, controls = 0, breaks = 0, quotes = 0, wide = 0;
            for (int i = 0; i < 64; i += 8) {
                long raw = (long) LONG.get(b, (block << 6) + i), ascii = ~raw & HIGH;
                long x = raw & ~HIGH, lower = x | 0x2020202020202020L;
                letters |= gather(lower + 0x1f1f1f1f1f1f1f1fL & ~(lower + 0x0505050505050505L) & ascii) << i;
                digits |= gather(x + 0x5050505050505050L & ~(x + 0x4646464646464646L) & ascii) << i;
                spaces |= gather(~((x ^ 0x2020202020202020L) + ~HIGH) & ascii) << i;
                controls |= gather(x + 0x7777777777777777L & ~(x + 0x7272727272727272L) & ascii) << i;
                long line = ~((x ^ 0x0a0a0a0a0a0a0a0aL) + ~HIGH) | ~((x ^ 0x0d0d0d0d0d0d0d0dL) + ~HIGH);
                breaks |= gather(line & ascii) << i;
                quotes |= gather(~((x ^ 0x2727272727272727L) + ~HIGH) & ascii) << i;
                wide |= gather(raw) << i;
            }
            int at = block << 3;
            planes[at + LETTERS] = letters;
            planes[at + MORE_LETTERS] = 0;
            planes[at + DIGITS] = digits;
            planes[at + SPACES] = spaces;
            planes[at + CONTROLS] = controls;
            planes[at + BREAKS] = breaks;
            planes[at + QUOTES] = quotes;
            planes[at + WIDE] = wide;
        }
    }

    /** The top bit of each byte, as eight bits. */
    private static long gather(long tops) { return ((tops & HIGH) >>> 7) * 0x0102040810204080L >>> 56; }

    private int piece(byte[] b, int start, int end, int[] out, int size) {
        int length = end - start;
        if (length > SHORT) return longPiece(b, start, end, out, size);
        long low = (long) LONG.get(b, start) & KEEP_LOW[length];
        long high = (long) length << 56;
        if (length > 8) high |= (long) LONG.get(b, start + 8) & KEEP_HIGH[length];
        long hash = hash(low, high);
        if (longKeys == null) {
            // Nothing is remembered yet. Most pieces are one token and sit at their first place in the vocabulary.
            long[] table = vocabulary.table;
            int home = (int) (hash >>> vocabulary.shift) << 2;
            if (table[home] == low && table[home + 1] == high) {
                out[size] = (int) table[home + 2];
                return size + 1;
            }
        }
        int slot = (int) (hash >>> recentShift) << 2;
        long[] recent = this.recent;
        if (recent[slot] != low || recent[slot + 1] != high) {
            slot ^= 4;
            if (recent[slot] != low || recent[slot + 1] != high) {
                return newPiece(b, start, end, low, high, hash, out, size);
            }
        }
        return emit(recent[slot + 2], recent, slot, out, size);
    }

    private int emit(long ids, long[] recent, int slot, int[] out, int size) {
        out[size] = (int) ids & 0xfffff;
        int count = (int) (ids >>> 60);
        if (count <= 1) {
            if (count == 0) hole(size, (int) ids);
            return size + 1;
        }
        out[size + 1] = (int) (ids >>> 20) & 0xfffff;
        out[size + 2] = (int) (ids >>> 40) & 0xfffff;
        if (count > 3) {
            ids = recent[slot + 3];
            out[size + 3] = (int) ids & 0xfffff;
            out[size + 4] = (int) (ids >>> 20) & 0xfffff;
            out[size + 5] = (int) (ids >>> 40) & 0xfffff;
        }
        return size + count;
    }

    private static long hash(long low, long high) {
        return (low ^ Long.rotateLeft(high, 29)) * MIX;
    }

    /** A short piece that is not in the recent table. Use its vocabulary entry or merge it, then remember the IDs. */
    private int newPiece(byte[] b, int start, int end, long low, long high, long hash, int[] out, int size) {
        if (words != null) {
            int found = words.find(low, high, hash);
            if (found >= 0) {
                int slot = place(hash);
                recent[slot] = low;
                recent[slot + 1] = high;
                recent[slot + 2] = words.small[found + 2];
                recent[slot + 3] = words.small[found + 3];
                return emit(recent[slot + 2], recent, slot, out, size);
            }
        }
        int id = vocabulary.shortPiece(low, high, hash), slot = place(hash);
        long ids;
        if (id >= 0) {
            out[size] = id;
            ids = 1L << 60 | id;
            if (words != null) words.add(low, high, hash, ids, 0);
        } else {
            // No count yet, only its number. A repeat before the merge finds that and leaves another place.
            ids = later(b, start, end - start, slot);
            hole(size, ids);
        }
        recent[slot] = low;
        recent[slot + 1] = high;
        recent[slot + 2] = ids;
        return size + 1;
    }

    /** Queue a piece of up to 61 bytes for merging and return its number in this request. */
    private int later(byte[] b, int start, int length, int slot) {
        if (queue == WAITING) mergeWaiting(b);
        if (queue == waiting.length) {
            // The array that is tested grows last, here and below, so running out of memory leaves nothing uneven.
            slots = Arrays.copyOf(slots, Math.clamp(4L * queue, 16, WAITING));
            waiting = Arrays.copyOf(waiting, slots.length);
        }
        waiting[queue] = (long) start << 32 | length;
        slots[queue] = slot;
        waitingBytes += length;
        return merged + queue++;
    }

    /** The output holds a place at {@code size} for the IDs of a merged piece. */
    private void hole(int size, long number) {
        if (holes == gaps.length) gaps = Arrays.copyOf(gaps, Math.max(16, 4 * holes));
        gaps[holes++] = (long) size << 32 | number;
    }

    /** Where a new recent piece goes. An entry keeps its own first place. Newer ones share the second. */
    private int place(long hash) {
        int slot = (int) (hash >>> recentShift) << 2;
        long other = recent[slot + 1];
        return other != 0 && (int) (hash(recent[slot], other) >>> recentShift) << 2 == slot ? slot ^ 4 : slot;
    }

    private int longPiece(byte[] b, int start, int end, int[] out, int size) {
        int length = end - start;
        if (words == null || length > 2 * SHORT + 1) return longerPiece(b, start, end, out, size);
        long k0 = (long) LONG.get(b, start), k1 = (long) LONG.get(b, start + 8);
        long k2 = (long) LONG.get(b, start + 16) & KEEP_LOW[length - 16];
        long k3 = (long) LONG.get(b, start + 24) & KEEP_HIGH[length - 16] | (long) length << 56;
        long hash = WordTable.hash(k0, k1, k2, k3);
        int count = words.copy(k0, k1, k2, k3, hash, out, size);
        return count == 0 ? longerPiece(b, start, end, out, size) : size + count;
    }

    private int longerPiece(byte[] b, int start, int end, int[] out, int size) {
        long hash = hashRange(b, start, end);
        int id = vocabulary.longPiece(b, start, end, hash);
        if (id >= 0) {
            out[size++] = id;
            return size;
        }
        int length = end - start, slot = (int) (hash >>> 52);
        byte[] key = longKeys == null ? null : longKeys[slot];
        if (key != null && Arrays.equals(b, start, end, key, 0, key.length)) {
            int[] ids = longIds[slot];
            System.arraycopy(ids, 0, out, size, ids.length);
            return size + ids.length;
        }
        if (length < SMALL_MERGE) {
            hole(size, longNumber(b, start, length, hash));
            return size + 1;
        }
        int count = mergeLong(b, start, length, out, size);
        if (longKeys != null && length <= 256) {
            longKeys[slot] = Arrays.copyOfRange(b, start, end);
            longIds[slot] = Arrays.copyOfRange(out, size, size + count);
        }
        return size + count;
    }

    /** Number of a long piece among the merged ones. An equal piece earlier in this text already has it. */
    private long longNumber(byte[] b, int start, int length, long hash) {
        // Half as many places as recent sets, and no more than 512.
        int shift = Math.clamp(recentShift + 1, 55, 63), slot = (int) (hash >>> shift) << 1;
        if (places == null) places = new long[2 << 64 - shift];
        long piece = places[slot];
        int first = (int) (piece >>> 32);
        if ((int) piece == length && Arrays.equals(b, first, first + length, b, start, start + length)) {
            return places[slot + 1];
        }
        long number = later(b, start, length, -1);
        placed = true;
        places[slot] = (long) start << 32 | length;
        places[slot + 1] = number;
        return number;
    }

    private static long hashRange(byte[] b, int start, int end) {
        long h = end - start;
        int i = start;
        for (; i + 8 <= end; i += 8) h = Long.rotateLeft((h ^ (long) LONG.get(b, i)) * MIX, 31);
        if (i < end) h = Long.rotateLeft((h ^ ((long) LONG.get(b, i) & KEEP[end - i])) * MIX, 31);
        return (h ^ (h >>> 32)) * MIX;
    }

    /** Copy the text as UTF-8 with padding. Return -1 for an unpaired surrogate so the reference reports it. */
    private int load(String text) {
        // Latin-1 conversion is a bulk copy or narrowing. It leaves ASCII exact and marks everything wider with '?'.
        byte[] narrow = text.getBytes(StandardCharsets.ISO_8859_1);
        int n = narrow.length;
        if (input.length < n + PAD) input = new byte[n + (n >>> 4) + PAD];
        byte[] to = input;
        int from = 0, at = 0, skipped = 0;
        while (from < n) {
            while (from + 32 <= n) {
                long w = (long) LONG.get(narrow, from), x = (long) LONG.get(narrow, from + 8);
                long y = (long) LONG.get(narrow, from + 16), z = (long) LONG.get(narrow, from + 24);
                LONG.set(to, at, w);
                LONG.set(to, at + 8, x);
                LONG.set(to, at + 16, y);
                LONG.set(to, at + 24, z);
                if (((plain(w) | plain(x) | plain(y) | plain(z)) & HIGH) != 0) break;
                from += 32;
                at += 32;
            }
            if (from == n) break;
            if (from + 8 <= n) {
                long word = (long) LONG.get(narrow, from);
                LONG.set(to, at, word);
                long stop = plain(word) & HIGH;
                int run = Long.numberOfTrailingZeros(stop) >>> 3;
                from += run;
                at += run;
                if (run == 8) continue;
            }
            byte plain = narrow[from];
            if (plain >= 0 && plain != '?') {
                to[at++] = plain;
                from++;
                continue;
            }
            char c = text.charAt(from + skipped);
            from++;
            if (c < 0x80) {
                to[at++] = (byte) c;
                continue;
            }
            // Non-ASCII text can need three bytes per remaining character.
            int room = at + 4 + 3 * (n - from) + PAD;
            if (to.length < room) to = input = Arrays.copyOf(to, room);
            if (c < 0x800) {
                to[at++] = (byte) (0xc0 | c >>> 6);
            } else if (!Character.isSurrogate(c)) {
                to[at++] = (byte) (0xe0 | c >>> 12);
                to[at++] = (byte) (0x80 | c >>> 6 & 63);
            } else {
                int index = from - 1 + skipped;
                if (!Character.isHighSurrogate(c) || index + 1 >= text.length()
                        || !Character.isLowSurrogate(text.charAt(index + 1))) return -1;
                int cp = Character.toCodePoint(c, text.charAt(index + 1));
                skipped++;
                to[at++] = (byte) (0xf0 | cp >>> 18);
                to[at++] = (byte) (0x80 | cp >>> 12 & 63);
                to[at++] = (byte) (0x80 | cp >>> 6 & 63);
                to[at++] = (byte) (0x80 | cp & 63);
                continue;
            }
            to[at++] = (byte) (0x80 | c & 63);
        }
        // The text ends inside one block of 64 bytes, and one more block follows it.
        Arrays.fill(to, at, (at + 128) & -64, (byte) 0xff);
        return at;
    }

    /** Top bits mark the first byte that is '?' or not ASCII. Bytes after it may be marked wrongly. */
    private static long plain(long word) {
        long question = word ^ 0x3f3f3f3f3f3f3f3fL;
        return (question - 0x0101010101010101L) & ~question | word;
    }

    /** End of the piece at {@code i}. Pure ASCII pieces finish here. Others use the general rules. */
    private static int pieceEnd(byte[] b, int i, int n, long word) {
        int kind = KIND[(int) word & 255];
        if (kind == QUOTE) {
            int first = b[i + 1] | 32, second = b[i + 2] | 32;
            if (first == 's' || first == 't' || first == 'm' || first == 'd') return i + 2;
            if (first == 'r' && second == 'e' || first == 'v' && second == 'e' || first == 'l' && second == 'l') {
                return i + 3;
            }
            kind = OTHER;
        }
        if (kind <= SPACE && kind != NUMBER) {
            // One optional leading character, then letters. Test eight bytes at a time.
            int end = i;
            long skip = 0xff;
            int run;
            do {
                long lower = (word | 0x2020202020202020L) & ~HIGH;
                long stop = (~(lower + 0x1f1f1f1f1f1f1f1fL) | (lower + 0x0505050505050505L) | word) & HIGH & ~skip;
                run = Long.numberOfTrailingZeros(stop) >>> 3;
                end += run;
                if (run < 8) break;
                skip = 0;
                word = (long) LONG.get(b, end);
            } while (true);
            int stopped = KIND[b[end] & 255];
            if (stopped == MULTI) return generalEnd(b, i, n);
            if (end > i + 1 || kind == LETTER) return end;
            if (kind == OTHER) return others(b, i, n, end);
            if (b[i] == ' ' && (stopped == OTHER || stopped == QUOTE)) return others(b, i, n, end);
        } else if (kind == NUMBER) {
            int second = KIND[b[i + 1] & 255];
            if (second != NUMBER) return second == MULTI ? generalEnd(b, i, n) : i + 1;
            int third = KIND[b[i + 2] & 255];
            return third == NUMBER ? i + 3 : third == MULTI ? generalEnd(b, i, n) : i + 2;
        } else if (kind == MULTI) {
            return generalEnd(b, i, n);
        }
        int end = i, afterBreak = -1, k;
        while ((k = KIND[b[end] & 255]) == SPACE || k == NEWLINE) {
            end++;
            if (k == NEWLINE) afterBreak = end;
        }
        if (k == MULTI) return generalEnd(b, i, n);
        if (afterBreak >= 0) return afterBreak;
        return end < n && end > i + 1 ? end - 1 : end;
    }

    private static int others(byte[] b, int start, int n, int end) {
        int k;
        while ((k = KIND[b[end] & 255]) == OTHER || k == QUOTE) end++;
        if (k == MULTI) return generalEnd(b, start, n);
        while (b[end] == '\n' || b[end] == '\r') end++;
        return end;
    }

    private static int codePoint(byte[] b, int i) {
        int c = b[i];
        if (c >= 0) return c;
        if ((c & 0xe0) == 0xc0) return (c & 31) << 6 | b[i + 1] & 63;
        if ((c & 0xf0) == 0xe0) return (c & 15) << 12 | (b[i + 1] & 63) << 6 | b[i + 2] & 63;
        return (c & 7) << 18 | (b[i + 1] & 63) << 12 | (b[i + 2] & 63) << 6 | b[i + 3] & 63;
    }
    private static int width(int cp) { return cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4; }
    private static int kindAt(byte[] b, int i, int n, boolean qwen) {
        if (i >= n) return END;
        if (qwen) return GptKinds.at(b, i);
        int cp = codePoint(b, i);
        return cp < BMP.length ? BMP[cp] : Llama3CharacterClasses.of(cp);
    }

    // Qwen uses llama.cpp's collapsed Unicode classes and a single number per piece.
    // Also called on validated, unpadded slices when missing bytes are explicitly skipped.
    static int qwenEnd(byte[] b, int start, int n) {
        int contracted = contraction(b, start, n);
        return contracted == start ? generalEnd(b, start, n, true) : contracted;
    }

    private static int contraction(byte[] b, int start, int n) {
        if (start + 1 < n && b[start] == '\'') {
            int x = b[start + 1] | 32, y = start + 2 < n ? b[start + 2] | 32 : 0;
            if (x == 's' || x == 't' || x == 'm' || x == 'd') return start + 2;
            if (x == 'r' && y == 'e' || x == 'v' && y == 'e' || x == 'l' && y == 'l') return start + 3;
        }
        return start;
    }

    // o200k in llama.cpp b12977 runs on collapsed Unicode classes. Every non-ASCII
    // letter or mark can participate in either case run. A mark can also be punctuation.
    private static boolean ossLetter(byte[] b, int i) {
        if (b[i] >= 0) return GptKinds.at(b, i) == LETTER;
        return switch (CharacterTable.of(codePoint(b, i))) {
            case CharacterTable.UPPER, CharacterTable.LOWER, CharacterTable.LETTER, CharacterTable.MARK -> true;
            default -> false;
        };
    }

    /** End of one GPT-OSS piece on a validated UTF-8 slice, with no padding required. */
    static int ossEnd(byte[] b, int start, int n, boolean vector) {
        int kind = GptKinds.at(b, start);
        int next = start + GptKinds.width(b[start]);
        if (kind == NUMBER) {
            for (int digits = 1; digits < 3 && next < n && GptKinds.at(b, next) == NUMBER; digits++)
                next += GptKinds.width(b[next]);
            return next;
        }
        // An optional non-number prefix other than CR/LF may attach to the word.
        int word = ossLetter(b, start) ? start : next;
        if (b[start] != '\r' && b[start] != '\n' && word < n && ossLetter(b, word)) {
            int i = word, lastDual = -1;
            boolean lower = false;
            while (i < n) {
                if (b[i] < 0) {
                    if (!ossLetter(b, i)) break;
                    i += GptKinds.width(b[i]);
                    lastDual = i;
                } else {
                    int c = b[i];
                    if (c >= 'a' && c <= 'z') lower = true;
                    else if (lower || c < 'A' || c > 'Z') break;
                    i++;
                    if (vector && n - i >= 16)
                        i += VectorPlanes.caseRun(b, i, lower);
                }
            }
            // The first alternative requires a lowercase match. If only uppercase
            // ASCII follows the last dual-class scalar, backtrack to that scalar.
            if (!lower && lastDual >= 0) i = lastDual;
            return contraction(b, i, n);
        }
        if (kind == OTHER || b[start] == ' ' && next < n && GptKinds.at(b, next) == OTHER) {
            while (next < n && GptKinds.at(b, next) == OTHER) next += GptKinds.width(b[next]);
            while (next < n && (b[next] == '\r' || b[next] == '\n' || b[next] == '/')) next++;
            return next;
        }
        return generalEnd(b, start, n, true);
    }

    private static int generalEnd(byte[] b, int start, int n) {
        return generalEnd(b, start, n, false);
    }

    /** Both families share the remaining rule order after contractions. */
    private static int generalEnd(byte[] b, int start, int n, boolean qwen) {
        int kind = kindAt(b, start, n, qwen), end = start + width(codePoint(b, start)), after = kindAt(b, end, n, qwen);
        boolean newline = b[start] == '\n' || b[start] == '\r';
        if (kind == LETTER || kind != NUMBER && !newline && after == LETTER) {
            while (kindAt(b, end, n, qwen) == LETTER) end += width(codePoint(b, end));
            return end;
        }
        if (kind == NUMBER) {
            if (qwen) return end;
            for (int count = 1; count < 3 && kindAt(b, end, n, qwen) == NUMBER; count++) end += width(codePoint(b, end));
            return end;
        }
        if (kind == OTHER || b[start] == ' ' && after == OTHER) {
            while (kindAt(b, end, n, qwen) == OTHER) end += width(codePoint(b, end));
            while (end < n && (b[end] == '\n' || b[end] == '\r')) end++;
            return end;
        }
        int afterBreak = -1, last = start, count = 0;
        end = start;
        while (kindAt(b, end, n, qwen) == SPACE) {
            last = end;
            boolean breaks = b[end] == '\n' || b[end] == '\r';
            end += width(codePoint(b, end));
            count++;
            if (breaks) afterBreak = end;
        }
        if (afterBreak >= 0) return afterBreak;
        return end < n && count > 1 ? last : end;
    }

    /** Pieces by the GPT-2 rule, which the caller has already checked is the vocabulary's. */
    private int gptPieces(byte[] b, int n, int[] out, int size) {
        boolean digitsAlone = vocabulary.rules == SMOLLM_RULES;
        int blocks = (n + 128) >>> 6;
        if (planes.length < blocks * 8) planes = new long[blocks * 8 + (blocks & -8)];
        if (vector) VectorPlanes.fill(b, blocks, planes);
        else fill(b, blocks, planes);
        int base = 0;
        while (base < n) {
            if (out.length - size < WINDOW + 8) out = more(size, WINDOW);
            if (((long) LONG.get(b, base) & 0x8080) == 0) {
                long starts = gptStarts(planes, b, base, digitsAlone);
                if (starts != 0) {
                    int start = base;
                    do {
                        int end = base + Long.numberOfTrailingZeros(starts);
                        size = piece(b, start, end, out, size);
                        start = end;
                        starts &= starts - 1;
                    } while (starts != 0);
                    base = start;
                    continue;
                }
            }
            int end = gptEnd(b, base, n, digitsAlone);
            if (out.length - size < end - base + 8) out = more(size, end - base);
            size = piece(b, base, end, out, size);
            base = end;
        }
        return size;
    }

    /**
     * Piece starts after {@code base} by the GPT-2 rule, one bit per byte, for the part of the next 64 bytes that this
     * window settles. Zero means {@link #gptEnd} must find the next end. A space before letters, digits (GPT-2 only) or
     * other symbols belongs to them; a run of white space gives up its last character to what follows; a quote that
     * starts a piece may take a lower-case contraction.
     */
    private static long gptStarts(long[] planes, byte[] b, int base, boolean digitsAlone) {
        int at = base >>> 6 << 3, shift = base & 63;
        long wide = window(planes, at + WIDE, shift);
        // Bytes from the first non-ASCII byte on are unknown, and so is the last one, whose neighbour is out of sight.
        long known = (wide & -wide) - 1 & ~(1L << 63);
        int limit = Long.bitCount(known);
        long letters = (window(planes, at + LETTERS, shift) | window(planes, at + MORE_LETTERS, shift)) & known;
        long digits = window(planes, at + DIGITS, shift) & known, spaces = window(planes, at + SPACES, shift) & known;
        long white = (spaces | window(planes, at + CONTROLS, shift)) & known;
        long others = known & ~(letters | digits | white);

        long runs = letters & ~(letters << 1) | others & ~(others << 1);
        if (!digitsAlone) runs |= digits & ~(digits << 1);
        long attached = runs & spaces << 1;
        long start = runs & ~attached | attached >>> 1;
        if (digitsAlone) start |= digits | digits << 1;
        long whiteStart = white & ~(white << 1);
        // The last of two or more white characters starts a piece, unless SmolLM2's digit ends the run first.
        long longRun = white & ~(white >>> 1) & white << 1;
        if (digitsAlone) longRun &= ~(digits >>> 1);
        start |= whiteStart | longRun;

        // White space that reaches the unknown part may end the text or continue, so its run waits for the next window.
        int cut = limit;
        if (limit > 0 && (white >>> limit - 1 & 1) != 0) {
            cut = 63 - Long.numberOfLeadingZeros(whiteStart & (1L << limit) - 1);
        }
        for (long quotes = window(planes, at + QUOTES, shift) & known & ~(others << 1) & ~(spaces << 1); quotes != 0;
                quotes &= quotes - 1) {
            int q = Long.numberOfTrailingZeros(quotes);
            if (q >= cut) break;
            if (q + 3 > limit) {
                cut = q;
                break;
            }
            int x = b[base + q + 1], y = b[base + q + 2];
            int length = x == 's' || x == 't' || x == 'm' || x == 'd' ? 2
                    : (x == 'r' || x == 'v') && y == 'e' || x == 'l' && y == 'l' ? 3 : 0;
            if (length > 0) start = start & ~((1L << length - 1) - 1 << q + 1) | 1L << q + length;
        }
        long keep = cut < limit ? (2L << cut) - 1 : (1L << limit) - 1;
        return start & keep & ~1L;
    }

    /**
     * End of the piece at {@code p} by {@code 's|'t|'re|'ve|'m|'ll|'d| ?\p{L}+| ?\p{N}+| ?[^\s\p{L}\p{N}]+|\s+(?!\S)},
     * keeping what no rule matches as a piece of its own, as llama.cpp does. With {@code digitsAlone} every digit is first
     * cut out on its own, so no piece reaches past one, and white space before a digit ends as text does.
     */
    // Also used by the direct missing-byte path on already validated, unpadded slices.
    static int gptEnd(byte[] b, int p, int n, boolean digitsAlone) {
        if (b[p] == '\'' && p + 1 < n) {
            int x = b[p + 1], y = p + 2 < n ? b[p + 2] : 0;
            if (x == 's' || x == 't' || x == 'm' || x == 'd') return p + 2;
            if (x == 'r' && y == 'e' || x == 'v' && y == 'e' || x == 'l' && y == 'l') return p + 3;
        }
        int kind = GptKinds.at(b, p), i = p;
        if (b[p] == ' ' && p + 1 < n) {
            int next = GptKinds.at(b, p + 1);
            if (next != GptKinds.SPACE && !(digitsAlone && next == GptKinds.NUMBER)) {
                kind = next;
                i = p + 1;
            }
        }
        if (kind != GptKinds.SPACE) {
            if (kind == GptKinds.NUMBER && digitsAlone) return i + GptKinds.width(b[i]);
            do i += GptKinds.width(b[i]); while (i < n && GptKinds.at(b, i) == kind);
            return i;
        }
        int last = p, count = 0;
        while (i < n && GptKinds.at(b, i) == GptKinds.SPACE) {
            last = i;
            i += GptKinds.width(b[i]);
            count++;
        }
        boolean edge = i >= n || digitsAlone && GptKinds.at(b, i) == GptKinds.NUMBER;
        return edge || count == 1 ? i : last;
    }

    /** Classes for the GPT-2 rule, made only when a vocabulary uses it. */
    private static final class GptKinds {
        static final int OTHER = 0, LETTER = 1, NUMBER = 2, SPACE = 3;
        private static final byte[] BMP = new byte[0x10000];
        static {
            for (int cp = 0; cp < 128; cp++) {
                BMP[cp] = (byte) (cp >= 'a' && cp <= 'z' || cp >= 'A' && cp <= 'Z' ? LETTER : cp >= '0' && cp <= '9' ? NUMBER
                        : cp == ' ' || cp >= 9 && cp <= 13 ? SPACE : OTHER);
            }
            for (int cp = 128; cp < BMP.length; cp++) BMP[cp] = (byte) of(cp);
        }

        static int of(int cp) {
            return switch (CharacterTable.of(cp)) {
                case CharacterTable.LETTER, CharacterTable.UPPER, CharacterTable.LOWER -> LETTER;
                case CharacterTable.NUMBER -> NUMBER;
                case CharacterTable.SPACE -> SPACE;
                default -> OTHER;
            };
        }

        static int at(byte[] b, int i) {
            int c = b[i];
            if (c >= 0) return BMP[c];
            int cp = codePoint(b, i);
            return cp < 0x10000 ? BMP[cp] : of(cp);
        }

        static int width(byte lead) { return lead >= 0 ? 1 : (lead & 0xe0) == 0xc0 ? 2 : (lead & 0xf0) == 0xe0 ? 3 : 4; }
    }

    /** Merge every waiting piece, then remember the IDs. */
    private void mergeWaiting(byte[] b) {
        if (queue == 0) return;
        if (spans.length < merged + queue) spans = Arrays.copyOf(spans, Math.max(merged + queue, 2 * spans.length));
        if (pool.length < filled + waitingBytes) pool = Arrays.copyOf(pool, Math.max(filled + waitingBytes, 2 * pool.length));
        if (order.length == 0) {
            parts = new int[LANES << 6];
            order = new int[LANES << 6];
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
    private int mergeLong(byte[] b, int start, int n, int[] out, int size) {
        if (next.length < n) {
            previous = new int[n];
            next = new int[n];
        }
        int[] ids = chain.length < n ? chain = new int[n] : chain;
        queued = 0;
        for (int i = 0; i < n; i++) {
            ids[i] = vocabulary.single[b[start + i] & 255];
            previous[i] = i - 1;
            next[i] = i + 1;
        }
        next[n - 1] = -1;
        for (int left = 0; left < n - 1; left++) offer(ids, left);
        while (queued > 0) {
            long entry = removeMin();
            int rank = (int) (entry >>> 32), left = (int) entry, right = next[left];
            // Each rank identifies exactly one pair. Adjacent merges invalidate old entries.
            if (ids[left] < 0 || right < 0 || rank != vocabulary.rank(ids[left], ids[right])) continue;
            ids[left] = rank >>> TIE;
            ids[right] = -1;
            next[left] = next[right];
            if (next[left] >= 0) previous[next[left]] = left;
            offer(ids, previous[left]);
            offer(ids, left);
        }
        int at = size;
        for (int i = 0; i >= 0; i = next[i]) out[at++] = ids[i];
        return at - size;
    }

    private void offer(int[] ids, int left) {
        if (left < 0 || next[left] < 0) return;
        int rank = vocabulary.rank(ids[left], ids[next[left]]);
        if (rank == NONE) return;
        long entry = (long) rank << 32 | left;
        if (queued == heap.length) heap = Arrays.copyOf(heap, Math.max(64, 2 * queued));
        int child = queued++;
        while (child > 0) {
            int parent = (child - 1) >>> 1;
            if (heap[parent] <= entry) break;
            heap[child] = heap[parent];
            child = parent;
        }
        heap[child] = entry;
    }

    private long removeMin() {
        long minimum = heap[0], last = heap[--queued];
        int parent = 0;
        while (parent < queued / 2) {
            int child = 2 * parent + 1;
            if (child + 1 < queued && heap[child + 1] < heap[child]) child++;
            if (last <= heap[child]) break;
            heap[parent] = heap[child];
            parent = child;
        }
        heap[parent] = last;
        return minimum;
    }

    /** Immutable indexes built outside any timer. */
    static final class Vocabulary {
        final int[] single = new int[256];
        /** Which splitting rules pieces follow. */
        final int rules;
        final long[] table;
        final int shift;
        final byte[][] pieces;
        final int[] longSlots;
        final int longShift;
        final long[] pairs;
        final int pairShift;
        /** Rank of every pair of bytes, so a merge begins without hashing. */
        final int[] bytePairs = new int[1 << 16];

        /** Null when the definition does not fit this layout. Its text then goes through the reference encoder. */
        static Vocabulary of(String[] names, String[] merges, IntFunction<byte[]> bytes) {
            return of(names, merges, bytes, LLAMA3_RULES, false);
        }

        /**
         * With {@code missingBytes}, a byte may lack a token. The caller then never passes text holding such a byte, which
         * the reference refuses or drops.
         */
        static Vocabulary of(String[] names, String[] merges, IntFunction<byte[]> bytes, int rules, boolean missingBytes) {
            try {
                return new Vocabulary(names, merges, bytes, rules, missingBytes);
            } catch (Unsupported e) {
                return null;
            }
        }

        private static final class Unsupported extends RuntimeException {
            Unsupported(String message) { super(message, null, false, false); }
        }

        private Vocabulary(String[] names, String[] merges, IntFunction<byte[]> source, int rules, boolean missingBytes) {
            this.rules = rules;
            if (names.length >= EDGE || merges.length >= 1 << 20) throw new Unsupported("Vocabulary too large to pack");
            Arrays.fill(single, -1);
            int bits = 33 - Integer.numberOfLeadingZeros(names.length);
            table = new long[4 << bits];
            shift = 64 - bits;
            pieces = new byte[names.length][];
            int longCount = 0;
            for (int id = 0; id < names.length; id++) if ((pieces[id] = source.apply(id)).length > SHORT) longCount++;
            int longBits = Math.max(16, 33 - Integer.numberOfLeadingZeros(longCount));
            longSlots = new int[1 << longBits];
            longShift = 64 - longBits;
            Arrays.fill(longSlots, -1);
            var ids = HashMap.<String, Integer>newHashMap(names.length);
            for (int id = 0; id < names.length; id++) {
                byte[] bytes = pieces[id];
                if (bytes.length <= SHORT) pieces[id] = null;
                // Qwen's </s> can be the result of a merge even when promoted to a
                // control. Keep the merge ID without indexing it as ordinary text.
                if (bytes.length == 0) {
                    if (rules == QWEN2_RULES) ids.put(names[id], id);
                    continue;
                }
                ids.put(names[id], id);
                if (bytes.length == 1) single[bytes[0] & 255] = id;
                byte[] padded = Arrays.copyOf(bytes, bytes.length + 16);
                if (bytes.length > SHORT) {
                    int slot = (int) (hashRange(padded, 0, bytes.length) >>> longShift);
                    while (longSlots[slot] >= 0) slot = slot + 1 & longSlots.length - 1;
                    longSlots[slot] = id;
                    continue;
                }
                long low = (long) LONG.get(padded, 0), high = (long) bytes.length << 56 | (long) LONG.get(padded, 8);
                int slot = (int) (hash(low, high) >>> shift) << 2;
                while (table[slot + 1] != 0) slot = slot + 4 & table.length - 1;
                table[slot] = low;
                table[slot + 1] = high;
                table[slot + 2] = id;
            }
            for (int b = 0; b < 256; b++) {
                if (single[b] >= 0) continue;
                if (!missingBytes) throw new Unsupported("Missing byte token");
                // No rule names this, so it never merges.
                single[b] = EDGE;
            }
            int pairBits = 33 - Integer.numberOfLeadingZeros(merges.length);
            pairs = new long[1 << pairBits];
            Arrays.fill(pairs, -1);
            pairShift = 64 - pairBits;
            int last = -1;
            for (String rule : merges) {
                int split = rule.indexOf(' ');
                String left = rule.substring(0, split), right = rule.substring(split + 1);
                Integer whole = ids.get(left + right), first = ids.get(left), second = ids.get(right);
                // A rule may reach a token that is never text here, such as a control token llama.cpp names by its text.
                if (whole == null || first == null || second == null) throw new Unsupported("Merge outside the text vocabulary");
                int target = whole;
                // Merge order follows the ID of the result. Rules with the same result keep their own order.
                int order = last >>> TIE == target ? last + 1 : target << TIE;
                if (order <= last || order >>> TIE != target) {
                    throw new Unsupported("Merge order does not follow IDs");
                }
                last = order;
                long key = (long) first << ID_BITS | second;
                place(key << ORDER_BITS | order);
            }
            for (int pair = 0; pair < bytePairs.length; pair++) {
                bytePairs[pair] = rank(single[pair >>> 8], single[pair & 255]);
            }
        }

        /** ID of a whole short piece, or -1. */
        int shortPiece(long low, long high, long hash) {
            for (int slot = (int) (hash >>> shift) << 2; table[slot + 1] != 0; slot = slot + 4 & table.length - 1) {
                if (table[slot] == low && table[slot + 1] == high) return (int) table[slot + 2];
            }
            return -1;
        }

        int longPiece(byte[] b, int start, int end, long hash) {
            int slot = (int) (hash >>> longShift);
            for (int id; (id = longSlots[slot]) >= 0; slot = slot + 1 & longSlots.length - 1) {
                byte[] piece = pieces[id];
                if (piece.length == end - start && Arrays.equals(b, start, end, piece, 0, piece.length)) return id;
            }
            return -1;
        }

        /** Every pair has two possible places. Move entries between them until each has its own. */
        private void place(long entry) {
            int slot = first(entry >>> ORDER_BITS, pairShift);
            for (int moves = 0; moves < 1000; moves++) {
                long other = pairs[slot];
                pairs[slot] = entry;
                if (other < 0) return;
                entry = other;
                long key = entry >>> ORDER_BITS;
                slot ^= first(key, pairShift) ^ second(key, pairShift);
            }
            throw new Unsupported("Merge table is too full");
        }

        private static int first(long key, int shift) { return (int) (key * MIX >>> shift); }
        private static int second(long key, int shift) { return (int) (key * 0xff51afd7ed558ccdL >>> shift); }

        int rank(int left, int right) { return rank(pairs, pairShift, left, right); }

        /**
         * Merge order of a pair, which holds the resulting ID above its low TIE bits, or NONE. At most one place holds
         * the pair. The other turns into all ones, so there is nothing to predict.
         */
        static int rank(long[] pairs, int shift, int left, int right) {
            long key = (long) left << ID_BITS | right;
            long a = pairs[first(key, shift)], b = pairs[second(key, shift)];
            return (int) ((a | -(a >>> ORDER_BITS ^ key) >> 63) & (b | -(b >>> ORDER_BITS ^ key) >> 63)) & NONE;
        }
    }
}
