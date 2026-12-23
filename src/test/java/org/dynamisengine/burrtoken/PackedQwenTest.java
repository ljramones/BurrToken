package org.dynamisengine.burrtoken;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class PackedQwenTest {
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);

    @Test void highIdsSurviveShortLanesHeapMergesAndSharedCaches() {
        int high = (1 << 17) + 'a';
        var base = ProfileTest.definition("qwen2", Map.of(), false);
        String[] names = Arrays.copyOf(base.vocabulary(), high + 3);
        int[] types = Arrays.copyOf(base.tokenTypes(), names.length);
        for (int i = base.vocabulary().length; i < high; i++) {
            names[i] = "unused-" + i;
            types[i] = 5;
        }
        names[high] = "ab";
        names[high + 1] = "abc";
        names[high + 2] = "zab";
        Arrays.fill(types, high, names.length, 1);
        String[] merges = Arrays.copyOf(base.merges(), base.merges().length + 3);
        merges[merges.length - 3] = "a b";
        merges[merges.length - 2] = "ab c";
        merges[merges.length - 1] = "z ab";
        var t = Tokenizer.prepare(new TokenizerDefinition("gpt2", "qwen2", Map.of(), names, types,
                merges, base.bos(), base.eos()));
        assertNotEquals(Tokenizer.EncoderPath.REFERENCE, t.encoderPath());
        assertEquals(Tokenizer.Utf8Path.DIRECT, t.utf8Path(PLAIN));
        var table = t.newWordTable(1);
        for (int pass = 0; pass < 2; pass++) {
            var kept = t.newEncoder(table);
            for (String word : List.of("ab", "abc", "zab", "zabc", "zac", "zabx", "xabcy",
                    "abczab".repeat(10), "abczab".repeat(11), "abczab".repeat(130))) {
                var ids = t.encodeReference(word, PLAIN);
                byte[] bytes = word.getBytes(UTF_8);
                assertArrayEquals(ids, kept.encodeUtf8(bytes, 0, bytes.length, PLAIN));
                assertArrayEquals(ids, kept.encode(word, PLAIN));
                assertEquals(ids.length, kept.countUtf8(bytes, 0, bytes.length, PLAIN));
            }
            kept.clear();
        }
        assertArrayEquals(new int[]{'z', high + 1}, t.encode("zabc", PLAIN));
        assertArrayEquals(new int[]{high + 2, 'x'}, t.encode("zabx", PLAIN));
    }

    @Test void qwenCutsEachNumberAndHandlesPunctuationAndBreaks() {
        for (String piece : List.of("1", "４", "Ⅶ", "𝟘", " '", "'RE", "'S", "🙂word", "́letter",
                "世界", "  \r\n", " !?\n\r", "\talpha")) {
            byte[] bytes = (piece + "7").getBytes(UTF_8);
            assertEquals(bytes.length - 1, PackedEncoder.qwenEnd(bytes, 0, bytes.length), piece);
        }
        var t = Tokenizer.prepare(ProfileTest.definition("qwen2", Map.of(), false));
        for (int pad = 0; pad < 128; pad++) {
            String text = "x".repeat(pad) + "'S 12 34\r\n\t the🙂he１２oW";
            var bytes = text.getBytes(UTF_8);
            assertArrayEquals(t.encodeReference(text, PLAIN), t.encodeUtf8(bytes, 0, bytes.length, PLAIN));
        }
    }

    @Test void unreachableWholeTokensKeepTheReferencePath() {
        var d = ProfileTest.definition("qwen2", Map.of(), false, "unreachable");
        var t = Tokenizer.prepare(d);
        assertEquals(Tokenizer.EncoderPath.REFERENCE, t.encoderPath());
        assertEquals(Tokenizer.Utf8Path.DECODE_TO_STRING, t.utf8Path(PLAIN));
        assertArrayEquals(t.encodeReference("unreachable", PLAIN), t.encode("unreachable", PLAIN));
    }
}
