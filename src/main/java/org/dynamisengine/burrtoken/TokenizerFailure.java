package org.dynamisengine.burrtoken;

/** Machine-readable details on a rejected tokenizer operation. Messages are for diagnosis. */
public interface TokenizerFailure {
    enum Code {
        INVALID_DEFINITION, IDENTITY_MISMATCH, UNSUPPORTED_RULE, INCOMPATIBLE_OPTIONS,
        MALFORMED_INPUT, UNKNOWN_ID, LIMIT_EXCEEDED, INVALID_STREAM_STATE,
        /** The text has a byte that the vocabulary has no token for. See {@link EncodeOptions#skipMissingBytes()}. */
        UNREPRESENTABLE_INPUT
    }

    enum Unit { NONE, UTF16_INDEX, TOKEN_INDEX, MERGE_RANK, UTF8_INDEX }

    Code code();

    /** Zero-based position, or -1 when no single position applies. */
    default long position() { return -1; }

    default Unit unit() { return Unit.NONE; }
}

final class InvalidArgument extends IllegalArgumentException implements TokenizerFailure {
    private final Code code;
    private final Unit unit;
    private final long position;

    InvalidArgument(Code code, String message) {
        this(code, Unit.NONE, -1, message);
    }

    InvalidArgument(Code code, Unit unit, long position, String message) {
        super(message);
        this.code = code;
        this.unit = unit;
        this.position = position;
    }

    public Code code() { return code; }
    public Unit unit() { return unit; }
    public long position() { return position; }
}

final class UnknownId extends IndexOutOfBoundsException implements TokenizerFailure {
    private final long index;

    UnknownId(long index) {
        super("Unknown token ID at token index " + index);
        this.index = index;
    }

    public Code code() { return Code.UNKNOWN_ID; }
    public Unit unit() { return Unit.TOKEN_INDEX; }
    public long position() { return index; }
}

final class ClosedDecoder extends IllegalStateException implements TokenizerFailure {
    ClosedDecoder() { super("Decoder is closed"); }
    public Code code() { return Code.INVALID_STREAM_STATE; }
}
