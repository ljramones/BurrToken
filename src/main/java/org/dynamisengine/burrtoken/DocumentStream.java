package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;

/**
 * Pulls one window at a time from a caller-owned iterable. Each element is an independent
 * document. Limits bound buffered input, not worker scratch space or caller-retained results.
 * Calls return the number of delivered documents, including a window whose sink returned false.
 * A failed window is never delivered. Earlier windows remain delivered.
 */
public final class DocumentStream {
    private final TokenBatch batch;
    private final int maxDocuments, maxDocumentBytes;

    DocumentStream(TokenBatch batch, int maxDocuments, int maxDocumentBytes) {
        if (maxDocuments < 1 || maxDocumentBytes < 1)
            throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Expected positive document and byte limits");
        this.batch = batch;
        this.maxDocuments = maxDocuments;
        this.maxDocumentBytes = maxDocumentBytes;
    }

    /** Called synchronously on the invoking thread. The sink owns the arrays.
     * Return false to stop before the next source access. */
    @FunctionalInterface
    public interface Sink<T> {
        boolean accept(long firstIndex, T results) throws IOException;
    }

    /** A rejected document. The index is zero-based across the entire call. */
    public static final class Failure extends IllegalArgumentException implements TokenizerFailure {
        private final long index;
        private final TokenizerFailure detail;

        private <E extends IllegalArgumentException & TokenizerFailure> Failure(long index, E cause) {
            super("Stream document " + index + " rejected", cause);
            this.index = index;
            detail = cause;
        }

        public long index() { return index; }
        public Code code() { return detail.code(); }
        public Unit unit() { return detail.unit(); }
        public long position() { return detail.position(); }
    }

    public long count(Iterable<String> input, EncodeOptions options, Sink<int[]> sink) throws IOException {
        return run(input, options, this::text, batch::count, sink);
    }

    public long encode(Iterable<String> input, EncodeOptions options, Sink<int[][]> sink) throws IOException {
        return run(input, options, this::text, batch::encode, sink);
    }

    public long countUtf8(Iterable<byte[]> input, EncodeOptions options, Sink<int[]> sink) throws IOException {
        return run(input, options, this::bytes, batch::countUtf8, sink);
    }

    public long encodeUtf8(Iterable<byte[]> input, EncodeOptions options, Sink<int[][]> sink) throws IOException {
        return run(input, options, this::bytes, batch::encodeUtf8, sink);
    }

    public long countSlices(Iterable<TokenBatch.Utf8Slice> input, EncodeOptions options, Sink<int[]> sink)
            throws IOException {
        return run(input, options, this::slice, batch::countUtf8, sink);
    }

    public long encodeSlices(Iterable<TokenBatch.Utf8Slice> input, EncodeOptions options, Sink<int[][]> sink)
            throws IOException {
        return run(input, options, this::slice, batch::encodeUtf8, sink);
    }

    /** Read and close one UTF-8 file per document. No newline or BOM processing. */
    public long countFiles(Iterable<Path> input, EncodeOptions options, Sink<int[]> sink) throws IOException {
        return run(input, options, this::file, batch::countUtf8, sink);
    }

    /** Read and close one UTF-8 file per document. No newline or BOM processing. */
    public long encodeFiles(Iterable<Path> input, EncodeOptions options, Sink<int[][]> sink) throws IOException {
        return run(input, options, this::file, batch::encodeUtf8, sink);
    }

    private void limit(long size) {
        if (size > maxDocumentBytes)
            throw new InvalidArgument(LIMIT_EXCEEDED, "Document exceeds the UTF-8 byte limit");
    }

    private String text(String text) {
        // UTF-16 length is a lower bound and three times it is an upper bound for valid input.
        limit(text.length());
        if (3L * text.length() > maxDocumentBytes) {
            long size = 0;
            for (int i = 0; i < text.length();) {
                int cp = text.codePointAt(i);
                if (cp >= 0xd800 && cp <= 0xdfff)
                    throw new InvalidArgument(MALFORMED_INPUT, TokenizerFailure.Unit.UTF16_INDEX, i, "Unpaired surrogate");
                size += cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4;
                limit(size);
                i += Character.charCount(cp);
            }
        }
        return text;
    }

    // Snapshot before the iterator advances. A source can refill the same buffer for each row.
    private byte[] bytes(byte[] bytes) {
        limit(bytes.length);
        return bytes.clone();
    }

    private byte[] slice(TokenBatch.Utf8Slice slice) {
        limit(slice.length());
        return Arrays.copyOfRange(slice.bytes(), slice.offset(), slice.offset() + slice.length());
    }

    private byte[] file(Path path) throws IOException {
        try (var in = Files.newInputStream(path)) {
            byte[] bytes = in.readNBytes(maxDocumentBytes);
            if (in.read() != -1) limit((long) maxDocumentBytes + 1);
            return bytes;
        }
    }

    @FunctionalInterface
    private interface Read<I, D> {
        D read(I item) throws IOException;
    }

    @FunctionalInterface
    private interface Process<D, R> {
        R process(List<D> window, EncodeOptions options);
    }

    private static <D, R> R process(Process<D, R> operation, List<D> window, EncodeOptions options, long first) {
        try {
            return operation.process(window, options);
        } catch (TokenBatch.Failure bad) {
            throw new Failure(Math.addExact(first, bad.index()), bad);
        }
    }

    private <I, D, R> long run(Iterable<I> input, EncodeOptions options, Read<I, D> read,
                               Process<D, R> operation, Sink<R> sink) throws IOException {
        if (options == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing encode options");
        Objects.requireNonNull(sink);
        var source = input.iterator();
        var window = new ArrayList<D>(Math.min(maxDocuments, 256));
        long first = 0;
        while (true) {
            while (window.size() < maxDocuments && source.hasNext()) {
                I item = source.next();
                try {
                    if (item == null) throw new InvalidArgument(MALFORMED_INPUT, "Missing document");
                    window.add(read.read(item));
                } catch (InvalidArgument bad) {
                    // An earlier document may fail tokenization. Preserve input-order diagnostics.
                    if (!window.isEmpty()) process(operation, window, options, first);
                    throw new Failure(Math.addExact(first, window.size()), bad);
                }
            }
            if (window.isEmpty()) return first;
            R results = process(operation, window, options, first);
            int size = window.size();
            window.clear();
            long delivered = Math.addExact(first, size);
            if (!sink.accept(first, results) || size < maxDocuments) return delivered;
            first = delivered;
        }
    }
}
