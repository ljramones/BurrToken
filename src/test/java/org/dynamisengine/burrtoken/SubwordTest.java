package org.dynamisengine.burrtoken;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class SubwordTest {
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);
    private static final EncodeOptions SPECIAL = new EncodeOptions(false, true);
    private final String[] words = {"[PAD]", "[UNK]", "[CLS]", "[SEP]", "[MASK]", "▁a", "b",
            "▁abc", "▁ab", "▁!", "▁中", "▁cafe", "▁hello", "s", "▁world", "▁.", "▁x", "▁b", "▁c"};
    private final String[] pieces = {"<unk>", "<s>", "</s>", "▁", "a", "b", "c", "ab", "bc", "▁a", "▁ab", "abc",
            "<tag>", "x", "xx", "▁x", "▁▁", "é", "中", "🌊", "▁abc", "aa", "aaa"};
    private final float[] scores = {0, 0, 0, -2, -1, -1, -1, -1, -0.5f, -1.2f, -3, -4, 0, -1, -1, -1, -2.5f,
            -1, -1, -1, -5, -2, -3};

    private Tokenizer bert() {
        int[] types = new int[words.length];
        Arrays.fill(types, 1);
        Arrays.fill(types, 0, 5, 3);
        return Tokenizer.prepare(TokenizerDefinition.experimentalWordPiece(words, types, 2, 3, 1, 0));
    }

    private TokenizerDefinition unigram() {
        int[] types = new int[pieces.length];
        Arrays.fill(types, 1);
        types[0] = 2;
        types[1] = types[2] = 3;
        types[12] = 4;
        return TokenizerDefinition.experimentalUnigram(pieces, types, scores, 1, 2, 0);
    }

    @Test void chunkRangesUseOriginalTextEvenWhenNormalizationLosesInformation() {
        for (var t : List.of(bert(), Tokenizer.prepare(unigram())))
            TokenChunkerTest.verify(t, "CAFÉ!  Unknown words.\n\nHELLO 中 a a a 🌊", 4, 1,
                    TokenChunker.Boundary.PARAGRAPH, PLAIN);
    }

    @Test void viterbiCanBeatTheLongestMatchAndBreakTies() {
        var t = Tokenizer.prepare(unigram());
        assertArrayEquals(new int[]{9, 8}, t.encode("abc", PLAIN));
        assertArrayEquals(new int[]{9, 21, 22}, t.encode("aaaaaa", PLAIN));
        assertArrayEquals(new int[]{9, 3, 8}, t.encode(" a   bc  ", PLAIN));
        assertArrayEquals(new int[]{9, 0, 8}, t.encode("a\tbc", PLAIN));
        assertArrayEquals(new int[]{15, 0, 13, 0}, t.encode("xyzxy", PLAIN));
        assertArrayEquals(new int[]{9, 19, 17}, t.encode("a🌊é", PLAIN));
        assertArrayEquals(new int[]{12, 9, 8}, t.encode("<tag>abc", PLAIN));
        assertArrayEquals(new int[]{1, 9, 2}, t.encode("<s>a</s>", SPECIAL));
        assertArrayEquals(new int[0], t.encode("   ", PLAIN));
        assertEquals("abc", t.decode(new int[]{9, 8}, false));
    }

    @Test void scoreAndVocabularySnapshotsArePinned() {
        var original = unigram();
        var t = Tokenizer.prepare(original);
        scores[20] = 2;
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(unigram(), t.definitionId()));
        assertArrayEquals(new int[]{20}, Tokenizer.prepare(unigram()).encode("abc", PLAIN));
        pieces[9] = "";
        assertArrayEquals(new int[]{9, 8}, Tokenizer.prepare(original, t.definitionId()).encode("abc", PLAIN));
    }

    @Test void greedyWordPieceIsAtomicOnFailure() {
        var t = bert();
        assertArrayEquals(new int[]{7, 8, 5, 13}, t.encode("ABC ab as", PLAIN));
        assertArrayEquals(new int[]{1, 5, 1}, t.encode("abz a hello🚀", PLAIN));
        assertArrayEquals(new int[]{11, 9, 10, 5}, t.encode("CAFÉ!中A", PLAIN));
        assertArrayEquals(new int[]{8}, t.encode("a\u0000\ue000b", PLAIN));
        assertArrayEquals(new int[]{1}, t.encode("a" + Character.toString(0x2b820) + "b", PLAIN));
        assertArrayEquals(new int[]{5, 1, 17}, t.encode("a" + Character.toString(0x2b920) + "b", PLAIN));
        assertTrue(t.isEndOfGeneration(0));
        assertTrue(t.isEndOfGeneration(3));
        assertArrayEquals(new int[]{2, 12, 3}, t.encode("[CLS]Hello[SEP]", SPECIAL));
        assertFalse(Arrays.stream(t.encode("[CLS]", PLAIN)).anyMatch(id -> id == 2));
        assertEquals(" hello world.", t.decode(new int[]{2, 12, 14, 15, 3}, false));
    }

    @Test void malformedDefinitionsAndNormalizationRefusals() {
        scores[7] = Float.NaN;
        assertThrows(IllegalArgumentException.class, this::unigram);
        words[8] = words[7];
        assertThrows(IllegalArgumentException.class, this::bert);
        assertThrows(IllegalArgumentException.class, () -> TokenizerDefinition.experimentalWordPiece(
                new String[]{"a"}, new int[]{1}, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> TokenizerDefinition.experimentalUnigram(
                pieces, new int[pieces.length], null, 1, 2, 0));
    }

    @Test void normalizedInputsCountsAndSessionRecovery() {
        for (var t : List.of(bert(), Tokenizer.prepare(unigram()))) {
            assertThrows(IllegalStateException.class, () -> TokenAlignment.of(t, "ABC", PLAIN));
            CountTest.checkCounts(t);
            PlanningTest.checkSplits(t);
            var bytes = "!abc?".getBytes(UTF_8);
            assertArrayEquals(t.encode("abc", PLAIN), t.encodeUtf8(bytes, 1, 3, PLAIN));
            var prompt = new Prompt(Optional.empty(), true, List.of(Prompt.Part.text("first", "a"),
                    Prompt.Part.text("second", "bc"), Prompt.Part.trustedId("end", t.eosTokenId())));
            assertEquals(t.count("abc", PLAIN) + 2, prompt.count(t));
            assertEquals(prompt.ids(t).length, prompt.account(t, new Prompt.Budget(50, 2)).total());
            try (var session = new TokenSession(t, PLAIN)) {
                session.append("a");
                session.append("bc");
                assertArrayEquals(t.encode("abc", PLAIN), session.ids());
                session.replace(1, 3, "zz");
                assertArrayEquals(t.encode("azz", PLAIN), session.ids());
            }
            for (String text : List.of("hello world.", "abc", "a🌊é", "  ", "[CLS]a[SEP]")) {
                var ids = t.encode(text, SPECIAL);
                var stream = t.newDecoder(false);
                var output = new StringBuilder();
                for (int id : ids) output.append(stream.accept(id));
                assertEquals(t.decode(ids, false), output.append(stream.finish()).toString());
            }
        }
    }
}
