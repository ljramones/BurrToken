package org.dynamisengine.burrtoken;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;

/**
 * Synchronous, ordered batches of independent documents. Each document starts with fresh
 * framing and splitting state. Results belong to the caller. Counts use the count paths.
 * Instances are safe to share. Each invocation owns its workers and clears their encoders.
 * Keep input lists and backing bytes unchanged until the call returns.
 */
public final class TokenBatch {
    private final Tokenizer tokenizer;
    private final int parallelism;

    TokenBatch(Tokenizer tokenizer, int parallelism) {
        if (parallelism < 1) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Expected positive parallelism");
        this.tokenizer = tokenizer;
        this.parallelism = parallelism;
    }

    /** Stream independent documents in bounded, ordered windows. Both limits must be positive. */
    public DocumentStream stream(int maxDocuments, int maxDocumentBytes) {
        return new DocumentStream(this, maxDocuments, maxDocumentBytes);
    }

    /** A borrowed byte range. Positions in failures are relative to the start of the slice. */
    public record Utf8Slice(byte[] bytes, int offset, int length) {
        public Utf8Slice {
            Objects.checkFromIndexSize(offset, length, bytes.length);
        }
    }

    /** The earliest rejected document, with the underlying tokenizer failure as its cause. */
    public static final class Failure extends IllegalArgumentException implements TokenizerFailure {
        private final int index;
        private final Code code;
        private final Unit unit;
        private final long position;

        private Failure(int index, InvalidArgument cause) {
            super("Document " + index + " rejected (" + cause.code() + ")", cause);
            this.index = index;
            code = cause.code();
            unit = cause.unit();
            position = cause.position();
        }

        /** Zero-based position in the input list. */
        public int index() { return index; }
        public Code code() { return code; }
        public Unit unit() { return unit; }
        public long position() { return position; }
    }

    public int[][] encode(List<String> documents, EncodeOptions options) {
        String[] input = documents.toArray(String[]::new);
        int[][] ids = new int[input.length][];
        run(input.length, options, (e, i) -> ids[i] = e.encode(input[i], options));
        return ids;
    }

    public int[] count(List<String> documents, EncodeOptions options) {
        String[] input = documents.toArray(String[]::new);
        int[] counts = new int[input.length];
        run(input.length, options, (e, i) -> counts[i] = e.count(input[i], options));
        return counts;
    }

    public int[][] encodeUtf8(List<byte[]> documents, EncodeOptions options) {
        byte[][] input = documents.toArray(byte[][]::new);
        int[][] ids = new int[input.length][];
        run(input.length, options, (e, i) -> {
            byte[] bytes = required(input[i]);
            ids[i] = e.encodeUtf8(bytes, 0, bytes.length, options);
        });
        return ids;
    }

    public int[] countUtf8(List<byte[]> documents, EncodeOptions options) {
        byte[][] input = documents.toArray(byte[][]::new);
        int[] counts = new int[input.length];
        run(input.length, options, (e, i) -> {
            byte[] bytes = required(input[i]);
            counts[i] = e.countUtf8(bytes, 0, bytes.length, options);
        });
        return counts;
    }

    public int[][] encodeSlices(List<Utf8Slice> documents, EncodeOptions options) {
        Utf8Slice[] input = documents.toArray(Utf8Slice[]::new);
        int[][] ids = new int[input.length][];
        run(input.length, options, (e, i) -> {
            var s = required(input[i]);
            ids[i] = e.encodeUtf8(s.bytes, s.offset, s.length, options);
        });
        return ids;
    }

    public int[] countSlices(List<Utf8Slice> documents, EncodeOptions options) {
        Utf8Slice[] input = documents.toArray(Utf8Slice[]::new);
        int[] counts = new int[input.length];
        run(input.length, options, (e, i) -> {
            var s = required(input[i]);
            counts[i] = e.countUtf8(s.bytes, s.offset, s.length, options);
        });
        return counts;
    }

    private static <T> T required(T item) {
        if (item == null) throw new InvalidArgument(MALFORMED_INPUT, "Missing input text");
        return item;
    }

    @FunctionalInterface
    private interface Operation {
        void apply(TokenEncoder encoder, int index);
    }

    private void run(int size, EncodeOptions options, Operation operation) {
        if (options == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing encode options");
        if (size == 0) return;
        int workers = Math.min(size, Math.min(parallelism, Runtime.getRuntime().availableProcessors()));
        if (workers == 1) {
            var encoder = tokenizer.newBatchEncoder();
            int i = 0;
            try {
                for (; i < size; i++) operation.apply(encoder, i);
            } catch (InvalidArgument failure) {
                throw new Failure(i, failure);
            } finally {
                encoder.clear();
            }
            return;
        }

        var next = new AtomicInteger();
        var first = new AtomicReference<Failure>();
        try (var pool = Executors.newFixedThreadPool(workers)) {
            var tasks = new CompletableFuture<?>[workers];
            for (int w = 0; w < workers; w++) {
                tasks[w] = CompletableFuture.runAsync(() -> {
                    var encoder = tokenizer.newBatchEncoder();
                    try {
                        while (first.get() == null) {
                            int i = next.getAndIncrement();
                            if (i >= size) return;
                            try {
                                operation.apply(encoder, i);
                            } catch (InvalidArgument bad) {
                                // Every earlier row was already claimed. Let it finish before reporting.
                                first.accumulateAndGet(new Failure(i, bad),
                                        (a, b) -> a == null || b.index < a.index ? b : a);
                                return;
                            }
                        }
                    } finally {
                        encoder.clear();
                    }
                }, pool);
            }
            CompletableFuture.allOf(tasks).join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof RuntimeException e) throw e;
            if (failure.getCause() instanceof Error e) throw e;
            throw failure;
        }
        if (first.get() != null) throw first.get();
    }
}
