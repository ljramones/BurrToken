package org.dynamisengine.burrtoken;

import java.text.BreakIterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dynamisengine.burrtoken.TokenChunker.Boundary.*;
import static org.junit.jupiter.api.Assertions.*;

class TokenChunkerTest {
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);
    private static final Tokenizer T = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));

    static void verify(Tokenizer t, String text, int max, int overlap,
                       TokenChunker.Boundary boundary, EncodeOptions flags) {
        var chunker = t.chunker(max, overlap, boundary, flags);
        var chunks = chunker.split(text);
        byte[] bytes = ("!!" + text + "?").getBytes(UTF_8);
        bytes[0] = bytes[1] = bytes[bytes.length - 1] = (byte) 0xff;
        var sliced = chunker.splitUtf8(bytes, 2, bytes.length - 3);
        assertEquals(chunks.size(), sliced.size());
        var graphemes = BreakIterator.getCharacterInstance(Locale.ROOT);
        graphemes.setText(text);
        int previous = 0, start = -1;
        var restored = new StringBuilder();
        var encoder = t.newEncoder();
        try {
            for (int i = 0; i < chunks.size(); i++) {
                var c = chunks.get(i);
                assertTrue(c.utf16Start() > start && c.utf16Start() <= previous && c.utf16End() > previous);
                assertTrue(graphemes.isBoundary(c.utf16Start()) && graphemes.isBoundary(c.utf16End()));
                assertEquals(text.codePointCount(0, c.utf16Start()), c.scalarStart());
                assertEquals(text.codePointCount(0, c.utf16End()), c.scalarEnd());
                assertEquals(text.substring(0, c.utf16Start()).getBytes(UTF_8).length, c.byteStart());
                assertEquals(text.substring(0, c.utf16End()).getBytes(UTF_8).length, c.byteEnd());
                assertEquals(new TokenChunker.Chunk(c.byteStart() + 2, c.byteEnd() + 2, c.utf16Start(),
                        c.utf16End(), c.scalarStart(), c.scalarEnd(), c.tokens(), c.overlapTokens()), sliced.get(i));
                var ids = encoder.encode(text.substring(c.utf16Start(), c.utf16End()), flags);
                assertEquals(ids.length, c.tokens());
                assertTrue(c.tokens() <= max);
                assertArrayEquals(ids, encoder.encodeUtf8(bytes, c.byteStart() + 2, c.byteEnd() - c.byteStart(), flags));
                assertTrue(c.overlapTokens() <= overlap);
                assertEquals(c.overlapTokens(), encoder.count(text.substring(c.utf16Start(), previous),
                        new EncodeOptions(false, flags.parseSpecial())));
                if (overlap == 0) assertEquals(previous, c.utf16Start());
                restored.append(text, previous, c.utf16End());
                start = c.utf16Start();
                previous = c.utf16End();
            }
        } finally {
            encoder.clear();
        }
        assertEquals(text, restored.toString());
    }

    @Test void paragraphThenSentenceThenBudget() {
        String text = "A.\r\n\r\nB. C. D. E.";
        assertEquals(6, T.chunker(10, 0, PARAGRAPH, PLAIN).split(text).getFirst().utf16End());
        assertEquals(9, T.chunker(10, 0, SENTENCE, PLAIN).split(text).getFirst().utf16End());
        assertEquals(10, T.chunker(10, 0, TOKEN, PLAIN).split(text).getFirst().utf16End());
        assertEquals(6, T.chunker(7, 0, PARAGRAPH, PLAIN).split("A. B. C. D.").getFirst().utf16End());
        verify(T, "A.\n \nB.\u2029C. D. E. F.", 8, 2, PARAGRAPH, PLAIN);
    }

    @Test void longParagraphSeparatorAvoidsRecursiveMatching() {
        String source = "A" + "\r\n".repeat(10000) + "B";
        var chunks = T.chunker(512, 0, PARAGRAPH, PLAIN).split(source);
        int covered = 0;
        for (var c : chunks) {
            assertEquals(covered, c.utf16Start());
            assertTrue(c.tokens() <= 512);
            covered = c.utf16End();
            assertFalse(covered < source.length() && source.charAt(covered) == '\n');
        }
        assertEquals(source.length(), covered);
    }

    @Test void overlapIsMeasuredWithoutThePerChunkBos() {
        var parts = T.chunker(5, 2, TOKEN, EncodeOptions.RAW).split("abcdefghij");
        assertEquals(List.of(0, 2, 4, 6), parts.stream().map(TokenChunker.Chunk::utf16Start).toList());
        assertEquals(List.of(0, 2, 2, 2), parts.stream().map(TokenChunker.Chunk::overlapTokens).toList());
        verify(T, "abc🚀def", 5, 3, TOKEN, EncodeOptions.RAW);
        verify(T, " the the the the", 1, 0, TOKEN, PLAIN);
        verify(T, "ab cd ef", 2, 1, TOKEN, EncodeOptions.RAW);
    }

    @Test void utf8AndUtf16PreserveOriginalGraphemesAndControls() {
        String text = "é 東京 🌊\r\n👩‍💻🇨🇦 <tool> <|endoftext|> the\n\nZ.";
        for (var mode : TokenChunker.Boundary.values())
            verify(T, text, 13, 4, mode, new EncodeOptions(true, true));
        String control = "<|endoftext|>";
        var chunks = T.chunker(1, 0, TOKEN, new EncodeOptions(false, true)).split("x" + control + "y<tool>");
        assertEquals(List.of("x", control, "y", "<tool>"), chunks.stream()
                .map(c -> ("x" + control + "y<tool>").substring(c.utf16Start(), c.utf16End())).toList());
    }

    @Test void impossibleAndMalformedInputsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> T.chunker(0, 0, TOKEN, PLAIN));
        assertThrows(IllegalArgumentException.class, () -> T.chunker(3, 3, TOKEN, PLAIN));
        assertThrows(IllegalArgumentException.class, () -> T.chunker(3, -1, TOKEN, PLAIN));
        assertThrows(IllegalArgumentException.class, () -> T.chunker(3, 0, TOKEN, new EncodeOptions(false, false, true)));
        var c = T.chunker(3, 0, TOKEN, PLAIN);
        assertTrue(c.split("").isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> c.split("abc").clear());
        var bad = assertThrows(InvalidArgument.class, () -> c.split("é🌊"));
        assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, bad.code());
        assertEquals(1, bad.position());
        byte[] data = "!é🌊?".getBytes(UTF_8);
        var raw = assertThrows(InvalidArgument.class, () -> c.splitUtf8(data, 1, data.length - 2));
        assertEquals(TokenizerFailure.Unit.UTF8_INDEX, raw.unit());
        assertEquals(2, raw.position());
        assertThrows(InvalidArgument.class, () -> c.split("a\ud800"));
        assertThrows(InvalidArgument.class, () -> c.splitUtf8(data, 2, 1));
        assertThrows(InvalidArgument.class, () -> c.split("é́"));
    }

    @Test void variedBudgetsReconstructEverySource() {
        var random = new Random(951);
        var fragments = List.of(" the", "he", "\r\n", "🌊", "é", "東京", "1234", ". ", "<tool>", "\n\n", "X");
        for (String rule : List.of("gpt-2", "smollm", "qwen2", "gpt-4o")) {
            var t = Tokenizer.prepare(ProfileTest.definition(rule, Map.of(), false));
            for (int i = 0; i < 15; i++) {
                var text = new StringBuilder();
                for (int j = 0; j < 35; j++) text.append(fragments.get(random.nextInt(fragments.size())));
                int max = 6 + random.nextInt(18);
                verify(t, text.toString(), max, random.nextInt(max), TokenChunker.Boundary.values()[i % 3],
                        new EncodeOptions(i % 2 == 0, i % 3 == 0));
            }
        }
    }
}
