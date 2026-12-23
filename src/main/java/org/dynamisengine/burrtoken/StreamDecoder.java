package org.dynamisengine.burrtoken;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Request-local text decoder. Pass only IDs committed by the caller. */
public final class StreamDecoder {
    // The order is part of the checkpoint's one-shot detokenization contract.
    private static final String[] FROM = {" .", " ?", " !", " ,", " ' ", " 'm", " 's", " 've", " 're"};
    private static final String[] TO = {".", "?", "!", ",", "'", "'m", "'s", "'ve", "'re"};

    private final Tokenizer tokenizer;
    private final boolean renderSpecial;
    private final CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE);
    private final String[] tails = new String[FROM.length];
    private byte[] pending = new byte[0];
    private boolean closed;
    private long tokenIndex;

    StreamDecoder(Tokenizer tokenizer, boolean renderSpecial) {
        this.tokenizer = tokenizer;
        this.renderSpecial = renderSpecial;
        java.util.Arrays.fill(tails, "");
    }

    public String accept(int... committedIds) {
        requireOpen();
        try {
            var bytes = new ByteArrayOutputStream();
            bytes.writeBytes(pending);
            if (committedIds == null) {
                throw new InvalidArgument(TokenizerFailure.Code.MALFORMED_INPUT, "Missing committed IDs");
            }
            for (int id : committedIds) tokenizer.writeDecoded(bytes, id, renderSpecial, tokenIndex++);
            return emit(bytes.toByteArray(), false);
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    public String finish() {
        requireOpen();
        try {
            return emit(pending, true);
        } finally {
            close();
        }
    }

    public void abort() {
        requireOpen();
        close();
    }

    private void close() {
        closed = true;
        pending = new byte[0];
        java.util.Arrays.fill(tails, "");
    }

    private void requireOpen() {
        if (closed) throw new ClosedDecoder();
    }

    private String emit(byte[] bytes, boolean finish) {
        var input = ByteBuffer.wrap(bytes);
        var chars = CharBuffer.allocate(bytes.length);
        var result = utf8.decode(input, chars, finish);
        if (!result.isUnderflow()) throw new IllegalStateException("UTF-8 decoding failed");
        if (finish && !utf8.flush(chars).isUnderflow()) throw new IllegalStateException("UTF-8 flush failed");
        pending = new byte[input.remaining()];
        input.get(pending);
        String text = chars.flip().toString();
        if (!tokenizer.cleanSpaces()) return text;
        // Each stage implements one String.replace pass. Hold only a proper prefix of
        // that stage's pattern so a match can span two batches of committed tokens.
        for (int i = 0; i < FROM.length; i++) {
            String buffer = tails[i] + text;
            String pattern = FROM[i];
            var out = new StringBuilder();
            int start = 0;
            int match;
            while ((match = buffer.indexOf(pattern, start)) >= 0) {
                out.append(buffer, start, match).append(TO[i]);
                start = match + pattern.length();
            }
            int end = buffer.length();
            if (!finish) {
                int hold = Math.min(pattern.length() - 1, end - start);
                while (hold > 0 && !buffer.regionMatches(end - hold, pattern, 0, hold)) hold--;
                end -= hold;
            }
            text = out.append(buffer, start, end).toString();
            tails[i] = buffer.substring(end);
        }
        return text;
    }
}
