package org.dynamisengine.burrtoken;

import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.INVALID_DEFINITION;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.UNSUPPORTED_RULE;

/**
 * How a {@linkplain TokenizerDefinition#customBpe custom byte-level BPE definition} divides ordinary text into pieces
 * before merging: a named family's rules, no splitting, a regular expression or a function. Merges never cross a
 * piece, and every character of the text belongs to exactly one piece.
 *
 * @since 2.1.0
 */
public final class Splitting {
    enum Kind { FAMILY, NONE, PATTERN, FUNCTION }

    /** The longest {@linkplain #function function name}, in UTF-16 units. */
    public static final int MAX_FUNCTION_NAME = 256;

    final Kind kind;
    final String value;
    final Function<String, ? extends List<String>> function;

    private Splitting(Kind kind, String value) {
        this(kind, value, null);
    }

    private Splitting(Kind kind, String value, Function<String, ? extends List<String>> function) {
        this.kind = kind;
        this.value = value;
        this.function = function;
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

    /**
     * Splitting by application code, such as a lambda. The function receives the ordinary text between recognized
     * controls, after normalization, and never an empty string. It returns that text's pieces in order: each nonempty,
     * holding whole characters, and together reproducing the text exactly. Any other result fails the encode with
     * {@link TokenizerFailure.Code#INVALID_DEFINITION}. An exception thrown by the function propagates unchanged.
     *
     * <p>BurrToken cannot inspect a function, so {@code name} stands for it in the definition's identity. Choose a name
     * that identifies the behavior and change it, for example with a version suffix, whenever the behavior changes. Two
     * definitions with the same name and data have the same identity even if their functions differ.
     *
     * <p>The function must be deterministic and thread-safe: a tokenizer may call it from several threads, for example in
     * batches. Tokenizer files never supply a function.
     *
     * @param name a nonblank name of at most {@value #MAX_FUNCTION_NAME} characters without control characters
     * @since 2.2.0
     */
    public static Splitting function(String name, Function<String, ? extends List<String>> function) {
        if (name == null || name.isBlank() || name.length() > MAX_FUNCTION_NAME
                || name.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidArgument(INVALID_DEFINITION, "A splitting function needs a nonblank name of at most "
                    + MAX_FUNCTION_NAME + " characters without control characters");
        }
        if (function == null) throw new InvalidArgument(INVALID_DEFINITION, "Missing splitting function");
        return new Splitting(Kind.FUNCTION, name, function);
    }

    @Override
    public String toString() {
        return switch (kind) {
            case FAMILY -> "family " + value;
            case NONE -> "none";
            case PATTERN -> "pattern " + value;
            case FUNCTION -> "function " + value;
        };
    }
}
