package org.dynamisengine.burrtoken;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class SentencePieceTest {
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);
    private static final EncodeOptions SPECIAL = new EncodeOptions(false, true);
    private final String[] tokens = Arrays.copyOf(new String[]{"<unk>", "<s>", "</s>", "▁", "a", "b", "c",
            "ab", "bc", "▁a", "<x>", "<x>aa", "b<x>", "<0xFFx>"}, 270);
    private final int[] types = Arrays.copyOf(new int[]{2, 3, 3, 1, 1, 1, 1, 1, 1, 1, 4, 4, 4, 3}, 270);
    private final float[] scores = new float[270];

    SentencePieceTest() {
        for (int i = 0; i < 256; i++) {
            tokens[i + 14] = String.format(Locale.ROOT, "<0x%02X>", i);
            types[i + 14] = 6;
        }
        scores[7] = scores[8] = 2;
        scores[9] = 1;
    }

    private TokenizerDefinition definition(boolean prefix, int... stops) {
        return TokenizerDefinition.experimentalSentencePiece(tokens, types, scores, 1, 2, prefix, stops);
    }

    @Test void sentencePieceKeepsWholeRunNormalization() {
        var t = Tokenizer.prepare(definition(true));
        try (var session = new TokenSession(t, PLAIN)) {
            String initial = "a ".repeat(175);
            session.append(initial);
            assertEquals(0, session.prefixBytes());
            session.append("bc");
            assertArrayEquals(t.encode(initial + "bc", PLAIN), session.ids());
        }
    }

    // Frozen with the vocabulary-only b13368 oracle and an invented prefix-enabled GGUF.
    @Test void scoredMergesPrefixAndOverlappingSpecials() {
        var t = Tokenizer.prepare(definition(true));
        assertArrayEquals(new int[]{3, 7, 6}, t.encode("abc", SPECIAL));
        assertArrayEquals(new int[]{3, 9}, t.encode(" a", SPECIAL));
        assertArrayEquals(new int[]{9}, t.encode("a", SPECIAL));
        assertArrayEquals(new int[]{3, 3}, t.encode(" ", SPECIAL));
        assertArrayEquals(new int[]{9, 10, 3, 5}, t.encode("a<x>b", SPECIAL));
        assertArrayEquals(new int[]{3, 5, 11}, t.encode("b<x>aa", SPECIAL));
        assertArrayEquals(new int[]{1, 9}, t.encode("<s>a", SPECIAL));
        assertArrayEquals(new int[]{9, 2, 3, 5}, t.encode("a</s>b", SPECIAL));
        assertArrayEquals(new int[]{9, 14, 5}, t.encode("a\0b", SPECIAL));
        assertArrayEquals(new int[]{0}, t.encode("<unk>", SPECIAL));
        assertEquals(" a", t.decode(new int[]{1, 9}, false));
        assertEquals("a b", t.decode(new int[]{9, 2, 3, 5}, false));
        assertEquals("a</s> b", t.decode(new int[]{9, 2, 3, 5}, true));
        assertThrows(IllegalStateException.class, () -> TokenAlignment.of(t, "a", PLAIN));
        scores[8] = 3;
        assertArrayEquals(new int[]{4, 8}, Tokenizer.prepare(definition(false)).encode("abc", PLAIN));
    }

    @Test void byteFallbackAndStreaming() {
        var t = Tokenizer.prepare(definition(true));
        int[] ids = {3, 254, 173, 168, 142};
        assertArrayEquals(ids, t.encode("🚀", PLAIN));
        assertEquals("🚀", t.decode(ids, false));
        for (String input : List.of("", "  ", "a<x>b", "abc\0", "🚀", "é", "<s>abc", "a</s>b")) {
            for (boolean render : List.of(false, true)) {
                int[] sequence = t.encode(input, SPECIAL);
                var stream = t.newDecoder(render);
                var output = new StringBuilder(stream.accept());
                for (int id : sequence) output.append(stream.accept(id));
                assertEquals(t.decode(sequence, render), output.append(stream.finish()).toString());
            }
        }
    }

    @Test void identityPinsScoresPrefixAndEndTokens() {
        var d = definition(false, 13);
        var t = Tokenizer.prepare(d);
        assertTrue(t.isEndOfGeneration(2));
        assertTrue(t.isEndOfGeneration(13));
        assertFalse(t.isEndOfGeneration(1));
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition(true, 13), t.definitionId()));
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition(false), t.definitionId()));
        scores[7]++;
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition(false, 13), t.definitionId()));
        types[1] = 0;
        tokens[2] = "";
        assertEquals(t.definitionId(), Tokenizer.prepare(d).definitionId());
    }

    @Test void malformedAndIncompleteDefinitions() {
        scores[7] = Float.NaN;
        assertThrows(IllegalArgumentException.class, () -> definition(false));
        scores[7] = 1;
        assertThrows(IllegalArgumentException.class, () -> definition(false, 300));
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition(false, 4)));
        types[14] = 1;
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition(false)));
        types[14] = 6;
        tokens[14] = "<0xGG>";
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition(false)));
    }

    @Test void countsEditsAndAlignment() {
        var t = Tokenizer.prepare(definition(false));
        assertEquals(Tokenizer.EncoderPath.REFERENCE, t.encoderPath());
        CountTest.checkCounts(t);
        PlanningTest.checkSplits(t);
        var prompt = new Prompt(Optional.empty(), true, List.of(Prompt.Part.text("a", "a"),
                Prompt.Part.text("b", "b"), Prompt.Part.trustedId("stop", 2)));
        assertArrayEquals(new int[]{1, 7, 2}, prompt.ids(t));
        assertEquals(3, prompt.count(t));
        assertEquals(0, prompt.account(t, new Prompt.Budget(4, 1)).remaining());
        var input = "!a 🚀b!".getBytes(UTF_8);
        var spans = TokenAlignment.ofUtf8(t, input, 1, input.length - 2, EncodeOptions.RAW);
        assertTrue(spans.getFirst().inserted());
        assertEquals(input.length - 1, spans.getLast().byteEnd());
        assertThrows(IllegalStateException.class, () -> TokenAlignment.of(t, "▁", PLAIN));
        assertFalse(Arrays.stream(t.encode("<s>", PLAIN)).anyMatch(id -> id == 1));
    }
}
