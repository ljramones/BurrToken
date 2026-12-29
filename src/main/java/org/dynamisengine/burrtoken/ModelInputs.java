package org.dynamisengine.burrtoken;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.INCOMPATIBLE_OPTIONS;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.LIMIT_EXCEEDED;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.UNSUPPORTED_RULE;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Fixed-width BERT model inputs for a tokenizer whose definition carries a validated BERT template: an experimental
 * {@code tokenizer.json} WordPiece definition whose {@code post_processor} is the BERT {@code TemplateProcessing} or
 * {@code BertProcessing}. Obtain one with {@link Tokenizer#modelInputs()}.
 *
 * <p>A single sentence becomes {@code [CLS] A [SEP]}; a pair becomes {@code [CLS] A [SEP] B [SEP]}, with type 0 through
 * the first {@code [SEP]} and type 1 after it. Results are padded on the right with {@code [PAD]} to the requested
 * length. Each sequence's content is exactly {@code encode(text, new EncodeOptions(false, parseSpecial))}; nothing here
 * changes {@code encode}, {@code count} or {@link EncodeOptions#RAW}. An empty second sequence is not an absent one:
 * {@code pair(a, "")} gives {@code [CLS] A [SEP] [SEP]}, while {@code single(a)} gives {@code [CLS] A [SEP]}.
 *
 * <p>Truncation follows Hugging Face tokenizers' {@code longest_first} strategy exactly. With {@code n} positions
 * left for content after the template, a pair that does not fit keeps the shorter sequence whole when it uses at most
 * half of them and gives the rest to the longer one; otherwise each keeps half, and an odd position goes to the longer
 * sequence, or to the second when both have the same length. Pieces are removed from the right, regardless of word
 * boundaries.
 *
 * <p>A batch has one row per input, in order, each equal to the corresponding individual call. Its size is checked
 * first: at most {@link #MAX_BATCH_POSITIONS} positions per array. Every row is then encoded and checked, in order,
 * before any result array is allocated. A failing row fails the whole call with {@link ModelInputBatch.Failure},
 * naming the earliest such row; no partial result is returned. An empty list gives an empty batch.
 *
 * <p>Instances hold no mutable state and are safe to share between threads. Keep texts and lists unchanged until a
 * call returns.
 *
 * @since 2.2.0
 */
public final class ModelInputs {
    /** The largest {@code rows * length} a batch may have. */
    public static final int MAX_BATCH_POSITIONS = 1 << 24;

    private final Tokenizer tokenizer;
    private final int cls, sep, pad;
    private final boolean pairs;

    ModelInputs(Tokenizer tokenizer, int cls, int sep, int pad, boolean pairs) {
        this.tokenizer = tokenizer;
        this.cls = cls;
        this.sep = sep;
        this.pad = pad;
        this.pairs = pairs;
    }

    /** Whether the definition's template covers pairs. */
    public boolean supportsPairs() { return pairs; }

    /**
     * {@code [CLS] A [SEP]} and padding. Needs a length of at least 2.
     *
     * @throws NullPointerException if {@code text} or {@code options} is null
     * @throws IllegalArgumentException with {@link TokenizerFailure.Code#INCOMPATIBLE_OPTIONS} for a length below 2,
     *         {@link TokenizerFailure.Code#LIMIT_EXCEEDED} when the content does not fit and overflow is
     *         {@code REFUSE}, or {@link TokenizerFailure.Code#MALFORMED_INPUT} for malformed UTF-16
     */
    public ModelInput single(String text, ModelInputOptions options) {
        Objects.requireNonNull(text, "text");
        check(options, 2);
        int[] a = content(text, options);
        int width = options.length();
        int[] ids = new int[width], mask = new int[width], types = new int[width];
        long shape = frame(a, null, options, ids, mask, types, 0);
        return new ModelInput(ids, mask, types, (int) shape, truncatedFlag(shape));
    }

    /**
     * {@code [CLS] A [SEP] B [SEP]} and padding. Needs a length of at least 3 and a definition whose template covers
     * pairs.
     *
     * @throws NullPointerException if a text or {@code options} is null
     * @throws IllegalArgumentException with {@link TokenizerFailure.Code#UNSUPPORTED_RULE} without a pair template,
     *         {@link TokenizerFailure.Code#INCOMPATIBLE_OPTIONS} for a length below 3,
     *         {@link TokenizerFailure.Code#LIMIT_EXCEEDED} when the content does not fit and overflow is
     *         {@code REFUSE}, or {@link TokenizerFailure.Code#MALFORMED_INPUT} for malformed UTF-16
     */
    public ModelInput pair(String first, String second, ModelInputOptions options) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        checkPairs();
        check(options, 3);
        int[] a = content(first, options), b = content(second, options);
        int width = options.length();
        int[] ids = new int[width], mask = new int[width], types = new int[width];
        long shape = frame(a, b, options, ids, mask, types, 0);
        return new ModelInput(ids, mask, types, (int) shape, truncatedFlag(shape));
    }

    /** One row per text, each as {@link #single}. */
    public ModelInputBatch singles(List<String> texts, ModelInputOptions options) {
        Objects.requireNonNull(texts, "texts");
        check(options, 2);
        String[] a = rows(texts, "texts");
        return batch(a, null, options);
    }

    /** One row per index, each as {@link #pair} of {@code first.get(i)} and {@code second.get(i)}; sizes must match. */
    public ModelInputBatch pairs(List<String> first, List<String> second, ModelInputOptions options) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        checkPairs();
        check(options, 3);
        String[] a = rows(first, "first"), b = rows(second, "second");
        if (a.length != b.length)
            throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Pair lists differ in size: " + a.length + " and " + b.length);
        return batch(a, b, options);
    }

    private void checkPairs() {
        if (!pairs)
            throw new InvalidArgument(UNSUPPORTED_RULE, "post_processor.pair: this tokenizer.json declares no pair template");
    }

    private static String[] rows(List<String> texts, String name) {
        String[] rows = texts.toArray(String[]::new);
        for (int i = 0; i < rows.length; i++) if (rows[i] == null) throw new NullPointerException(name + " row " + i);
        return rows;
    }

    private ModelInputBatch batch(String[] a, String[] b, ModelInputOptions options) {
        int width = options.length(), rows = a.length, template = b == null ? 2 : 3;
        long positions = (long) rows * width;
        if (positions > MAX_BATCH_POSITIONS)
            throw new InvalidArgument(LIMIT_EXCEEDED, rows + " rows of " + width + " positions exceed " + MAX_BATCH_POSITIONS);
        // Encode and check every row, in order, before any result array exists.
        int[][] first = new int[rows][], second = b == null ? null : new int[rows][];
        for (int row = 0; row < rows; row++) {
            try {
                first[row] = content(a[row], options);
            } catch (InvalidArgument e) {
                throw new ModelInputBatch.Failure(row, b == null ? "" : ", first text,", e);
            }
            if (b != null) {
                try {
                    second[row] = content(b[row], options);
                } catch (InvalidArgument e) {
                    throw new ModelInputBatch.Failure(row, ", second text,", e);
                }
            }
            long pieces = (long) first[row].length + (b == null ? 0 : second[row].length);
            if (pieces > width - template && options.overflow() == ModelInputOptions.Overflow.REFUSE)
                throw new ModelInputBatch.Failure(row, "", overflow(pieces + template, width));
        }
        int[] ids = new int[(int) positions], mask = new int[(int) positions], types = new int[(int) positions];
        int[] lengths = new int[rows];
        boolean[] truncated = new boolean[rows];
        for (int row = 0; row < rows; row++) {
            long shape = frame(first[row], b == null ? null : second[row], options, ids, mask, types, row * width);
            lengths[row] = (int) shape;
            truncated[row] = truncatedFlag(shape);
        }
        return new ModelInputBatch(rows, width, ids, mask, types, lengths, truncated);
    }

    static void check(ModelInputOptions options, int frame) {
        Objects.requireNonNull(options, "options");
        if (options.length() < frame)
            throw new InvalidArgument(INCOMPATIBLE_OPTIONS, (frame == 2 ? "A single sentence" : "A pair")
                    + " needs a length of at least " + frame + " for its template, was " + options.length());
    }

    private int[] content(String text, ModelInputOptions options) {
        return tokenizer.encode(text, new EncodeOptions(false, options.parseSpecial()));
    }

    /**
     * Pieces kept from sequences of {@code a} and {@code b} pieces with {@code budget} content positions, as Hugging
     * Face tokenizers' {@code truncate_encodings} with {@code LongestFirst} computes them. Returns {keepA, keepB}.
     */
    static int[] keep(int a, int b, int budget) {
        if ((long) a + b <= budget) return new int[]{a, b};
        boolean swap = a > b;
        int shorter = Math.min(a, b), longer;
        longer = shorter > budget ? shorter : Math.max(shorter, budget - shorter);
        if ((long) shorter + longer > budget) {
            shorter = budget / 2;
            longer = shorter + budget % 2;
        }
        int keepA = swap ? longer : shorter, keepB = swap ? shorter : longer;
        return new int[]{Math.min(a, keepA), Math.min(b, keepB)};
    }

    /**
     * Writes one row at {@code offset}: template, content, padding. Returns the unpadded length, with bit 32 set when
     * content was removed. {@code b} is null for a single sentence.
     */
    private long frame(int[] a, int[] b, ModelInputOptions options, int[] ids, int[] mask, int[] types, int offset) {
        int width = options.length(), template = b == null ? 2 : 3, budget = width - template;
        long pieces = (long) a.length + (b == null ? 0 : b.length);
        boolean truncated = pieces > budget;
        if (truncated && options.overflow() == ModelInputOptions.Overflow.REFUSE) throw overflow(pieces + template, width);
        int keepA, keepB = 0;
        if (b == null) {
            keepA = (int) Math.min(a.length, budget);
        } else {
            int[] kept = keep(a.length, b.length, budget);
            keepA = kept[0];
            keepB = kept[1];
        }
        int n = offset;
        ids[n++] = cls;
        System.arraycopy(a, 0, ids, n, keepA);
        n += keepA;
        ids[n++] = sep;
        if (b != null) {
            int second = n;
            System.arraycopy(b, 0, ids, n, keepB);
            n += keepB;
            ids[n++] = sep;
            Arrays.fill(types, second, n, 1);
        }
        Arrays.fill(mask, offset, n, 1);
        Arrays.fill(ids, n, offset + width, pad);
        return (n - offset) | (truncated ? 1L << 32 : 0);
    }

    private static InvalidArgument overflow(long needed, int width) {
        return new InvalidArgument(LIMIT_EXCEEDED, needed + " positions with the template exceed the length " + width);
    }

    private static boolean truncatedFlag(long shape) {
        return (shape >>> 32) != 0;
    }
}
