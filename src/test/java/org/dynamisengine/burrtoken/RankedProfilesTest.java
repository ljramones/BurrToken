package org.dynamisengine.burrtoken;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class RankedProfilesTest {
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);
    private static final EncodeOptions SPECIAL = new EncodeOptions(false, true);
    private final String[] tokens = Arrays.copyOf(new String[]{"<unk>", "<s>", "</s>", "▁", "a", "b", "c",
            "ab", "bc", "▁a", "<x>", "<x>aa", "b<x>", "<|endoftext|>", "\n", "\n\n", "a\n", "中", "中a"}, 275);
    private final int[] types = Arrays.copyOf(new int[]{2, 3, 3, 1, 1, 1, 1, 1, 1, 1, 4, 4, 4, 3, 1, 1, 1, 1, 1}, 275);

    RankedProfilesTest() {
        for (int i = 0; i < 256; i++) {
            tokens[i + 19] = String.format(Locale.ROOT, "<0x%02X>", i);
            types[i + 19] = 6;
        }
    }

    private Tokenizer gemma(String... merges) {
        return Tokenizer.prepare(TokenizerDefinition.experimentalGemma4(tokens, types, merges, 1, 2, 13));
    }

    @Test void rankOrderingAndIdentity() {
        var first = gemma("a b", "b c");
        var second = gemma("b c", "a b");
        assertArrayEquals(new int[]{7, 6}, first.encode("abc", PLAIN));
        assertArrayEquals(new int[]{4, 8}, second.encode("abc", PLAIN));
        assertNotEquals(first.definitionId(), second.definitionId());
        assertNotEquals(first.definitionId(), Tokenizer.prepare(TokenizerDefinition.experimentalSentencePiece(
                tokens, types, new float[tokens.length], 1, 2, false, 13)).definitionId());
        for (String invalid : List.of("", "a", "a ", "a  b", "missing b", "c b", "a b"))
            assertThrows(IllegalArgumentException.class, () -> gemma("a b", invalid));
        assertThrows(IllegalArgumentException.class, () -> gemma());
    }

    @Test void gemmaRunBoundariesAndByteFallback() {
        var t = gemma("a \n", "▁ a", "中 a");
        assertArrayEquals(new int[]{4, 15, 9, 18}, t.encode("a\n\n a中a", PLAIN));
        assertArrayEquals(new int[]{4, 14}, t.encode("a\n", PLAIN));
        assertEquals(" 🚀", t.decode(t.encode(" 🚀", PLAIN), false));
        assertEquals(5, t.count(" 🚀", PLAIN));
        assertTrue(t.isEndOfGeneration(13));
        assertArrayEquals(new int[]{1, 2}, t.encode("<s></s>", SPECIAL));
        assertFalse(Arrays.stream(t.encode("<s>", PLAIN)).anyMatch(id -> id == 1));
        var prompt = new Prompt(Optional.empty(), false, List.of(Prompt.Part.text("a", "中"),
                Prompt.Part.text("b", "a")));
        assertEquals(1, prompt.count(t));
        assertArrayEquals(new int[]{18}, prompt.ids(t));
        var bytes = "中a".getBytes(UTF_8);
        assertEquals(4, TokenAlignment.ofUtf8(t, bytes, 0, bytes.length, PLAIN).getFirst().byteEnd());
        CountTest.checkCounts(t);
        PlanningTest.checkSplits(t);
    }

    @Test void mistralDefinitionsAreExplicitAndDistinct() {
        var data = ProfileTest.definition("gpt-2", Map.of(), false);
        for (String pre : List.of("llama-bpe", "tekken")) {
            assertThrows(IllegalArgumentException.class, () -> ProfileTest.definition(pre, Map.of(), false));
            var t = Tokenizer.prepare(TokenizerDefinition.experimentalBpe(pre,
                    Map.of("clean_spaces", pre.equals("llama-bpe")), data.vocabulary(), data.tokenTypes(),
                    data.merges(), data.bos(), data.eos()));
            assertEquals(Tokenizer.EncoderPath.REFERENCE, t.encoderPath());
            assertEquals(pre.equals("tekken") ? 3 : 2, t.count("123", PLAIN));
            assertEquals(pre.equals("tekken") ? "a ." : "a.", t.decode(t.encode("a .", PLAIN), false));
            CountTest.checkCounts(t);
            PlanningTest.checkSplits(t);
        }
    }

    // Frozen from a synthetic GGUF named Phi-3-invented with llama.cpp b13368.
    @Test void phiWhitespaceIsAsciiAndSpecialSpecific() {
        float[] scores = new float[tokens.length];
        scores[7] = scores[8] = 2;
        scores[9] = 1;
        var t = Tokenizer.prepare(TokenizerDefinition.experimentalPhi3(tokens, types, scores, 1, 2, true, 13));
        assertArrayEquals(new int[]{10, 3, 5}, t.encode("<x>   b", SPECIAL));
        assertArrayEquals(new int[]{10, 3, 5}, t.encode("<x>\n\tb", PLAIN));
        assertArrayEquals(new int[]{1, 3, 3, 3, 5}, t.encode("<s>  b", SPECIAL));
        assertArrayEquals(new int[]{2, 3, 5}, t.encode("</s>   b", SPECIAL));
        assertArrayEquals(new int[]{0, 3, 3, 3, 5}, t.encode("<unk>  b", SPECIAL));
        assertArrayEquals(new int[]{10, 3, 213, 179, 5}, t.encode("<x>\u00a0b", SPECIAL));
        assertArrayEquals(new int[]{13, 3, 3, 5}, t.encode("<|endoftext|> b", SPECIAL));
        assertNotEquals(t.definitionId(), Tokenizer.prepare(TokenizerDefinition.experimentalSentencePiece(
                tokens, types, scores, 1, 2, true, 13)).definitionId());
        tokens[13] = "<other>";
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(
                TokenizerDefinition.experimentalPhi3(tokens, types, scores, 1, 2, true, 13)));
    }
}
