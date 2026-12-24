package org.dynamisengine.burrtoken;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.INVALID_DEFINITION;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.UNSUPPORTED_RULE;

/**
 * How a {@linkplain TokenizerDefinition#customBpe custom byte-level BPE definition} divides ordinary text into pieces
 * before merging. Merges never cross a piece, and every character of the text belongs to exactly one piece.
 *
 * @since 2.1.0
 */
public final class Splitting {
    enum Kind { FAMILY, NONE, PATTERN }

    final Kind kind;
    final String value;

    private Splitting(Kind kind, String value) {
        this.kind = kind;
        this.value = value;
    }

    /**
     * The splitting rules of a general family: {@code gpt-2}, {@code smollm}, {@code qwen2} or {@code gpt-4o}, matched
     * exactly as for a definition that names the family.
     */
    public static Splitting family(String name) {
        if (name == null || !Profile.GENERAL.containsKey(name)) {
            throw new InvalidArgument(UNSUPPORTED_RULE, "Unknown splitting family");
        }
        return new Splitting(Kind.FAMILY, name);
    }

    /** No splitting: all ordinary text between recognized controls is merged as one piece. */
    public static Splitting none() {
        return new Splitting(Kind.NONE, "");
    }

    /**
     * A Java regular expression supplied by application code, matched on Unicode scalars with
     * {@link Pattern#UNICODE_CHARACTER_CLASS}. Each match is a piece, and so is any text between two matches, so no text
     * is ever dropped. Empty matches, and matches that would divide a surrogate pair, are ignored, so every piece holds
     * whole characters. The expression is part of the definition's identity.
     *
     * <p>Tokenizer files never supply an expression. An expression runs on every call, so pass only one you trust and
     * have checked for slow backtracking.
     */
    public static Splitting pattern(String regex) {
        if (regex == null || regex.isEmpty()) throw new InvalidArgument(INVALID_DEFINITION, "Missing splitting expression");
        try {
            Pattern.compile(regex, Pattern.UNICODE_CHARACTER_CLASS);
        } catch (PatternSyntaxException invalid) {
            throw new InvalidArgument(INVALID_DEFINITION, "Invalid splitting expression: " + invalid.getDescription());
        }
        return new Splitting(Kind.PATTERN, regex);
    }

    @Override
    public String toString() {
        return switch (kind) {
            case FAMILY -> "family " + value;
            case NONE -> "none";
            case PATTERN -> "pattern " + value;
        };
    }
}
