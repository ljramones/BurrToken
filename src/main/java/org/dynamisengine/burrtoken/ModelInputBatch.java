package org.dynamisengine.burrtoken;

import java.util.Arrays;

/**
 * A rectangular batch of model inputs from {@link ModelInputs}: {@link #rows()} rows of {@link #width()} positions,
 * stored row-major, in the order of the input lists. Each row equals the result of the same individual call.
 *
 * <p>Instances are immutable and safe to share. Each accessor returns a new array that the caller owns.
 *
 * @since 2.2.0
 */
public final class ModelInputBatch {
    private final int rows, width;
    private final int[] ids, mask, types, lengths;
    private final boolean[] truncated;

    ModelInputBatch(int rows, int width, int[] ids, int[] mask, int[] types, int[] lengths, boolean[] truncated) {
        this.rows = rows;
        this.width = width;
        this.ids = ids;
        this.mask = mask;
        this.types = types;
        this.lengths = lengths;
        this.truncated = truncated;
    }

    /** The earliest rejected row, with the underlying failure as its cause. No result is returned for the batch. */
    public static final class Failure extends IllegalArgumentException implements TokenizerFailure {
        private final int row;
        private final Code code;
        private final Unit unit;
        private final long position;

        Failure(int row, String which, InvalidArgument cause) {
            super("Row " + row + which + " rejected (" + cause.code() + "): " + cause.getMessage(), cause);
            this.row = row;
            code = cause.code();
            unit = cause.unit();
            position = cause.position();
        }

        /** Zero-based row in the input lists. */
        public int row() { return row; }
        public Code code() { return code; }
        public Unit unit() { return unit; }
        public long position() { return position; }
    }

    /** Number of rows; 0 for an empty batch. */
    public int rows() { return rows; }

    /** Positions per row: the requested length. */
    public int width() { return width; }

    /** Token IDs, {@code rows() * width()} values, row-major. */
    public int[] inputIds() { return ids.clone(); }

    /** Attention mask, row-major. */
    public int[] attentionMask() { return mask.clone(); }

    /** Token type IDs, row-major. */
    public int[] tokenTypeIds() { return types.clone(); }

    /** Unpadded length of each row, template included. */
    public int[] lengths() { return lengths.clone(); }

    /** Whether content pieces were removed from the given row. */
    public boolean truncated(int row) {
        java.util.Objects.checkIndex(row, rows);
        return truncated[row];
    }

    /** One row as an individual result. */
    public ModelInput row(int row) {
        java.util.Objects.checkIndex(row, rows);
        int from = row * width, to = from + width;
        return new ModelInput(Arrays.copyOfRange(ids, from, to), Arrays.copyOfRange(mask, from, to),
                Arrays.copyOfRange(types, from, to), lengths[row], truncated[row]);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ModelInputBatch o && rows == o.rows && width == o.width && Arrays.equals(ids, o.ids)
                && Arrays.equals(mask, o.mask) && Arrays.equals(types, o.types) && Arrays.equals(lengths, o.lengths)
                && Arrays.equals(truncated, o.truncated);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * Arrays.hashCode(ids) + Arrays.hashCode(types)) + rows;
    }

    @Override
    public String toString() {
        return "ModelInputBatch[rows=" + rows + ", width=" + width + "]";
    }
}
