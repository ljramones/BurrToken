package org.dynamisengine.burrtoken;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.util.Arrays;
import java.util.Objects;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Single-owner incremental encoder. Explicit caller-inserted IDs seal the preceding
 * text. Changes re-encode the open text, including cross-edit merges.
 * Byte indexes are relative to the open text. Failed edits leave the session unchanged.
 */
public final class TokenSession implements AutoCloseable {
    private final Tokenizer tokenizer;
    private final TokenEncoder encoder;
    private final EncodeOptions options;
    private int[] sealed = {};
    private int openCount;
    // Materialize only when IDs are requested. Count-only callers retain no ID array.
    private int[] openIds;
    private int length;
    private byte[] text = {}, pending = {};
    private boolean closed;

    public TokenSession(Tokenizer tokenizer, EncodeOptions options) {
        if (options.addBos() && tokenizer.bosTokenId() < 0) throw new IllegalArgumentException("Missing BOS");
        this.tokenizer = tokenizer;
        this.options = TokenAlignment.lossless(options);
        encoder = tokenizer.newEncoder();
        openCount = encoder.count("", options);
    }

    private void ready() {
        if (closed || pending.length != 0) throw new IllegalStateException("Closed or incomplete UTF-8");
    }

    public int count() {
        ready();
        return Math.addExact(sealed.length, openCount);
    }

    public int[] ids() {
        int[] result = Arrays.copyOf(sealed, count());
        copyOpen(result);
        return result;
    }

    private EncodeOptions flags() {
        return sealed.length == 0 ? options : new EncodeOptions(false, options.parseSpecial());
    }

    private void copyOpen(int[] target) {
        if (openCount == 0) return;
        if (openIds == null) openIds = encoder.encodeUtf8(text, 0, length, flags());
        System.arraycopy(openIds, 0, target, sealed.length, openCount);
    }

    public int append(String value) {
        ready();
        if (!UTF_8.newEncoder().canEncode(value)) throw new IllegalArgumentException("Invalid UTF-16");
        byte[] bytes = value.getBytes(UTF_8);
        feed(bytes, 0, bytes.length, true);
        return count();
    }

    public int replace(int start, int end, String value) {
        ready();
        if (!UTF_8.newEncoder().canEncode(value)) throw new IllegalArgumentException("Invalid UTF-16");
        byte[] bytes = value.getBytes(UTF_8);
        return replaceUtf8(start, end, bytes, 0, bytes.length);
    }

    public int replaceUtf8(int start, int end, byte[] input, int offset, int length) {
        ready();
        Objects.checkFromToIndex(start, end, this.length);
        Objects.checkFromIndexSize(offset, length, input.length);
        if (inside(start) || inside(end)) throw new IllegalArgumentException("Edit splits a scalar");
        if (end - start == length && Arrays.equals(text, start, end, input, offset, offset + length))
            return count();
        if (start == this.length) {
            feed(input, offset, length, true);
            return count();
        }
        byte[] next = new byte[Math.addExact(this.length - (end - start), length)];
        System.arraycopy(text, 0, next, 0, start);
        System.arraycopy(input, offset, next, start, length);
        System.arraycopy(text, end, next, start + length, this.length - end);
        update(next, next.length);
        return count();
    }

    private boolean inside(int at) {
        return at < length && (text[at] & 192) == 128;
    }

    private void update(byte[] next, int length) {
        int n = encoder.countUtf8(next, 0, length, flags());
        Math.addExact(sealed.length, n);
        openIds = null;
        text = next;
        this.length = length;
        openCount = n;
    }

    /** Accept arbitrary UTF-8 chunks. Returns false while a scalar is incomplete.
     * Supply end=true to require a complete final scalar. */
    public boolean feed(byte[] input, int offset, int length, boolean end) {
        if (closed) throw new IllegalStateException("Closed");
        Objects.checkFromIndexSize(offset, length, input.length);
        int at = Math.addExact(this.length, pending.length);
        int used = Math.addExact(at, length);
        // Only the committed prefix is visible. A refused suffix is overwritten on retry.
        byte[] next = used <= text.length ? text : Arrays.copyOf(text,
                Math.max(used, (int) Math.min(Integer.MAX_VALUE - 8L, text.length * 3L / 2)));
        System.arraycopy(pending, 0, next, this.length, pending.length);
        System.arraycopy(input, offset, next, at, length);
        int limit = used;
        if (!end && limit > this.length && next[limit - 1] < 0) {
            int lead = limit - 1;
            while (lead > this.length && (next[lead] & 192) == 128 && limit - lead < 4) lead--;
            var tail = ByteBuffer.wrap(next, lead, limit - lead);
            var status = UTF_8.newDecoder().decode(tail, CharBuffer.allocate(4), false);
            if (status.isUnderflow()) limit = tail.position();
        }
        // A chunk containing only part of the next scalar cannot change the committed text.
        if (limit != this.length) update(next, limit);
        pending = limit == used && pending.length == 0 ? pending : Arrays.copyOfRange(next, limit, used);
        return pending.length == 0;
    }

    /** Discard only the incomplete trailing scalar. */
    public void discardPending() {
        Arrays.fill(pending, (byte) 0);
        pending = new byte[0];
    }

    /** Insert a trusted vocabulary ID directly. Never take IDs from untrusted text. */
    public void insert(int id) {
        ready();
        Objects.checkIndex(id, tokenizer.vocabularySize());
        int n = count();
        int[] next = Arrays.copyOf(sealed, Math.addExact(n, 1));
        copyOpen(next);
        next[n] = id;
        sealed = next;
        openIds = null;
        openCount = length = 0;
        text = new byte[0];
    }

    @Override public void close() {
        closed = true;
        Arrays.fill(text, (byte) 0);
        Arrays.fill(sealed, 0);
        if (openIds != null) Arrays.fill(openIds, 0);
        openIds = null;
        discardPending();
        encoder.clear();
    }
}
