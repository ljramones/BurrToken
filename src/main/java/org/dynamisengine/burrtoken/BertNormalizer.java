package org.dynamisengine.burrtoken;

import java.util.Arrays;
import java.util.List;

/**
 * Hugging Face tokenizers' BertNormalizer with clean_text, handle_chinese_chars, strip_accents and lowercase set, and
 * the character classes of its BertPreTokenizer. It follows the reference's stage order and uses its Unicode data
 * ({@link BertTables}), never the JDK's, so the result does not depend on the Java version or the default locale:
 * <ol>
 *   <li>delete NUL, U+FFFD and controls (Cc, Cf and Co, except tab, LF and CR), then map whitespace to a space;</li>
 *   <li>surround each ideograph with spaces;</li>
 *   <li>decompose the whole text canonically (NFD, Unicode 9.0.0), with canonical ordering;</li>
 *   <li>delete nonspacing marks (Mn);</li>
 *   <li>lowercase each scalar (Unicode 17.0.0).</li>
 * </ol>
 */
final class BertNormalizer {
    private BertNormalizer() {}

    private static final int[] CLASS_START, COMBINING_START, COMBINING, DECOMPOSED, DECOMPOSITION_AT;
    private static final int[] LOWER_FIRST, LOWER_LAST, LOWER_TARGET, EXPANDING, EXPANSION_AT;
    private static final byte[] CLASS, LOWER_STRIDE, DECOMPOSITION_LENGTH, EXPANSION_LENGTH;
    private static final byte[] ASCII = new byte[128];
    /** Canonical-ordering runs up to this length use an insertion sort; longer ones a sort of packed keys. */
    private static final int SHORT_RUN = 32;

    static {
        String classes = BertTables.CLASSES;
        CLASS_START = new int[classes.length() / 2];
        CLASS = new byte[CLASS_START.length];
        for (int i = 0; i < CLASS_START.length; i++) {
            char high = classes.charAt(2 * i);
            CLASS_START[i] = (high & 31) << 16 | classes.charAt(2 * i + 1);
            CLASS[i] = (byte) (high >>> 5);
        }
        String combining = BertTables.COMBINING;
        COMBINING_START = new int[combining.length() / 2];
        COMBINING = new int[COMBINING_START.length];
        for (int i = 0; i < COMBINING_START.length; i++) {
            char high = combining.charAt(2 * i);
            COMBINING_START[i] = (high & 31) << 16 | combining.charAt(2 * i + 1);
            COMBINING[i] = high >>> 5;
        }
        int[][] decompositions = entries(BertTables.DECOMPOSITIONS);
        DECOMPOSED = decompositions[0];
        DECOMPOSITION_AT = decompositions[1];
        DECOMPOSITION_LENGTH = bytes(decompositions[2]);
        int[][] expansions = entries(BertTables.LOWER_EXPANDING);
        EXPANDING = expansions[0];
        EXPANSION_AT = expansions[1];
        EXPANSION_LENGTH = bytes(expansions[2]);
        String lower = BertTables.LOWER;
        int runs = lower.length() / 5;
        LOWER_FIRST = new int[runs];
        LOWER_LAST = new int[runs];
        LOWER_TARGET = new int[runs];
        LOWER_STRIDE = new byte[runs];
        for (int i = 0; i < runs; i++) {
            char high = lower.charAt(5 * i);
            LOWER_FIRST[i] = (high & 31) << 16 | lower.charAt(5 * i + 1);
            LOWER_LAST[i] = LOWER_FIRST[i] + lower.charAt(5 * i + 2);
            LOWER_TARGET[i] = lower.charAt(5 * i + 3) << 16 | lower.charAt(5 * i + 4);
            LOWER_STRIDE[i] = (byte) (high >>> 5);
        }
        for (int c = 0; c < 128; c++) ASCII[c] = (byte) lookup(c);
    }

    /** Keys, offsets and UTF-16 lengths of a table of length-prefixed entries. */
    private static int[][] entries(String table) {
        int count = 0;
        for (int at = 0; at < table.length(); at += 2 + (table.charAt(at) >>> 5)) count++;
        int[][] out = new int[3][count];
        for (int i = 0, at = 0; i < count; i++) {
            char high = table.charAt(at);
            out[0][i] = (high & 31) << 16 | table.charAt(at + 1);
            out[1][i] = at + 2;
            out[2][i] = high >>> 5;
            at += 2 + (high >>> 5);
        }
        return out;
    }

    private static byte[] bytes(int[] values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) out[i] = (byte) values[i];
        return out;
    }

    /** The tables, for the definition identity. */
    static List<String> tables() {
        return List.of(BertTables.CLASSES, BertTables.COMBINING, BertTables.DECOMPOSITIONS, BertTables.LOWER,
                BertTables.LOWER_EXPANDING);
    }

    private static int lookup(int cp) {
        int at = Arrays.binarySearch(CLASS_START, cp);
        return CLASS[at >= 0 ? at : -at - 2];
    }

    /** One of the BertTables classes. */
    static int kind(int cp) { return cp < 128 ? ASCII[cp] : lookup(cp); }

    static int combiningClass(int cp) {
        if (cp < 0x300) return 0;
        int at = Arrays.binarySearch(COMBINING_START, cp);
        return COMBINING[at >= 0 ? at : -at - 2];
    }

    private static final class Scalars {
        int[] data;
        int size;

        Scalars(int capacity) { data = new int[Math.max(16, capacity)]; }

        void add(int cp) {
            if (size == data.length) data = Arrays.copyOf(data, Math.addExact(size, size >> 1));
            data[size++] = cp;
        }

        void addUtf16(String table, int at, int length) {
            for (int end = at + length; at < end;) {
                int cp = table.codePointAt(at);
                add(cp);
                at += Character.charCount(cp);
            }
        }
    }

    /** The normalized scalars of a well-formed text. */
    static int[] normalize(String text) {
        var decomposed = new Scalars(text.length() + (text.length() >> 2));
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            int kind = kind(cp);
            if (kind == BertTables.DELETE) continue;
            if (kind == BertTables.SPACE) {
                decomposed.add(' ');
                continue;
            }
            if (kind == BertTables.IDEOGRAPH) decomposed.add(' ');
            decompose(cp, decomposed);
            if (kind == BertTables.IDEOGRAPH) decomposed.add(' ');
        }
        reorder(decomposed.data, decomposed.size);
        var out = new Scalars(decomposed.size);
        for (int i = 0; i < decomposed.size; i++) {
            int cp = decomposed.data[i];
            if (kind(cp) != BertTables.NONSPACING) lowercase(cp, out);
        }
        return Arrays.copyOf(out.data, out.size);
    }

    private static void decompose(int cp, Scalars out) {
        if (cp < 0xc0) {
            out.add(cp);
        } else if (cp >= 0xac00 && cp < 0xac00 + 11172) {
            // Hangul syllables decompose algorithmically into conjoining jamo.
            int s = cp - 0xac00;
            out.add(0x1100 + s / 588);
            out.add(0x1161 + s % 588 / 28);
            if (s % 28 != 0) out.add(0x11a7 + s % 28);
        } else {
            int at = Arrays.binarySearch(DECOMPOSED, cp);
            if (at < 0) out.add(cp);
            else out.addUtf16(BertTables.DECOMPOSITIONS, DECOMPOSITION_AT[at], DECOMPOSITION_LENGTH[at]);
        }
    }

    /** Canonical ordering: each run of non-starters is sorted stably by combining class. */
    private static void reorder(int[] scalars, int size) {
        for (int i = 0; i < size;) {
            if (combiningClass(scalars[i]) == 0) {
                i++;
                continue;
            }
            int end = i + 1;
            while (end < size && combiningClass(scalars[end]) != 0) end++;
            if (end - i <= SHORT_RUN) {
                for (int k = i + 1; k < end; k++) {
                    int cp = scalars[k], ccc = combiningClass(cp), m = k - 1;
                    while (m >= i && combiningClass(scalars[m]) > ccc) {
                        scalars[m + 1] = scalars[m];
                        m--;
                    }
                    scalars[m + 1] = cp;
                }
            } else {
                // Class, then original position: a stable order without quadratic work on long runs.
                long[] keys = new long[end - i];
                for (int k = i; k < end; k++) keys[k - i] = (long) combiningClass(scalars[k]) << 32 | (k - i);
                Arrays.sort(keys);
                int[] run = Arrays.copyOfRange(scalars, i, end);
                for (int k = 0; k < keys.length; k++) scalars[i + k] = run[(int) keys[k]];
            }
            i = end;
        }
    }

    private static void lowercase(int cp, Scalars out) {
        if (cp < 128) {
            out.add(cp >= 'A' && cp <= 'Z' ? cp + 32 : cp);
            return;
        }
        int at = Arrays.binarySearch(EXPANDING, cp);
        if (at >= 0) {
            out.addUtf16(BertTables.LOWER_EXPANDING, EXPANSION_AT[at], EXPANSION_LENGTH[at]);
            return;
        }
        at = Arrays.binarySearch(LOWER_FIRST, cp);
        if (at < 0) at = -at - 2;
        if (at >= 0 && cp <= LOWER_LAST[at] && (cp - LOWER_FIRST[at]) % LOWER_STRIDE[at] == 0) {
            out.add(LOWER_TARGET[at] + cp - LOWER_FIRST[at]);
        } else {
            out.add(cp);
        }
    }
}
