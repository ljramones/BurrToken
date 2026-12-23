package org.dynamisengine.burrtoken;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.INCOMPATIBLE_OPTIONS;

/**
 * An encoder that remembers words between calls, for work that encodes many texts. It returns the same IDs as
 * {@link Tokenizer#encode}. Create it with {@link Tokenizer#newEncoder()} and use it from one thread at a time.
 *
 * <p><b>It holds text.</b> It keeps recent words, and its buffers keep the last text, until {@link #clear} or until the
 * encoder is discarded. Give each user or session its own, or clear it before the next one. An encoder kept in a
 * thread-local does not separate users.
 */
public final class TokenEncoder {
    private final Tokenizer tokenizer;
    private final PackedEncoder encoder;

    TokenEncoder(Tokenizer tokenizer, PackedEncoder.Vocabulary vocabulary, WordTable words, boolean vector) {
        this(tokenizer, vocabulary, words, vector, PackedEncoder.MOST_RECENT_BITS);
    }

    TokenEncoder(Tokenizer tokenizer, PackedEncoder.Vocabulary vocabulary, WordTable words, boolean vector,
                 int recentBits) {
        if (words != null && words.vocabulary != vocabulary) {
            throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Word table belongs to another tokenizer");
        }
        this.tokenizer = tokenizer;
        encoder = vocabulary == null ? null
                : new PackedEncoder(vocabulary, words, recentBits, vector);
    }

    /** Encode as {@link Tokenizer#encode} does. The caller owns the result. */
    public int[] encode(String text, EncodeOptions options) { return tokenizer.encode(encoder, text, options); }

    /**
     * Encode {@code length} bytes of UTF-8 text from {@code offset}, as {@link Tokenizer#encodeUtf8} does, remembering
     * words as {@link #encode} does. The caller owns the result. The caller's array is neither changed nor referenced
     * after the call, but this encoder keeps a copy of the text, even of a call that failed, until {@link #clear}.
     *
     * @since 1.1.0
     */
    public int[] encodeUtf8(byte[] input, int offset, int length, EncodeOptions options) {
        return tokenizer.encodeUtf8(encoder, input, offset, length, options);
    }

    /** Count using this encoder's request-local scratch space. */
    public int count(String text, EncodeOptions options) {
        return tokenizer.count(encoder, text, options);
    }

    /** Count a strict UTF-8 slice, with the same options and failures as encodeUtf8. */
    public int countUtf8(byte[] input, int offset, int length, EncodeOptions options) {
        return tokenizer.countUtf8(encoder, input, offset, length, options);
    }

    /**
     * Forget this encoder's words and zero its buffers. A shared {@link WordTable} keeps its own. Buffers the encoder
     * outgrew earlier, and copies made by the garbage collector, are not zeroed, so this is not a secure erase.
     */
    public void clear() { if (encoder != null) encoder.clear(); }
}
