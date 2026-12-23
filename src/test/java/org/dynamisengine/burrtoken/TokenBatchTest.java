package org.dynamisengine.burrtoken;

import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class TokenBatchTest {
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);
    private static final Tokenizer T = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));

    static void check(Tokenizer t, List<String> texts, EncodeOptions options, int workers) {
        var batch = t.batch(workers);
        var bytes = texts.stream().map(s -> s.getBytes(UTF_8)).toList();
        var slices = texts.stream().map(s -> {
            byte[] b = ("!" + s + "?").getBytes(UTF_8);
            b[0] = b[b.length - 1] = (byte) 0xff;
            return new TokenBatch.Utf8Slice(b, 1, b.length - 2);
        }).toList();
        int[][] expected = texts.stream().map(s -> t.encode(s, options)).toArray(int[][]::new);
        int[] counts = Arrays.stream(expected).mapToInt(ids -> ids.length).toArray();
        assertArrayEquals(counts, batch.count(texts, options));
        assertArrayEquals(counts, batch.countUtf8(bytes, options));
        assertArrayEquals(counts, batch.countSlices(slices, options));
        assertArrayEquals(expected, batch.encode(texts, options));
        assertArrayEquals(expected, batch.encodeUtf8(bytes, options));
        assertArrayEquals(expected, batch.encodeSlices(slices, options));
    }

    @Test void independentFramingAndStableOrder() {
        var samples = List.of("h", "e", "", " the", "<|endof", "text|>", "🌊é東京", " ", "a".repeat(10000),
                "he", "<|endoftext|>", "1234", "\r\n", "<tool>", "'S");
        var texts = new LinkedList<String>();
        for (int i = 0; i < 8; i++) texts.addAll(samples);
        for (int workers : List.of(1, 3))
            for (boolean bos : List.of(true, false))
                for (boolean parse : List.of(true, false))
                    check(T, texts, new EncodeOptions(bos, parse), workers);
    }

    @Test void emptySingletonAndOutputOwnership() {
        var batch = T.batch();
        assertEquals(0, batch.encode(List.of(), PLAIN).length);
        assertEquals(0, batch.countUtf8(List.of(), PLAIN).length);
        assertEquals(0, batch.encodeSlices(List.of(), PLAIN).length);
        assertThrows(IllegalArgumentException.class, () -> T.batch(0));
        assertThrows(IllegalArgumentException.class, () -> T.batch(-1));
        assertThrows(IllegalArgumentException.class, () -> batch.count(List.of(), null));
        assertThrows(IndexOutOfBoundsException.class, () -> new TokenBatch.Utf8Slice(new byte[2], 1, 2));
        assertArrayEquals(new int[]{1}, T.batch(Integer.MAX_VALUE).count(List.of("he"), PLAIN));
        byte[] source = "he".getBytes(UTF_8);
        var ids = batch.encodeUtf8(List.of(source, source), PLAIN);
        ids[0][0] = -1;
        assertArrayEquals(new int[]{256}, ids[1]);
        assertArrayEquals(new int[]{256}, batch.encodeUtf8(List.of(source), PLAIN)[0]);
        assertArrayEquals("he".getBytes(UTF_8), source);
    }

    @Test void earliestErrorWinsAndNextCallIsIndependent() {
        String slow = "x".repeat(20000) + "\ud800";
        var texts = List.of("he", slow, "\udfff", "bad\udc00");
        for (int workers : List.of(1, 4)) {
            var batch = T.batch(workers);
            for (int i = 0; i < 5; i++) {
                var bad = assertThrows(TokenBatch.Failure.class, () -> batch.count(texts, PLAIN));
                assertEquals(1, bad.index());
                assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, bad.code());
                assertEquals(TokenizerFailure.Unit.UTF16_INDEX, bad.unit());
                assertEquals(20000, bad.position());
                assertFalse(bad.getMessage().contains("xxx"));
                assertEquals(1, assertThrows(TokenBatch.Failure.class, () -> batch.encode(texts, PLAIN)).index());
            }
            assertArrayEquals(new int[]{1, 0}, batch.count(List.of("he", ""), PLAIN));
            assertEquals(1, assertThrows(TokenBatch.Failure.class, () ->
                    batch.encode(Arrays.asList("ok", null, "other"), PLAIN)).index());
            assertEquals(0, assertThrows(TokenBatch.Failure.class, () ->
                    batch.countUtf8(Arrays.asList(null, new byte[0]), PLAIN)).index());
        }
    }

    @Test void sliceErrorsAreRelativeAndLossyOptionsAreExplicit() {
        var bad = new byte[]{99, 98, 97, (byte) 0xff};
        var slices = List.of(new TokenBatch.Utf8Slice(bad, 0, 1), new TokenBatch.Utf8Slice(bad, 1, 3));
        var batch = T.batch(2);
        var failure = assertThrows(TokenBatch.Failure.class, () -> batch.encodeSlices(slices, PLAIN));
        assertEquals(1, failure.index());
        assertEquals(2, failure.position());
        assertEquals(TokenizerFailure.Unit.UTF8_INDEX, failure.unit());
        assertEquals(2, assertThrows(TokenBatch.Failure.class, () -> batch.countSlices(slices, PLAIN)).position());
        var missing = Tokenizer.prepare(ProfileTest.definition("smollm", Map.of(), true));
        var texts = List.of("ab", "🌊\004", "");
        var rejected = assertThrows(TokenBatch.Failure.class, () ->
                missing.batch(3).countUtf8(texts.stream().map(s -> s.getBytes(UTF_8)).toList(), PLAIN));
        assertEquals(1, rejected.index());
        assertEquals(4, rejected.position());
        assertEquals(TokenizerFailure.Code.UNREPRESENTABLE_INPUT, rejected.code());
        check(missing, texts, new EncodeOptions(false, false, true), 2);
    }

    @Test void simultaneousCallsShareNoMutableEncoderState() throws Exception {
        var batch = T.batch(2);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var results = IntStream.range(0, 9).mapToObj(i -> pool.submit(() -> {
                var texts = List.of("he".repeat(i), "é", "世界", "a".repeat(i * 87));
                assertArrayEquals(texts.stream().mapToInt(s -> T.count(s, PLAIN)).toArray(), batch.count(texts, PLAIN));
            })).toList();
            for (var task : results) task.get();
        }
    }
}
