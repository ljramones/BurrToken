package org.dynamisengine.burrtoken;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.INCOMPATIBLE_OPTIONS;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.LIMIT_EXCEEDED;

import java.util.Objects;

/**
 * Fixed-width BERT model inputs for a tokenizer whose definition carries a validated BERT template: an experimental
 * {@code tokenizer.json} WordPiece definition whose {@code post_processor} is the BERT {@code TemplateProcessing} or
 * {@code BertProcessing}. Obtain one with {@link Tokenizer#modelInputs()}.
 *
 * <p>A single sentence becomes {@code [CLS] A [SEP]}, padded on the right with {@code [PAD]} to the requested length.
 * The content pieces are exactly {@code encode(text, new EncodeOptions(false, parseSpecial))}; nothing else changes
 * {@code encode}, {@code count} or {@link EncodeOptions#RAW}.
 *
 * <p>Instances hold no mutable state and are safe to share between threads. Keep a text unchanged until its call
 * returns.
 *
 * @since 2.2.0
 */
public final class ModelInputs {
    private final Tokenizer tokenizer;
    private final int cls, sep, pad;

    ModelInputs(Tokenizer tokenizer, int cls, int sep, int pad) {
        this.tokenizer = tokenizer;
        this.cls = cls;
        this.sep = sep;
        this.pad = pad;
    }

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
        return frame(content(text, options), options, -1);
    }

    static void check(ModelInputOptions options, int frame) {
        Objects.requireNonNull(options, "options");
        if (options.length() < frame)
            throw new InvalidArgument(INCOMPATIBLE_OPTIONS, (frame == 2 ? "A single sentence" : "A pair")
                    + " needs a length of at least " + frame + " for its template, was " + options.length());
    }

    int[] content(String text, ModelInputOptions options) {
        return tokenizer.encode(text, new EncodeOptions(false, options.parseSpecial()));
    }

    /** Frame and pad one single sentence. {@code row} names the batch row in a refusal, or is negative. */
    ModelInput frame(int[] a, ModelInputOptions options, int row) {
        int width = options.length(), budget = width - 2, keep = Math.min(a.length, budget);
        boolean truncated = keep < a.length;
        if (truncated && options.overflow() == ModelInputOptions.Overflow.REFUSE) throw overflow(a.length + 2, width, row);
        int[] ids = new int[width], mask = new int[width], types = new int[width];
        int n = 0;
        ids[n++] = cls;
        System.arraycopy(a, 0, ids, n, keep);
        n += keep;
        ids[n++] = sep;
        java.util.Arrays.fill(mask, 0, n, 1);
        java.util.Arrays.fill(ids, n, width, pad);
        return new ModelInput(ids, mask, types, n, truncated);
    }

    static InvalidArgument overflow(long needed, int width, int row) {
        return new InvalidArgument(LIMIT_EXCEEDED, (row < 0 ? "" : "Row " + row + ": ") + needed
                + " positions with the template exceed the length " + width);
    }
}
