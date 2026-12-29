package org.dynamisengine.burrtoken;

import java.util.Arrays;

/**
 * One fixed-width model input from {@link ModelInputs}: token IDs, attention mask and token type IDs, each
 * {@link #width()} long, with padding on the right.
 *
 * <p>The mask is 1 at every position the text and the template produce, including a {@code [PAD]} the text itself
 * contained, and 0 only at inserted padding. Type IDs are 0 for {@code [CLS]}, the first sequence and its {@code [SEP]};
 * 1 for the second sequence of a pair and its final {@code [SEP]}; and 0 at padding.
 *
 * <p>Instances are immutable and safe to share. Each accessor returns a new array that the caller owns.
 *
 * @since 2.2.0
 */
public final class ModelInput {
    private final int[] ids, mask, types;
    private final int length;
    private final boolean truncated;

    ModelInput(int[] ids, int[] mask, int[] types, int length, boolean truncated) {
        this.ids = ids;
        this.mask = mask;
        this.types = types;
        this.length = length;
        this.truncated = truncated;
    }

    /** Token IDs, template and padding included. */
    public int[] inputIds() { return ids.clone(); }

    /** 1 for each position that is not inserted padding, else 0. */
    public int[] attentionMask() { return mask.clone(); }

    /** Segment of each position: 0 or 1. */
    public int[] tokenTypeIds() { return types.clone(); }

    /** The width: the requested length. */
    public int width() { return ids.length; }

    /** Positions before padding, template included: the sum of the attention mask. */
    public int length() { return length; }

    /** Whether content pieces were removed to fit. */
    public boolean truncated() { return truncated; }

    @Override
    public boolean equals(Object other) {
        return other instanceof ModelInput o && length == o.length && truncated == o.truncated
                && Arrays.equals(ids, o.ids) && Arrays.equals(mask, o.mask) && Arrays.equals(types, o.types);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * Arrays.hashCode(ids) + Arrays.hashCode(types)) + length;
    }

    @Override
    public String toString() {
        return "ModelInput[width=" + ids.length + ", length=" + length + ", truncated=" + truncated + "]";
    }
}
