package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class DocumentStreamTest {
    private static final Tokenizer T = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));
    private static final EncodeOptions OPTIONS = new EncodeOptions(true, true);
    private static final List<String> TEXTS = List.of("", "h", "e", "he", "<|endoftext|>", "🌊", "世界", " the");

    @Test void orderedWindowsAndIndependentFraming() throws IOException {
        var caller = Thread.currentThread();
        for (int workers : List.of(1, 3)) {
            var stream = T.batch(workers).stream(3, 64);
            var windows = new ArrayList<int[][]>();
            assertEquals(8, stream.encode(TEXTS, OPTIONS, (first, ids) -> {
                assertSame(caller, Thread.currentThread());
                assertEquals(3L * windows.size(), first);
                windows.add(ids);
                return true;
            }));
            assertEquals(List.of(3, 3, 2), windows.stream().map(w -> w.length).toList());
            int i = 0;
            for (var window : windows)
                for (var row : window) assertArrayEquals(T.encode(TEXTS.get(i++), OPTIONS), row);
            assertEquals(8, stream.count(TEXTS, OPTIONS, (first, counts) -> {
                for (int j = 0; j < counts.length; j++)
                    assertEquals(T.count(TEXTS.get((int) first + j), OPTIONS), counts[j]);
                return true;
            }));
            assertEquals(0, stream.count(List.of(), OPTIONS, (first, counts) -> fail("empty callback")));
        }
    }

    @Test void neverReadsPastStoppedWindow() throws IOException {
        var read = new AtomicInteger();
        Iterable<String> infinite = () -> new Iterator<>() {
            public boolean hasNext() { assertTrue(read.get() < 6); return true; }
            public String next() { return TEXTS.get(read.getAndIncrement()); }
        };
        var stream = T.batch(2).stream(3, 64);
        assertEquals(6, stream.count(infinite, OPTIONS, (first, counts) -> {
            assertEquals(first + 3, read.get());
            return first == 0;
        }));
        read.set(0);
        var error = new IOException("sink");
        assertSame(error, assertThrows(IOException.class, () ->
                stream.encode(infinite, OPTIONS, (first, rows) -> { throw error; })));
        assertEquals(3, read.get());
    }

    @Test void snapshotsReusedInputBuffersAndSlices() throws IOException {
        var stream = T.batch(2).stream(4, 1);
        byte[] shared = new byte[1];
        Iterable<byte[]> reused = () -> "abcd".chars().mapToObj(c -> {
            shared[0] = (byte) c;
            return shared;
        }).iterator();
        assertEquals(4, stream.encodeUtf8(reused, OPTIONS, (first, ids) -> {
            for (int i = 0; i < 4; i++) assertArrayEquals(new int[]{260, 'a' + i}, ids[i]);
            return true;
        }));
        byte[] backing = {(byte) 0xff, 'a', 'b', (byte) 0xff};
        var slices = List.of(new TokenBatch.Utf8Slice(backing, 2, 1), new TokenBatch.Utf8Slice(backing, 1, 1));
        stream.encodeSlices(slices, OPTIONS, (first, ids) -> {
            assertArrayEquals(new int[][]{{260, 'b'}, {260, 'a'}}, ids);
            return true;
        });
        stream.countSlices(slices, OPTIONS, (first, counts) -> {
            assertArrayEquals(new int[]{2, 2}, counts);
            return true;
        });
    }

    @Test void byteLimitsAndGlobalFailureIndexes() throws IOException {
        var stream = T.batch(3).stream(2, 4);
        var committed = new AtomicInteger();
        var failure = assertThrows(DocumentStream.Failure.class, () ->
                stream.count(List.of("🌊", "éé", "he", "🌊a"), OPTIONS, (first, counts) -> {
                    committed.addAndGet(counts.length);
                    return true;
                }));
        assertEquals(2, committed.get());
        assertEquals(3, failure.index());
        assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, failure.code());
        assertEquals(1, stream.count(List.of("🌊"), OPTIONS, (first, rows) -> true));
        assertThrows(IllegalArgumentException.class, () -> T.batch().stream(0, 4));
        assertThrows(IllegalArgumentException.class, () -> T.batch().stream(4, -1));
        assertThrows(IllegalArgumentException.class, () -> stream.count(List.of(), null, (first, rows) -> true));
        assertThrows(NullPointerException.class, () -> stream.encode(List.of(), OPTIONS, null));
    }

    @Test void earlierInvalidBytesBeatALaterOversizeDocument() {
        var stream = T.batch(2).stream(2, 3);
        var failure = assertThrows(DocumentStream.Failure.class, () -> stream.countUtf8(
                List.of(new byte[0], new byte[1], new byte[]{1, (byte) 0xff}, new byte[4]),
                OPTIONS, (first, rows) -> { assertEquals(0, first); return true; }));
        assertEquals(2, failure.index());
        assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, failure.code());
        assertEquals(TokenizerFailure.Unit.UTF8_INDEX, failure.unit());
        assertEquals(1, failure.position());
        var bad = assertThrows(DocumentStream.Failure.class, () -> stream.encode(
                Arrays.asList("h", "e", "x\udfff", null), OPTIONS, (first, rows) -> true));
        assertEquals(2, bad.index());
        assertEquals(TokenizerFailure.Unit.UTF16_INDEX, bad.unit());
        assertEquals(1, bad.position());
    }

    @Test void filesAreWholeStrictDocuments(@TempDir Path dir) throws IOException {
        var empty = Files.createFile(dir.resolve("empty"));
        var text = Files.writeString(dir.resolve("input"), "a\r\né");
        var stream = T.batch(2).stream(2, 5);
        stream.encodeFiles(List.of(empty, text), OPTIONS, (first, ids) -> {
            assertArrayEquals(T.encode("", OPTIONS), ids[0]);
            assertArrayEquals(T.encode("a\r\né", OPTIONS), ids[1]);
            return true;
        });
        stream.countFiles(List.of(text), OPTIONS, (first, counts) -> {
            assertEquals(T.count("a\r\né", OPTIONS), counts[0]);
            return true;
        });
        Files.writeString(text, "123456");
        var tooLarge = assertThrows(DocumentStream.Failure.class, () ->
                stream.countFiles(List.of(empty, text), OPTIONS, (first, counts) -> fail("partial window")));
        assertEquals(1, tooLarge.index());
        assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, tooLarge.code());
        Files.write(text, new byte[]{0, (byte) 0xc0});
        var malformed = assertThrows(DocumentStream.Failure.class, () ->
                stream.encodeFiles(List.of(text), OPTIONS, (first, ids) -> fail("bad bytes")));
        assertEquals(1, malformed.position());
        Files.delete(text);
        assertThrows(IOException.class, () -> stream.countFiles(List.of(text), OPTIONS, (first, rows) -> true));
    }
}
