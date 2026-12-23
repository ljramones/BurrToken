package org.dynamisengine.burrtoken;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/** Frozen 17 December survey implementation replay using invented vocabulary and inputs. */
class SurveyTest {
    private static final Map<String, String> EXPECTED = Map.of(
            "starcoder", "38466e3f8274359f0513efcf8b9da01b2afa3bfec19ae4252bfc0b685b315b3b",
            "mpt", "7795a5998eee14d1ec040873cadf4bedf5aafb99ba85a24a2d9b9870af0bfd3d",
            "command-r", "38466e3f8274359f0513efcf8b9da01b2afa3bfec19ae4252bfc0b685b315b3b",
            "refact", "38466e3f8274359f0513efcf8b9da01b2afa3bfec19ae4252bfc0b685b315b3b",
            "qwen35", "b45b30154ff351a926e204d4249dfac673b238ec21350330f5be9a03577a8feb",
            "falcon", "c4c0c4124cae70d4cf8e65711f856b75a7d273c4e2449cea0354d050c437dea8",
            "deepseek-coder", "2b275985360437a29ef4fd65a825531948e2264a4f2b35e802eb590f777840fd",
            "deepseek-llm", "5d810ae485761385fd52503b71c29ecb87a7853155e2cf0c49d3a222683532b2");

    @Test void everyBytePairMakesSplittingVisible() throws Exception {
        String[] tokens = new String[256 + 65536];
        int[] types = new int[tokens.length];
        Arrays.fill(types, 1);
        String[] merges = new String[65536];
        var bytes = ProfileTest.definition("gpt-2", Map.of(), false).vocabulary();
        System.arraycopy(bytes, 0, tokens, 0, 256);
        for (int i = 0; i < merges.length; i++) {
            String left = tokens[i >> 8], right = tokens[i & 255];
            tokens[256 + i] = left + right;
            merges[i] = left + " " + right;
        }
        var options = new EncodeOptions(false, false);
        var pieces = List.of("a", "A", "9", "123", "'s", "\r\n", "x", " ", "\t", "?", "$", "€", "é", "é",
                "\u0301", "你", "👁", "🇨🇦", "가", "\u0301", "०", "١", "\u2002", "\0", "\u0085");
        for (String name : EXPECTED.keySet()) {
            var t = Tokenizer.prepare(TokenizerDefinition.experimentalBpe(name, Map.of("clean_spaces", false),
                    tokens, types, merges, -1, -1));
            var random = new Random(1729);
            var digest = MessageDigest.getInstance("SHA-256");
            for (int i = 0; i < 400; i++) {
                var buf = new StringBuilder();
                for (int j = 0; j < i % 41; j++) buf.append(pieces.get(random.nextInt(pieces.size())));
                String text = buf.toString();
                byte[] input = text.getBytes(UTF_8);
                int[] ids = t.encode(text, options);
                assertArrayEquals(ids, t.encodeUtf8(input, 0, input.length, options));
                assertEquals(ids.length, t.countUtf8(input, 0, input.length, options));
                assertTrue(ids.length < 256);
                digest.update((byte) ids.length);
                for (int id : ids)
                    for (int k = 0; k < 32; k += 8) digest.update((byte) (id >>> k));
            }
            assertEquals(EXPECTED.get(name), HexFormat.of().formatHex(digest.digest()), name);
        }
    }
}
