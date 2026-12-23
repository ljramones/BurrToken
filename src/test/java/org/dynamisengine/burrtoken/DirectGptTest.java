package org.dynamisengine.burrtoken;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;
import static org.junit.jupiter.api.Assertions.*;

class DirectGptTest {
    private static final List<String> FAMILIES = List.of("gpt-2", "smollm", "qwen2", "gpt-4o");

    private static Tokenizer fixture(String pre, boolean missing, int bos) {
        var d = ProfileTest.definition(pre, Map.of(), missing, "ab", "bcde", "cdef", "é🌊", "!\u0004!");
        var types = d.tokenTypes();
        Arrays.fill(types, 262, 267, 3);
        types[265] = 4;
        return Tokenizer.prepare(new TokenizerDefinition("gpt2", pre, Map.of(), d.vocabulary(),
                types, d.merges(), bos, d.eos()));
    }

    private static void parity(Tokenizer t, TokenEncoder kept, String text, EncodeOptions options) {
        byte[] bytes = ("X" + text + "Y").getBytes(UTF_8);
        bytes[0] = bytes[bytes.length - 1] = (byte) 0xff;
        int n = bytes.length - 2;
        var expected = t.encodeReference(text, options);
        assertArrayEquals(expected, t.encodeUtf8(bytes, 1, n, options));
        assertArrayEquals(expected, kept.encodeUtf8(bytes, 1, n, options));
        assertEquals(expected.length, t.countUtf8(bytes, 1, n, options));
        assertEquals(expected.length, kept.countUtf8(bytes, 1, n, options));
    }

    @Test void globalPriorityAndUserDefinedTokensAcrossAllModes() {
        for (String pre : FAMILIES) {
            var t = fixture(pre, true, 260);
            var kept = t.newEncoder();
            for (boolean parse : List.of(false, true)) {
                var options = new EncodeOptions(true, parse);
                assertEquals(Tokenizer.Utf8Path.DIRECT, t.utf8Path(options));
                for (String text : List.of("", "abcdef", "ababab", "é🌊é🌊", "ab<tool>cdef<|endoftext|>",
                        "é🌊<tool>bcde🌊abcdef".repeat(9), " a1234567890".repeat(80)))
                    parity(t, kept, text, options);
            }
            parity(t, kept, "!\u0004!", new EncodeOptions(false, true));
            assertArrayEquals(new int[]{'a', 263, 'f'}, t.encodeUtf8("abcdef".getBytes(UTF_8), 0, 6,
                    new EncodeOptions(false, true)));
        }
    }

    @Test void malformedInputWinsAndEncoderRecovers() {
        for (String pre : FAMILIES) {
            var t = fixture(pre, true, -1);
            var kept = t.newEncoder();
            byte[] input = "x\u0004<tool>é🌊abcde".getBytes(UTF_8);
            input[input.length - 1] = (byte) 0xe2;
            for (boolean bos : List.of(false, true)) {
                var options = new EncodeOptions(bos, true);
                var failure = assertThrows(InvalidArgument.class,
                        () -> kept.countUtf8(input, 1, input.length - 1, options));
                assertEquals(MALFORMED_INPUT, failure.code());
                assertEquals(TokenizerFailure.Unit.UTF8_INDEX, failure.unit());
                assertEquals(input.length - 2, failure.position());
                assertEquals(bos ? INCOMPATIBLE_OPTIONS : UNREPRESENTABLE_INPUT,
                        assertThrows(InvalidArgument.class,
                                () -> kept.encodeUtf8(input, 1, input.length - 2, options)).code());
                parity(t, kept, " the 1234", new EncodeOptions(false, true));
            }
            byte[] cut = {0, 'a', (byte) 0xe0, '<', 't', 'o', 'o', 'l', '>'};
            assertEquals(1, assertThrows(InvalidArgument.class, () ->
                    kept.encodeUtf8(cut, 1, 8, new EncodeOptions(false, true))).position());
            kept.clear();
            parity(t, kept, " the", new EncodeOptions(false, false));
        }
    }

    @Test void missingContinuationByteReportsTheScalarStart() {
        for (String pre : FAMILIES) {
            var d = ProfileTest.definition(pre, Map.of(), false);
            var types = d.tokenTypes();
            types[0xa9] = 5;
            var t = Tokenizer.prepare(new TokenizerDefinition("gpt2", pre, Map.of(), d.vocabulary(),
                    types, d.merges(), 260, 260));
            var bytes = "_<tool>🌊é".getBytes(UTF_8);
            var error = assertThrows(InvalidArgument.class, () ->
                    t.encodeUtf8(bytes, 1, bytes.length - 1, new EncodeOptions(false, true)));
            assertEquals(UNREPRESENTABLE_INPUT, error.code());
            assertEquals(10, error.position());
            parity(t, t.newEncoder(), "<tool>🌊é the", new EncodeOptions(false, true, true));
        }
    }

    @Test void generatedSlicesMatchIndependentReferenceWithSharedWordTable() {
        var pieces = List.of(" the", "abcde", "oW", " 'S", "he", "1234", "１２٣", "é", "\r\n",
                "<tool>", "é🌊", "<|endoftext|>", "東京", "\u0004", " ", "\t", "   ", "!", "🙂", "€");
        for (String pre : FAMILIES) {
            var random = new Random(20261223);
            var t = fixture(pre, true, 260);
            var kept = t.newEncoder(t.newWordTable(1));
            for (int i = 0; i < 300; i++) {
                var text = new StringBuilder();
                for (int j = 0; j < i % 47; j++) text.append(pieces.get(random.nextInt(pieces.size())));
                parity(t, kept, text.toString(), new EncodeOptions((i & 1) != 0, (i & 2) != 0, true));
            }
        }
    }
}
