package org.dynamisengine.burr;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;

/**
 * Research encoder that reads UTF-8 bytes once and finds whole pieces by a packed 16-byte key.
 *
 * <p>The design follows ideas published by Gigatoken (Marcel Rød, MIT) and Hugging Face Tokenizers 1.0 (Apache-2.0):
 * piece starts as 64-bit masks, packed keys for short pieces with their IDs beside the key, a table of recent pieces,
 * and merge order packed with the merged ID. The code is Burr's own.
 *
 * <p>The Vector API classifies the text when its module is present. Otherwise plain 64-bit arithmetic does the same
 * work, and nothing loads the incubator module. {@link #vectorized()} says which one runs.
 *
 * <p>{@link Vocabulary} is immutable and shareable. Confine each encoder, its scratch space and its tables of recent
 * pieces to one worker.
 * The tables of recent pieces have fixed sizes and compare every byte, so they can change speed but never IDs.
 */
public final class PackedEncoder {
    private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final int SHORT = 15, PAD = 192, SMALL_MERGE = 62, TIE = 7;
    /** A pair that no rule merges. It sorts after every rule. */
    private static final int NONE = (1 << 17 + TIE) - 1, EDGE = (1 << 17) - 1;
    private static final long MIX = 0x9e3779b97f4a7c15L, HIGH = 0x8080808080808080L;
    private static final int OTHER = 0, LETTER = 1, NUMBER = 2, SPACE = 3, NEWLINE = 4, QUOTE = 5, MULTI = 6, END = 7;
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

    private final Tokenizer reference;
    private final Vocabulary vocabulary;
    private final boolean remember;
    // Recent pieces, two per set. Four longs each: 8 key bytes, 7 key bytes plus length, then up to six 20-bit IDs
    // with a count.
    private static final int RECENT_BITS = 16, RECENT_SHIFT = 64 - RECENT_BITS;
    private final long[] recent = new long[4 << RECENT_BITS];
    private final byte[][] longKeys = new byte[4096][];
    private final int[][] longIds = new int[4096][];
    private final boolean vector;
    private Words words;
    private long[] planes = new long[0];
    private byte[] input = new byte[0];
    private int[] output = new int[0];
    private int[] parts = new int[64], ranks = new int[64];
    private int[] previous = new int[0], next = new int[0];
    private long[] heap = new long[0];
    private int queued, evict;
    private long merged, referenceCalls;

    public PackedEncoder(TokenizerDefinition definition, String expectedId) {
        this(definition, expectedId, true, vectorModule());
    }

    /** Choose each part, for trials. */
    public PackedEncoder(TokenizerDefinition definition, String expectedId, boolean remember, boolean vector) {
        if (vector && !vectorModule()) throw new IllegalStateException("Add the module jdk.incubator.vector");
        reference = Tokenizer.prepare(definition, expectedId);
        vocabulary = new Vocabulary(definition, reference);
        this.remember = remember;
        this.vector = vector;
        words = remember ? new Words(20, 17) : null;
    }

    /** Another worker with its own small tables, sharing the vocabulary and the words every worker has met. */
    public PackedEncoder(PackedEncoder other, Words words) {
        reference = other.reference;
        vocabulary = other.vocabulary;
        remember = other.remember;
        vector = other.vector;
        this.words = words;
    }

    /**
     * Words met by any worker. A slot is claimed once, filled, then published by its length word, and never changes
     * again. Readers take no lock. A full group simply stops accepting words.
     */
    public static final class Words {
        private static final VarHandle AT = MethodHandles.arrayElementVarHandle(long[].class);
        private final long[] small, middle;
        private final int smallShift, middleShift;

        public Words(int smallBits, int middleBits) {
            small = new long[4 << smallBits];
            middle = new long[8 << middleBits];
            smallShift = 64 - smallBits + 2;
            middleShift = 64 - middleBits + 1;
        }

        int find(long low, long high, long hash) {
            int slot = (int) (hash >>> smallShift) << 4;
            for (int end = slot + 16; slot < end; slot += 4) {
                long seen = (long) AT.getAcquire(small, slot + 1);
                if (seen == high && small[slot] == low) return slot;
                if (seen == 0) return -1;
            }
            return -1;
        }

        void add(long low, long high, long hash, long first, long second) {
            int slot = (int) (hash >>> smallShift) << 4;
            for (int end = slot + 16; slot < end; slot += 4) {
                if ((long) AT.getAcquire(small, slot + 1) == 0 && AT.compareAndSet(small, slot + 1, 0L, -1L)) {
                    small[slot] = low;
                    small[slot + 2] = first;
                    small[slot + 3] = second;
                    AT.setRelease(small, slot + 1, high);
                    return;
                }
            }
        }

        int findMiddle(long a, long b, long c, long d, long hash) {
            int slot = (int) (hash >>> middleShift) << 4;
            for (int end = slot + 16; slot < end; slot += 8) {
                long seen = (long) AT.getAcquire(middle, slot + 3);
                if (seen == d && middle[slot] == a && middle[slot + 1] == b && middle[slot + 2] == c) return slot;
                if (seen == 0) return -1;
            }
            return -1;
        }

        void addMiddle(long a, long b, long c, long d, long hash, int[] ids, int from, int count) {
            if (count > 12) return;
            int slot = (int) (hash >>> middleShift) << 4;
            for (int end = slot + 16; slot < end; slot += 8) {
                if ((long) AT.getAcquire(middle, slot + 3) == 0 && AT.compareAndSet(middle, slot + 3, 0L, -1L)) {
                    middle[slot] = a;
                    middle[slot + 1] = b;
                    middle[slot + 2] = c;
                    for (int k = 0; k < count; k += 3) {
                        long packed = k == 0 ? (long) count << 60 : 0;
                        for (int j = 0; j < 3 && k + j < count; j++) packed |= (long) ids[from + k + j] << 20 * j;
                        middle[slot + 4 + k / 3] = packed;
                    }
                    AT.setRelease(middle, slot + 3, d);
                    return;
                }
            }
        }

        public String filled() {
            int a = 0, b = 0;
            for (int i = 1; i < small.length; i += 4) if (small[i] != 0) a++;
            for (int i = 3; i < middle.length; i += 8) if (middle[i] != 0) b++;
            return a + " of " + small.length / 4 + " short, " + b + " of " + middle.length / 8 + " longer, "
                    + (small.length + middle.length >> 17) + " MB";
        }
    }

    private static boolean vectorModule() { return ModuleLayer.boot().findModule("jdk.incubator.vector").isPresent(); }

    public Tokenizer reference() { return reference; }
    public boolean vectorized() { return vector; }
    /** Pieces that went through the merge loop, and calls passed to the reference encoder. */
    public long mergedPieces() { return merged; }
    public long referenceCalls() { return referenceCalls; }
    /** Bytes this worker holds between calls. The shared vocabulary is separate. */
    public long retainedBytes() {
        long bytes = 8L * (recent.length + heap.length + planes.length) + input.length;
        bytes += 4L * (output.length + parts.length + ranks.length + previous.length + next.length);
        for (int i = 0; i < longKeys.length; i++) {
            bytes += 8;
            if (longKeys[i] != null) bytes += 32 + longKeys[i].length + 4L * longIds[i].length;
        }
        return bytes;
    }
    public long sharedBytes() { return vocabulary.bytes(); }

    public int[] encode(String text, EncodeOptions options) {
        int n = text == null || options == null || options.parseSpecial() ? -1 : load(text);
        if (n < 0) {
            referenceCalls++;
            return reference.encode(text, options);
        }
        if (output.length < n + 8) output = new int[n + 8];
        int size = 0;
        if (options.addBos()) output[size++] = reference.bosTokenId();
        return Arrays.copyOf(output, pieces(input, n, output, size));
    }

    private int pieces(byte[] b, int n, int[] out, int size) {
        int blocks = (n + 128) >>> 6;
        if (planes.length < blocks * 8) planes = new long[blocks * 8 + (blocks & -8)];
        if (vector) VectorPlanes.fill(b, blocks, planes);
        else fill(b, blocks, planes);
        int base = 0;
        while (base < n) {
            // Every window opens at the start of a piece, so it needs nothing from the text before it.
            if (((long) LONG.get(b, base) & 0x8080) == 0) {
                long starts = starts(planes, b, base);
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
            int end = pieceEnd(b, base, n, (long) LONG.get(b, base));
            size = piece(b, base, end, out, size);
            base = end;
        }
        return size;
    }

    /**
     * Piece starts after {@code base}, one bit per byte, for the part of the next 64 bytes that this window settles.
     * Zero means the general rules must find the next end.
     */
    private static long starts(long[] planes, byte[] b, int base) {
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
        long digitStart = digits & ~(digits << 1), fourth = digits & digits << 1 & digits << 2 & digits << 3;
        while (digitStart != 0) {
            start |= digitStart;
            digitStart = digitStart << 3 & fourth;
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
        long high = (long) LONG.get(b, start + 8) & KEEP_HIGH[length] | (long) length << 56;
        long hash = hash(low, high);
        int slot = (int) (hash >>> RECENT_SHIFT) << 2;
        long[] recent = this.recent;
        if (recent[slot] != low || recent[slot + 1] != high) {
            slot ^= 4;
            if (recent[slot] != low || recent[slot + 1] != high) {
                return newPiece(b, start, end, low, high, hash, out, size);
            }
        }
        return emit(recent[slot + 2], recent, slot, out, size);
    }

    private static int emit(long ids, long[] recent, int slot, int[] out, int size) {
        out[size] = (int) ids & 0xfffff;
        out[size + 1] = (int) (ids >>> 20) & 0xfffff;
        out[size + 2] = (int) (ids >>> 40) & 0xfffff;
        int count = (int) (ids >>> 60);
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
        Words words = this.words;
        if (words != null) {
            int found = words.find(low, high, hash);
            if (found >= 0) {
                long first = words.small[found + 2], second = words.small[found + 3];
                int slot = (int) (hash >>> RECENT_SHIFT) << 2;
                long other = recent[slot + 1];
                if (other != 0 && (int) (hash(recent[slot], other) >>> RECENT_SHIFT) << 2 == slot) slot ^= 4;
                recent[slot] = low;
                recent[slot + 1] = high;
                recent[slot + 2] = first;
                recent[slot + 3] = second;
                return emit(first, recent, slot, out, size);
            }
        }
        int count = 1, id = vocabulary.shortPiece(low, high, hash);
        if (id >= 0) out[size] = id;
        else count = merge(b, start, end, out, size);
        if (remember && count <= 6) {
            int slot = (int) (hash >>> RECENT_SHIFT) << 2;
            // An entry keeps its own first place. Newer ones share the second.
            long other = recent[slot + 1];
            if (other != 0 && (int) (hash(recent[slot], other) >>> RECENT_SHIFT) << 2 == slot) slot ^= 4;
            long first = (long) count << 60, second = 0;
            for (int k = 0; k < count; k++) {
                if (k < 3) first |= (long) out[size + k] << 20 * k;
                else second |= (long) out[size + k] << 20 * (k - 3);
            }
            recent[slot] = low;
            recent[slot + 1] = high;
            recent[slot + 2] = first;
            recent[slot + 3] = second;
            if (words != null) words.add(low, high, hash, first, second);
        }
        return size + count;
    }

    private int longPiece(byte[] b, int start, int end, int[] out, int size) {
        int length = end - start;
        Words words = this.words;
        if (words == null || length > 31) return longer(b, start, end, out, size);
        long k0 = (long) LONG.get(b, start), k1 = (long) LONG.get(b, start + 8);
        long k2 = (long) LONG.get(b, start + 16) & KEEP_LOW[length - 16];
        long k3 = (long) LONG.get(b, start + 24) & KEEP_HIGH[length - 16] | (long) length << 56;
        long hash = ((k0 ^ Long.rotateLeft(k1, 23)) * MIX ^ (k2 ^ Long.rotateLeft(k3, 29)) * 0xff51afd7ed558ccdL) * MIX;
        int slot = words.findMiddle(k0, k1, k2, k3, hash);
        if (slot >= 0) {
            long[] m = words.middle;
            int count = (int) (m[slot + 4] >>> 60);
            for (int k = 0; k < count; k++) out[size + k] = (int) (m[slot + 4 + k / 3] >>> 20 * (k % 3)) & 0xfffff;
            return size + count;
        }
        int count = longer(b, start, end, out, size) - size;
        words.addMiddle(k0, k1, k2, k3, hash, out, size, count);
        return size + count;
    }

    private int longer(byte[] b, int start, int end, int[] out, int size) {
        long hash = hashRange(b, start, end);
        int id = vocabulary.longPiece(b, start, end, hash);
        if (id >= 0) {
            out[size++] = id;
            return size;
        }
        int slot = (int) (hash >>> 52);
        byte[] key = longKeys[slot];
        if (key != null && Arrays.equals(b, start, end, key, 0, key.length)) {
            int[] ids = longIds[slot];
            System.arraycopy(ids, 0, out, size, ids.length);
            return size + ids.length;
        }
        int count = merge(b, start, end, out, size);
        if (remember && end - start <= 256) {
            longKeys[slot] = Arrays.copyOfRange(b, start, end);
            longIds[slot] = Arrays.copyOfRange(out, size, size + count);
        }
        return size + count;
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
    private static int kindAt(byte[] b, int i, int n) {
        if (i >= n) return END;
        int cp = codePoint(b, i);
        return cp < BMP.length ? BMP[cp] : Llama3CharacterClasses.of(cp);
    }

    /** Tokenizer.pieceEnd restated on UTF-8. The caller has already handled contractions. */
    private static int generalEnd(byte[] b, int start, int n) {
        int kind = kindAt(b, start, n), end = start + width(codePoint(b, start)), after = kindAt(b, end, n);
        boolean newline = b[start] == '\n' || b[start] == '\r';
        if (kind == LETTER || kind != NUMBER && !newline && after == LETTER) {
            while (kindAt(b, end, n) == LETTER) end += width(codePoint(b, end));
            return end;
        }
        if (kind == NUMBER) {
            for (int count = 1; count < 3 && kindAt(b, end, n) == NUMBER; count++) end += width(codePoint(b, end));
            return end;
        }
        if (kind == OTHER || b[start] == ' ' && after == OTHER) {
            while (kindAt(b, end, n) == OTHER) end += width(codePoint(b, end));
            while (end < n && (b[end] == '\n' || b[end] == '\r')) end++;
            return end;
        }
        int afterBreak = -1, last = start, count = 0;
        end = start;
        while (kindAt(b, end, n) == SPACE) {
            last = end;
            boolean breaks = b[end] == '\n' || b[end] == '\r';
            end += width(codePoint(b, end));
            count++;
            if (breaks) afterBreak = end;
        }
        if (afterBreak >= 0) return afterBreak;
        return end < n && count > 1 ? last : end;
    }

    /** Byte-pair merging by rank, then leftmost. Returns the ID count written at {@code size}. */
    private int merge(byte[] b, int start, int end, int[] out, int size) {
        merged++;
        int n = end - start;
        if (n > SMALL_MERGE) return mergeLong(b, start, n, out, size);
        // Parts stay at their first byte, counted from 1. Set bits mark live parts, with an edge on either side that no
        // rule joins, so each step does the same work whatever it finds.
        int[] parts = this.parts, order = this.ranks, single = vocabulary.single, bytePairs = vocabulary.bytePairs;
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
            order[at] = Vocabulary.rank(pairs, shift, id, parts[next]) << 6 | at;
            order[previous] = Vocabulary.rank(pairs, shift, parts[previous], id) << 6 | previous;
        }
        int count = 0;
        for (live &= (1L << n + 1) - 2; live != 0; live &= live - 1) {
            out[size + count++] = parts[Long.numberOfTrailingZeros(live)];
        }
        return count;
    }

    private static int least(int[] v, int i) {
        int a = Math.min(Math.min(v[i], v[i + 1]), Math.min(v[i + 2], v[i + 3]));
        int b = Math.min(Math.min(v[i + 4], v[i + 5]), Math.min(v[i + 6], v[i + 7]));
        int c = Math.min(Math.min(v[i + 8], v[i + 9]), Math.min(v[i + 10], v[i + 11]));
        int d = Math.min(Math.min(v[i + 12], v[i + 13]), Math.min(v[i + 14], v[i + 15]));
        return Math.min(Math.min(a, b), Math.min(c, d));
    }

    private int mergeLong(byte[] b, int start, int n, int[] out, int size) {
        if (next.length < n) {
            next = new int[n];
            previous = new int[n];
        }
        int[] ids = parts.length < n ? parts = new int[n] : parts;
        if (ranks.length < n) ranks = new int[n];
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
    private static final class Vocabulary {
        final int[] single = new int[256];
        final long[] table;
        final int shift;
        final byte[][] pieces;
        final int[] longSlots;
        final long[] pairs;
        final int pairShift;
        /** Rank of every pair of bytes, so a merge begins without hashing. */
        final int[] bytePairs = new int[1 << 16];

        Vocabulary(TokenizerDefinition definition, Tokenizer reference) {
            String[] names = definition.vocabulary(), merges = definition.merges();
            if (names.length >= EDGE || merges.length >= 1 << 20) {
                throw new IllegalArgumentException("Vocabulary too large to pack");
            }
            Arrays.fill(single, -1);
            int bits = 33 - Integer.numberOfLeadingZeros(names.length);
            table = new long[4 << bits];
            shift = 64 - bits;
            pieces = new byte[names.length][];
            longSlots = new int[1 << 16];
            Arrays.fill(longSlots, -1);
            var ids = HashMap.<String, Integer>newHashMap(names.length);
            for (int id = 0; id < names.length; id++) {
                byte[] bytes = reference.tokenBytes(id, false);
                if (bytes.length == 0) continue;
                ids.put(names[id], id);
                if (bytes.length == 1) single[bytes[0] & 255] = id;
                byte[] padded = Arrays.copyOf(bytes, bytes.length + 16);
                if (bytes.length > SHORT) {
                    pieces[id] = bytes;
                    int slot = (int) (hashRange(padded, 0, bytes.length) >>> 48);
                    while (longSlots[slot] >= 0) slot = slot + 1 & 0xffff;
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
            for (int id : single) if (id < 0) throw new IllegalArgumentException("Missing byte token");
            int pairBits = 33 - Integer.numberOfLeadingZeros(merges.length);
            pairs = new long[1 << pairBits];
            Arrays.fill(pairs, -1);
            pairShift = 64 - pairBits;
            int last = -1;
            for (String rule : merges) {
                int split = rule.indexOf(' ');
                String left = rule.substring(0, split), right = rule.substring(split + 1);
                int target = ids.get(left + right);
                // Merge order follows the ID of the result. Rules with the same result keep their own order.
                int order = last >>> TIE == target ? last + 1 : target << TIE;
                if (order <= last || order >>> TIE != target) {
                    throw new IllegalArgumentException("Merge order does not follow IDs");
                }
                last = order;
                long key = (long) ids.get(left) << 17 | ids.get(right);
                place(key << 17 + TIE | order);
            }
            for (int pair = 0; pair < bytePairs.length; pair++) {
                bytePairs[pair] = rank(single[pair >>> 8], single[pair & 255]);
            }
        }

        long bytes() {
            long bytes = 8L * (table.length + pairs.length);
            bytes += 4L * (longSlots.length + bytePairs.length + single.length);
            for (byte[] piece : pieces) bytes += 4 + (piece == null ? 0 : 16 + piece.length);
            return bytes;
        }

        /** ID of a whole short piece, or -1. */
        int shortPiece(long low, long high, long hash) {
            for (int slot = (int) (hash >>> shift) << 2; table[slot + 1] != 0; slot = slot + 4 & table.length - 1) {
                if (table[slot] == low && table[slot + 1] == high) return (int) table[slot + 2];
            }
            return -1;
        }

        int longPiece(byte[] b, int start, int end, long hash) {
            int slot = (int) (hash >>> 48);
            for (int id; (id = longSlots[slot]) >= 0; slot = slot + 1 & 0xffff) {
                byte[] piece = pieces[id];
                if (piece.length == end - start && Arrays.equals(b, start, end, piece, 0, piece.length)) return id;
            }
            return -1;
        }

        /** Every pair has two possible places. Move entries between them until each has its own. */
        private void place(long entry) {
            int slot = first(entry >>> 17 + TIE, pairShift);
            for (int moves = 0; moves < 1000; moves++) {
                long other = pairs[slot];
                pairs[slot] = entry;
                if (other < 0) return;
                entry = other;
                long key = entry >>> 17 + TIE;
                slot ^= first(key, pairShift) ^ second(key, pairShift);
            }
            throw new IllegalArgumentException("Merge table is too full");
        }

        private static int first(long key, int shift) { return (int) (key * MIX >>> shift); }
        private static int second(long key, int shift) { return (int) (key * 0xff51afd7ed558ccdL >>> shift); }

        int rank(int left, int right) { return rank(pairs, pairShift, left, right); }

        /**
         * Merge order of a pair, which holds the resulting ID above its low TIE bits, or NONE. At most one place holds
         * the pair. The other turns into all ones, so there is nothing to predict.
         */
        static int rank(long[] pairs, int shift, int left, int right) {
            long key = (long) left << 17 | right;
            long a = pairs[first(key, shift)], b = pairs[second(key, shift)];
            return (int) ((a | -(a >>> 17 + TIE ^ key) >> 63) & (b | -(b >>> 17 + TIE ^ key) >> 63)) & NONE;
        }
    }
}
