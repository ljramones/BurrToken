package org.dynamisengine.burrtoken;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.INCOMPATIBLE_OPTIONS;

import java.util.Objects;

/**
 * How {@link ModelInputs} prepares fixed-width model inputs. Every setting is explicit: settings a {@code tokenizer.json}
 * declares are provenance only and are never applied.
 *
 * <p>{@code length} is the width of every result, template positions included. A single sentence needs at least 2
 * positions ({@code [CLS]} and {@code [SEP]}), a pair at least 3. Length 128, as used with all-MiniLM-L6-v2, leaves
 * 126 content pieces for a single sentence; it is a configuration, not a limit of this library.
 *
 * <p>{@code parseSpecial} has the meaning it has for {@link Tokenizer#encode(String, EncodeOptions)}: when true, the
 * exact spellings of the tokenizer's controls in the text, such as {@code [SEP]} or {@code [PAD]}, become those tokens;
 * when false, they are ordinary text. Hugging Face tokenizers parses them by default.
 *
 * @param length   result width, 1 to {@link #MAX_LENGTH}
 * @param overflow what happens when the content does not fit
 * @param parseSpecial whether control spellings in the text are controls
 * @since 2.2.0
 */
public record ModelInputOptions(int length, Overflow overflow, boolean parseSpecial) {
    /** The largest accepted width. */
    public static final int MAX_LENGTH = 1 << 20;

    /** What to do with content longer than the positions left after the template. */
    public enum Overflow {
        /**
         * Remove pieces from the right. For a pair, the longer sequence gives up pieces first, as in Hugging Face
         * tokenizers' {@code longest_first} strategy: when both must be cut, the budget is split in half and an odd
         * position goes to the longer sequence, or to the second sequence when both have the same length.
         */
        TRUNCATE_LONGEST_FIRST,
        /** Refuse with {@link TokenizerFailure.Code#LIMIT_EXCEEDED}; nothing is removed. */
        REFUSE
    }

    public ModelInputOptions {
        Objects.requireNonNull(overflow, "overflow");
        if (length < 1 || length > MAX_LENGTH)
            throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Model input length must be 1 to " + MAX_LENGTH + ", was " + length);
    }

    /** Truncate longest first to {@code length}, with control spellings left as text. */
    public static ModelInputOptions truncating(int length) {
        return new ModelInputOptions(length, Overflow.TRUNCATE_LONGEST_FIRST, false);
    }

    /** Refuse content that does not fit {@code length}, with control spellings left as text. */
    public static ModelInputOptions refusing(int length) {
        return new ModelInputOptions(length, Overflow.REFUSE, false);
    }

    /** The same options with the given {@code parseSpecial}. */
    public ModelInputOptions withParseSpecial(boolean parseSpecial) {
        return new ModelInputOptions(length, overflow, parseSpecial);
    }
}
